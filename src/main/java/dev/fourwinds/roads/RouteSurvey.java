package dev.fourwinds.roads;

import java.util.concurrent.atomic.AtomicReferenceArray;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Everything about one route that does not depend on which chunk is being decorated: its crossings and
 * viaducts, the deck line, the grade of every row, and how well each row is finished. The route is surveyed
 * in stretches of {@link #SEGMENT} rows, only where chunks are actually generated. Each stretch is worked out once, on one thread, from the undecorated ground alone, so the same
 * row always gets the same answer whichever stretch or chunk asked first.
 */
final class RouteSurvey {
    static final int SEGMENT=128;
    private static final int PAD=6, REACH=DRESSED_STONE*FADE, MARGIN=REACH+15;
    final Route route;
    private final RoadNetwork world;
    private final int lo,hi;
    private final AtomicReferenceArray<Segment> segments;
    private final Object[] locks;

    RouteSurvey(RoadNetwork world,Route route) {
        this.world=world;
        this.route=route;
        lo=route.start()-PAD; hi=route.end()+PAD;
        int count=Math.floorDiv(hi-lo,SEGMENT)+1;
        segments=new AtomicReferenceArray<>(count);
        locks=new Object[count];
        for (int i=0;i<count;i++) locks[i]=new Object();
    }

    private boolean in(int t) { return t>=lo && t<=hi; }

    private Segment segment(int t) {
        int k=Math.floorDiv(t-lo,SEGMENT);
        Segment s=segments.get(k);
        if (s!=null) return s;
        synchronized (locks[k]) {
            s=segments.get(k);
            if (s==null) { s=new Segment(lo+k*SEGMENT,Math.min(hi,lo+k*SEGMENT+SEGMENT-1)); segments.set(k,s); }
            return s;
        }
    }

    // ---- crossings -------------------------------------------------------------------------------------

    BridgeSurvey.Span span(int t) { return in(t)?segment(t).span(t):null; }
    BridgeSurvey.Span built(int t) { return in(t)?segment(t).built(t):null; }
    BridgeBay viaduct(int t) { return in(t)?segment(t).viaduct(t):null; }
    /** True where the road is carried on a bridge or a viaduct. */
    boolean raised(int t) { return built(t)!=null || viaduct(t)!=null; }
    int center(int t) { return in(t)?segment(t).center(t):route.center(t); }
    int grade(int t) {
        int row=RoadLayout.clamp(t,lo,hi);
        return segment(row).grade(row);
    }
    boolean surveyedWet(int t) { return in(t) && segment(t).wet(t); }
    boolean reachesLand(int t) { return in(t) && segment(t).reaches(t); }

    Point point(int t,int offset) {
        int c=center(t)+offset;
        return route.eastWest()?new Point(t,c):new Point(c,t);
    }

    /** How far a point lies across the road from its surveyed centre. */
    int offset(Point p) { return p.across(route.eastWest())-center(route.along(p)); }

    int deckDepth(int t,int offset) {
        var s=built(t);
        int width=s==null || s.timber()?route.width():5;
        return BridgeAlignment.deckDepth(width,offset,center(t-1),center(t),center(t+1));
    }

    boolean landingTrack(int t,int offset) {
        if (Math.abs(offset)!=2) return false;
        for (int d=1;d<=2;d++) for (int side:new int[]{-1,1}) {
            int row=t+side*d;
            if (raised(row) && deckDepth(row,offset+center(t)-center(row))>=1) return true;
        }
        return false;
    }

    // ---- finish ----------------------------------------------------------------------------------------

    int quality(int t) { return in(t)?segment(t).quality(t):base(t); }
    int width(int t) { return in(t)?segment(t).width(t):route.width(); }
    /** The stone of the deck that sets this row's finish, or null where the local materials apply. */
    RoadMaterials palette(int t) { return in(t)?segment(t).palette(t):null; }
    /** True where a bridge, a viaduct, a crossroads or a village gate has raised this row above the route's own standard. */
    boolean anchored(int t) { return quality(t)>base(t); }

    private int base(int t) {
        return route.width()==5?highwayFinish(wear(world.seed,route,t)):TRODDEN*FADE;
    }

    private record Source(int quality,boolean masonry,RoadMaterials palette) {}

    /** One stretch of rows, surveyed with its own bridge survey and a margin wide enough for every fade. */
    private final class Segment {
        private final int a,b,from,to;
        private final BridgeSurvey.Span[] spans,built;
        private final BridgeBay[] viaducts;
        private final int[] centers,grades,qualities,widths;
        private final boolean[] wet,reaches;
        private final RoadMaterials[] palettes;

        Segment(int a,int b) {
            this.a=a; this.b=b;
            from=a-MARGIN; to=b+MARGIN;
            int n=to-from+1;
            spans=new BridgeSurvey.Span[n]; built=new BridgeSurvey.Span[n]; viaducts=new BridgeBay[n];
            centers=new int[n]; grades=new int[n];
            wet=new boolean[n]; reaches=new boolean[n];
            int m=b-a+1;
            qualities=new int[m]; widths=new int[m]; palettes=new RoadMaterials[m];
            var crossings=new BridgeSurvey(world,route);
            for (int t=from;t<=to;t++) {
                int i=t-from;
                centers[i]=crossings.center(t);
                spans[i]=crossings.span(t);
                built[i]=crossings.built(t);
                viaducts[i]=built[i]==null?crossings.viaduct(t):null;
                grades[i]=crossings.finalGrade(t);
                wet[i]=crossings.surveyedWet(t);
                reaches[i]=(spans[i]!=null || wet[i]) && crossings.reachesLand(t);
            }
            finish();
        }

        private boolean local(int t) { return t>=from && t<=to; }

        BridgeSurvey.Span span(int t) { return spans[t-from]; }
        BridgeSurvey.Span built(int t) { return built[t-from]; }
        BridgeBay viaduct(int t) { return viaducts[t-from]; }
        int center(int t) { return centers[t-from]; }
        int grade(int t) { return grades[t-from]; }
        boolean wet(int t) { return wet[t-from]; }
        boolean reaches(int t) { return reaches[t-from]; }
        int quality(int t) { return qualities[t-a]; }
        int width(int t) { return widths[t-a]; }
        RoadMaterials palette(int t) { return palettes[t-a]; }

        private Source source(int r) {
            var span=built[r-from];
            if (span!=null) return span.timber()?new Source(GRAVELLED*FADE,false,null):new Source(DRESSED_STONE*FADE,true,span.palette());
            if (viaducts[r-from]!=null) return route.width()<5?new Source(GRAVELLED*FADE,false,null)
                    :new Source(DRESSED_STONE*FADE,true,RoadMaterials.construction(world.tfc,"andesite"));
            // A crossroads is finished one grade above the roads that meet there; a village gate starts in gravel.
            int standard=route.width()==5?PAVED:TRODDEN;
            for (boolean first:new boolean[]{true,false}) {
                if (r!=(first?route.start():route.end())) continue;
                var end=first?route.first():route.last();
                if (end.kind()==Route.End.WAYPOINT) return new Source((standard+1)*FADE,false,null);
                if (end.kind()==Route.End.VILLAGE) return new Source(GRAVELLED*FADE,false,null);
            }
            return new Source(0,false,null);
        }

        private void finish() {
            for (int t=a;t<=b;t++) {
                int quality=base(t),width=route.width();
                RoadMaterials palette=null;
                int widthReach=(5-width)*WIDTH_TAPER;
                for (int d=0;d<=REACH;d++) {
                    if (DRESSED_STONE*FADE-d<=quality && d>=widthReach) break;
                    for (int side=-1;side<=1;side+=2) {
                        if (d==0 && side<0) continue;
                        int r=t+side*d;
                        if (!local(r) || !route.contains(r)) continue;
                        Source s=source(r);
                        if (s.quality()-d>quality) { quality=s.quality()-d; palette=s.palette(); }
                        if (s.masonry()) width=Math.max(width,taperedWidth(route.width(),d));
                    }
                }
                qualities[t-a]=quality; widths[t-a]=width; palettes[t-a]=palette;
            }
        }
    }
}
