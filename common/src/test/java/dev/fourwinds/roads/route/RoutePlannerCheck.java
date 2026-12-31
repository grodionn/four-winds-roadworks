package dev.fourwinds.roads.route;

import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.function.BiPredicate;
import java.util.function.IntBinaryOperator;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.*;

public final class RoutePlannerCheck {
    public static void checkRoutePlanner() {
        class Ground implements RoutePlanner.Ground {
            final BiPredicate<Integer, Integer> water;
            final IntBinaryOperator hill;

            Ground(BiPredicate<Integer, Integer> water, IntBinaryOperator hill) {
                this.water = water;
                this.hill = hill;
            }

            public int height(int x, int z) { return wet(x, z) ? 62 : hill.applyAsInt(x, z); }

            public boolean wet(int x, int z) { return water.test(x, z); }

            public boolean sea(int x, int z) { return false; }
        }
        var flat = (IntBinaryOperator) (x, z) -> 70;
        var along = new Ground((x, z) -> x >= -10 && x <= 30 && z >= 200 && z <= 400, flat);
        var line = walk(RoutePlanner.plan(new Point(5, 0), new Point(10, 600), 4, 12345L, 70, 70, along),
                new Point(5, 0), new Point(10, 600));
        for (Point p : line)
            assert !along.wet(p.x(), p.z()) : "along " + p;
        // One continuous crossing with no reversal on the deck.
        var across = new Ground((x, z) -> z >= 300 && z <= 340, flat);
        line = walk(RoutePlanner.plan(new Point(0, 0), new Point(60, 640), 4, 777L, 70, 70, across), new Point(0, 0),
                new Point(60, 640));
        int wet = 0, firstWet = -1, lastWet = -1;
        for (int i = 0; i < line.size(); i++)
            if (across.wet(line.get(i).x(), line.get(i).z())) {
                wet++;
                if (firstWet < 0) firstWet = i;
                lastWet = i;
            }
        assert wet > 0 && wet <= 45 && lastWet - firstWet + 1 == wet
                : "crossing " + wet + " over " + (lastWet - firstWet + 1);
        int dx = Integer.signum(line.get(lastWet).x() - line.get(firstWet).x());
        for (int i = firstWet + 1; i <= lastWet; i++) {
            int step = line.get(i).x() - line.get(i - 1).x();
            assert step == 0 || step == dx : "deck bends at " + line.get(i);
        }
        var lake = new Ground((x, z) -> Math.hypot(x, z - 400) <= 110, flat);
        line = walk(RoutePlanner.plan(new Point(0, 0), new Point(0, 800), 4, 31L, 70, 70, lake), new Point(0, 0),
                new Point(0, 800));
        for (Point p : line)
            assert !lake.wet(p.x(), p.z()) : "through the lake at " + p;
        var hill = new Ground((x, z) -> false, (x, z) -> Math.max(70, 130 - (int) Math.hypot(x, z - 300)));
        line = walk(RoutePlanner.plan(new Point(0, 0), new Point(0, 600), 4, 99L, 70, 70, hill), new Point(0, 0),
                new Point(0, 600));
        int highest = 0;
        for (Point p : line)
            highest = Math.max(highest, hill.height(p.x(), p.z()));
        assert highest <= 86 : "climbed to " + highest;
        // The ridge blocks the entire route except for a saddle.
        var ridge = new Ground((x, z) -> false,
                (x, z) -> 70 + Math.max(0, 40 - Math.abs(z - 300)) * Math.min(60, Math.abs(x - 200)) / 60);
        line = walk(RoutePlanner.plan(new Point(0, 0), new Point(0, 600), 4, 5L, 70, 70, ridge), new Point(0, 0),
                new Point(0, 600));
        highest = 0;
        for (Point p : line)
            highest = Math.max(highest, ridge.height(p.x(), p.z()));
        assert highest <= 90 : "crossed the ridge at " + highest;
        // A continuous cliff should make the search fail.
        var cliff = new Ground((x, z) -> false, (x, z) -> z >= 300 ? 160 : 70);
        assert RoutePlanner.plan(new Point(0, 0), new Point(0, 600), 4, 5L, 70, 160, cliff) == null;
        assert RoutePlanner.detour(new Point(0, 0), new Point(0, 600), 4, 70, 160, cliff) == null;

        // The nearest dry way round this inlet lies outside the ordinary search ellipse.
        var inlet = new Ground((x, z) -> Math.abs(z) < 160 && x < 368, flat) {
            @Override
            public boolean sea(int x, int z) { return wet(x, z); }
        };
        var a = new Point(0, -1120);
        var b = new Point(0, 1120);
        assert RoutePlanner.plan(a, b, 4, 5L, 70, 70, inlet) == null;
        line = walk(RoutePlanner.detour(a, b, 4, 70, 70, inlet), a, b);
        for (Point p : line)
            assert !inlet.wet(p.x(), p.z()) : "through the inlet at " + p;
        var ocean = new Ground((x, z) -> Math.abs(z) < 160, flat) {
            @Override
            public boolean sea(int x, int z) { return wet(x, z); }
        };
        assert RoutePlanner.detour(a, b, 4, 70, 70, ocean) == null;
        // A long road with a short crossing. Repeated approaches to the bank used to
        // exhaust the search even though there is room for one straight bridge.
        var west = new Point(-1600, 0);
        var east = new Point(1600, 0);
        var river = new Ground((x, z) -> Math.abs(x) < 12, flat);
        line = walk(RoutePlanner.directCrossing(west, east, 4, 70, 70, river), west, east);
        wet = 0;
        int bridgeZ = 0;
        for (Point p : line)
            if (river.wet(p.x(), p.z())) {
                if (wet == 0) bridgeZ = p.z();
                assert p.z() == bridgeZ : "crooked bridge at " + p.x() + "," + p.z();
                wet++;
            }
        assert wet == 23 : "river crossing " + wet;
        assert RoutePlanner.directCrossing(a, b, 4, 70, 70, new Ground((x, z) -> Math.abs(z) < 100, flat)) == null;
        assert RoutePlanner.directCrossing(a, b, 4, 70, 70, ocean) == null;
        var strait = new Ground(river.water, flat) {
            @Override
            public boolean sea(int x, int z) { return wet(x, z); }
        };
        var occupied = new Ground(river.water, flat) {
            public int occupied(int x, int z, int y) { return x == 350 ? 480 : 0; }
        };
        assert RoutePlanner.directCrossing(west, east, 4, 70, 70, new Ground((x, z) -> x > 0 && x <= 97, flat)) == null;
        assert RoutePlanner.directCrossing(west, east, 4, 70, 70, strait) == null;
        assert RoutePlanner.directCrossing(west, east, 4, 70, 70, occupied) == null;
        assert RoutePlanner.directCrossing(new Point(0, 0), new Point(0, 600), 4, 70, 160, cliff) == null;
    }

    // Check continuity before flattening the legs.
    // Each leg advances along its axis, moving at most one block sideways per row.
    private static List<Point> walk(List<PlannedLeg> legs, Point a, Point b) {
        assert legs != null && !legs.isEmpty() : "no route";
        var line = new ArrayList<Point>();
        for (var leg : legs) {
            assert leg.stations().length >= 2 && leg.stations()[0] == leg.start()
                    && leg.stations()[leg.stations().length - 1] == leg.end();
            for (int t = leg.start() + 1; t <= leg.end(); t++)
                assert Math.abs(leg.centers()[t - leg.start()] - leg.centers()[t - 1 - leg.start()]) <= 1;
            var part = new ArrayList<Point>();
            for (int t = leg.start(); t <= leg.end(); t++) {
                int c = leg.centers()[t - leg.start()];
                part.add(leg.eastWest() ? new Point(t, c) : new Point(c, t));
            }
            if (leg.reversed()) Collections.reverse(part);
            if (!line.isEmpty()) {
                assert line.get(line.size() - 1).equals(part.get(0)) : "legs part at " + part.get(0);
                part.remove(0);
            }
            line.addAll(part);
        }
        assert line.get(0).equals(a) && line.get(line.size() - 1).equals(b)
                : line.get(0) + " " + line.get(line.size() - 1);
        return line;
    }

    public static void checkRoadHeights() {
        int[] rows = {0, 8, 16};
        boolean[] dry = {false, false, false};
        int[] hill = {70, 90, 70};
        int[] pond = {70, 70, 70};
        int[] steep = {70, 74, 74};

        assert RouteHeights.profile(rows, hill, dry, 70, 70, 3)[1] == 70 : "do not climb a single spike";
        assert RouteHeights.profile(rows, pond, new boolean[]{false, true, false}, 70, 70, 3)[1] == 72
                : "the crossing needs two blocks above water";
        assert RouteHeights.profile(rows, steep, dry, 70, 74, 3)[1] == 73 : "three up in eight on a trunk road";
        assert RouteHeights.profile(rows, steep, dry, 70, 74, 4)[1] == 74 : "a lane can climb faster";
    }

    // Smooth short bumps and dips while following the broad valley. Bound the change between adjacent rows.
    public static void checkGroundFollowing() {
        IntUnaryOperator flat = t -> 0;
        assert RouteHeights.follow(flat, 0) == 0;
        assert RouteHeights.follow(t -> RoutePlanner.UNKNOWN, 0) == 0;
        IntUnaryOperator pit = t -> t >= 0 && t < 6 ? -12 : 0;
        IntUnaryOperator valley = t -> Math.abs(t) <= 60 ? -8 : 0;
        IntUnaryOperator knoll = t -> t >= 0 && t < 4 ? 9 : 0;
        IntUnaryOperator river = t -> t >= -10 && t < 10 ? RoutePlanner.UNKNOWN : t < 0 ? -2 : 3;
        for (var ground : List.of(pit, valley, knoll, river)) {
            for (int t = -200; t < 200; t++) {
                double step = Math.abs(RouteHeights.follow(ground, t + 1) - RouteHeights.follow(ground, t));
                assert step <= RouteHeights.FOLLOW_RISE / (double) RouteHeights.FOLLOW_RUN + 1e-9
                        : "grade departs by " + step + " at " + t;
            }
        }
        double fill = RouteHeights.follow(pit, 3) - pit.applyAsInt(3);
        assert fill >= 4 && fill <= 8 : "pit fill " + fill;
        assert RouteHeights.follow(valley, 0) == -8;
        double cut = knoll.applyAsInt(2) - RouteHeights.follow(knoll, 2);
        assert cut >= 3 && cut <= 7 : "knoll cut " + cut;
        assert Math.abs(RouteHeights.follow(river, -30) + 2) < 1e-9
                && Math.abs(RouteHeights.follow(river, 30) - 3) < 1e-9;
    }

    public static void shorelineProbes() {
        // A wet cell just outside the search corridor still makes its inside neighbour a shore.
        for (boolean outsideFirst : new boolean[]{true, false}) {
            var land = new Land();
            var grid = grid(land, 16);
            if (outsideFirst) assert grid.cell(0, 7) == -1;
            int bank = grid.cell(0, 6);
            assert bank >= 0 && grid.heightOf(bank) == -16 && grid.occupiedOf(bank) == 3;
            assert grid.is(bank, SearchGround.SHORE);
            assert grid.cell(0, 7) == -1 && grid.sawSea && grid.seaCell(0, 112);
            int queries = land.queries;
            assert grid.is(bank, SearchGround.SHORE) && grid.heightOf(bank) == -16;
            assert land.queries == queries : "shore was sounded twice";
        }

        var land = new Land();
        var grid = grid(land, 16);
        assert grid.height(-8, 8) == -112;
        assert land.heights == 4 && land.waters == 4 : "interpolation probed extra neighbours";
        assert grid.shoreCell(-16, 0) && !grid.seaCell(-16, 0) : "narrow stream between dry cells";
        int before = land.waters;
        for (int x = -8; x < -4; x++)
            for (int z = 0; z < 4; z++)
                assert grid.water(x, z);
        assert land.waters == before + 1 : "waterline was not cached";
        assert !grid.water(-4, 0) && !grid.water(-8, -1);
        assert land.waters == before + 3 : "waterline cache crossed a signed boundary";

        // Both points use the same dry node. Only the first rounds into the stream at x = -8.
        assert grid.wetAt(-8.25, 0) : "missed water between search nodes";
        assert !grid.wetAt(-8.75, 0) : "the dry bank became part of the stream";
        assert grid.wetAt(0, 110) : "a known wet node needs no shoreline probe";

        var coarse = new Land();
        grid = grid(coarse, 64);
        assert !grid.shoreCell(0, 0) && grid.occupiedCell(0, 0) == 0;
        assert coarse.queries == 2 && coarse.heights == 1 && coarse.waters == 1;

        // A real survey returns both values in one lookup, even for wet cells.
        var combined = new Land() {
            int columns;

            public int column(int x, int z) {
                columns++;
                return Column.pack(x + z - 112, z == 112);
            }
        };
        grid = grid(combined, 16);
        assert grid.height(-8, 8) == -112 && combined.columns == 4;
        assert grid.seaCell(0, 112) && grid.seaCell(0, 112) && combined.columns == 5;
        assert combined.heights == 0 && combined.waters == 0;
    }

    private static SearchGround grid(Land land, int spacing) {
        Point a = new Point(-128, 0), b = new Point(128, 0);
        return new SearchGround(a, b, 512, land, spacing, List.of(a, b));
    }

    private static class Land implements RoutePlanner.Ground {
        int queries, heights, waters;

        public int height(int x, int z) {
            queries++;
            heights++;
            return x + z - 112;
        }

        public boolean wet(int x, int z) {
            queries++;
            waters++;
            return z == 112 || x == -8 && z == 0;
        }

        public boolean sea(int x, int z) {
            queries++;
            return z == 112;
        }

        public int occupied(int x, int z, int y) {
            queries++;
            return 3;
        }
    }

    public static void checkCorridor(Random random) {
        // The constrained lattice may skip work but must still answer
        // off-corridor probes, including those needed for shore detection.
        var ground = new RoutePlanner.Ground() {
            @Override
            public int height(int x, int z) { return wet(x, z) ? 62 : 64 + Math.floorMod(3 * x - 11 * z, 55); }

            @Override
            public boolean wet(int x, int z) { return Math.floorMod(x * x - 9 * z, 113) < 17; }

            @Override
            public boolean sea(int x, int z) { return x + z < 0; }

            @Override
            public int occupied(int x, int z, int y) { return x < 0 && z > 0 ? 9 : 0; }
        };
        var a = new Point(-387, -98);
        var b = new Point(279, 77);
        double reach = RouteSearch.reach(a.gridStepsTo(b));
        var full = new SearchGround(a, b, reach, ground, 16, null);
        var limited = new SearchGround(a, b, reach, ground, 16, List.of(a, b));
        for (int n = 0; n < 20000; n++) {
            int x = (random.nextInt(63) - 34) * 16, z = (random.nextInt(43) - 21) * 16;
            int k = limited.cell(x >> 4, z >> 4);
            if (k >= 0) {
                assert k == full.cell(x >> 4, z >> 4);
                assert limited.is(k, SearchGround.SEA) == full.is(k, SearchGround.SEA);
                assert limited.is(k, SearchGround.WET) == full.is(k, SearchGround.WET);
                assert limited.occupiedOf(k) == full.occupiedOf(k);
            }
            if ((n & 1) != 0) x += random.nextInt(16);
            if ((n & 2) != 0) z += random.nextInt(16);
            assert limited.height(x, z) == full.height(x, z);
            assert limited.seaCell(x, z) == full.seaCell(x, z);
            assert limited.shoreCell(x, z) == full.shoreCell(x, z);
            assert limited.wetAt(x, z) == full.wetAt(x, z);
            assert limited.wet(x, z) == full.wet(x, z);
        }
    }
}
