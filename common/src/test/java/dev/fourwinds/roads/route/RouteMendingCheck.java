package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadSection;
import dev.fourwinds.roads.network.VillageStreets;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.Point;

public final class RouteMendingCheck {
    /**
     * Route fingerprint for the careful planner introduced for new worlds in 0.8.0. Use the same terrain as
     * {@link RouteStabilityCheck}.
     */
    static final long ROUTES = 3195687279371643571L;

    private interface Shape { boolean at(int x, int z); }

    private RouteMendingCheck() {}

    // Follow a road west then south. The x coordinates decrease on the way to the bend.
    private static void cornerOnAHill() {
        var blocks = new ArrayList<Point>();
        for (int x = 3; x >= -7; x--)
            blocks.add(new Point(x, -1));
        for (int z = 0; z <= 8; z++)
            blocks.add(new Point(-7, z));
        var legs = PlannedLeg.split(blocks, new int[]{0, 8, 16, 19}, new int[]{60, 62, 66, 67});
        assert legs.size() == 2;
        var west = legs.get(0);
        var south = legs.get(1);
        assert west.eastWest() && west.reversed();
        assert !south.eastWest() && !south.reversed();
        assert west.near().equals(blocks.get(0)) && south.far().equals(blocks.get(19));
        assert west.far().equals(south.near()) && west.far().equals(blocks.get(10));
        assert west.height(west.far()) == 63 && south.height(south.near()) == 63;
        assert java.util.Arrays.equals(west.stations(), new int[]{-7, -5, 3});
        assert java.util.Arrays.equals(west.elevations(), new int[]{63, 62, 60});
        assert java.util.Arrays.equals(south.stations(), new int[]{-1, 5, 8});
        assert java.util.Arrays.equals(south.elevations(), new int[]{63, 66, 67});
    }

    public static void check() {
        cornerOnAHill();
        // Place ponds between coarse samples. The careful planner should go around each of them.
        int bridged = 0;
        for (int x = 140; x <= 260; x += 12)
            for (int z = -4; z <= 20; z += 8) {
                int px = x, pz = z;
                Shape pond = (i, j) -> (i - px) * (i - px) + (j - pz) * (j - pz) <= 7 * 7;
                if (wet(plan(ground(false, pond, (i, j) -> false)), pond) > 0) bridged++;
                assert wet(plan(ground(true, pond, (i, j) -> false)), pond) == 0
                        : "a careful road bridges the pond at " + x + "," + z;
            }
        assert bridged > 0 : "the plain planner bridges none of these ponds, so they prove nothing";
        // A river has no way round.
        Shape river = (x, z) -> Math.abs(x - 200) <= 5;
        assert wet(plan(ground(true, river, (x, z) -> false)), river) > 0 : "the road over the river is gone";
        // A knoll with sheer sides, between the lattice points.
        Shape knoll = (x, z) -> Math.abs(x - 200) <= 6 && Math.abs(z - 8) <= 6;
        int climbed = 0;
        for (Point p : points(plan(ground(true, (x, z) -> false, knoll))))
            if (knoll.at(p.x(), p.z())) climbed++;
        // It may brush a corner between two samples.
        assert climbed <= 3 : "a careful road runs over a cliff";
        exits();
        sway();
        crossings();
        long careful = RouteStabilityCheck.carefulFingerprint();
        assert careful == RouteStabilityCheck.carefulFingerprint()
                : "the careful planner gives different answers to the same question";
        assert careful == ROUTES : "careful roads are laid differently (fingerprint " + careful + "L)";
    }

    // Allow small bends in open country. Keep endpoints and river approaches fixed.
    private static void sway() {
        Shape none = (x, z) -> false, river = (x, z) -> Math.abs(x - 200) <= 5;
        for (Shape water : new Shape[]{none, river}) {
            var legs = plan(ground(true, water, none));
            assert legs.get(0).near().equals(new Point(0, 8))
                    && legs.get(legs.size() - 1).far().equals(new Point(400, 8)) : "a bend moves the end of a road";
            int most = 0;
            for (var leg : legs)
                for (int i = 1; i < leg.centers().length; i++)
                    assert Math.abs(leg.centers()[i] - leg.centers()[i - 1]) <= 1 : "a bend leaps aside";
            for (int i = 1; i < legs.size(); i++)
                assert legs.get(i).near().equals(legs.get(i - 1).far()) : "a bend parts two legs";
            for (Point p : points(legs))
                if (p.x() > 40 && p.x() < 360) most = Math.max(most, Math.abs(p.z() - 8));
            assert water == river || most >= 2 && most <= 40 : "an open road is ruler straight or strays: " + most;
        }
        var straight = new java.util.TreeSet<Integer>();
        for (Point p : points(plan(ground(true, river, none))))
            if (Math.abs(p.x() - 200) <= 7) straight.add(p.z());
        assert straight.size() <= 3 : "a road bends on its bridge " + straight;
    }

    // A bridge needs both banks on the same leg. Rotate the river to exercise splits near either bank.
    private static void crossings() {
        int crossed = 0;
        for (int angle = 20; angle <= 160; angle += 5)
            for (int wide = 3; wide <= 9; wide += 3) {
                double nx = Math.sin(Math.toRadians(angle)), nz = Math.cos(Math.toRadians(angle));
                int half = wide;
                Shape river = (x, z) -> Math.abs((x - 200) * nx + (z - 150) * nz) <= half;
                var legs = RoutePlanner.plan(new Point(0, 8), new Point(400, 300), 4, 7, 70, 70,
                        ground(true, river, (x, z) -> false));
                if (legs == null) continue;
                if (wet(legs, river) > 0) crossed++;
                for (int i = 1; i < legs.size(); i++) {
                    Point bend = legs.get(i).near();
                    assert !river.at(bend.x(), bend.z())
                            : "a road bends on its bridge at " + bend + ", river at " + angle + " degrees";
                }
            }
        assert crossed > 40 : "too few roads cross the river to prove anything: " + crossed;
        // On a diagonal the legs meet on the bank, not at the first straight step, which may lie over the water.
        var line = new ArrayList<Point>();
        for (int x = 0; x <= 20; x++)
            line.add(new Point(x, 0));
        for (int i = 1; i <= 30; i++)
            line.add(new Point(20 + i, i));
        for (int z = 31; z <= 60; z++)
            line.add(new Point(50, z));
        var plain = PlannedLeg.cuts(line, null);
        var moved = PlannedLeg.cuts(line, k -> k >= 40 && k <= 56);
        assert plain.size() == 2 && plain.get(1).from() == 50 : "where a diagonal is cut: " + plain;
        assert moved.size() == 2 && moved.get(1).from() == 39 && moved.get(0).to() == 39
                : "the cut stays over the water: " + moved;
    }

    private static List<PlannedLeg> plan(RoutePlanner.Ground ground) {
        var legs = RoutePlanner.plan(new Point(0, 8), new Point(400, 8), 4, 7, 70, 70, ground);
        assert legs != null : "no road over easy ground: " + RoutePlanner.REFUSAL.get();
        return legs;
    }

    private static List<Point> points(List<PlannedLeg> legs) {
        var out = new ArrayList<Point>();
        for (var leg : legs)
            for (int i = 0; i < leg.centers().length; i++)
                out.add(leg.eastWest() ? new Point(leg.start() + i, leg.centers()[i])
                        : new Point(leg.centers()[i], leg.start() + i));
        return out;
    }

    private static int wet(List<PlannedLeg> legs, Shape water) {
        int n = 0;
        for (Point p : points(legs))
            if (water.at(p.x(), p.z())) n++;
        return n;
    }

    private static RoutePlanner.Ground ground(boolean careful, Shape water, Shape cliff) {
        return new RoutePlanner.Ground() {
            public int height(int x, int z) { return cliff.at(x, z) ? 82 : 70; }

            public boolean wet(int x, int z) { return water.at(x, z); }

            public boolean sea(int x, int z) { return false; }

            public boolean careful() { return careful; }
        };
    }

    // Compare an open street with a house beside it and a blocked street with a house at its end.
    private static void exits() {
        var paving = new ArrayList<Point>();
        for (int x = 0; x <= 20; x++)
            for (int z = 9; z <= 11; z++)
                paving.add(new Point(x, z));
        for (int z = 12; z <= 24; z++)
            for (int x = 1; x <= 3; x++)
                paving.add(new Point(x, z));
        var parcels = List.of(new RoadSection.Parcel(0, 5, 20, 15, 60, 64, true),
                new RoadSection.Parcel(-3, 12, 7, 24, 60, 64, true),
                new RoadSection.Parcel(8, 0, 14, 6, 60, 70, false),
                new RoadSection.Parcel(-2, 28, 8, 36, 60, 70, false),
                new RoadSection.Parcel(-12, 6, -4, 14, 60, 70, false));
        var exits = new VillageStreets(paving).exits(parcels);
        assert exits.equals(List.of(new VillageStreets.Exit(new Point(20, 10), 1, 0))) : "street ends: " + exits;
    }
}
