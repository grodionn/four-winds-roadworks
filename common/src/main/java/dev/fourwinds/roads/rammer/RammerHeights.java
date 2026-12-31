package dev.fourwinds.roads.rammer;

/**
 * Heights for the rammer's Straight and Two points modes. A full block is two units here,
 * so a change from 140 to 141 adds one slab. Cut and fill settings are in whole blocks.
 */
final class RammerHeights {
    private static final int MAX_INTERVALS = 12;
    private static final int HEIGHT_RADIUS = 4;
    private static final int BEND_COST = 10;
    private static final int CREST_OR_DIP_COST = 12;
    private static final int UNREACHABLE_ROW_COST = 40;
    private static final double EPSILON = 1e-7;

    private RammerHeights() {}

    // Rounding a rise of half a slab always picks the higher surface, even below Y=0.
    // Doubling the fraction before adding half a step keeps odd lengths exact.
    static int interpolate(int start, int end, int row, int intervals) {
        int rise = end - start;
        return start + Math.floorDiv(2 * rise * row + intervals, 2 * intervals);
    }

    /**
     * Prefer a steady slope. Changing slope costs as much as digging ten half blocks.
     * A crest or dip costs another twelve, so a small bump in the terrain stays out of the road.
     */
    static int[] grade(int[] raw, int length, double slope, int cut, int fill, boolean fixedEnd) {
        int[] simple = profile(raw, length, slope);
        if (length < 4 || cost(raw, simple) <= BEND_COST) return simple;

        int intervals = Math.min(MAX_INTERVALS, length / 2);
        // Each joint tries ground level and up to four slabs either way, plus the simple profile.
        int choices = 2 * HEIGHT_RADIUS + 2;
        int[] row = new int[intervals + 1];
        int[][] height = new int[intervals + 1][choices];
        int[][] cost = new int[intervals + 1][choices];
        int[][] previous = new int[intervals + 1][choices];
        for (int joint = 0; joint <= intervals; joint++) {
            int at = joint * length / intervals;
            row[joint] = at;
            for (int pick = 0; pick < choices; pick++) {
                if (joint == 0)
                    height[joint][pick] = raw[0];
                else if ((joint == intervals && fixedEnd) || pick == choices - 1)
                    height[joint][pick] = simple[at];
                else
                    height[joint][pick] = raw[at] + pick - HEIGHT_RADIUS;
                cost[joint][pick] = Integer.MAX_VALUE;
            }
        }
        cost[0][0] = 0;

        // A straight stretch may skip joints. Keep the first equally good solution, closest joint first.
        for (int end = 1; end <= intervals; end++) {
            for (int to = 0; to < choices; to++) {
                for (int start = end - 1; start >= 0; start--) {
                    int run = row[end] - row[start];
                    double maxRise = 2 * slope * run + EPSILON;
                    for (int from = 0; from < choices; from++) {
                        int price = cost[start][from];
                        int rise = height[end][to] - height[start][from];
                        if (price == Integer.MAX_VALUE || Math.abs(rise) > maxRise) continue;
                        if (start > 0) {
                            int parent = previous[start][from];
                            int previousRise = height[start][from] - height[parent / choices][parent % choices];
                            price += BEND_COST;
                            if ((long) previousRise * rise < 0) price += CREST_OR_DIP_COST;
                        }
                        price = earthworkCost(raw, row[start], run, height[start][from], height[end][to],
                                cut, fill, price, cost[end][to]);
                        if (price < cost[end][to]) {
                            cost[end][to] = price;
                            previous[end][to] = start * choices + from;
                        }
                    }
                }
            }
        }

        int pick = choices - 1;
        for (int i = 0; i < choices; i++) {
            if (cost[intervals][i] < cost[intervals][pick]) pick = i;
        }
        if (cost[intervals][pick] == Integer.MAX_VALUE) return simple;
        return joinSlopes(row, height, previous, pick);
    }

    // Rows outside the rammer's reach leave gaps. Even a short gap costs more than ordinary excavation.
    private static int earthworkCost(int[] raw, int start, int run, int from, int to,
            int cut, int fill, int price, int best) {
        for (int i = 1; i <= run && price < best; i++) {
            int offset = interpolate(from, to, i, run) - raw[start + i];
            price += Math.abs(offset);
            int beyond = Math.max(offset - 2 * fill, -offset - 2 * cut);
            if (beyond > 0) price += UNREACHABLE_ROW_COST + 10 * beyond;
        }
        return price;
    }

    private static int[] joinSlopes(int[] row, int[][] height, int[][] previous, int pick) {
        int end = row.length - 1;
        int choices = height[0].length;
        int[] plan = new int[row[end] + 1];
        plan[0] = height[0][0];
        while (end > 0) {
            int parent = previous[end][pick];
            int start = parent / choices;
            int from = parent % choices;
            int run = row[end] - row[start];
            for (int i = 1; i <= run; i++) {
                plan[row[start] + i] = interpolate(height[start][from], height[end][pick], i, run);
            }
            end = start;
            pick = from;
        }
        return plan;
    }

    /**
     * If a straight descent misses the ground, keep the endpoints and redistribute the steps. First find
     * reachable heights going forward, then pick the closest valid height working back from the destination.
     */
    static int[] fit(int[] plan, int[] raw, double slope, int cut, int fill) {
        int last = plan.length - 1;
        boolean fits = true;
        for (int i = 1; i <= last; i++) {
            if (raw[i] - plan[i] > 2 * cut || plan[i] - raw[i] > 2 * fill) {
                fits = false;
                break;
            }
        }
        if (fits || plan[last] == plan[0]) return plan;

        double step = Math.min(1, 2 * slope);
        double down = plan[last] < plan[0] ? step : 0;
        double up = plan[last] > plan[0] ? step : 0;
        double[] low = new double[last + 1], high = new double[last + 1];
        low[0] = high[0] = plan[0];
        for (int i = 1; i <= last; i++) {
            low[i] = Math.max(raw[i] - 2 * cut, low[i - 1] - down);
            high[i] = Math.min(raw[i] + 2 * fill, high[i - 1] + up);
            if (low[i] > high[i] + EPSILON) return plan;
        }
        double y = plan[last];
        if (y < low[last] - EPSILON || y > high[last] + EPSILON) return plan;
        int[] fitted = plan.clone();
        for (int i = last - 1; i > 0; i--) {
            double min = Math.max(low[i], y - up);
            double max = Math.min(high[i], y + down);
            y = Math.max(min, Math.min(max, plan[i]));
            fitted[i] = (int) Math.round(y + EPSILON);
        }
        return fitted;
    }

    /**
     * Allow one change of slope if it saves enough earthwork. Clamp the destination before interpolating.
     * Clamping individual rows can introduce a jump on a steep bank.
     */
    static int[] profile(int[] raw, int length, double slope) {
        int from = raw[0], max = (int) Math.floor(2 * length * slope + EPSILON);
        int to = Math.max(from - max, Math.min(from + max, raw[length]));
        int[] best = new int[length + 1];
        for (int i = 0; i <= length; i++)
            best[i] = interpolate(from, to, i, length);
        if (length < 8 || from == to) return best;
        int mid = length / 2;
        int[] trial = new int[length + 1];
        int bestCost = cost(raw, best) - 4;
        for (int shift = -2; shift <= 2; shift++) {
            if (shift == 0) continue;
            int join = interpolate(from, to, mid, length) + shift;
            if (join < Math.min(from, to) || join > Math.max(from, to)
                    || Math.abs(join - from) > 2 * slope * mid + EPSILON
                    || Math.abs(to - join) > 2 * slope * (length - mid) + EPSILON)
                continue;
            for (int i = 0; i <= length; i++) {
                trial[i] = i <= mid ? interpolate(from, join, i, mid)
                        : interpolate(join, to, i - mid, length - mid);
            }
            int cost = cost(raw, trial);
            if (cost < bestCost) {
                bestCost = cost;
                int[] swap = best;
                best = trial;
                trial = swap;
            }
        }
        return best;
    }

    private static int cost(int[] raw, int[] levels) {
        int sum = 0;
        for (int i = 0; i < levels.length; i++)
            sum += Math.abs(raw[i] - levels[i]);
        return sum;
    }
}
