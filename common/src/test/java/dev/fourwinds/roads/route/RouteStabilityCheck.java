package dev.fourwinds.roads.route;

import dev.fourwinds.roads.network.PlanningJobs;
import dev.fourwinds.roads.preview.PreviewLattice;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Supplier;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Compare every leg against the released route fingerprint. A shifted line leaves a gap or a sideways jump
 * where newly generated chunks meet old ones. Only change the reference when intentionally changing generation
 * and documenting the impact on saves.
 */
public final class RouteStabilityCheck {
    /** The fingerprint of 0.3.0, unchanged since. */
    public static final long ROUTES = 5900830873481391735L;

    // Each fixture holds fromX, fromZ, toX, toZ, width and salt.
    private static final int[][] LINKS = {
            {0, 0, 700, 60, 4, 1}, {0, 0, 60, 720, 4, 2}, {-400, -300, 450, 380, 5, 3}, {120, -600, 860, -120, 3, 4},
            {-300, 150, -220, 950, 4, 5}, {300, 300, 340, 330, 4, 6}, {-600, 0, 600, 0, 5, 7},
            {-1100, 500, -1300, 520, 4, 8},
            {900, 900, 200, 400, 3, 9}, {500, -700, 500, 200, 4, 10}, {-800, -800, -100, -900, 5, 11},
            {200, 1000, -500, 300, 4, 12}};

    private RouteStabilityCheck() {}

    public static void check() {
        crossingCost();
        blockedStreet();
        hillShortcut();
        long fingerprint = fingerprint();
        assert fingerprint == fingerprint() : "the route planner gives different answers to the same question";
        assert fingerprint == fingerprint(true) : "scheduling links in reverse changed their plans";
        assert fingerprint == ROUTES : "the route planner now lays roads differently (fingerprint " + fingerprint
                + "L). A patch release must not move the roads of existing worlds.";

        // Two equally good ways round a lake. A building on the southern shore changes
        // the choice for that search alone. The original tie must still break to the south.
        assert detourAtMidpoint(false) == 368;
        assert detourAtMidpoint(true) == -368;
        assert detourAtMidpoint(false) == 368;
    }

    private static void blockedStreet() {
        var blocked = new Point(8, 8);
        var next = new Point(40, 8);
        var destination = new Point(200, 8);
        var village = new RoutePlanner.Ground() {
            public int height(int x, int z) { return 64; }
            public boolean wet(int x, int z) { return false; }
            public boolean sea(int x, int z) { return false; }
            public int occupied(int x, int z, int y) { return x < 32 ? 10000 : 0; }
        };
        var area = new SearchGround(blocked, destination, RouteSearch.reach(192), village, RouteSearch.LATTICE, null);
        assert RouteSearch.search(blocked, destination, area) == null;
        assert RouteSearch.BLOCKED_EXIT.equals(RoutePlanner.REFUSAL.get());
        assert RouteSearch.search(next, destination, area) != null;
    }

    // The endpoints stay 192 blocks apart. The hill has 32 blocks of uphill and 32 downhill.
    private static void hillShortcut() {
        assert RouteCost.gradeCost(0) == 1;
        assert RouteCost.gradeCost(.25) == 4.75;
        checkHill(0, 192, 0);
        checkHill(8, 128 + 64 * 4.75, 32);
    }

    private static void checkHill(int rise, double straightCost, int expectedZ) {
        var west = new Point(-96, 0);
        var east = new Point(96, 0);
        var hill = new RoutePlanner.Ground() {
            public int height(int x, int z) {
                int distanceFromPeak = Math.max(Math.abs(x), Math.abs(z));
                int uphill = Math.max(0, 32 - distanceFromPeak);
                return 64 + (int) Math.round(uphill * rise / 32.0);
            }

            public boolean wet(int x, int z) { return false; }

            public boolean sea(int x, int z) { return false; }
        };
        var land = new SearchGround(west, east, RouteSearch.reach(192), hill, RouteSearch.LATTICE, null);
        assert RouteCost.stretch(west, east, land) == straightCost : "price of crossing the hill";

        // This salt leaves a flat road straight, so we can see the bend caused by the hill.
        var legs = RoutePlanner.plan(west, east, 3, 452, 64, 64, hill);
        assert legs != null : "lost the road past the hill";
        for (var leg : legs) {
            if (leg.eastWest() && leg.start() <= 0 && leg.end() >= 0) {
                int z = leg.centers()[-leg.start()];
                assert z == expectedZ : "road at X=0 on hill of height " + rise + " crossed at Z=" + z;
                return;
            }
        }
        throw new AssertionError("the road never reached X=0");
    }

    // Starting a bridge is expensive once. Keeping it over the river only costs the extra deck length.
    private static void crossingCost() {
        var west = new Point(0, 0);
        var middle = new Point(16, 0);
        var east = new Point(32, 0);
        var river = new RoutePlanner.Ground() {
            public int height(int x, int z) { return 64; }

            public boolean wet(int x, int z) { return x >= 8; }

            public boolean sea(int x, int z) { return x >= 48; }
        };
        var ground = new SearchGround(west, east, RouteSearch.reach(32), river, 16, null);
        assert RouteCost.stretch(west, middle, ground) == 180 + 16 * 9;
        assert RouteCost.stretch(middle, east, ground) == 16 * 9;
        assert RouteCost.stretch(east, new Point(48, 0), ground) == Double.POSITIVE_INFINITY;
    }

    private static int detourAtMidpoint(boolean blocked) {
        var ground = new RoutePlanner.Ground() {
            public int height(int x, int z) { return 70; }

            public boolean wet(int x, int z) { return Math.abs(x) < 128 && Math.abs(z) < 352; }

            public boolean sea(int x, int z) { return wet(x, z); }

            public int occupied(int x, int z, int y) { return blocked && Math.abs(x) < 224 && z > 0 ? 1000 : 0; }
        };
        var legs = RoutePlanner.detour(new Point(-960, 0), new Point(960, 0), 4, 70, 70, ground);
        assert legs != null : "lost the dry detour";
        for (var leg : legs) {
            if (leg.eastWest() && leg.start() <= 0 && leg.end() >= 0) return leg.centers()[-leg.start()];
        }
        throw new AssertionError("the detour never reached x=0");
    }

    static long fingerprint() {
        return fingerprint(false);
    }

    private static long fingerprint(boolean parallel) {
        return fingerprint(parallel, new Country());
    }

    /** Use the same links and terrain with {@link RoutePlanner.Ground#careful} enabled. */
    static long carefulFingerprint() {
        var raw = new Country();
        return fingerprint(false, new RoutePlanner.Ground() {
            public int height(int x, int z) { return raw.height(x, z); }

            public boolean wet(int x, int z) { return raw.wet(x, z); }

            public boolean sea(int x, int z) { return raw.sea(x, z); }

            public boolean careful() { return true; }
        });
    }

    public static long previewFingerprint() {
        var raw = new Country();
        var grid = new PreviewLattice(raw::column, raw::wet, raw::sea);
        return fingerprint(false, new RoutePlanner.Ground() {
            public int height(int x, int z) { return Column.top(grid.column(x, z)); }

            public int column(int x, int z) { return grid.column(x, z); }

            public boolean wet(int x, int z) { return grid.wet(x, z); }

            public boolean sea(int x, int z) { return grid.sea(x, z); }

            public boolean cachesWaterline() { return true; }
        });
    }

    private static long fingerprint(boolean parallel, RoutePlanner.Ground country) {
        var work = new ArrayList<Supplier<List<PlannedLeg>>>();
        for (int[] link : LINKS) {
            var a = new Point(link[0], link[1]);
            var b = new Point(link[2], link[3]);
            work.add(() -> RoutePlanner.plan(a, b, link[4], link[5], country.height(a.x(), a.z()),
                    country.height(b.x(), b.z()), country));
        }
        // Compare canonical link order, regardless of how workers claimed the jobs.
        if (parallel) Collections.reverse(work);
        var plans = parallel ? PlanningJobs.all(work) : work.stream().map(Supplier::get).toList();
        if (parallel) Collections.reverse(plans);
        long hash = 0xcbf29ce484222325L;
        for (var legs : plans) {
            hash = mix(hash, legs == null ? -1 : legs.size());
            if (legs == null) continue;
            for (var leg : legs) {
                hash = mix(hash, leg.eastWest() ? 1 : 0);
                hash = mix(hash, leg.reversed() ? 1 : 0);
                hash = mix(hash, leg.start());
                for (int v : leg.centers())
                    hash = mix(hash, v);
                for (int v : leg.stations())
                    hash = mix(hash, v);
                for (int v : leg.elevations())
                    hash = mix(hash, v);
            }
        }
        return hash;
    }

    private static long mix(long hash, int value) { return (hash ^ value) * 0x100000001b3L; }

    /** Use integer arithmetic so the terrain is reproducible across machines. */
    private static final class Country implements RoutePlanner.Ground {
        public int height(int x, int z) { return wet(x, z) ? 62 : 64 + noise(x, z, 96, 36) + noise(x, z, 24, 5); }

        public boolean wet(int x, int z) {
            int t = Math.floorMod(x, 480), river = 260 + (t < 240 ? t : 480 - t) / 3;
            return Math.abs(z - river) <= 6 || (x - 520) * (x - 520) + (z + 260) * (z + 260) <= 95 * 95;
        }

        public boolean sea(int x, int z) { return x < -1200; }

        private static int noise(int x, int z, int cell, int amplitude) {
            int ix = Math.floorDiv(x, cell), iz = Math.floorDiv(z, cell), fx = Math.floorMod(x, cell),
                    fz = Math.floorMod(z, cell);
            int north = corner(ix, iz, amplitude) * (cell - fx) + corner(ix + 1, iz, amplitude) * fx;
            int south = corner(ix, iz + 1, amplitude) * (cell - fx) + corner(ix + 1, iz + 1, amplitude) * fx;
            return (north * (cell - fz) + south * fz) / (cell * cell);
        }

        private static int corner(int x, int z, int amplitude) {
            int h = x * 0x27d4eb2d ^ z * 0x165667b1;
            h ^= h >>> 15;
            h *= 0x85ebca6b;
            h ^= h >>> 13;
            return (h & 0x7fffffff) % amplitude;
        }
    }
}
