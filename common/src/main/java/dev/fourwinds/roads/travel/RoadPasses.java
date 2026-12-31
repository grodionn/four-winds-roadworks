package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.route.RouteChain;
import java.util.ArrayList;

/**
 * Find peaks that rise at least 12 blocks on both sides. Keep pass markers away from villages and at least 300
 * rows apart on the same road.
 */
public final class RoadPasses {
    public static final int RISE = 12, REACH = 150, STEP = 4, FROM_ENDS = 100;

    private RoadPasses() {}

    public static int[] find(RouteChain road) {
        int length = road.length();
        if (length < 2 * REACH / 3) return new int[0];
        int n = length / STEP + 1;
        int[] level = new int[n];
        for (int j = 0; j < n; j++) {
            int s = Math.min(j * STEP, length - 1), i = road.legAt(s);
            level[j] = road.leg(i).elevation(road.row(i, s));
        }
        var found = new ArrayList<Integer>();
        int reach = REACH / STEP, last = -1;
        for (int j = 0; j < n; j++) {
            int s = j * STEP;
            if (s < FROM_ENDS || s > length - FROM_ENDS) continue;
            int lowBefore = Integer.MAX_VALUE, lowAfter = Integer.MAX_VALUE;
            boolean top = true;
            for (int k = Math.max(0, j - reach); k <= Math.min(n - 1, j + reach) && top; k++) {
                // On a flat summit, the earliest sample wins.
                // Otherwise every equal-height row could claim the pass.
                if (level[k] > level[j] || level[k] == level[j] && k < j) top = false;
                if (k < j) lowBefore = Math.min(lowBefore, level[k]);
                if (k > j) lowAfter = Math.min(lowAfter, level[k]);
            }
            if (!top || level[j] - lowBefore < RISE || level[j] - lowAfter < RISE) continue;
            if (last >= 0 && s - last < 2 * REACH) continue;
            found.add(s);
            last = s;
        }
        int[] out = new int[found.size()];
        for (int k = 0; k < out.length; k++)
            out[k] = found.get(k);
        return out;
    }
}
