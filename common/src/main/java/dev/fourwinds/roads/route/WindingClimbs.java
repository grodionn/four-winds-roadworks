package dev.fourwinds.roads.route;

import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Try a switchback when the planned road would need a long staircase. Search on an eight-block grid, relaxing
 * the slope limit only if the gentler alternatives fail.
 */
final class WindingClimbs {
    private static final int LATTICE = 8, CLOSE = 4;
    /** STEEP is the rise across 16 rows. LEAST is the net rise across the whole climb. */
    private static final int STEEP = 5, LEAST = 7;
    private static final double[] GRADES = {0.22, 0.3, 0.36};
    private static final int[] APPROACHES = {16, 40, 72};
    // Leave junctions and village streets at both ends in place.
    private static final int ENDS = 32;
    private static final int LIMIT = 5000;
    /** Extra rows to look for a level approach. */
    private static final int REST = 32;
    /** Allow ROWS extra rows per block climbed, plus a fixed allowance for the bends. */
    private static final int ROWS = 4, SPARE = 16;
    // Require more space between runs of a switchback than between points on the same bend.
    private static final int SEPARATION = 13, SAME_BEND = 40;
    private static final double EASIER = 0.75;

    private WindingClimbs() {}

    static List<Point> wind(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var runs = climbs(chain, land, ground);
        var result = chain;
        // Splice from the end so earlier indices still refer to the original road.
        for (int r = runs.size() - 1; r >= 0; r--)
            result = bend(result, runs.get(r)[0], runs.get(r)[1], land, ground);
        return result;
    }

    private static int height(Point p, RoutePlanner.Ground ground) { return Column.top(ground.column(p.x(), p.z())); }

    static List<int[]> climbs(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var runs = new ArrayList<int[]>();
        int[] y = new int[(chain.size() - 1) / CLOSE + 1];
        for (int i = 0; i < y.length; i++) {
            y[i] = height(chain.get(i * CLOSE), ground);
            if (i < 4) continue;
            int rise = y[i] - y[i - 4];
            if (Math.abs(rise) < STEEP) continue;
            // Up and down again are two climbs.
            if (!runs.isEmpty()) {
                int[] last = runs.get(runs.size() - 1);
                if (i * CLOSE - last[1] <= 24
                        && Integer.signum(y[last[1] / CLOSE] - y[last[0] / CLOSE]) == Integer.signum(rise)) {
                    last[1] = i * CLOSE;
                    continue;
                }
            }
            runs.add(new int[]{(i - 4) * CLOSE, i * CLOSE});
        }
        runs.removeIf(run -> {
            if (Math.abs(y[run[1] / CLOSE] - y[run[0] / CLOSE]) < LEAST || run[0] < ENDS
                    || run[1] >= chain.size() - ENDS)
                return true;
            for (int k = Math.max(0, run[0] - CLOSE); k <= Math.min(chain.size() - 1, run[1] + CLOSE); k += 2)
                if (land.water(chain.get(k).x(), chain.get(k).z())) return true;
            return false;
        });
        return runs;
    }

    private static List<Point> bend(List<Point> chain, int first, int last, SearchGround land,
            RoutePlanner.Ground ground) {
        var refusal = RoutePlanner.REFUSAL.get();
        List<Point> best = null;
        double least = Double.POSITIVE_INFINITY;
        int rise = Math.abs(height(chain.get(last), ground) - height(chain.get(first), ground));
        for (double cap : GRADES) {
            for (int approach : APPROACHES) {
                int from = ashore(chain, first, Math.max(ENDS / 2, first - approach), land, ground),
                        to = ashore(chain, last, Math.min(chain.size() - 1 - ENDS / 2, last + approach), land, ground);
                var piece = piece(chain, from, to, rise, cap, land, ground);
                if (piece == null) continue;
                double was = RouteMending.price(chain.subList(from, to + 1), land, ground),
                        now = RouteMending.price(piece, land, ground);
                // The detour must save at least a quarter of the original cost. Compare savings because the
                // candidate endpoints vary.
                if (now > was * EASIER || now - was >= least) continue;
                least = now - was;
                best = new ArrayList<>(chain.subList(0, from));
                best.addAll(piece);
                best.addAll(chain.subList(to + 1, chain.size()));
            }
            if (best != null) break;
        }
        // A failed detour doesn't invalidate the original route.
        RoutePlanner.REFUSAL.set(refusal);
        return best == null ? chain : best;
    }

    private static boolean steep(List<Point> chain, int k, RoutePlanner.Ground ground) {
        return Math.abs(height(chain.get(Math.min(chain.size() - 1, k + 8)), ground)
                - height(chain.get(Math.max(0, k - 8)), ground)) > 3;
    }

    // Find a level start or end for the detour without crossing water.
    private static int ashore(List<Point> chain, int climb, int wish, SearchGround land, RoutePlanner.Ground ground) {
        int way = Integer.signum(wish - climb);
        if (way == 0) return wish;
        int k = climb;
        for (int steps = 0; k != wish || steep(chain, k, ground) && steps++ < REST; k += way) {
            if (k - ENDS / 2 <= 0 && way < 0 || k + ENDS / 2 >= chain.size() - 1 && way > 0) break;
            if (land.water(chain.get(k).x(), chain.get(k).z()))
                return way < 0 ? Math.min(climb, k + 8) : Math.max(climb, k - 8);
            if (k == wish) wish += way;
        }
        return k;
    }

    private static List<Point> piece(List<Point> chain, int from, int to, int rise, double cap, SearchGround land,
            RoutePlanner.Ground ground) {
        Point a = chain.get(from), b = chain.get(to);
        double direct = Math.hypot(b.x() - a.x(), b.z() - a.z());
        if (direct < 3 * LATTICE || to - from > 420 || land.water(a.x(), a.z()) || land.water(b.x(), b.z()))
            return null;
        var fine = new SearchGround(a, b, direct * 1.5 + 80, ground, LATTICE, null);
        fine.exact = true;
        var line = Switchbacks.search(a, b, fine, cap, LIMIT);
        if (line == null) return null;
        var piece = RouteLine.raster(RouteLine.round(Switchbacks.pull(line, fine, cap)));
        if (piece.size() < 4 || piece.size() > to - from + 1 + SPARE + ROWS * rise) return null;
        for (Point p : piece)
            if (!land.within(p.x(), p.z())) return null;
        if (RouteMending.overWater(piece, land, ground) > 0) return null;
        // Check both joins. A good climb can still double back where it meets the original road.
        for (int d : new int[]{5, 12})
            if (folds(chain.get(Math.max(0, from - d)), a, piece.get(Math.min(piece.size() - 1, d)), d)
                    || folds(piece.get(Math.max(0, piece.size() - 1 - d)), b,
                            chain.get(Math.min(chain.size() - 1, to + d)), d))
                return null;
        for (int i = 0; i < piece.size(); i += 3) {
            for (int j = i + 12; j < piece.size(); j += 3)
                if (meets(piece.get(i), piece.get(j), j - i)) return null;
            for (int k = 0; k < chain.size(); k += 3) {
                if (k >= from && k <= to) continue;
                int apart = k < from ? from - k + i : k - to + piece.size() - 1 - i;
                if (meets(chain.get(k), piece.get(i), apart)) return null;
            }
        }
        return piece;
    }

    private static boolean meets(Point p, Point q, int apart) {
        return apart >= 12 && p.gridStepsTo(q) < (apart >= SAME_BEND ? SEPARATION : 5);
    }

    // The normalised dot product is the cosine of the turn angle. Use a tighter limit for the short sample to
    // catch abrupt corners.
    private static boolean folds(Point p, Point q, Point r, int d) {
        double ax = q.x() - p.x(), az = q.z() - p.z(), bx = r.x() - q.x(), bz = r.z() - q.z(),
                lengths = Math.hypot(ax, az) * Math.hypot(bx, bz);
        return lengths > 0 && (ax * bx + az * bz) / lengths < (d < 12 ? 0.1 : -0.4);
    }
}
