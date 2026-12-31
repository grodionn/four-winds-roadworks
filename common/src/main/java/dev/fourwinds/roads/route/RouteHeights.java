package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadSection;
import java.util.Arrays;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.clamp;
import static dev.fourwinds.roads.route.RoutePlanner.STEP;
import static dev.fourwinds.roads.route.RoutePlanner.UNKNOWN;

/**
 * Vertical profile of a generated road, measured in whole blocks.
 * A station is a row where we measured the ground. Between stations the road climbs evenly.
 */
public final class RouteHeights {
    private static final int DECK_CLEARANCE = 2;
    private static final int FOLLOW_LIMIT = 10;
    static final int FOLLOW_RISE = 2;
    static final int FOLLOW_RUN = 8;

    private RouteHeights() {}

    static int[] profile(int[] stations, int[] ground, boolean[] water, int startY, int endY, int risePerStep) {
        int last = stations.length - 1;
        int[] road = new int[stations.length];
        for (int i = 0; i <= last; i++) {
            if (water[i]) {
                road[i] = ground[i] + DECK_CLEARANCE;
            } else {
                // Use the middle of three heights. A lone spike or pit gets cut or filled.
                int before = ground[Math.max(0, i - 1)];
                int after = ground[Math.min(last, i + 1)];
                road[i] = clamp(ground[i], Math.min(before, after), Math.max(before, after));
            }
        }

        // Keep the road level with both thresholds. A change at one end can propagate back from the other.
        road[0] = startY;
        road[last] = endY;
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 1; i <= last; i++) {
                int rise = maxRise(stations, i, risePerStep);
                road[i] = clamp(road[i], road[i - 1] - rise, road[i - 1] + rise);
            }
            road[last] = endY;
            for (int i = last - 1; i >= 0; i--) {
                int rise = maxRise(stations, i + 1, risePerStep);
                road[i] = clamp(road[i], road[i + 1] - rise, road[i + 1] + rise);
            }
            road[0] = startY;
        }
        return road;
    }

    // Three blocks per eight rows on a trunk road, four on a lane. Round shorter intervals to the nearest block.
    static int maxRise(int[] stations, int end, int risePerStep) {
        int rows = stations[end] - stations[end - 1];
        return Math.max(1, (rows * risePerStep + STEP / 2) / STEP);
    }

    static int at(int row, int[] stations, int[] heights) {
        int index = Arrays.binarySearch(stations, row);
        if (index >= 0) return heights[index];
        int left = -index - 2;
        return RoadSection.interpolate(heights[left], heights[left + 1],
                row - stations[left], stations[left + 1] - stations[left]);
    }

    /** Test how much cutting and filling remains after the road has followed the local terrain. */
    static boolean walkable(int[] stations, int[] ground, boolean[] water, int[] road, int cut, int fill) {
        int count = stations.length;
        int[] offset = new int[count];
        for (int i = 0; i < count; i++) offset[i] = water[i] ? UNKNOWN : ground[i] - road[i];
        IntUnaryOperator departure = row -> offsetAt(row, stations, offset);
        for (int i = 2; i < count - 2; i++) {
            if (water[i] || water[i - 1] || water[i + 1]) continue;
            double remaining = offset[i] - follow(departure, stations[i]);
            if (remaining > cut || remaining < -fill) return false;
        }
        return true;
    }

    // Never interpolate a bank through a water sample. BridgeSurvey supplies the deck there.
    private static int offsetAt(int row, int[] stations, int[] offset) {
        if (row < stations[0] || row > stations[stations.length - 1]) return UNKNOWN;
        int index = Arrays.binarySearch(stations, row);
        if (index >= 0) return offset[index];
        int left = -index - 2;
        if (offset[left] == UNKNOWN || offset[left + 1] == UNKNOWN) return UNKNOWN;
        return RoadSection.interpolate(offset[left], offset[left + 1],
                row - stations[left], stations[left + 1] - stations[left]);
    }

    /**
     * Move the planned road towards the real ground. It can follow a broad valley all the way
     * down, but only dips partway into a short pit. Both planning and construction use this rule.
     */
    public static double follow(IntUnaryOperator departure, int row) {
        double slope = FOLLOW_RISE / (double)FOLLOW_RUN;
        // At this distance even the highest and lowest allowed offsets can be connected.
        int window = (int)Math.ceil(2 * FOLLOW_LIMIT / slope);
        double highestFloor = Double.NEGATIVE_INFINITY;
        double lowestCeiling = Double.POSITIVE_INFINITY;
        for (int sample = row - window; sample <= row + window; sample++) {
            int offset = departure.applyAsInt(sample);
            if (offset == UNKNOWN) continue;
            int target = clamp(offset, -FOLLOW_LIMIT, FOLLOW_LIMIT);
            double change = slope * Math.abs(sample - row);
            highestFloor = Math.max(highestFloor, target - change);
            lowestCeiling = Math.min(lowestCeiling, target + change);
        }
        if (highestFloor == Double.NEGATIVE_INFINITY) return 0;
        // When the bounds cross, split the difference between the digging and the embankment.
        return (Math.max(-FOLLOW_LIMIT, highestFloor) + Math.min(FOLLOW_LIMIT, lowestCeiling)) / 2;
    }
}
