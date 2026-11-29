package dev.fourwinds.roads;

import java.util.concurrent.atomic.AtomicReferenceArray;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Everything about one route that does not depend on which chunk is being decorated: its crossings and
 * viaducts, the deck line, the grade of every row, where it runs through a bore, and how well each row is
 * finished. The route is surveyed in stretches of {@link #SEGMENT} rows, only where chunks are actually
 * generated. Each stretch is worked out once, on one thread, from the undecorated ground alone, so the same
 * row always gets the same answer whichever stretch or chunk asked first.
 */
final class RouteSurvey {
    static final int SEGMENT=128;
    private static final int PAD=6, BORE_MARGIN=7, REACH=DRESSED_STONE*FADE, MARGIN=REACH+BORE_MARGIN+8;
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
    int center(int t) { return in(t)?segment(t).center(t):route.center(t); }
    int grade(int t) { return segment(RoadLayout.clamp(t,lo,hi)).grade(RoadLayout.clamp(t,lo,hi)); }
    boolean surveyedWet(int t) { return in(t) && segment(t).wet(t); }
    boolean reachesLand(int t) { return in(t) && segment(t).reaches(t); }

    Point point(int t,int offset) {
        int c=center(t)+offset;
        return route.eastWest()?new Point(t,c):new Point(c,t);
    }

    int deckDepth(int t,int offset) {
        var s=built(t);
        int width=s==null || s.timber()?route.width():5;
        return BridgeAlignment.deckDepth(width,offset,center(t-1),center(t),center(t+1));
    }

    boolean landingTrack(int t,int offset) {
        if (Math.abs(offset)!=2) return false;
        for (int d=1;d<=2;d++) for (int side:new int[]{-1,1}) {
            int row=t+side*d;
            if ((built(row)!=null || viaduct(row)!=null) && deckDepth(row,offset+center(t)-center(row))>=1) return true;
        }
        return false;
    }

    // ---- bores and finish ------------------------------------------------------------------------------

    boolean cover(int t) { return in(t) && segment(t).cover(t); }
    boolean inside(int t) { return in(t) && segment(t).inside(t); }
    boolean mouth(int t) { return inside(t) && (!inside(t-1) || !inside(t+1)); }

    int quality(int t) { return in(t)?segment(t).quality(t):base(t); }
    int width(int t) { return in(t)?segment(t).width(t):route.width(); }
    boolean covered(int t) { return in(t) && segment(t).covered(t); }
    RoadMaterials palette(int t) { return in(t)?segment(t).palette(t):null; }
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
        private final boolean[] wet,reaches,cover,inside,covered;
        private final RoadMaterials[] palettes;

        Segment(int a,int b) {
            this.a=a; this.b=b;
            from=a-MARGIN; to=b+MARGIN;
            int n=to-from+1;
            spans=new BridgeSurvey.Span[n]; built=new BridgeSurvey.Span[n]; viaducts=new BridgeBay[n];
            centers=new int[n]; grades=new int[n];
            wet=new boolean[n]; reaches=new boolean[n]; cover=new boolean[n]; inside=new boolean[n];
            int m=b-a+1;
            qualities=new int[m]; widths=new int[m]; covered=new boolean[m]; palettes=new RoadMaterials[m];
            var channel=new BridgeSurvey(world,route).channel();
            for (int t=from;t<=to;t++) {
                int i=t-from;
                centers[i]=channel.center(t);
                spans[i]=channel.span(t);
                built[i]=channel.built(t);
                viaducts[i]=built[i]==null?channel.viaduct(t):null;
                grades[i]=channel.finalGrade(t);
                wet[i]=channel.surveyedWet(t);
                reaches[i]=(spans[i]!=null || wet[i]) && channel.reachesLand(t);
            }
            // A country road climbs over a hill or runs through a cutting. It is never bored through one,
            // so no row is covered and the tunnel works stay idle on this network.
            finish();
        }

        private boolean local(int t) { return t>=from && t<=to; }
        private boolean localInside(int t) { return local(t) && inside[t-from]; }

        BridgeSurvey.Span span(int t) { return spans[t-from]; }
        BridgeSurvey.Span built(int t) { return built[t-from]; }
        BridgeBay viaduct(int t) { return viaducts[t-from]; }
        int center(int t) { return centers[t-from]; }
        int grade(int t) { return grades[t-from]; }
        boolean wet(int t) { return wet[t-from]; }
        boolean reaches(int t) { return reaches[t-from]; }
        boolean cover(int t) { return cover[t-from]; }
        boolean inside(int t) { return inside[t-from]; }
        int quality(int t) { return qualities[t-a]; }
        int width(int t) { return widths[t-a]; }
        boolean covered(int t) { return covered[t-a]; }
        RoadMaterials palette(int t) { return palettes[t-a]; }

        private Source source(int r) {
            var span=built[r-from];
            if (span!=null) return span.timber()?new Source(GRAVELLED*FADE,false,null):new Source(DRESSED_STONE*FADE,true,span.palette());
            if (viaducts[r-from]!=null) return route.width()<5?new Source(GRAVELLED*FADE,false,null)
                    :new Source(DRESSED_STONE*FADE,true,RoadMaterials.construction(world.tfc,"andesite"));
            if (localInside(r)) return new Source(PAVED*FADE,false,null);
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
                boolean bore=false;
                for (int d=-BORE_MARGIN;d<=BORE_MARGIN && !bore;d++) bore=localInside(t+d);
                int widthReach=bore?0:(5-width)*WIDTH_TAPER;
                for (int d=0;d<=REACH;d++) {
                    if (DRESSED_STONE*FADE-d<=quality && d>=widthReach) break;
                    for (int side=-1;side<=1;side+=2) {
                        if (d==0 && side<0) continue;
                        int r=t+side*d;
                        if (!local(r) || !route.contains(r)) continue;
                        Source s=source(r);
                        if (s.quality()-d>quality) { quality=s.quality()-d; palette=s.palette(); }
                        if (s.masonry() && !bore) width=Math.max(width,taperedWidth(route.width(),d));
                    }
                }
                qualities[t-a]=quality; widths[t-a]=width; covered[t-a]=bore; palettes[t-a]=palette;
            }
        }
    }
}
