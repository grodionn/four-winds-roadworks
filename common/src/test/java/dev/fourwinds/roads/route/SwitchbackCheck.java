package dev.fourwinds.roads.route;

import static dev.fourwinds.roads.RoadLayout.Point;

public final class SwitchbackCheck {
    /** The fingerprint of the mountain road up the escarpment, recorded when switchbacks were added (0.4). */
    static final long CLIMB = -1659221017566836855L;

    private SwitchbackCheck() {}

    public static void check() {
        var a = new Point(-150, 0);
        var b = new Point(161, 0);
        var escarpment = new Escarpment(6);
        int ya = escarpment.height(a.x(), a.z()), yb = escarpment.height(b.x(), b.z());
        assert RoutePlanner.plan(a, b, 3, 1, ya, yb, escarpment) == null
                : "the ordinary planner now climbs the escarpment";
        var legs = Switchbacks.plan(a, b, 3, ya, yb, escarpment);
        assert legs != null : "no mountain road up the escarpment: " + RoutePlanner.REFUSAL.get();
        // Up to the cliff, a level hairpin, and back across the slope.
        assert legs.size() >= 5 : "the mountain road up the escarpment does not turn back on itself";
        assert Switchbacks.fault(legs) == null;
        var near = legs.get(0).near();
        var far = legs.get(legs.size() - 1).far();
        assert near.gridStepsTo(a) <= 2 && far.equals(b) : "the mountain road does not join its two ends";
        for (var leg : legs) {
            int[] stations = leg.stations(), elevations = leg.elevations();
            for (int i = 1; i < stations.length; i++)
                assert Math.abs(elevations[i] - elevations[i - 1]) * 2 <= stations[i] - stations[i - 1] + 1
                        : "a mountain road leg climbs too steeply";
        }
        long fingerprint = fingerprint(legs);
        assert fingerprint == fingerprint(Switchbacks.plan(a, b, 3, ya, yb, escarpment))
                : "the mountain road is not always the same";
        assert fingerprint == CLIMB : "the mountain road up the escarpment moved (fingerprint " + fingerprint + "L)";
        var cliff = new Escarpment(20);
        assert Switchbacks.plan(a, b, 3, cliff.height(a.x(), a.z()), cliff.height(b.x(), b.z()), cliff) == null
                : "a mountain road up a cliff";
    }

    static long fingerprint(java.util.List<PlannedLeg> legs) {
        long hash = 0xcbf29ce484222325L;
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
        return hash;
    }

    private static long mix(long hash, int value) { return (hash ^ value) * 0x100000001b3L; }

    /**
     * The valley rises from y = 64 to y = 120 at a slope of {@code tenths}/10. Cliffs to the north and south
     * rule out a detour around the test slope.
     */
    private static final class Escarpment implements RoutePlanner.Ground {
        private final int tenths;

        Escarpment(int tenths) { this.tenths = tenths; }

        public int height(int x, int z) {
            if (Math.abs(z) >= 88) return 200;
            int rise = Math.max(0, Math.min(56, x * tenths / 10));
            // A spur running down the slope north of the middle and a hollow south of it.
            int spur = Math.max(0, 24 - Math.abs(z + 40)) / 4 - Math.max(0, 24 - Math.abs(z - 40)) / 4;
            return 64 + rise + (rise > 0 && rise < 56 ? spur : 0);
        }

        public boolean wet(int x, int z) { return false; }

        public boolean sea(int x, int z) { return false; }
    }
}
