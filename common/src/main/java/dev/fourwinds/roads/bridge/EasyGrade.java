package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.RoadLayout;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * Smooth short dips and bumps before choosing the road height. Nearby rows aim for one slab of rise per row.
 * Every chunk must sample the full {@link #REACH} on either side so both halves of a slope agree.
 */
public final class EasyGrade {
    /** The most a road is cut or raised for an easier climb. */
    static final int SHIFT = 3;
    /** Half the length of the shortest hump or dip that stays. */
    private static final int HALF = 4;
    // Beyond NEAR, distant terrain has less influence. Each of the four smoothing passes needs HALF extra rows.
    private static final int NEAR = 24, FAR = 38;
    static final int REACH = FAR + 4 * HALF;

    private EasyGrade() {}

    /** A row where the road must keep its height: the end of a bridge or of the leg. */
    record Hold(int row, int y, int flat) {}

    /**
     * The planned grade spans rows {@code lo} through {@code hi},
     * inclusive, and changes by at most one block per row.
     */
    static int at(int t, IntUnaryOperator grade, int lo, int hi, Iterable<Hold> holds) {
        int from = Math.max(lo, t - REACH), to = Math.min(hi, t + REACH);
        if (t < from || t > to) return grade.applyAsInt(t);
        int n = to - from + 1;
        int[] y = new int[n];
        for (int i = 0; i < n; i++)
            y[i] = grade.applyAsInt(from + i);
        // Humps first, then dips, each compared with the rows on both sides of it.
        y = pass(pass(pass(pass(y, false), true), true), false);
        int own = y[t - from];
        double upper = own, lower = own;
        for (int i = Math.max(0, t - from - FAR); i <= Math.min(n - 1, t - from + FAR); i++) {
            int d = Math.abs(i - (t - from));
            // Half a block per row is walkable.
            // Beyond NEAR, relax that limit so a distant cliff can't drag up this row.
            double easy = d <= NEAR ? d / 2.0 : NEAR / 2.0 + (d - NEAR) * 1.25;
            upper = Math.max(upper, y[i] - easy);
            lower = Math.min(lower, y[i] + easy);
        }
        // Split the difference between the height needed to reach
        // the uphill rows and the drop needed for the downhill ones.
        double want = (upper + lower) / 2;
        for (var hold : holds) {
            double d = Math.max(0, Math.abs(t - hold.row()) - hold.flat()) / 2.0;
            want = Math.max(hold.y() - d, Math.min(hold.y() + d, want));
        }
        want = Math.max(own - SHIFT, Math.min(own + SHIFT, want));
        int out = (int) Math.floor(want + .5);
        for (var hold : holds) {
            int d = Math.max(0, Math.abs(t - hold.row()) - hold.flat());
            out = RoadLayout.clamp(out, hold.y() - d, hold.y() + d);
        }
        return out;
    }

    static final int FLIGHT = 28;
    // Minimum rise per flight and the number of level rows on either side of the landing centre.
    private static final int WORTH = 7, LANDING = 3;

    /**
     * Flatten seven rows near the middle of a flight. The remaining rows must absorb the climb without moving
     * the ends. Keep the original grade if any row is fixed or would need a step over one block.
     */
    public static int landing(int t, IntUnaryOperator grade, IntPredicate free, IntUnaryOperator shift) {
        int k = Math.floorDiv(t, FLIGHT), from = k * FLIGHT, own = grade.applyAsInt(t);
        if (t == from || !free.test(from) || !free.test(from + FLIGHT)) return own;
        if (Math.abs(grade.applyAsInt(from + FLIGHT) - grade.applyAsInt(from)) < WORTH) return own;
        int middle = FLIGHT / 2 + RoadLayout.clamp(shift.applyAsInt(k), -4, 4), last = grade.applyAsInt(from),
                out = own;
        for (int i = 1; i <= FLIGHT; i++) {
            if (!free.test(from + i)) return own;
            int y = grade.applyAsInt(from + rested(i, middle));
            if (Math.abs(y - last) > 1) return own;
            if (from + i == t) out = y;
            last = y;
        }
        return out;
    }

    // Map a row back to the original slope. All seven landing rows sample the same height.
    private static int rested(int i, int middle) {
        if (Math.abs(i - middle) <= LANDING) return middle;
        if (i < middle) return Math.round(i * middle / (float) (middle - LANDING));
        int rest = FLIGHT - middle;
        return FLIGHT - Math.round((FLIGHT - i) * rest / (float) (rest - LANDING));
    }

    private static int[] pass(int[] y, boolean most) {
        int[] out = new int[y.length];
        for (int i = 0; i < y.length; i++) {
            int best = y[i];
            for (int k = Math.max(0, i - HALF); k <= Math.min(y.length - 1, i + HALF); k++)
                best = most ? Math.max(best, y[k]) : Math.min(best, y[k]);
            out[i] = best;
        }
        return out;
    }
}
