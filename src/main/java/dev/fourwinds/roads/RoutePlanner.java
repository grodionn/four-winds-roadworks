package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Lays a road between two points the way a surveyor would. The line is searched in any direction across a
 * sixteen-block lattice of undecorated ground heights, so a road winds round a lake or the steep side of a hill,
 * crosses a ridge at its saddle and a river where it is narrow, square to the banks. Every block of road costs
 * more the steeper it is, a block over water costs much more, and starting a bridge costs most of all, so the
 * road keeps to dry, gentle ground whenever a reasonable detour exists. The line is then cut into legs that each
 * run along one axis, the form the rest of the road works expect. It depends only on the world seed.
 */
final class RoutePlanner {
    /** The undecorated ground. Heights of water columns are the water surface. */
    interface Ground {
        int height(int x,int z);
        boolean wet(int x,int z);
        default boolean cachesWaterline() { return false; }
        /** A full lattice sample. A survey can supply both answers in one lookup. */
        default int column(int x,int z) {
            boolean water=wet(x,z);
            return Column.pack(height(x,z),water);
        }
        /** Open sea or ocean: never laid across. Called only for a known wet column. */
        boolean sea(int x,int z);
        /** Extra cost for a tile, for example a building or another road's river crossing. */
        default int occupied(int x,int z,int y) { return 0; }
        /** The grade of another road that already passes this block, which this one may end on, or UNKNOWN. */
        default int meet(int x,int z) { return UNKNOWN; }
    }

    /** One leg of a route: along its axis it never turns back, and its centre moves at most a block across per block. */
    record Plan(boolean eastWest,int start,int[] centers,int[] stations,int[] elevations,boolean reversed) {
        int end() { return start+centers.length-1; }
        /** The first block of the leg in the order of travel, and the last. */
        Point near() { return point(reversed?end():start); }
        Point far() { return point(reversed?start:end()); }
        private Point point(int t) {
            int c=centers[t-start];
            return eastWest?new Point(t,c):new Point(c,t);
        }
        /** The planned grade at one of the leg's ends. */
        int height(Point end) {
            int i=Arrays.binarySearch(stations,end.along(eastWest));
            return i>=0?elevations[i]:elevations[Math.max(0,Math.min(stations.length-1,-i-1))];
        }
    }

    static final int STEP=8;
    private static final int LONGEST_CROSSING=96, DEEPEST_CUT=10, HIGHEST_BANK=8;

    private RoutePlanner() {}

    /**
     * Plans a route from {@code a} to {@code b} as a chain of legs, in order from {@code a}. The two heights are the
     * levels the road must meet at each end. Returns null where no sensible line exists: across a sea, up a cliff,
     * or only by a long causeway, a deep cutting or a high bank.
     */
    static List<Plan> plan(Point a,Point b,int width,long salt,int heightA,int heightB,Ground ground) {
        try (var draft=PreviewDrafts.begin(a,b)) {
            return plan(a,b,width,salt,heightA,heightB,ground,draft);
        }
    }

    private static List<Plan> plan(Point a,Point b,int width,long salt,int heightA,int heightB,Ground ground,PreviewDrafts.Trace draft) {
        double direct=Math.hypot(b.x()-a.x(),b.z()-a.z());
        // A rough line on a coarse lattice first: it rules out a hopeless link cheaply and marks the corridor in which
        // the fine lattice is searched.
        double reach=RouteSearch.reach(direct);
        List<Point> corridor=null;
        if (direct>=4*RouteSearch.COARSE) {
            corridor=RouteSearch.search(a,b,new SearchGround(a,b,reach,ground,RouteSearch.COARSE,null));
            if (corridor==null) return null;
            if (draft!=null) draft.corridor(corridor);
        }
        var land=new SearchGround(a,b,reach,ground,RouteSearch.LATTICE,corridor);
        List<Point> line=direct<2*RouteSearch.LATTICE?new ArrayList<>(List.of(a,b)):RouteSearch.search(a,b,land);
        // The rough line can lead into a valley too steep for the road. Then the fine lattice is searched in full.
        if (line==null && corridor!=null) {
            if (draft!=null) draft.corridor(null);
            line=RouteSearch.search(a,b,land=new SearchGround(a,b,reach,ground,RouteSearch.LATTICE,null));
        }
        if (line==null) return null;
        line=RouteLine.pull(line,land);
        line=RouteLine.meander(line,salt,land);
        return lay(RouteLine.round(line),b,width,heightA,heightB,land,ground,false);
    }

    // A second chance for a hand-drawn road. The coarse lattice can miss a narrow pass, and its
    // corridor can keep the search on the wrong side of a lake. Search the fine lattice directly,
    // favour dry land and leave out decorative bends. The same bridge and grade checks still apply.
    static List<Plan> detour(Point a,Point b,int width,int heightA,int heightB,Ground ground) {
        double direct=Math.hypot(b.x()-a.x(),b.z()-a.z());
        double stray=Math.min(RouteSearch.DETOUR,0.45*direct+128);
        var land=new SearchGround(a,b,Math.hypot(direct,2*stray),ground,RouteSearch.LATTICE,null,true);
        var line=RouteSearch.search(a,b,land);
        if (line==null) return null;
        var legs=lay(RouteLine.round(RouteLine.pull(line,land)),b,width,heightA,heightB,land,ground,false);
        if (legs!=null) return legs;
        // A shortcut can turn a short crossing into a long one along the shore.
        return lay(RouteLine.round(line),b,width,heightA,heightB,land,ground,false);
    }

    // A long search can spend its entire budget following the near bank. For a drawn road
    // only, try the player's line through the usual crossing and grade checks. Inspect the
    // finished line too: straightening a bridge can move its approaches towards a building.
    static List<Plan> directCrossing(Point a,Point b,int width,int heightA,int heightB,Ground ground) {
        double reach=RouteSearch.reach(Math.hypot(b.x()-a.x(),b.z()-a.z()));
        var land=new SearchGround(a,b,reach,ground,RouteSearch.LATTICE,null);
        var legs=lay(List.of(a,b),b,width,heightA,heightB,land,ground,false);
        if (legs==null || land.sawSea) return null;
        int wet=0;
        for (var leg:legs) for (int t=leg.start();t<=leg.end();t++) {
            Point p=leg.point(t);
            int x=p.x(),z=p.z();
            if (ground.occupied(x,z,land.height(x,z))!=0) return null;
            if (!ground.wet(x,z)) continue;
            if (ground.sea(x,z) || ++wet>LONGEST_CROSSING) return null;
        }
        return wet>0?legs:null;
    }

    /**
     * Lays a drawn line from {@code a} to {@code b} as legs: off the shore, square across rivers, ended on a trunk road
     * it meets, graded, and judged. Null where the result is no road anyone would build. {@code landings} lays every
     * short leg between two bends level ({@link Switchbacks}); an ordinary road has none.
     */
    static List<Plan> lay(List<Point> line,Point b,int width,int heightA,int heightB,SearchGround land,Ground ground,
            boolean landings) {
        List<Point> chain=RouteCrossings.straightenCrossings(RouteCrossings.keepAshore(RouteLine.raster(line),land),land);
        // A side road ends where it first reaches the trunk road it was heading for, rather than running beside it to
        // the crossroads. Near the crossroads itself the roads meet anyway.
        for (int k=24;k<chain.size();k++) {
            Point p=chain.get(k);
            if (Math.hypot(p.x()-b.x(),p.z()-b.z())<=48) break;
            int y=ground.meet(p.x(),p.z());
            if (y==UNKNOWN) continue;
            chain=new ArrayList<>(chain.subList(0,k+1));
            heightB=y;
            break;
        }
        if (chain.size()<2) return null;
        String slant=RouteCrossings.slantingCrossing(chain,land);
        if (slant!=null) return fail(slant);
        int n=chain.size();
        // Stations every eight blocks along the line, and at its far end.
        int count=(n-1+STEP-1)/STEP+1;
        int[] stations=new int[count],levels=new int[count];
        boolean[] water=new boolean[count];
        for (int i=0;i<count;i++) {
            int k=Math.min(i*STEP,n-1);
            Point p=chain.get(k);
            stations[i]=k;
            levels[i]=land.height(p.x(),p.z());
            water[i]=land.wet(p.x(),p.z());
        }
        // A crossing longer than a good bridge, or a line that spends much of its length over water, is no road at
        // all: the two places stay unlinked rather than joined by a causeway through a lake.
        int total=0;
        for (int i=1,run=0;i<count;i++) {
            int gap=stations[i]-stations[i-1];
            run=water[i]?run+gap:0;
            if (water[i]) total+=gap;
            if (run>LONGEST_CROSSING) return fail("crossing "+run);
        }
        if (total>Math.max(48,n*12/100)) return fail("water "+total+" of "+n);
        int[] elevations=profile(stations,levels,water,heightA,heightB,width>=5?3:4);
        if (landings) {
            elevations=Switchbacks.landings(chain,stations,elevations,width>=5?3:4);
            if (elevations==null) return fail("switchback landings");
        }
        if (!walkable(stations,levels,water,elevations)) return fail("grade");
        return legs(chain,stations,elevations);
    }

    /** Development aid: why the last plan on this thread was refused, with -Dfourwinds.timeLinks. */
    static final ThreadLocal<String> REFUSAL=new ThreadLocal<>();
    static <T> T fail(String why) { REFUSAL.set(why); return null; }

    // Nobody builds a viaduct over a meadow or bores a hill for a country road. The finished grade eases toward the
    // ground (see follow), so the line is judged by the cutting or bank left after that.
    private static boolean walkable(int[] stations,int[] levels,boolean[] water,int[] elevations) {
        int count=stations.length;
        int[] departures=new int[count];
        for (int i=0;i<count;i++) departures[i]=water[i]?UNKNOWN:levels[i]-elevations[i];
        IntUnaryOperator rows=t->{
            if (t<stations[0] || t>stations[count-1]) return UNKNOWN;
            int k=Arrays.binarySearch(stations,t);
            if (k>=0) return departures[k];
            k=-k-2;
            if (departures[k]==UNKNOWN || departures[k+1]==UNKNOWN) return UNKNOWN;
            return RoadSection.interpolate(departures[k],departures[k+1],t-stations[k],stations[k+1]-stations[k]);
        };
        for (int i=2;i<count-2;i++) {
            if (water[i] || water[i-1] || water[i+1]) continue;
            double left=departures[i]-follow(rows,stations[i]);
            if (left>DEEPEST_CUT || left< -HIGHEST_BANK) return false;
        }
        return true;
    }

    // ---- legs ------------------------------------------------------------------------------------------

    /**
     * Cuts the chain wherever it turns past a diagonal, so every leg runs along one axis without turning back. Two
     * legs share the block where they meet, and the grade is planned over the whole chain, so they meet level.
     */
    static List<Plan> legs(List<Point> chain,int[] stations,int[] elevations) {
        var plans=new ArrayList<Plan>();
        int n=chain.size(),s=0,sign=0;
        Boolean ew=null;
        for (int k=0;k<n-1;k++) {
            int dx=chain.get(k+1).x()-chain.get(k).x(),dz=chain.get(k+1).z()-chain.get(k).z();
            if (ew==null) {
                int look=k;
                while (look<n-1 && Math.abs(chain.get(look+1).x()-chain.get(look).x())==1
                        && Math.abs(chain.get(look+1).z()-chain.get(look).z())==1) look++;
                ew=look==n-1 || chain.get(look+1).z()==chain.get(look).z();
                if (ew && dx==0 || !ew && dz==0) ew=!ew;
                sign=ew?dx:dz;
            }
            if (ew?dx!=sign:dz!=sign) {
                plans.add(leg(chain,s,k,ew,stations,elevations));
                s=k;
                ew=null;
                k--;
            }
        }
        plans.add(leg(chain,s,n-1,ew==null || ew,stations,elevations));
        return plans;
    }

    private static Plan leg(List<Point> chain,int s,int e,boolean ew,int[] stations,int[] elevations) {
        int a=chain.get(s).along(ew),b=chain.get(e).along(ew);
        int start=Math.min(a,b),length=Math.abs(b-a)+1;
        int[] centers=new int[length];
        for (int k=s;k<=e;k++) centers[chain.get(k).along(ew)-start]=chain.get(k).across(ew);
        var rows=new ArrayList<int[]>();
        for (int k=s;k<=e;k++)
            if (k==s || k==e || k%STEP==0) rows.add(new int[]{chain.get(k).along(ew),elevation(k,stations,elevations)});
        rows.sort((u,v)->Integer.compare(u[0],v[0]));
        int[] at=new int[rows.size()],y=new int[rows.size()];
        for (int i=0;i<rows.size();i++) { at[i]=rows.get(i)[0]; y[i]=rows.get(i)[1]; }
        return new Plan(ew,start,centers,at,y,b<a);
    }

    /** The planned grade at a block of the chain, between the stations either side of it. */
    private static int elevation(int k,int[] stations,int[] elevations) {
        int i=Arrays.binarySearch(stations,k);
        if (i>=0) return elevations[i];
        i=-i-2;
        return RoadSection.interpolate(elevations[i],elevations[i+1],k-stations[i],stations[i+1]-stations[i]);
    }

    // ---- grade -----------------------------------------------------------------------------------------

    /**
     * The planned grade: close to the ground and level with the water surface plus a deck's clearance across a
     * crossing. Between stations it rises at most {@code steep} blocks in eight: three on a main road and four on
     * a lane. The line itself was chosen to keep to gentle ground, so a steeper climb is rare.
     */
    static int[] profile(int[] stations,int[] ground,boolean[] water,int yFrom,int yTo,int steep) {
        int count=stations.length;
        int[] y=new int[count];
        for (int i=0;i<count;i++) {
            int lo=ground[Math.max(0,i-1)],hi=ground[Math.min(count-1,i+1)];
            int g=ground[i];
            if (water[i]) g+=2;
            // A single high or low station is smoothed into its neighbours.
            int median=Math.max(Math.min(lo,hi),Math.min(Math.max(lo,hi),g));
            y[i]=water[i]?g:median;
        }
        y[0]=yFrom; y[count-1]=yTo;
        for (int pass=0;pass<2;pass++) {
            for (int i=1;i<count;i++) {
                int rise=Math.max(1,((stations[i]-stations[i-1])*steep+4)/8);
                y[i]=clamp(y[i],y[i-1]-rise,y[i-1]+rise);
            }
            y[count-1]=yTo;
            for (int i=count-2;i>=0;i--) {
                int rise=Math.max(1,((stations[i+1]-stations[i])*steep+4)/8);
                y[i]=clamp(y[i],y[i+1]-rise,y[i+1]+rise);
            }
            y[0]=yFrom;
        }
        return y;
    }

    /** Marks a row whose ground is unknown, for example over water, in {@link #follow}. */
    static final int UNKNOWN=Integer.MIN_VALUE;
    /** How far the finished grade may depart from the planned one, and how fast that departure may change. */
    static final int FOLLOW_LIMIT=10, FOLLOW_RISE=2, FOLLOW_RUN=8;

    /**
     * How far the finished grade departs from the planned grade at row {@code t}. {@code departure} gives the
     * ground less the planned grade at a row, or {@link #UNKNOWN}. The road dips into a hollow and rises over a
     * knoll by about half their depth, and the departure changes by at most two blocks in eight. The planned
     * grade itself climbs at most four in eight, so the finished grade rises at most six blocks in eight and
     * every step can be walked. Only rows within a fixed distance matter, so any stretch of the route that is
     * surveyed on its own gets the same answer.
     */
    static double follow(IntUnaryOperator departure,int t) {
        double slope=FOLLOW_RISE/(double)FOLLOW_RUN;
        int window=(int)Math.ceil(2*FOLLOW_LIMIT/slope);
        double upper=Double.NEGATIVE_INFINITY,lower=Double.POSITIVE_INFINITY;
        for (int i=t-window;i<=t+window;i++) {
            int d=departure.applyAsInt(i);
            if (d==UNKNOWN) continue;
            int e=clamp(d,-FOLLOW_LIMIT,FOLLOW_LIMIT);
            upper=Math.max(upper,e-slope*Math.abs(i-t));
            lower=Math.min(lower,e+slope*Math.abs(i-t));
        }
        if (upper==Double.NEGATIVE_INFINITY) return 0;
        return (Math.max(-FOLLOW_LIMIT,upper)+Math.min(FOLLOW_LIMIT,lower))/2;
    }
}
