package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Keeps the roads of existing worlds where they are. A world explored with one release and continued with the next
 * gets new chunks from the new code, so a road whose line moved would end or jump sideways at the old edge. This
 * plans a fixed set of links across made-up country and compares a fingerprint of every leg with the one recorded
 * when the release went out. A patch release must leave the fingerprint alone. A release that is allowed to move
 * roads records the new one and says so in the changelog.
 */
final class RouteStabilityCheck {
    /** The fingerprint of 0.3.0, unchanged since. */
    static final long ROUTES=5900830873481391735L;

    // From x, from z, to x, to z, road width, salt. Long and short links, across the river, past the lake, into the
    // sea and back the other way.
    private static final int[][] LINKS={
            {0,0,700,60,4,1},{0,0,60,720,4,2},{-400,-300,450,380,5,3},{120,-600,860,-120,3,4},
            {-300,150,-220,950,4,5},{300,300,340,330,4,6},{-600,0,600,0,5,7},{-1100,500,-1300,520,4,8},
            {900,900,200,400,3,9},{500,-700,500,200,4,10},{-800,-800,-100,-900,5,11},{200,1000,-500,300,4,12}};

    private RouteStabilityCheck() {}

    static void check() {
        long fingerprint=fingerprint();
        assert fingerprint==fingerprint() : "the route planner gives different answers to the same question";
        assert fingerprint==fingerprint(true) : "scheduling links in reverse changed their plans";
        assert fingerprint==ROUTES : "the route planner now lays roads differently (fingerprint "+fingerprint
                +"L). A patch release must not move the roads of existing worlds.";

        // Two equally good ways round a lake. A building on the southern shore changes
        // the choice for that search alone. The original tie must still break to the south.
        assert detourAtMidpoint(false)==368;
        assert detourAtMidpoint(true)==-368;
        assert detourAtMidpoint(false)==368;
    }

    private static int detourAtMidpoint(boolean blocked) {
        var ground=new RoutePlanner.Ground() {
            public int height(int x,int z) { return 70; }
            public boolean wet(int x,int z) { return Math.abs(x)<128 && Math.abs(z)<352; }
            public boolean sea(int x,int z) { return wet(x,z); }
            public int occupied(int x,int z,int y) { return blocked && Math.abs(x)<224 && z>0?1000:0; }
        };
        var legs=RoutePlanner.detour(new Point(-960,0),new Point(960,0),4,70,70,ground);
        assert legs!=null : "lost the dry detour";
        for (var leg:legs) {
            if (leg.eastWest() && leg.start()<=0 && leg.end()>=0) return leg.centers()[-leg.start()];
        }
        throw new AssertionError("the detour never reached x=0");
    }

    static long fingerprint() {
        return fingerprint(false);
    }

    private static long fingerprint(boolean parallel) {
        return fingerprint(parallel,new Country());
    }

    static long previewFingerprint() {
        var raw=new Country();
        var grid=new PreviewLattice(raw::column,raw::wet,raw::sea);
        return fingerprint(false,new RoutePlanner.Ground() {
            public int height(int x,int z) { return Column.top(grid.column(x,z)); }
            public int column(int x,int z) { return grid.column(x,z); }
            public boolean wet(int x,int z) { return grid.wet(x,z); }
            public boolean sea(int x,int z) { return grid.sea(x,z); }
            public boolean cachesWaterline() { return true; }
        });
    }

    private static long fingerprint(boolean parallel,RoutePlanner.Ground country) {
        var work=new ArrayList<Supplier<List<RoutePlanner.Plan>>>();
        for (int[] link:LINKS) {
            var a=new Point(link[0],link[1]);
            var b=new Point(link[2],link[3]);
            work.add(()->RoutePlanner.plan(a,b,link[4],link[5],country.height(a.x(),a.z()),country.height(b.x(),b.z()),country));
        }
        // Compare canonical link order, regardless of how workers claimed the jobs.
        if (parallel) Collections.reverse(work);
        var plans=parallel?PlanningJobs.all(work):work.stream().map(Supplier::get).toList();
        if (parallel) Collections.reverse(plans);
        long hash=0xcbf29ce484222325L;
        for (var legs:plans) {
            hash=mix(hash,legs==null?-1:legs.size());
            if (legs==null) continue;
            for (var leg:legs) {
                hash=mix(hash,leg.eastWest()?1:0);
                hash=mix(hash,leg.reversed()?1:0);
                hash=mix(hash,leg.start());
                for (int v:leg.centers()) hash=mix(hash,v);
                for (int v:leg.stations()) hash=mix(hash,v);
                for (int v:leg.elevations()) hash=mix(hash,v);
            }
        }
        return hash;
    }

    private static long mix(long hash,int value) { return (hash^value)*0x100000001b3L; }

    /** Rolling hills, a winding river and a lake, worked out in whole numbers so every computer agrees. */
    private static final class Country implements RoutePlanner.Ground {
        public int height(int x,int z) { return wet(x,z)?62:64+noise(x,z,96,36)+noise(x,z,24,5); }

        public boolean wet(int x,int z) {
            int t=Math.floorMod(x,480),river=260+(t<240?t:480-t)/3;
            return Math.abs(z-river)<=6 || (x-520)*(x-520)+(z+260)*(z+260)<=95*95;
        }

        public boolean sea(int x,int z) { return x<-1200; }

        private static int noise(int x,int z,int cell,int amplitude) {
            int ix=Math.floorDiv(x,cell),iz=Math.floorDiv(z,cell),fx=Math.floorMod(x,cell),fz=Math.floorMod(z,cell);
            int north=corner(ix,iz,amplitude)*(cell-fx)+corner(ix+1,iz,amplitude)*fx;
            int south=corner(ix,iz+1,amplitude)*(cell-fx)+corner(ix+1,iz+1,amplitude)*fx;
            return (north*(cell-fz)+south*fz)/(cell*cell);
        }

        private static int corner(int x,int z,int amplitude) {
            int h=x*0x27d4eb2d^z*0x165667b1;
            h^=h>>>15;
            h*=0x85ebca6b;
            h^=h>>>13;
            return (h&0x7fffffff)%amplitude;
        }
    }
}
