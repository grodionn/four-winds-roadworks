package dev.fourwinds.roads.route;

import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.IntPredicate;
import static dev.fourwinds.roads.RoadLayout.*;
import static dev.fourwinds.roads.route.RouteLine.*;

/**
 * Keep roads on dry ground along the shore.
 * When they cross a river, give the bridge a straight approach on both banks.
 */
final class RouteCrossings {
    private static final int APPROACH = 24;

    private RouteCrossings() {}

    // Move a wet stretch toward nearby dry land. Leave open water for the crossing search.
    private static final int ASHORE = 16, ASHORE_GAP = 6, ASHORE_STRETCH = 8;

    static List<Point> keepAshore(List<Point> chain, SearchGround land) {
        int n = chain.size();
        var runs = new ArrayList<int[]>();
        int k = 0;
        while (k < n) {
            if (!land.water(chain.get(k).x(), chain.get(k).z())) {
                k++;
                continue;
            }
            int end = k;
            for (int next = k + 1; next < n && next <= end + ASHORE_GAP; next++)
                if (land.water(chain.get(next).x(), chain.get(next).z())) end = next;
            runs.add(new int[]{k, end});
            k = end + 1;
        }
        // Work backwards so replacing a stretch doesn't move the indices of earlier ones.
        var result = chain;
        for (int r = runs.size() - 1; r >= 0; r--) {
            var shifted = ashore(result, runs.get(r)[0], runs.get(r)[1], land);
            if (shifted != null) result = shifted;
        }
        return result;
    }

    private static List<Point> ashore(List<Point> chain, int first, int last, SearchGround land) {
        int n = chain.size();
        if (first < 4 || last > n - 5) return null;
        // The water grid has four-block spacing.
        // Aim four blocks inland to avoid clipping the estimated shoreline.
        int[][] off = new int[2][n];
        for (int s = 0; s < 2; s++) {
            Arrays.fill(off[s], -1);
            for (int i = first; i <= last; i++) {
                double[] normal = normal(chain, i, s == 0 ? -1 : 1);
                Point p = chain.get(i);
                for (int d = 0; d <= ASHORE && off[s][i] < 0; d++) {
                    boolean dry = true;
                    for (int e = 0; e < 3 && dry; e++)
                        dry = !land.water((int) Math.round(p.x() + normal[0] * (d + e)),
                                (int) Math.round(p.z() + normal[1] * (d + e)));
                    if (dry) off[s][i] = d + 4;
                }
            }
        }
        // Ease the shift in and out by one sideways block per two rows. Ignore short changes of side in the
        // middle of a crossing.
        double[][] eased = new double[2][n];
        boolean moved = false;
        int i = first;
        while (i <= last) {
            int side = lean(off, i);
            if (side < 0) {
                i++;
                continue;
            }
            int j = i;
            while (j + 1 <= last && lean(off, j + 1) == side)
                j++;
            if (j - i + 1 >= ASHORE_STRETCH || i == first && j == last) {
                moved = true;
                for (int k = i; k <= j; k++) {
                    int spread = off[side][k] * 2;
                    for (int m = Math.max(0, k - spread); m <= Math.min(n - 1, k + spread); m++)
                        eased[side][m] = Math.max(eased[side][m], off[side][k] - Math.abs(m - k) / 2.0);
                }
            }
            i = j + 1;
        }
        if (!moved || eased[0][0] > 0 || eased[1][0] > 0 || eased[0][n - 1] > 0 || eased[1][n - 1] > 0) return null;
        int from = -1, to = -1;
        for (int k = 0; k < n; k++) {
            if (eased[0][k] <= 0 && eased[1][k] <= 0) continue;
            if (from < 0) from = k;
            to = k;
        }
        from = Math.max(0, from - 1);
        to = Math.min(n - 1, to + 1);
        var points = new ArrayList<Point>();
        for (int k = from;; k += Math.min(4, to - k)) {
            double[] normal = normal(chain, k, 1);
            double shift = eased[1][k] - eased[0][k];
            Point p = chain.get(k);
            points.add(new Point((int) Math.round(p.x() + normal[0] * shift),
                    (int) Math.round(p.z() + normal[1] * shift)));
            if (k == to) break;
        }
        var line = raster(points);
        if (overWater(line, land) * 2 > overWater(chain.subList(from, to + 1), land)) return null;
        var out = new ArrayList<Point>(chain.subList(0, from));
        out.addAll(line);
        out.addAll(chain.subList(to + 1, n));
        return out;
    }

    // Return 0 for the left bank, 1 for the right, or -1 when neither is in range.
    private static int lean(int[][] off, int i) {
        if (off[0][i] < 0) return off[1][i] < 0 ? -1 : 1;
        if (off[1][i] < 0) return 0;
        return off[1][i] < off[0][i] ? 1 : 0;
    }

    // Keep both banks on one leg. Reject a shortcut that increases the distance over water, or a series of
    // small shoreline dips could become one long bridge.
    static List<Point> straightenCrossings(List<Point> chain, SearchGround land) {
        int n = chain.size();
        boolean[] wet = new boolean[n];
        for (int k = 0; k < n; k++) {
            Point p = chain.get(k);
            wet[k] = (k % 2 == 0 || k == n - 1) && land.water(p.x(), p.z());
        }
        for (int k = 1; k < n - 1; k++)
            if (k % 2 == 1 && wet[k - 1] && wet[k + 1]) wet[k] = true;
        var out = new ArrayList<Point>();
        int k = 0;
        while (k < n) {
            if (!wet[k]) {
                out.add(chain.get(k));
                k++;
                continue;
            }
            int end = k;
            while (end + 1 < n && wet[end + 1])
                end++;
            var square = squareCrossing(chain, k, end, out, land);
            if (square != null) {
                int keep = Math.max(0, out.size() - (k - square.from()));
                while (out.size() > keep)
                    out.remove(out.size() - 1);
                for (int s = out.isEmpty() ? 0 : 1; s < square.line().size(); s++)
                    out.add(square.line().get(s));
                k = square.to() + 1;
                continue;
            }
            boolean straightened = false;
            for (int approach : new int[]{APPROACH, APPROACH * 2 / 3, APPROACH / 3, 0}) {
                int from = Math.max(0, k - approach), to = Math.min(n - 1, end + approach);
                int keep = Math.max(0, out.size() - (k - from));
                Point origin = keep > 0 ? out.get(keep - 1) : chain.get(from);
                var straight = raster(List.of(origin, chain.get(to)));
                if (overWater(straight, land) > overWater(chain.subList(Math.max(0, from - 1), to + 1), land)
                        || alongShore(straight, land))
                    continue;
                while (out.size() > keep)
                    out.remove(out.size() - 1);
                for (int s = out.isEmpty() ? 0 : 1; s < straight.size(); s++)
                    out.add(straight.get(s));
                k = to + 1;
                straightened = true;
                break;
            }
            if (straightened) continue;
            for (int s = k; s <= end; s++)
                out.add(chain.get(s));
            k = end + 1;
        }
        return out;
    }

    // Reject spans that follow the shore or cross at such a shallow angle that the deck would be much longer
    // than the channel is wide.
    static String slantingCrossing(List<Point> chain, SearchGround land) {
        int n = chain.size(), k = 0;
        while (k < n) {
            if (!land.water(chain.get(k).x(), chain.get(k).z())) {
                k++;
                continue;
            }
            int end = k;
            for (int next = k + 1; next < n && next <= end + 4; next++)
                if (land.water(chain.get(next).x(), chain.get(next).z())) end = next;
            int length = end - k + 1;
            if (length >= 12) {
                if (alongShore(chain.subList(Math.max(0, k - 2), Math.min(n, end + 3)), land))
                    return "bridge along a shore";
                Point middle = chain.get((k + end) / 2);
                int narrowest = Integer.MAX_VALUE;
                for (int step = 0; step < 12; step++) {
                    double angle = Math.PI * step / 12;
                    int fore = waterTo(middle, Math.cos(angle), Math.sin(angle), land),
                            back = waterTo(middle, -Math.cos(angle), -Math.sin(angle), land);
                    if (fore >= 0 && back >= 0) narrowest = Math.min(narrowest, fore + back);
                }
                if (narrowest < Integer.MAX_VALUE && length > narrowest * 1.8 + 6)
                    return "slanting crossing " + length + " over " + narrowest;
            }
            k = end + 1;
        }
        return null;
    }

    /** Dry rows a leg needs behind the bank, so the survey of a bridge finds it. */
    private static final int BEHIND = 3;
    /**
     * Narrow brooks can use {@link Ravines} at a bend.
     * For wider rivers the survey needs both banks on the same leg.
     */
    private static final int BROOK = 2;
    private static final int[] LEADS = {8, 12, 18, 26, 36};

    static IntPredicate nearWater(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var known = new byte[chain.size()];
        return k -> {
            for (int i = Math.max(0, k - BEHIND); i <= Math.min(known.length - 1, k + BEHIND); i++) {
                if (known[i] == 0) known[i] = (byte) (RouteMending.wet(chain.get(i), land, ground) ? 1 : 2);
                if (known[i] == 1) return true;
            }
            return false;
        };
    }

    /**
     * Move the bend onto dry ground if possible.
     * Otherwise try a straight crossing. A null result rules out this route.
     */
    static List<Point> dryBends(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        for (int round = 0; round < 6; round++) {
            var bends = wetBends(chain, land, ground);
            if (bends.isEmpty()) return chain;
            List<Point> better = null;
            for (int[] water : bends)
                if ((better = redrawn(chain, water, bends.size(), land, ground)) != null) break;
            if (better != null) {
                chain = better;
                continue;
            }
            // Only a brook can pass under a bend.
            for (int[] water : bends)
                if (water[1] - water[0] >= BROOK) return null;
            return chain;
        }
        return null;
    }

    private static List<int[]> wetBends(List<Point> chain, SearchGround land, RoutePlanner.Ground ground) {
        var near = nearWater(chain, land, ground);
        var out = new ArrayList<int[]>();
        var cuts = PlannedLeg.cuts(chain, near);
        for (int i = 1; i < cuts.size(); i++) {
            int k = cuts.get(i).from();
            if (!near.test(k)) continue;
            int first = k - BEHIND, last = k + BEHIND;
            while (first < k + BEHIND && !wet(chain, first, land, ground))
                first++;
            while (last > first && !wet(chain, last, land, ground))
                last--;
            for (int gap = 0, j = first - 1; j >= 0 && gap <= 4; j--)
                if (wet(chain, j, land, ground)) {
                    first = j;
                    gap = 0;
                } else
                    gap++;
            for (int gap = 0, j = last + 1; j < chain.size() && gap <= 4; j++)
                if (wet(chain, j, land, ground)) {
                    last = j;
                    gap = 0;
                } else
                    gap++;
            out.add(new int[]{first, last});
        }
        return out;
    }

    private static boolean wet(List<Point> chain, int k, SearchGround land, RoutePlanner.Ground ground) {
        return k >= 0 && k < chain.size() && RouteMending.wet(chain.get(k), land, ground);
    }

    private static List<Point> redrawn(List<Point> chain, int[] water, int bends, SearchGround land,
            RoutePlanner.Ground ground) {
        int n = chain.size(), bestWet = Integer.MAX_VALUE;
        List<Point> best = null;
        for (int before : LEADS)
            for (int after : LEADS) {
                int from = Math.max(0, water[0] - before), to = Math.min(n - 1, water[1] + after);
                Point a = chain.get(from), b = chain.get(to);
                if (from >= water[0] || to <= water[1] || a.equals(b) || RouteMending.wet(a, land, ground)
                        || RouteMending.wet(b, land, ground))
                    continue;
                var line = raster(List.of(a, b));
                int wet = RouteMending.overWater(line, land, ground),
                        was = RouteMending.overWater(chain.subList(from, to + 1), land, ground);
                if (wet > was + was / 4 + 2 || wet >= bestWet || alongShore(line, land)) continue;
                double[] way = RouteMending.heading(a, b);
                if (from > 0 && RouteMending.sharp(RouteMending.heading(chain.get(Math.max(0, from - 12)), a), way)
                        || to < n - 1
                                && RouteMending.sharp(way, RouteMending.heading(b, chain.get(Math.min(n - 1, to + 12))))
                        || houses(line, ground) > houses(chain.subList(from, to + 1), ground))
                    continue;
                var out = new ArrayList<Point>(chain.subList(0, from));
                out.addAll(line);
                out.addAll(chain.subList(to + 1, n));
                if (wetBends(out, land, ground).size() >= bends) continue;
                best = out;
                bestWet = wet;
            }
        return best;
    }

    private static int houses(List<Point> line, RoutePlanner.Ground ground) {
        int count = 0;
        for (int k = 0; k < line.size(); k += 3) {
            Point p = line.get(k);
            int column = ground.column(p.x(), p.z());
            if (!Column.wet(column) && ground.occupied(p.x(), p.z(), Column.top(column)) > 0) count++;
        }
        return count;
    }

    private record Square(int from, int to, List<Point> line) {}

    private static final int BANK = 8, SQUARE_REACH = 64, WIDEST = 96;

    /**
     * Try shorter crossings through the middle of the wet stretch.
     * Both approaches must reconnect on dry ground.
     */
    private static Square squareCrossing(List<Point> chain, int first, int last, List<Point> laid, SearchGround land) {
        int n = chain.size();
        if (first == 0 || last >= n - 1) return null;
        Point middle = chain.get((first + last) / 2);
        if (!land.water(middle.x(), middle.z())) return null;
        int along = overWater(raster(List.of(chain.get(first - 1), chain.get(last + 1))), land);
        // Try the closest heading first to minimise how sharply the road has to turn.
        Point before = chain.get(first - 1), after = chain.get(last + 1);
        double heading = Math.atan2(after.z() - before.z(), after.x() - before.x());
        var options = new ArrayList<double[]>();
        for (int step = 0; step < 12; step++) {
            double angle = Math.PI * step / 12;
            int fore = waterTo(middle, Math.cos(angle), Math.sin(angle), land),
                    back = waterTo(middle, -Math.cos(angle), -Math.sin(angle), land);
            if (fore < 0 || back < 0 || fore + back + 4 > along * 0.7) continue;
            double turn = Math.abs(Math.IEEEremainder(angle - heading, Math.PI));
            options.add(new double[]{turn, angle, back, fore});
        }
        options.sort((p, q) -> Double.compare(p[0], q[0]));
        for (double[] option : options) {
            var square = squareAt(chain, first, last, laid, land, middle, option[1], (int) option[2], (int) option[3]);
            if (square != null) return square;
        }
        return null;
    }

    private static Square squareAt(List<Point> chain, int first, int last, List<Point> laid, SearchGround land,
            Point middle, double angle, int back, int fore) {
        int n = chain.size();
        double ux = Math.cos(angle), uz = Math.sin(angle);
        int from = -1, to = -1;
        Point bankA = null, bankB = null;
        // Leave the original route on dry land. Allow up to two wet blocks where a connector clips the shore.
        for (int bank : new int[]{BANK, BANK * 3 / 2, BANK * 2}) {
            Point a = new Point((int) Math.round(middle.x() - ux * (back + bank)),
                    (int) Math.round(middle.z() - uz * (back + bank)));
            Point b = new Point((int) Math.round(middle.x() + ux * (fore + bank)),
                    (int) Math.round(middle.z() + uz * (fore + bank)));
            Point before = chain.get(first - 1);
            if (Math.hypot(b.x() - before.x(), b.z() - before.z()) < Math.hypot(a.x() - before.x(),
                    a.z() - before.z())) {
                Point swap = a;
                a = b;
                b = swap;
            }
            if (land.water(a.x(), a.z()) || land.water(b.x(), b.z())) continue;
            int f = -1, g = -1;
            int earliest = Math.max(0, first - SQUARE_REACH), latest = Math.min(n - 1, last + SQUARE_REACH);
            for (int i = Math.max(0, first - APPROACH); i >= earliest && f < 0; i--) {
                Point at = chain.get(i), behind = chain.get(Math.max(0, i - 8));
                if (!land.water(at.x(), at.z()) && gentle(behind, at, a) && gentle(at, a, b)
                        && overWater(raster(List.of(at, a)), land) <= 2)
                    f = i;
            }
            for (int j = Math.min(n - 1, last + APPROACH); j <= latest && g < 0; j++) {
                Point at = chain.get(j), ahead = chain.get(Math.min(n - 1, j + 8));
                if (!land.water(at.x(), at.z()) && gentle(a, b, at) && gentle(b, at, ahead)
                        && overWater(raster(List.of(b, at)), land) <= 2)
                    g = j;
            }
            if (f >= 0 && g >= 0) {
                from = f;
                to = g;
                bankA = a;
                bankB = b;
                break;
            }
        }
        if (from < 0 || to < 0 || from < first - laid.size()) return null;
        var line = raster(List.of(chain.get(from), bankA, bankB, chain.get(to)));
        int before = overWater(chain.subList(from, to + 1), land);
        // The new line must cut the wet distance by at least
        // 30% without adding more than half the original length.
        if (overWater(line, land) > before * 0.7 || line.size() > (to - from + 1) * 1.5 || alongShore(line, land))
            return null;
        return new Square(from, to, line);
    }

    // Compare the cosine of the turn with the 50-degree limit.
    // A zero-length segment has no heading to constrain.
    private static boolean gentle(Point p, Point q, Point r) {
        double ax = q.x() - p.x(), az = q.z() - p.z(), bx = r.x() - q.x(), bz = r.z() - q.z();
        double la = Math.hypot(ax, az), lb = Math.hypot(bx, bz);
        if (la < 1 || lb < 1) return true;
        return (ax * bx + az * bz) / (la * lb) >= Math.cos(Math.toRadians(50));
    }

    // Return the distance to dry land or -1 when there's no bank in range.
    private static int waterTo(Point from, double dx, double dz, SearchGround land) {
        int dry = 0;
        for (int d = 0; d <= WIDEST; d++) {
            int x = (int) Math.round(from.x() + dx * d), z = (int) Math.round(from.z() + dz * d);
            if (land.water(x, z))
                dry = 0;
            else if (++dry == 3) return d - 2;
        }
        return -1;
    }

    private static boolean alongShore(List<Point> line, SearchGround land) {
        int wet = 0, oneSided = 0;
        for (int k = 0; k < line.size(); k += 2) {
            Point p = line.get(k);
            if (!land.water(p.x(), p.z())) continue;
            wet++;
            double[] side = normal(line, k, 1);
            boolean right = land.water((int) Math.round(p.x() + side[0] * 6), (int) Math.round(p.z() + side[1] * 6));
            boolean left = land.water((int) Math.round(p.x() - side[0] * 6), (int) Math.round(p.z() - side[1] * 6));
            if (right != left) oneSided++;
        }
        return wet >= 6 && oneSided * 5 >= wet * 3;
    }
}
