package dev.fourwinds.roads.route;

import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The coarse search can step over a cliff, pond or house. Retry just that stretch on an eight-block grid and
 * compare both lines with the same cost function.
 */
final class RouteMending {
    private static final int LATTICE = 8, STEP = 8, CLOSE = 4;
    private static final int EXTRA = 96;
    private static final int[] APPROACHES = {24, 48, 80};
    private static final int STEEP = 3;
    private static final double BETTER = 0.85;
    // Water wider than this under a finished line is a crossing, not a clipped edge.
    private static final int CLIP = 20;
    private static final int SAVING = 90;

    private RouteMending() {}

    static List<Point> ponds(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        return mend(chain, wet(chain, land, ground, 24), land, ground, false);
    }

    /**
     * After bridge alignment, accept only dry detours. An approach may clip a pond, but a new crossing would
     * need another bridge survey.
     */
    static List<Point> clipped(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var runs = wet(chain, land, ground, 6);
        runs.removeIf(run -> run[1] - run[0] >= CLIP);
        return mend(chain, runs, land, ground, true);
    }

    private static List<int[]> wet(List<Point> chain, SearchGround land, RoutePlanner.Ground ground, int gap) {
        var runs = new ArrayList<int[]>();
        for (int k = 0; k < chain.size(); k++)
            if (wet(chain.get(k), land, ground)) mark(runs, k, gap);
        return runs;
    }

    static List<Point> rough(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var runs = new ArrayList<int[]>();
        // Sample every four blocks to catch ledges between grade samples.
        int[] heights = new int[(chain.size() - 1) / CLOSE + 1];
        for (int i = 0; i < heights.length; i++) {
            int k = i * CLOSE;
            Point p = chain.get(k);
            int column = ground.column(p.x(), p.z()), y = heights[i] = Column.top(column);
            int rise = i < 2 ? 0 : Math.abs(y - heights[i - 2]), longer = i < 4 ? 0 : Math.abs(y - heights[i - 4]);
            // Grading can absorb a single steep step. Look for a cliff or a sustained climb.
            boolean steep = rise > STEEP || longer >= 2 * STEEP || i > 0 && Math.abs(y - heights[i - 1]) > STEEP;
            if (steep) mark(runs, k - CLOSE, 32);
            if (steep || !Column.wet(column) && ground.occupied(p.x(), p.z(), y) > 0) mark(runs, k, 32);
        }
        // The banks of a crossing belong to its bridge.
        runs.removeIf(run -> {
            for (int k = Math.max(0, run[0] - STEP); k <= Math.min(chain.size() - 1, run[1] + STEP); k += 2)
                if (land.water(chain.get(k).x(), chain.get(k).z())) return true;
            return false;
        });
        return mend(chain, runs, land, ground, false);
    }

    static void mark(List<int[]> runs, int k, int gap) {
        if (!runs.isEmpty() && k - runs.get(runs.size() - 1)[1] <= gap)
            runs.get(runs.size() - 1)[1] = k;
        else
            runs.add(new int[]{k, k});
    }

    // Work backwards so replacing one stretch leaves the earlier indices valid.
    private static List<Point> mend(List<Point> chain, List<int[]> runs, SearchGround land, RoutePlanner.Ground ground,
            boolean dry) {
        var result = chain;
        for (int r = runs.size() - 1; r >= 0; r--) {
            int first = runs.get(r)[0], last = runs.get(r)[1];
            for (int approach : APPROACHES) {
                var better = around(result, first, last, approach, land, ground, dry);
                if (better == null) continue;
                result = better;
                break;
            }
        }
        return result;
    }

    private static List<Point> around(List<Point> chain, int first, int last, int approach, SearchGround land,
            RoutePlanner.Ground ground,
            boolean dry) {
        int n = chain.size(), from = Math.max(0, first - approach), to = Math.min(n - 1, last + approach);
        Point a = chain.get(from), b = chain.get(to);
        double direct = Math.hypot(b.x() - a.x(), b.z() - a.z());
        if (direct < 2 * LATTICE || to - from > 400 || land.water(a.x(), a.z()) || land.water(b.x(), b.z()))
            return null;
        double[] in = from == 0 ? null : heading(chain.get(Math.max(0, from - 12)), a);
        double[] out = to == n - 1 ? null : heading(b, chain.get(Math.min(n - 1, to + 12)));
        var fine = new SearchGround(a, b, Math.max(direct, to - from) + EXTRA, ground, LATTICE, null);
        fine.close = true;
        var refusal = RoutePlanner.REFUSAL.get();
        var line = RouteSearch.search(a, b, fine, in, out);
        RoutePlanner.REFUSAL.set(refusal);
        if (line == null) return null;
        var piece = RouteLine.raster(RouteLine.round(RouteLine.pull(line, fine)));
        if (piece.size() < 4 || piece.size() > to - from + 1 + EXTRA) return null;
        if (in != null && sharp(in, heading(a, piece.get(Math.min(piece.size() - 1, 8))))) return null;
        if (out != null && sharp(heading(piece.get(Math.max(0, piece.size() - 9)), b), out)) return null;
        for (Point p : piece)
            if (!land.within(p.x(), p.z())) return null;
        var old = chain.subList(from, to + 1);
        if (overWater(piece, land, ground) > (dry ? 0 : overWater(old, land, ground))) return null;
        double was = price(old, land, ground);
        if (price(piece, land, ground) >= Math.max(was * BETTER, was - SAVING)) return null;
        // The new piece must not come back to another part of the same road.
        for (int k = 0; k < n; k += 4) {
            if (k >= from - 24 && k <= to + 24) continue;
            for (int i = 0; i < piece.size(); i += 4)
                if (chain.get(k).gridStepsTo(piece.get(i)) < 12) return null;
        }
        var result = new ArrayList<Point>(n + piece.size());
        result.addAll(chain.subList(0, from));
        result.addAll(piece);
        result.addAll(chain.subList(to + 1, n));
        return result;
    }

    // Check the exact block near the shore. The four-block water grid can miss a pond's edge.
    static boolean wet(Point p, SearchGround land, RoutePlanner.Ground ground) {
        if (land.water(p.x(), p.z())) return true;
        return (land.water(p.x() + 4, p.z()) || land.water(p.x(), p.z() + 4) || land.water(p.x() + 4, p.z() + 4))
                && ground.wet(p.x(), p.z());
    }

    static int overWater(List<Point> line, SearchGround land, RoutePlanner.Ground ground) {
        int count = 0;
        for (Point p : line)
            if (wet(p, land, ground)) count++;
        return count;
    }

    static double[] heading(Point p, Point q) { return new double[]{q.x() - p.x(), q.z() - p.z()}; }

    // The cosine threshold corresponds to a 60-degree turn.
    static boolean sharp(double[] u, double[] v) {
        double lengths = Math.hypot(u[0], u[1]) * Math.hypot(v[0], v[1]);
        return lengths > 0 && (u[0] * v[0] + u[1] * v[1]) / lengths < 0.5;
    }

    static double price(List<Point> line, SearchGround land, RoutePlanner.Ground ground) {
        double cost = 0;
        boolean wasWet = false;
        int last = line.size() - 1, before = Column.top(ground.column(line.get(0).x(), line.get(0).z()));
        for (int k = 0; k < last;) {
            int next = Math.min(last, k + STEP);
            double length = 0;
            boolean wet = false;
            for (int i = k + 1; i <= next; i++) {
                Point p = line.get(i - 1), q = line.get(i);
                length += p.x() != q.x() && p.z() != q.z() ? 1.4142135623730951 : 1;
                if (!wet && (i % 2 == 0 || i == next)) wet = wet(q, land, ground);
            }
            Point end = line.get(next);
            int column = ground.column(end.x(), end.z()), y = Column.top(column);
            if (wet)
                cost += RouteCost.crossing(length, wasWet, false);
            else
                cost += length * RouteCost.gradeCost(Math.abs(y - before) / length)
                        + (Column.wet(column) ? 0 : ground.occupied(end.x(), end.z(), y) * length / 8);
            wasWet = wet;
            before = y;
            k = next;
        }
        return cost;
    }
}
