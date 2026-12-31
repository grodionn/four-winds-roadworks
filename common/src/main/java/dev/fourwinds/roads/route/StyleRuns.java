package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadLayout;
import java.util.ArrayList;
import java.util.Arrays;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * Sample the whole road in travel order, then merge short stretches. Pick a seeded boundary between samples so
 * style changes don't align with the grid.
 */
public final class StyleRuns {
    static final int STEP = 8;
    public static final int MIN_STYLE_RUN = 48;
    /** Samples a style run needs: 8 samples keep a run with jittered ends at 50 rows or more. */
    public static final int STYLE_SAMPLES = 8;
    public static final int AREA_SAMPLES = 10;

    private final int length;
    private final int[] starts, values;

    private StyleRuns(int length, int[] starts, int[] values) {
        this.length = length;
        this.starts = starts;
        this.values = values;
    }

    public static int[] positions(int length) {
        int last = Math.max(0, length - 1);
        int n = (last + STEP - 1) / STEP + 1;
        var at = new int[n];
        for (int j = 0; j < n; j++)
            at[j] = Math.min(j * STEP, last);
        return at;
    }

    /** Keep boundaries off shared bends. Otherwise both legs can report the same change. */
    public static StyleRuns of(int[] samples, int length, int minSamples, long salt, int[] avoid) {
        int[] at = positions(length);
        if (samples.length != at.length)
            throw new IllegalArgumentException(samples.length + " samples for " + at.length + " positions");
        int[] smooth = smooth(samples, minSamples);
        var starts = new ArrayList<Integer>();
        var values = new ArrayList<Integer>();
        starts.add(0);
        values.add(smooth[0]);
        for (int i = 1; i < smooth.length; i++) {
            if (smooth[i] == smooth[i - 1]) continue;
            int lo = at[i - 1] + 1, hi = at[i];
            int b = lo + roll(salt, i, 0x5717, hi - lo + 1);
            // Move off a bend to the nearest free row between the same two samples.
            for (int d = 1; contains(avoid, b) && d <= hi - lo; d++) {
                if (b + d <= hi && !contains(avoid, b + d))
                    b += d;
                else if (b - d >= lo && !contains(avoid, b - d)) b -= d;
            }
            starts.add(b);
            values.add(smooth[i]);
        }
        return new StyleRuns(Math.max(1, length), starts.stream().mapToInt(Integer::intValue).toArray(),
                values.stream().mapToInt(Integer::intValue).toArray());
    }

    private static boolean contains(int[] rows, int row) {
        if (rows != null)
            for (int r : rows)
                if (r == row) return true;
        return false;
    }

    /**
     * Merge the shortest run first. Matching neighbours absorb an island. Otherwise use the longer neighbour,
     * preferring the earlier one on a tie.
     */
    public static int[] smooth(int[] samples, int minSamples) {
        var value = new ArrayList<Integer>();
        var count = new ArrayList<Integer>();
        for (int v : samples) {
            int last = value.size() - 1;
            if (last >= 0 && value.get(last) == v)
                count.set(last, count.get(last) + 1);
            else {
                value.add(v);
                count.add(1);
            }
        }
        while (value.size() > 1) {
            int pick = -1;
            for (int i = 0; i < value.size(); i++)
                if (count.get(i) < minSamples && (pick < 0 || count.get(i) < count.get(pick))) pick = i;
            if (pick < 0) break;
            int left = pick - 1, right = pick + 1;
            boolean hasLeft = left >= 0, hasRight = right < value.size();
            if (hasLeft && hasRight && value.get(left).equals(value.get(right))) {
                count.set(left, count.get(left) + count.get(pick) + count.get(right));
                value.remove(right);
                count.remove(right);
                value.remove(pick);
                count.remove(pick);
                continue;
            }
            int into = !hasLeft ? right : !hasRight ? left : count.get(left) >= count.get(right) ? left : right;
            count.set(into, count.get(into) + count.get(pick));
            value.remove(pick);
            count.remove(pick);
        }
        var out = new int[samples.length];
        int i = 0;
        for (int r = 0; r < value.size(); r++)
            for (int k = 0; k < count.get(r); k++)
                out[i++] = value.get(r);
        return out;
    }

    // Query positions outside the road use the nearest endpoint.

    int length() { return length; }

    public int count() { return starts.length; }

    public int start(int k) { return starts[k]; }

    public int end(int k) { return k + 1 < starts.length ? starts[k + 1] - 1 : length - 1; }

    public int value(int k) { return values[k]; }

    int run(int s) {
        int i = Arrays.binarySearch(starts, RoadLayout.clamp(s, 0, length - 1));
        return i >= 0 ? i : -i - 2;
    }

    public int valueAt(int s) { return values[run(s)]; }

    public boolean boundaryAt(int s) { return s > 0 && s < length && Arrays.binarySearch(starts, s) > 0; }

    /**
     * The two rows touching a boundary both have distance zero.
     * A single run has no boundary and returns {@link Integer#MAX_VALUE}.
     */
    public int toBoundary(int s) {
        s = RoadLayout.clamp(s, 0, length - 1);
        int best = Integer.MAX_VALUE;
        for (int k = 1; k < starts.length; k++) {
            int b = starts[k];
            best = Math.min(best, s >= b ? s - b : b - 1 - s);
        }
        return best;
    }
}
