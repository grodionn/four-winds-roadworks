package dev.fourwinds.roads.route;

import dev.fourwinds.roads.bridge.EasyGrade;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import static dev.fourwinds.roads.RoadLayout.Point;

public final class WindingClimbsCheck {
    private static void require(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    /** Rolling hills with steep sides. */
    private record Hills(boolean winding) implements RoutePlanner.Ground {
        @Override
        public int height(int x, int z) {
            double broad = StrictMath.sin(x / 37.0) * StrictMath.cos(z / 43.0),
                    small = StrictMath.sin(x / 13.0 + z / 17.0);
            return (int) Math.round(90 + 22 * Math.max(-.6, Math.min(.6, broad * 2)) + 2 * small);
        }

        @Override
        public boolean wet(int x, int z) { return false; }

        @Override
        public boolean sea(int x, int z) { return false; }

        @Override
        public boolean careful() { return true; }

        @Override
        public boolean winding() { return winding; }
    }

    public static void check() {
        var plain = new Hills(false);
        var winding = new Hills(true);
        int before = 0, after = 0, rows = 0, more = 0, bent = 0;
        for (int i = 0; i < 70; i++) {
            var a = new Point(i * 61, i * 97);
            var b = new Point(a.x() + (i % 2 == 0 ? 260 : -180), a.z() + 120 + i * 5);
            var old = chain(a, b, plain);
            var now = chain(a, b, winding);
            require(old == null || now != null, "a road was lost to its bends");
            if (old == null || now == null) continue;
            before += steep(old, plain);
            after += steep(now, plain);
            rows += old.size();
            more += now.size() - old.size();
            if (old.equals(now)) continue;
            bent++;
            require(now.equals(chain(a, b, winding)), "a winding road is not always the same");
            require(now.get(0).equals(old.get(0)) && now.get(now.size() - 1).equals(old.get(old.size() - 1)),
                    "a winding road misses its ends");
            require(new HashSet<>(now).size() == now.size() || new HashSet<>(old).size() < old.size(),
                    "a winding road crosses itself");
        }
        require(bent >= 3 && after < before,
                "bends made nothing easier: " + before + " -> " + after + " on " + bent + " roads");
        require(more * 4 < rows, "the bends are too long: " + more + " rows for " + rows);
        landings();
        RoadContourCheck.check();
        System.out.println("Winding climbs: " + bent + " roads bent, rows steeper than one in three " + before + " -> "
                + after + ", length " + rows + " + " + more);
    }

    private static List<Point> chain(Point a, Point b, RoutePlanner.Ground hill) {
        var legs = RoutePlanner.plan(a, b, 3, 7, hill.height(a.x(), a.z()), hill.height(b.x(), b.z()), hill);
        if (legs == null) return null;
        var chain = new ArrayList<Point>();
        for (var leg : legs)
            for (int k = 0; k < leg.centers().length; k++) {
                int i = leg.reversed() ? leg.centers().length - 1 - k : k, t = leg.start() + i, c = leg.centers()[i];
                var p = leg.eastWest() ? new Point(t, c) : new Point(c, t);
                if (chain.isEmpty() || !chain.get(chain.size() - 1).equals(p)) chain.add(p);
            }
        return chain;
    }

    private static int steep(List<Point> chain, RoutePlanner.Ground hill) {
        int count = 0;
        for (int i = 8; i < chain.size(); i++) {
            Point p = chain.get(i - 8), q = chain.get(i);
            if (Math.abs(hill.height(q.x(), q.z()) - hill.height(p.x(), p.z())) >= 3) count++;
        }
        return count;
    }

    private static void landings() {
        // A sustained one-in-two grade should still leave a seven-row landing in each full stretch.
        int[] out = new int[200];
        for (int t = 0; t < 200; t++)
            out[t] = EasyGrade.landing(t, WindingClimbsCheck::climb, row -> true, k -> (k * 5) % 9 - 4);
        int level = 0;
        for (int t = 1; t < 200; t++) {
            require(out[t] >= out[t - 1] && out[t] - out[t - 1] <= 1,
                    "a step of " + (out[t] - out[t - 1]) + " at " + t);
            require(Math.abs(out[t] - climb(t)) <= 2, "a landing left the climb by " + (out[t] - climb(t)));
            if (t >= 60 && t < 120 && t >= 4 && out[t] == out[t - 4]) level++;
        }
        require(level >= 2, "no landings on a long climb");
        // Pinning one row, as a bridge does, protects the entire stretch.
        for (int t = 57; t < 84; t++)
            require(EasyGrade.landing(t, WindingClimbsCheck::climb, row -> row != 70, k -> 0) == climb(t),
                    "a landing beside a bridge");
        var random = new Random(9);
        for (int round = 0; round < 400; round++) {
            int[] y = new int[300];
            y[0] = 70;
            double slope = 0, level2 = 70;
            for (int i = 1; i < 300; i++) {
                if (random.nextInt(15) == 0) slope = (random.nextInt(9) - 4) / 4.0;
                level2 += slope;
                y[i] = (int) Math.round(level2);
            }
            int last = 0;
            for (int t = 0; t < 300; t++) {
                int h = EasyGrade.landing(t, i -> y[i], row -> row >= 0 && row < 300, k -> 4);
                require(t == 0 || Math.abs(h - last) <= 1, "a jump at " + t);
                last = h;
            }
        }
    }

    private static int climb(int t) { return 64 + Math.max(0, Math.min(50, (t - 40) / 2)); }
}
