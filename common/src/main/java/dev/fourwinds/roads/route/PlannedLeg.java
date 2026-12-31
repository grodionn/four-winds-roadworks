package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadLayout.Point;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;
import static dev.fourwinds.roads.route.RoutePlanner.STEP;

/**
 * Rows run in increasing coordinate order, even for westbound and northbound travel. On an east-west leg the
 * centre at x is {@code z = centers[x - start]}.
 */
public record PlannedLeg(boolean eastWest, int start, int[] centers, int[] stations, int[] elevations, boolean reversed) {
    public int end() {
        return start + centers.length - 1;
    }

    public Point near() {
        return point(reversed ? end() : start);
    }

    public Point far() {
        return point(reversed ? start : end());
    }

    Point point(int row) {
        int center = centers[row - start];
        return eastWest ? new Point(row, center) : new Point(center, row);
    }

    /** Both ends are surveyed. For a point in a gap, use the next station or the last available one. */
    public int height(Point end) {
        int index = Arrays.binarySearch(stations, end.along(eastWest));
        if (index >= 0) return elevations[index];
        int next = -index - 1;
        return elevations[Math.min(stations.length - 1, next)];
    }

    public static List<PlannedLeg> split(List<Point> chain, int[] stations, int[] elevations) {
        return split(chain, stations, elevations, null);
    }

    static List<PlannedLeg> split(List<Point> chain, int[] stations, int[] elevations, IntPredicate nearWater) {
        var result = new ArrayList<PlannedLeg>();
        for (Cut cut : cuts(chain, nearWater)) {
            result.add(fromChain(chain, cut, stations, elevations));
        }
        return result;
    }

    /** Inclusive indices. Consecutive legs share the block and height at the bend. */
    record Cut(int from, int to, boolean eastWest) {}

    static List<Cut> cuts(List<Point> chain, IntPredicate nearWater) {
        var cuts = new ArrayList<Cut>();
        int last = chain.size() - 1;
        int start = 0;
        while (start < last) {
            boolean eastWest = chooseAxis(chain, start);
            int direction = step(chain, start, eastWest);
            int end = start + 1;
            while (end < last && step(chain, end, eastWest) == direction) end++;

            // Keep both banks on the same leg so the bridge survey can see the entire crossing.
            if (end < last && nearWater != null && nearWater.test(end) && step(chain, end, eastWest) == 0) {
                end = bendOnBank(chain, start, end, eastWest, nearWater);
            }
            cuts.add(new Cut(start, end, eastWest));
            start = end;
        }
        if (cuts.isEmpty()) cuts.add(new Cut(0, last, true));
        return cuts;
    }

    // A diagonal advances along both axes. The first straight step decides which axis to keep.
    private static boolean chooseAxis(List<Point> chain, int start) {
        int last = chain.size() - 1;
        int row = start;
        while (row < last && Math.abs(step(chain, row, true)) == 1 && Math.abs(step(chain, row, false)) == 1) {
            row++;
        }
        boolean eastWest = row == last || step(chain, row, false) == 0;
        return step(chain, start, eastWest) == 0 ? !eastWest : eastWest;
    }

    // Move a bend back across diagonal steps only while they also fit the next leg.
    private static int bendOnBank(List<Point> chain, int start, int end, boolean eastWest, IntPredicate nearWater) {
        int nextDirection = step(chain, end, !eastWest);
        if (nextDirection == 0) return end;
        int bend = end;
        while (bend > start + 1 && nearWater.test(bend)) {
            if (step(chain, bend - 1, eastWest) == 0 || step(chain, bend - 1, !eastWest) != nextDirection) break;
            bend--;
        }
        return nearWater.test(bend) ? end : bend;
    }

    private static int step(List<Point> chain, int row, boolean eastWest) {
        return chain.get(row + 1).along(eastWest) - chain.get(row).along(eastWest);
    }

    private static PlannedLeg fromChain(List<Point> chain, Cut cut, int[] stations, int[] elevations) {
        boolean eastWest = cut.eastWest();
        int first = chain.get(cut.from()).along(eastWest);
        int last = chain.get(cut.to()).along(eastWest);
        int start = Math.min(first, last);
        boolean reversed = last < first;
        int[] centers = new int[Math.abs(last - first) + 1];
        int samples = 0;
        for (int row = cut.from(); row <= cut.to(); row++) {
            Point point = chain.get(row);
            centers[point.along(eastWest) - start] = point.across(eastWest);
            if (isStation(cut, row)) samples++;
        }

        // Heights refer to the whole road. Convert the row numbers to coordinates on this leg.
        int[] coordinates = new int[samples];
        int[] heights = new int[samples];
        int index = reversed ? samples - 1 : 0;
        for (int row = cut.from(); row <= cut.to(); row++) {
            if (!isStation(cut, row)) continue;
            coordinates[index] = chain.get(row).along(eastWest);
            heights[index] = RouteHeights.at(row, stations, elevations);
            index += reversed ? -1 : 1;
        }
        return new PlannedLeg(eastWest, start, centers, coordinates, heights, reversed);
    }

    private static boolean isStation(Cut cut, int row) {
        return row == cut.from() || row == cut.to() || row % STEP == 0;
    }
}
