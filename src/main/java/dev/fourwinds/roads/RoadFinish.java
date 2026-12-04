package dev.fourwinds.roads;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The finish of each route, row by row. A stone deck or a crossroads sets a standard that falls by
 * one grade every FADE blocks, so dressed stone gives way to setts, gravel and then a trodden lane. A lane
 * leaving a stone deck keeps the deck's width for a few rows before it narrows. The rows themselves are
 * surveyed once per route in {@link RouteSurvey}; this reads them for the tiles of one chunk.
 *
 * <p>With road styles on ({@link RoadConfig#styles}) the standard also follows the road's {@link RouteCharacter}: a
 * main road keeps its setts further from a crossroads or a bridge, an imperial highway is dressed stone for most of
 * its length, and a road whose country has its own way of building (corduroy, packed snow, sand, earth) is only
 * paved near its bridges and crossroads. What a road is like around this chunk is worked out once per chunk in
 * {@link Rows}.
 */
final class RoadFinish {
    private final RoadTerrain terrain;
    /** True when the 0.4 road styles are built. Read once per chunk. */
    final boolean styled;
    private final IdentityHashMap<Route,Rows> rows=new IdentityHashMap<>();
    private List<Route> nearby;

    RoadFinish(RoadTerrain terrain) {
        this.terrain=terrain;
        styled=RoadConfig.styles();
    }

    private RouteSurvey row(Route route) { return terrain.survey(route); }

    /** The finish standard of a row in tenths of a grade: the survey's, or the styled one when road styles are on. */
    int quality(Route route,int t) {
        return styled?rows(route).quality(t):row(route).quality(t);
    }

    int level(Route route,int t,int offset) {
        return finishLevel(quality(route,t),field(salt(route),t,offset,7,3));
    }

    /** Depth inside the carriageway. On a diagonal row the road also covers the step toward its neighbours. */
    int depth(Route route,int t,int offset) {
        var survey=row(route);
        int depth=laneDepth(survey,t,offset);
        // A country road is trodden a block wider here and there, so its edges never run ruler-straight.
        if (depth==-1 && quality(route,t)<PAVED*FADE && field(salt(route)+211,t,Integer.signum(offset),11,2)>70) return 0;
        return depth;
    }

    int edge(Route route,int t,int side) {
        int offset=0;
        while (depth(route,t,offset+side)>=0) offset+=side;
        return offset;
    }

    /** The edge of the carriageway itself, without the odd worn block at the verge. Field boundaries follow this line. */
    int laneEdge(Route route,int t,int side) {
        var survey=row(route);
        int offset=0;
        while (laneDepth(survey,t,offset+side)>=0) offset+=side;
        return offset;
    }

    private static int laneDepth(RouteSurvey survey,int t,int offset) {
        return BridgeAlignment.deckDepth(survey.width(t),offset,survey.center(t-1),survey.center(t),survey.center(t+1));
    }

    private long salt(Route route) {
        return terrain.level.getSeed()^(route.route()*0x9e3779b97f4a7c15L)^(route.eastWest()?30011L:50021L);
    }

    // ---- road styles ------------------------------------------------------------------------------------

    /** What a styled road is like row by row around this chunk. Only asked when road styles are on. */
    Rows rows(Route route) {
        var known=rows.get(route);
        if (known==null) { known=new Rows(route); rows.put(route,known); }
        return known;
    }

    /** Every route that passes near this chunk, for the checks that keep a style away from other roads. */
    List<Route> nearby() {
        if (nearby==null) nearby=terrain.network.near(terrain.level.getCenter());
        return nearby;
    }

    /** True where another route's carriageway, or the {@code margin} blocks beside it, covers a point. */
    boolean nearOtherRoad(Route owner,Point p,int margin) {
        for (Route other:nearby()) if (other!=owner && other.mayReach(p,margin+2) && terrain.onRoad(other,p,margin)) return true;
        return false;
    }

    /**
     * True where an imperial highway's dry ditch is dug at a point beside the route ({@link Rows#ditched}). Anything
     * placed beside a road (posts, plants, stops) keeps out of these columns. Always false with road styles off.
     */
    boolean ditchedAt(Route route,Point p) {
        return styled && rows(route).ditched(route.along(p),row(route).offset(p));
    }

    /** Families whose own way of building replaces gravel and setts away from bridges and crossroads. */
    static boolean rustic(RoadStyle style) {
        return style!=RoadStyle.TEMPERATE && style!=RoadStyle.CHERRY;
    }

    /**
     * One route around the chunk being decorated: its character, and the styled standard, style and ditch of each
     * row, each worked out on first use. Every answer comes from the route plan, the route survey, the
     * pre-decoration ground survey and the seed, so it is the same whichever chunk asks.
     */
    final class Rows {
        private static final int UNKNOWN=Integer.MIN_VALUE, REACH=45, MARGIN=24;
        final Route route;
        final RouteSurvey survey;
        final RouteCharacter look;
        final RouteImportance importance;
        final boolean imperial;
        private final boolean carried;
        private final long seed;
        private final int from;
        private final int[] quality;
        private final byte[] styles,others;
        private final int[] boundaries;
        private final RegionCharacter[] regions;
        private final byte[] ditches,lowlands,logs;

        Rows(Route route) {
            this.route=route;
            survey=terrain.survey(route);
            look=terrain.character(route);
            importance=look.importance();
            imperial=look.imperial();
            seed=terrain.level.getSeed();
            carried=carried();
            var chunk=terrain.level.getCenter();
            from=(route.eastWest()?chunk.getMinBlockX():chunk.getMinBlockZ())-MARGIN;
            int n=16+2*MARGIN;
            quality=new int[n];
            Arrays.fill(quality,UNKNOWN);
            styles=new byte[n];
            others=new byte[n];
            boundaries=new int[n];
            regions=new RegionCharacter[n];
            ditches=new byte[2*n];
            lowlands=new byte[n];
            logs=new byte[n];
        }

        private int index(int t) {
            int i=t-from;
            return i>=0 && i<quality.length?i:-1;
        }

        // ---- standard ----

        /** The styled finish standard of row t, in tenths of a grade. */
        int quality(int t) {
            if (!carried) return standard(t,survey.quality(t));
            int i=index(t);
            if (i<0) return standard(t,envelope(t));
            if (quality[i]==UNKNOWN) fill();
            return quality[i];
        }

        // A main road keeps its finish further from a bridge or a crossroads, and a trunk road whose country builds
        // its own way falls from the setts by a bridge to that country's earth or sand in an even slope. Both carry
        // each anchor along the road themselves. Any other road simply keeps the survey's standard.
        private boolean carried() {
            return !imperial && (importance==RouteImportance.MAIN || route.width()==5);
        }

        // The window is filled in one pass: the anchors of every row nearby, carried along the road at the rate this
        // road's finish falls, so each row costs a few array reads.
        private void fill() {
            int lo=from-REACH,n=quality.length+2*REACH;
            int fall=fall();
            var up=new int[n];
            for (int k=0;k<n;k++) up[k]=anchor(lo+k);
            int run=UNKNOWN;
            var forward=new int[n];
            for (int k=0;k<n;k++) { run=Math.max(up[k],run==UNKNOWN?UNKNOWN:run-fall); forward[k]=run; }
            run=UNKNOWN;
            for (int k=n-1;k>=0;k--) {
                run=Math.max(up[k],run==UNKNOWN?UNKNOWN:run-fall);
                int i=k-REACH;
                if (i>=0 && i<quality.length) {
                    int best=Math.max(run,forward[k]);
                    quality[i]=standard(from+i,best==UNKNOWN?UNKNOWN:best/3);
                }
            }
        }

        // The same for one row outside the window.
        private int envelope(int t) {
            int fall=fall(),best=UNKNOWN;
            for (int d=0;d<=REACH;d++) for (int side=-1;side<=1;side+=2) {
                if (d==0 && side<0) continue;
                int a=anchor(t+side*d);
                if (a!=UNKNOWN) best=Math.max(best,a-d*fall);
            }
            return best==UNKNOWN?UNKNOWN:best/3;
        }

        // A row raised above the route's own standard by a bridge, a crossroads or a gate, in thirds of a tenth.
        private int anchor(int t) {
            int q=survey.quality(t);
            return q>base(t)?3*q:UNKNOWN;
        }

        // How fast the finish falls away from a bridge or a crossroads, in thirds of a tenth per row.
        private int fall() { return importance==RouteImportance.MAIN?2:3; }

        /** The route's own standard, as {@link RouteSurvey} sets it before any bridge or crossroads raises it. */
        private int base(int t) {
            return route.width()==5?highwayFinish(wear(seed,route,t)):TRODDEN*FADE;
        }

        private int standard(int t,int anchored) {
            int base=base(t),wear=wear(seed,route,t);
            int own;
            if (imperial) {
                // An imperial highway is dressed stone, with stretches where only setts have been kept up.
                own=Math.max(base,PAVED*FADE+clamp((230-2*wear)/10,0,FADE));
            } else {
                own=base;
                if (importance==RouteImportance.MAIN) {
                    // Better kept: a main road has more setts, and a road between two villages long gravelled stretches.
                    own=route.width()==5?Math.min(base+4,PAVED*FADE):Math.max(base,TRODDEN*FADE+clamp((130-2*wear)/10,0,FADE));
                }
                if (rustic(style(t))) own=Math.min(own,GRAVELLED*FADE);
            }
            return anchored==UNKNOWN?own:Math.max(own,anchored);
        }

        // ---- style ----

        /** The style of row t, unblended. */
        RoadStyle style(int t) {
            int i=index(t);
            if (i<0) return look.style(t);
            if (styles[i]==0) styles[i]=(byte)(look.style(t).ordinal()+1);
            return RoadStyle.of(styles[i]-1);
        }

        /** Rows from row t to the nearest change of style, MAX_VALUE if the road has one style. */
        int toStyleBoundary(int t) {
            int i=index(t);
            if (i<0) return look.toStyleBoundary(t);
            if (boundaries[i]==0) boundaries[i]=look.toStyleBoundary(t)+1;
            return boundaries[i]==Integer.MIN_VALUE?Integer.MAX_VALUE:boundaries[i]-1;
        }

        /** The style on the far side of the nearest style boundary, or null when there is none. */
        RoadStyle otherStyle(int t) {
            int i=index(t);
            if (i>=0 && others[i]!=0) return others[i]<0?null:RoadStyle.of(others[i]-1);
            int d=toStyleBoundary(t);
            RoadStyle own=style(t),found=null;
            if (d<Integer.MAX_VALUE/2) {
                var ahead=look.styleAlong(t,d+1);
                var behind=look.styleAlong(t,-d-1);
                found=ahead!=own?ahead:behind!=own?behind:null;
            }
            if (i>=0) others[i]=(byte)(found==null?-1:found.ordinal()+1);
            return found;
        }

        RegionCharacter region(int t) {
            int i=index(t);
            if (i<0) return look.region(t);
            if (regions[i]==null) regions[i]=look.region(t);
            return regions[i];
        }

        /** Rows along the whole road from row t to the nearer end that is a village, MAX_VALUE if neither is. */
        int toVillage(int t) {
            var road=look.road();
            int at=look.alongRoad(t),d=Integer.MAX_VALUE;
            if (road.head().kind()==Route.End.VILLAGE) d=Math.min(d,at);
            if (road.tail().kind()==Route.End.VILLAGE) d=Math.min(d,look.roadLength()-1-at);
            return d;
        }

        /** Rows along the whole road from row t to an end at a landmark whose name contains {@code what}. */
        int toLandmark(int t,String what) {
            var road=look.road();
            int at=look.alongRoad(t),d=Integer.MAX_VALUE;
            if (road.head().kind()==Route.End.LANDMARK && label(road.head()).contains(what)) d=Math.min(d,at);
            if (road.tail().kind()==Route.End.LANDMARK && label(road.tail()).contains(what)) d=Math.min(d,look.roadLength()-1-at);
            return d;
        }

        private static String label(Route.Terminal end) { return end.label()==null?"":end.label(); }

        // ---- wet lowland ----

        /**
         * True where the road crosses wet lowland at the water's level: standing water within a few blocks on both
         * sides, read from the undecorated ground, near this row and the rows around it.
         */
        boolean lowland(int t) {
            int i=index(t);
            if (i>=0 && lowlands[i]!=0) return lowlands[i]>0;
            boolean wet=survey.grade(t)<=terrain.level.getSeaLevel()+1 && !survey.raised(t);
            if (wet) {
                boolean left=false,right=false;
                for (int row=t-4;row<=t+4;row+=4) for (int off=3;off<=7;off+=2) {
                    left|=Column.wet(terrain.surveyed(survey.point(row,-off)));
                    right|=Column.wet(terrain.surveyed(survey.point(row,off)));
                }
                wet=left && right;
            }
            if (i>=0) lowlands[i]=(byte)(wet?1:-1);
            return wet;
        }

        /**
         * True where a swamp road is laid with logs across row t: the row and enough rows around it lie at the level of
         * the undecorated ground or water over the whole carriageway, away from bridges and from the paving near them.
         * The whole row makes the same choice, and no row of logs stands alone.
         */
        boolean logs(int t) {
            int i=index(t);
            if (i>=0 && logs[i]!=0) return logs[i]>0;
            boolean before=atGrade(t-1),here=atGrade(t),after=atGrade(t+1);
            boolean laid=(here || before && after) && (before || after);
            if (i>=0) logs[i]=(byte)(laid?1:-1);
            return laid;
        }

        private boolean atGrade(int t) {
            if (!route.contains(t) || survey.raised(t) || quality(t)>GRAVELLED*FADE) return false;
            int y=survey.grade(t);
            for (int o=edge(route,t,-1);o<=edge(route,t,1);o++) {
                if (Math.abs(y-Column.top(terrain.surveyed(survey.point(t,o))))>1) return false;
            }
            return true;
        }

        // ---- ditches ----

        /**
         * True where an imperial highway has its dry ditch: one block deep, one column past the verge
         * ({@code laneEdge+2}), where the road runs at grade over dry ground well away from water, bridges, other
         * roads, stops and villages. A ditch runs in stretches of a dozen to thirty blocks with ragged ends, never
         * shorter than five. Where the road steps sideways the ditch takes the verge column of the outer row as well,
         * so it runs on unbroken and never only corner to corner. Planned from the route and the undecorated ground,
         * so every chunk agrees; anything placed beside an imperial highway keeps out of these columns.
         */
        boolean ditched(int t,int offset) {
            int side=Integer.signum(offset);
            if (!imperial || side==0 || !ditchRun(t,side)) return false;
            int at=ditchOffset(t,side);
            if (offset==at) return true;
            if (offset!=at-side) return false;
            // The corner where the ditch of the next row lies one column further in.
            int inner=survey.center(t)+at-side;
            for (int n=t-1;n<=t+1;n+=2) if (ditchRun(n,side) && survey.center(n)+ditchOffset(n,side)==inner) return true;
            return false;
        }

        private int ditchOffset(int t,int side) { return terrain.finish.laneEdge(route,t,side)+2*side; }

        private boolean ditchRun(int t,int side) {
            if (!ditchRow(t,side)) return false;
            int run=1;
            for (int d=1;d<MIN_DITCH && ditchRow(t-d,side);d++) run++;
            for (int d=1;d<MIN_DITCH && run<MIN_DITCH && ditchRow(t+d,side);d++) run++;
            return run>=MIN_DITCH;
        }

        private static final int MIN_DITCH=5, DITCH_CELL=28;

        private boolean ditchRow(int t,int side) {
            int i=index(t);
            int k=i<0?-1:2*i+(side>0?1:0);
            if (k>=0 && ditches[k]!=0) return ditches[k]>0;
            boolean dug=digs(t,side);
            if (k>=0) ditches[k]=(byte)(dug?1:-1);
            return dug;
        }

        private boolean digs(int t,int side) {
            if (!route.contains(t) || route.fromStop(t)<=40 || toVillage(t)<96) return false;
            var style=style(t);
            if (style==RoadStyle.DESERT || style==RoadStyle.BADLANDS || style==RoadStyle.WETLAND) return false;
            // Stretches with ragged ends, different on each side.
            long salt=seed^(route.route()*0x2545f4914f6cdd1dL)^(side>0?0x3c6ef372L:0x1b873593L);
            int phase=roll(salt,route.route(),side,DITCH_CELL);
            int cell=Math.floorDiv(t+phase,DITCH_CELL),at=Math.floorMod(t+phase,DITCH_CELL);
            if (at<roll(salt+13,cell,side,8) || at>DITCH_CELL-1-roll(salt+17,cell,side,8) || roll(salt+7,cell,side,100)>=78) return false;
            // The ditch of the next row lies beside this one or one column across, never further.
            int here=survey.center(t)+ditchOffset(t,side);
            for (int d=-1;d<=1;d+=2) {
                if (!route.contains(t+d) || Math.abs(survey.center(t+d)+ditchOffset(t+d,side)-here)>1) return false;
            }
            for (int d=-8;d<=8;d++) if (survey.raised(t+d) || survey.surveyedWet(t+d)) return false;
            for (int station:RoadsideStop.stations(seed,terrain.network.tfc,route,t)) if (Math.abs(t-station)<=16) return false;
            int grade=survey.grade(t),edge=terrain.finish.laneEdge(route,t,side);
            // At grade: the carriageway's edge, the verge and the ditch lie at the road's level, the field beyond at it
            // or a block above.
            for (int off=0;off<=3;off++) {
                int ground=terrain.surveyed(survey.point(t,edge+off*side));
                int rise=Column.top(ground)-grade;
                if (Column.wet(ground) || rise<0 || rise>(off==3?1:0)) return false;
            }
            int beyond=terrain.surveyed(survey.point(t,edge+4*side));
            if (Column.wet(beyond) || Column.top(beyond)-grade<-1 || Column.top(beyond)-grade>2) return false;
            // Never beside water.
            for (int d=-2;d<=2;d++) for (int off=1;off<=5;off++)
                if (Column.wet(terrain.surveyed(survey.point(t+d,edge+off*side)))) return false;
            // Nor beside another road or across its mouth.
            return !nearOtherRoad(route,survey.point(t,edge+2*side),3);
        }
    }
}
