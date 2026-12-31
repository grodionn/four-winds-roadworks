package dev.fourwinds.roads.network;

import dev.fourwinds.roads.route.PlannedLeg;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteLine;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * When roads run side by side, keep the through road intact. Replace the overlapping end of the other road with
 * a short branch to a T-junction.
 */
public final class RoadForks {
    // Maximum separation of the centre lines, in blocks.
    static final int SIDE_BY_SIDE = 20;
    // Minimum length of a shared run, in rows.
    static final int SHARED = 64;
    // Roads normally converge near a hub. Ignore that stretch when looking for parallel runs.
    static final int CLEAR_OF_PLACE = 56;
    // Include the possible sideways reach of a branch when selecting tiles to build.
    static final int REACH = 48;
    private static final int JOIN_RADIUS = SIDE_BY_SIDE + 4, EXTRA_SLANT = 16;
    // A branch starts on the old line, reaches a stem within JOIN_RADIUS and runs at
    // most JOIN_RADIUS + EXTRA_SLANT more rows along it. Each row moves at most one block per axis.
    static final int BRANCH_BOUNDS = 2 * JOIN_RADIUS + EXTRA_SLANT;
    static final int BANK_BOUNDS = 108;
    // Maximum separation of two crossings that can share a bridge.
    static final int SAME_WATER = 88;
    private static final int OVER = 100, OFF_BANK = 6, LANDING = 14, BACK = 96, ALONG = 80, INTO = 8, TURN_LOOK = 16,
            SHARP = 90;
    private static final int TRIES = 3, TRY_STEP = 24, FIRST_SLANT = 8, CLEAR_OF_BEND = 6, CLEAR_OF_BRIDGE = 12,
            CUT = 6, BANK = 5;

    private RoadForks() {}

    // A short road can still meet its neighbour a second time just outside the junction.
    static boolean canFork(RouteChain chain, boolean head, Point place, Point other, boolean whole, boolean tidy) {
        var end = head ? chain.head() : chain.tail();
        if (tidy && (chain.length() - 1) / 2 >= 20 && opens(end, place)) return true;
        return canShare(chain, head, place, other, whole);
    }

    // Even a perfectly parallel stem needs SHARED eligible rows. Walk
    // the same half of the line as branch() before looking for neighbours.
    // The following leg owns the bend, just as it does in Line.
    static boolean canShare(RouteChain chain, boolean head, Point place, Point other, boolean whole) {
        int n = chain.length(), count = 0;
        for (int i = 0; i < n; i++) {
            if (count + (n - i) < SHARED) break;
            int at = head ? i : n - 1 - i, leg = chain.legAt(at);
            Point p = chain.leg(leg).point(chain.row(leg, at), 0);
            if (past(p, place, other, whole)) break;
            if (p.gridStepsTo(place) >= CLEAR_OF_PLACE && ++count == SHARED) return true;
        }
        return false;
    }

    private static boolean past(Point p, Point place, Point other, boolean whole) {
        return whole ? p.gridStepsTo(other) < CLEAR_OF_PLACE : distance2(p, place) >= distance2(p, other);
    }

    // Last failed fork on this thread, for -Dfourwinds.timeLinks.
    static final ThreadLocal<String> WHY = new ThreadLocal<>();

    interface Site { boolean fits(Point p, int y); }

    public interface Lanes {
        default boolean tidy() { return true; }

        boolean raised(Route road, int t);

        int grade(Route road, int t);

        int quality(Route road, int t);

        default boolean water(Point p) { return false; }
    }

    /** A road's centre line in the order of travel: each block once, with the leg and row it lies on. */
    static final class Line {
        final RouteChain chain;
        final Point[] points;
        final int[] legs, rows;

        Line(RouteChain chain) {
            this.chain = chain;
            int n = chain.length();
            points = new Point[n];
            legs = new int[n];
            rows = new int[n];
            for (int i = 0; i < chain.legCount(); i++) {
                var leg = chain.leg(i);
                for (int s = chain.from(i); s < chain.from(i) + leg.length() && s < n; s++) {
                    int t = chain.row(i, s);
                    points[s] = leg.point(t, 0);
                    legs[s] = i;
                    rows[s] = t;
                }
            }
        }

        int size() { return points.length; }

        Route leg(int i) { return chain.leg(legs[i]); }

        int elevation(int i) { return leg(i).elevation(rows[i]); }
    }

    /**
     * The retained part of the road starts at {@code keep} for a head fork and ends there for a tail fork. The
     * branch always runs from that point to the junction. Its heights follow the same order.
     */
    record Fork(boolean atHead, int keep, List<Point> branch, int[] heights, Route onto, int row, Point junction,
            int grade) {}

    private static final class Index {
        private record Entry(Line line, int at) {}

        private final Map<Long, List<Entry>> cells = new HashMap<>();

        void add(Line line, int at) {
            Point p = line.points[at];
            cells.computeIfAbsent(cell(p.x() >> 4, p.z() >> 4), k -> new ArrayList<>()).add(new Entry(line, at));
        }

        Entry nearest(Point p, int reach) {
            Entry best = null;
            long bestDistance = (long) reach * reach;
            for (int cx = (p.x() - reach) >> 4; cx <= (p.x() + reach) >> 4; cx++)
                for (int cz = (p.z() - reach) >> 4; cz <= (p.z() + reach) >> 4; cz++)
                    for (Entry e : cells.getOrDefault(cell(cx, cz), List.of())) {
                        long d = distance2(p, e.line.points[e.at]);
                        if (d < bestDistance || d == bestDistance && best != null && better(e, best)) {
                            best = e;
                            bestDistance = d;
                        }
                    }
            return best;
        }

        // Ties fall to the same road and row whatever order the blocks were added in.
        private static boolean better(Entry a, Entry b) {
            int ra = a.line.chain.leg(0).route(), rb = b.line.chain.leg(0).route();
            return ra != rb ? ra < rb : a.at < b.at;
        }

        private static long cell(int x, int z) { return (long) x << 32 ^ (z & 0xffffffffL); }
    }

    /**
     * Look for a shared run on the half of each road nearest their common endpoint. With {@code whole}, the far
     * end can't fork, so the search can use more of the first road.
     */
    static Fork branch(Line j, boolean atHead, Point place, Point other, Line stem, Point stemOther,
            Lanes lanes, Site site, boolean whole) {
        var index = new Index();
        for (int s = 0; s < stem.size(); s++) {
            Point p = stem.points[s];
            if (distance2(p, place) < distance2(p, stemOther) && p.gridStepsTo(place) >= CLEAR_OF_PLACE)
                index.add(stem, s);
        }
        int n = j.size(), shared = 0, last = -1;
        for (int i = 0; i < n; i++) {
            Point p = j.points[atHead ? i : n - 1 - i];
            if (past(p, place, other, whole)) break;
            if (p.gridStepsTo(place) < CLEAR_OF_PLACE) continue;
            if (index.nearest(p, SIDE_BY_SIDE) != null) {
                shared++;
                last = i;
            }
        }
        if (shared < SHARED) {
            WHY.set(shared == 0 ? null : "shared " + shared);
            return lanes.tidy() ? mouth(j, atHead, stem, place, lanes, site) : null;
        }
        WHY.set("shared " + shared + " no branch");
        int toward = stem.chain.head().target().equals(place) ? -1 : 1;
        for (int k = 0; k < TRIES; k++) {
            int i = last - k * TRY_STEP;
            if (i < 0) break;
            int at = atHead ? i : n - 1 - i;
            Point p = j.points[at];
            if (p.gridStepsTo(place) < CLEAR_OF_PLACE) break;
            var fork = join(j, at, !atHead, index.nearest(p, JOIN_RADIUS), toward, place, lanes, site, false);
            if (fork != null) return fork;
        }
        return lanes.tidy() ? mouth(j, atHead, stem, place, lanes, site) : null;
    }

    private static final int CROSS_AGAIN = 640;

    private static boolean opens(Route.Terminal end, Point place) {
        return end.kind() == Route.End.WAYPOINT ? end.point().equals(place)
                : end.kind() == Route.End.VILLAGE && end.target().equals(place);
    }

    // The long parallel-run test deliberately ignores the first 56 blocks. At a waypoint
    // this can leave a thin island with two legs that touch, split and cross again.
    // Read only the near halves. Find the last pinch, then keep the outer approach
    // and give it one dry junction beyond the pinch, with no backwards turn.
    private static Fork mouth(Line side, boolean head, Line stem, Point place, Lanes lanes, Site site) {
        var terminal = head ? side.chain.head() : side.chain.tail();
        if (!opens(terminal, place)) return null;
        boolean forward = opens(stem.chain.head(), place);
        if (!forward && !opens(stem.chain.tail(), place)) return null;
        // Roads that cross again anywhere on their near halves close a loop, however wide it is.
        int n = Math.min(CROSS_AGAIN, (side.size() - 1) / 2), m = Math.min(CROSS_AGAIN + 36, (stem.size() - 1) / 2);
        if (n < 20 || m < 18) return null;
        Point stemEnd = stem.points[forward ? 0 : stem.size() - 1];
        var index = new Index();
        for (int i = 6; i <= m; i++)
            index.add(stem, forward ? i : stem.size() - 1 - i);
        int last = -1, near = 0;
        for (int i = 12; i <= n; i += 2) {
            var p = side.points[head ? i : side.size() - 1 - i];
            var e = index.nearest(p, 12);
            if (e == null) continue;
            long d = distance2(p, stem.points[e.at]);
            if (d <= 64) near += 2;
            if (d <= 25 || i <= 144 && near >= 10 && d <= 144) last = i;
        }
        if (last < 0) return null;
        for (int i = last + 1; i <= Math.min(n, last + 42); i++) {
            int at = head ? i : side.size() - 1 - i;
            Point from = side.points[at];
            var e = index.nearest(from, JOIN_RADIUS);
            if (e == null) break;
            if (distance2(from, stem.points[e.at]) < 81) continue;
            var f = join(side, at, !head, e, forward ? -1 : 1, null, lanes, site, false);
            if (f == null || distance2(f.junction(), terminal.kind() == Route.End.WAYPOINT ? place : stemEnd) < 100)
                continue;
            int out = head ? 1 : -1;
            Point kept = side.points[at + out * 6];
            int dx = from.x() - f.junction().x(), dz = from.z() - f.junction().z();
            if (dx * (kept.x() - from.x()) + dz * (kept.z() - from.z()) < 0) continue;
            if (lanes.raised(side.leg(at), side.rows[at])) continue;
            return f;
        }
        return null;
    }

    /** Stop an added road at its first long overlap with an existing one if a branch fits. */
    static Fork alongside(Line j, List<Line> roads, Lanes lanes, Site site) {
        var index = new Index();
        for (Line road : roads)
            for (int s = 0; s < road.size(); s++)
                index.add(road, s);
        if (lanes.tidy() && j.chain.tail().kind() == Route.End.TEE) {
            var end = index.nearest(j.points[j.size() - 1], 3);
            if (end != null) {
                var fork = shortReturn(j, end, lanes, site);
                if (fork != null) return fork;
            }
        }
        int n = j.size();
        Point start = j.points[0];
        Line runRoad = null;
        int runStart = -1, gap = 0;
        for (int i = 0; i < n; i++) {
            Point p = j.points[i];
            var near = p.gridStepsTo(start) < CLEAR_OF_PLACE ? null : index.nearest(p, SIDE_BY_SIDE);
            Line road = near == null ? null : near.line;
            if (road != null && runRoad != null && road != runRoad && passesNear(runRoad, p)) road = runRoad;
            if (road != null && road == runRoad)
                gap = 0;
            else if (road == null && runRoad != null && ++gap <= 8)
                continue;
            else {
                runRoad = road;
                runStart = i;
                gap = 0;
            }
            if (runRoad != null && i - runStart + 1 >= SHARED) {
                for (int k = 0; k < TRIES; k++) {
                    int at = runStart + k * TRY_STEP;
                    if (at >= n - 1) break;
                    var e = nearestOn(runRoad, j.points[at], JOIN_RADIUS);
                    if (e < 0) continue;
                    var ahead = nearestOn(runRoad, j.points[Math.min(n - 1, at + 16)], SIDE_BY_SIDE + 24);
                    int toward = ahead < 0 || ahead >= e ? 1 : -1;
                    var entry = new Index.Entry(runRoad, e);
                    var fork = join(j, at, true, entry, toward, null, lanes, site, true);
                    if (fork != null) return fork;
                }
                return null;
            }
        }
        return null;
    }

    // A side road can already end on a through road. Drop a second mouth only when both
    // contacts are on that same road and the retained side of the junction points away.
    private static Fork shortReturn(Line side, Index.Entry end, Lanes lanes, Site site) {
        var host = end.line;
        int n = side.size(), last = -1;
        var around = new Index();
        for (int i = Math.max(0, end.at - 148); i < Math.min(host.size(), end.at + 149); i++)
            around.add(host, i);
        for (int i = 14; i <= Math.min(112, (n - 1) / 2); i += 2) {
            var match = around.nearest(side.points[n - 1 - i], 7);
            if (match != null && Math.abs(match.at - end.at) >= 10) last = i;
        }
        if (last < 0) return null;
        for (int gap = last + 1; gap <= Math.min(last + 40, (n - 1) / 2); gap++) {
            int at = n - 1 - gap;
            Point from = side.points[at];
            var e = around.nearest(from, JOIN_RADIUS);
            if (e == null) break;
            if (distance2(from, host.points[e.at]) < 81 || e.at == end.at) continue;
            var f = join(side, at, true, e, e.at < end.at ? 1 : -1, null, lanes, site, true);
            if (f == null || lanes.raised(side.leg(at), side.rows[at])) continue;
            Point kept = side.points[at - 6];
            int dx = from.x() - f.junction().x(), dz = from.z() - f.junction().z();
            if (dx * (kept.x() - from.x()) + dz * (kept.z() - from.z()) >= 0) return f;
        }
        return null;
    }

    /**
     * A short connector can loop back onto its own road.
     * Check both ends against the centre line, even at a bend.
     */
    static boolean redundant(RouteChain candidate, List<Route> roads) {
        if (candidate.length() > 112 || candidate.head().kind() != Route.End.TEE
                || candidate.tail().kind() != Route.End.TEE)
            return false;
        Point a = candidate.head().point(), b = candidate.tail().point();
        for (var host : roads) {
            if (!host.contains(host.along(a)) || !host.passes(a, 1)) continue;
            boolean ends = false;
            for (var r : roads)
                if (r.chain() == host.chain() && r.contains(r.along(b)) && r.passes(b, 1)) {
                    ends = true;
                    break;
                }
            if (!ends) continue;
            var line = new Line(host.chain());
            int first = nearestOn(line, a, 2), last = nearestOn(line, b, 2);
            if (first < 0 || last < 0 || Math.abs(first - last) > candidate.length() + 12) continue;
            var index = new Index();
            for (int i = Math.min(first, last); i <= Math.max(first, last); i++)
                index.add(line, i);
            var side = new Line(candidate);
            boolean fits = true;
            for (int i = 0; i < side.size(); i++)
                if (index.nearest(side.points[i], 20) == null) {
                    fits = false;
                    break;
                }
            if (fits) return true;
        }
        return false;
    }

    private static boolean passesNear(Line road, Point p) { return nearestOn(road, p, SIDE_BY_SIDE) >= 0; }

    private static int nearestOn(Line road, Point p, int reach) {
        int best = -1;
        long bestDistance = (long) reach * reach;
        for (int s = 0; s < road.size(); s++) {
            long d = distance2(p, road.points[s]);
            if (d < bestDistance) {
                best = s;
                bestDistance = d;
            }
        }
        return best;
    }

    /**
     * Aim a few rows ahead on the through road so the branch meets it at a slant. {@code keepsHead} means the
     * tail is being replaced.
     */
    private static Fork join(Line j, int at, boolean keepsHead, Index.Entry near, int toward, Point place,
            Lanes lanes, Site site, boolean added) {
        if (near == null) return null;
        var fork = landing(j, at, keepsHead, near, toward, place, lanes, site, added);
        if (fork == null || !lanes.tidy() || place == null && !added) return fork;
        // A finite overlap can end while the retained approach still grazes the stem.
        // A join placed before that last contact would create a tiny closed island.
        int step = keepsHead ? -1 : 1;
        int available = keepsHead ? at : j.size() - 1 - at;
        if (available < 18) return fork;
        var stem = near.line;
        var index = new Index();
        for (int i = Math.max(0, near.at - 144); i <= Math.min(stem.size() - 1, near.at + 144); i++)
            index.add(stem, i);
        int contact = -1;
        for (int k = 2; k <= Math.min(96, available - 8); k += 2)
            if (index.nearest(j.points[at + k * step], 7) != null) contact = k;
        if (contact < 0) return fork;
        for (int k = contact + 1; k <= Math.min(contact + 40, available - 8); k++) {
            int cut = at + k * step;
            var from = j.points[cut];
            var e = index.nearest(from, JOIN_RADIUS);
            if (e == null) break;
            if (distance2(from, stem.points[e.at]) < 100 || lanes.raised(j.leg(cut), j.rows[cut])) continue;
            var next = landing(j, cut, keepsHead, e, toward, place, lanes, site, added);
            if (next == null) continue;
            Point outer = j.points[cut + step * 6];
            int dx = from.x() - next.junction().x(), dz = from.z() - next.junction().z();
            if (dx * (outer.x() - from.x()) + dz * (outer.z() - from.z()) >= 0) return next;
        }
        return fork;
    }

    private static Fork landing(Line j, int at, boolean keepsHead, Index.Entry near, int toward, Point place,
            Lanes lanes, Site site, boolean added) {
        Point from = j.points[at];
        Line stem = near.line;
        double across = Math.sqrt(distance2(from, stem.points[near.at]));
        int slant = Math.max(FIRST_SLANT, (int) Math.round(across));
        int fromGrade = j.elevation(at);
        int steep = j.leg(at).width() >= 5 ? 3 : 4;
        for (int extra = 0; extra <= EXTRA_SLANT; extra += 8) {
            int s = near.at + toward * (slant + extra);
            if (s < 0 || s >= stem.size()) {
                why("off the road");
                break;
            }
            Point to = stem.points[s];
            if (place != null && to.gridStepsTo(place) < CLEAR_OF_PLACE) {
                why("at the place");
                continue;
            }
            var onto = stem.leg(s);
            int row = stem.rows[s];
            if (onto.fromEnd(row) < CLEAR_OF_BEND) {
                why("bend");
                continue;
            }
            boolean clear = true;
            for (int d = -CLEAR_OF_BRIDGE; d <= CLEAR_OF_BRIDGE && clear; d += 4)
                clear = !lanes.raised(onto, row + d);
            // Keep the dirt at a new junction off dressed stone.
            for (int d = -8; d <= 8 && clear && added; d++)
                clear = lanes.quality(onto, row + d) < (DRESSED_STONE - 1) * FADE;
            if (!clear) {
                why("bridge");
                continue;
            }
            int grade = lanes.grade(onto, row);
            var branch = RouteLine.raster(List.of(from, to));
            int n = branch.size();
            if (n < 3 || Math.abs(grade - fromGrade) > ((n - 1) * steep + 4) / 8 + 1) {
                why("climb " + (grade - fromGrade) + " in " + n);
                continue;
            }
            int[] heights = new int[n];
            boolean fits = true;
            for (int k = 0; k < n && fits; k++) {
                heights[k] = (int) Math.round(fromGrade + (grade - fromGrade) * k / (double) (n - 1));
                fits = k < 2 || k > n - 3 || site.fits(branch.get(k), heights[k]);
            }
            if (fits) return new Fork(!keepsHead, at, List.copyOf(branch), heights, onto, row, to, grade);
            why("ground");
        }
        return null;
    }

    /** Only the rows between {@code from} and {@code to} survive this road's own forks. */
    record Host(Line line, int from, int to) {
        Host(Line line) { this(line, 0, line.size() - 1); }

        static Host near(Line line, Point place, Point other) {
            int n = line.size(), from = n, to = -1;
            for (int s = 0; s < n; s++)
                if (distance2(line.points[s], place) < distance2(line.points[s], other)) {
                    from = Math.min(from, s);
                    to = s;
                }
            return new Host(line, from, to);
        }

        Host without(Fork fork) {
            return fork.atHead() ? new Host(line, Math.max(from, fork.keep()), to)
                    : new Host(line, from, Math.min(to, fork.keep()));
        }
    }

    /**
     * Join the larger road on the near bank to share its bridge. For routes with a common destination, consider
     * only the half leading there. Otherwise the new junction becomes the tail.
     */
    static Fork oneBridge(Line j, boolean atHead, Point place, Point other, boolean whole, List<Host> hosts,
            Lanes lanes, Site site) {
        int n = j.size(), count = n;
        if (place != null)
            for (count = 0; count < n; count++)
                if (past(j.points[atHead ? count : n - 1 - count], place, other, whole)) break;
        int step = place != null && atHead ? -1 : 1, first = place == null ? 0 : atHead ? count - 1 : n - count;
        for (int k = 0; k < count; k++) {
            int a = first + k * step;
            if (!lanes.water(j.points[a])) continue;
            int b = a, dry = 0;
            for (int i = k + 1; i < count && dry <= OFF_BANK; i++) {
                if (lanes.water(j.points[first + i * step])) {
                    b = first + i * step;
                    dry = 0;
                } else
                    dry++;
            }
            k = (b - first) * step;
            if (Math.abs(b - a) < 2) continue;
            for (Host host : hosts) {
                var fork = overTo(j, a, b, step, place, host, lanes, site);
                if (fork != null) return fork;
            }
        }
        return null;
    }

    private static Fork overTo(Line j, int a, int b, int step, Point place, Host host, Lanes lanes, Site site) {
        var stem = host.line;
        Point near = j.points[Math.max(0, Math.min(j.size() - 1, a - step))],
                far = j.points[Math.max(0, Math.min(j.size() - 1, b + step))];
        Point middle = j.points[(a + b) / 2];
        int span = Math.abs(b - a), window = SAME_WATER + span;
        for (int s = host.from; s <= host.to; s++) {
            if (middle.gridStepsTo(stem.points[s]) > window || !lanes.water(stem.points[s])) continue;
            int u = s, v = s, dry = 0;
            for (int i = s + 1; i <= host.to && dry <= OFF_BANK; i++) {
                if (lanes.water(stem.points[i])) {
                    v = i;
                    dry = 0;
                } else
                    dry++;
            }
            s = v;
            if (v - u < 2 || u == host.from || v == host.to) continue;
            Point low = stem.points[u - 1], high = stem.points[v + 1];
            // Both banks must lie side by side: a road over another arm of the river, or across this one, is no help.
            boolean up = distance2(near, low) + distance2(far, high) <= distance2(near, high) + distance2(far, low);
            if (near.gridStepsTo(up ? low : high) > SAME_WATER || far.gridStepsTo(up ? high : low) > SAME_WATER)
                continue;
            int away = up ? -1 : 1, bank = up ? u : v;
            if (place != null && (stem.chain.head().target().equals(place) ? -1 : 1) != -away) continue;
            if (!bridged(j, Math.min(a, b), Math.max(a, b), lanes) || !bridged(stem, u, v, lanes)) continue;
            var fork = bankWay(j, a, step, place, host, bank, away, lanes, site);
            if (fork != null) return fork;
        }
        return null;
    }

    private static boolean bridged(Line road, int from, int to, Lanes lanes) {
        for (int i = from; i <= to; i++)
            if (lanes.raised(road.leg(i), road.rows[i])) return true;
        return false;
    }

    private static Fork bankWay(Line j, int a, int step, Point place, Host host, int bank, int away, Lanes lanes,
            Site site) {
        record Way(int at, int row, double cost) {}
        var stem = host.line;
        var ways = new ArrayList<Way>();
        for (int back = OFF_BANK; back <= BACK; back += 4) {
            int at = a - step * back;
            if (at < 8 || at >= j.size() - 8) break;
            Point from = j.points[at], inner = j.points[at + step * OFF_BANK];
            for (int out = LANDING; out <= ALONG; out += 4) {
                int s = bank + away * out;
                if (s < host.from + CLEAR_OF_BEND || s > host.to - CLEAR_OF_BEND) break;
                Point to = stem.points[s];
                double d = Math.sqrt(distance2(from, to));
                if (d < FIRST_SLANT || d > OVER || place != null && to.gridStepsTo(place) < CLEAR_OF_PLACE) continue;
                // Disallow a U-turn along the bank. A right-angle join is still usable.
                if (!onward(from, to, from, inner, 0) || !onward(from, to, to, stem.points[s - away * OFF_BANK], -0.3))
                    continue;
                Point before = j.points[Math.max(0, Math.min(j.size() - 1, at - step * TURN_LOOK))],
                        after = stem.points[s - away * OFF_BANK];
                ways.add(new Way(at, s, d + out - 0.5 * back + SHARP * (1 - cosine(before, from, from, to))
                        + 0.5 * SHARP * (1 - cosine(from, to, to, after))));
            }
        }
        ways.sort(java.util.Comparator.comparingDouble(Way::cost).thenComparingInt(Way::at).thenComparingInt(Way::row));
        int tries = 0;
        for (var way : ways) {
            if (++tries > 60) break;
            var fork = bankWay(j, way.at, step, Math.abs(a - way.at), stem, way.row, away, lanes, site);
            if (fork != null) return fork;
        }
        return null;
    }

    private static boolean onward(Point from, Point to, Point a, Point b, double least) {
        long along = (long) (to.x() - from.x()) * (b.x() - a.x()) + (long) (to.z() - from.z()) * (b.z() - a.z());
        return along >= least * Math.sqrt((double) distance2(from, to) * distance2(a, b));
    }

    private static double cosine(Point a, Point b, Point c, Point d) {
        double n = Math.sqrt((double) distance2(a, b) * distance2(c, d));
        return n == 0 ? 1
                : ((double) (b.x() - a.x()) * (d.x() - c.x()) + (double) (b.z() - a.z()) * (d.z() - c.z())) / n;
    }

    private static Fork bankWay(Line j, int at, int step, int bank, Line stem, int s, int away, Lanes lanes,
            Site site) {
        var onto = stem.leg(s);
        int row = stem.rows[s];
        if (onto.fromEnd(row) < CLEAR_OF_BEND || lanes.raised(j.leg(at), j.rows[at])) return null;
        for (int d = -CLEAR_OF_BRIDGE; d <= CLEAR_OF_BRIDGE; d += 4)
            if (lanes.raised(onto, row + d)) return null;
        Point from = j.points[at], to = stem.points[s];
        double d = Math.sqrt(distance2(from, to));
        var branch = RouteLine.untangle(RouteLine.raster(
                RouteLine.round(List.of(from, toward(from, j.points[at + step * OFF_BANK], Math.min(d / 4, bank - 3)),
                        toward(to, stem.points[s + away * OFF_BANK], Math.min(d / 4, INTO)), to))));
        int n = branch.size(), fromGrade = j.elevation(at), grade = lanes.grade(onto, row),
                steep = j.leg(at).width() >= 5 ? 3 : 4;
        if (n < 3 || Math.abs(grade - fromGrade) > ((n - 1) * steep + 4) / 8 + 1) return null;
        int[] heights = new int[n];
        for (int k = 0; k < n; k++) {
            heights[k] = (int) Math.round(fromGrade + (grade - fromGrade) * k / (double) (n - 1));
            if (k >= 2 && k <= n - 3 && !site.fits(branch.get(k), heights[k])) return null;
        }
        return new Fork(step < 0, at, List.copyOf(branch), heights, onto, row, to, grade);
    }

    private static Point toward(Point from, Point to, double length) {
        double d = Math.sqrt(distance2(from, to));
        return d == 0 ? from
                : new Point((int) Math.round(from.x() + (to.x() - from.x()) * length / d),
                        (int) Math.round(from.z() + (to.z() - from.z()) * length / d));
    }

    private static void why(String reason) {
        String was = WHY.get();
        WHY.set(was == null ? reason : was + "," + reason);
    }

    static boolean ground(int surface, int y) {
        return !Column.wet(surface) && Column.top(surface) - y <= CUT && y - Column.top(surface) <= BANK;
    }

    /**
     * Keep the original destination on each new T-junction so signs can still name the place beyond the fork.
     */
    static List<Route> assemble(Line j, Fork head, Fork tail, long salt) {
        var old = j.chain;
        int n = j.size(), lo = head == null ? 0 : head.keep(), hi = tail == null ? n - 1 : tail.keep();
        var headEnd = head == null ? old.head()
                : new Route.Terminal(Route.End.TEE, head.junction(), head.grade(), old.head().target(),
                        old.head().label());
        var tailEnd = tail == null ? old.tail()
                : new Route.Terminal(Route.End.TEE, tail.junction(), tail.grade(), old.tail().target(),
                        old.tail().label());
        var road = new RouteChain(headEnd, tailEnd, old.tier()).plan(old.plan() + "+fork");
        var out = new ArrayList<Route>();
        long[] next = {salt};
        if (head != null)
            branch(reversed(head.branch()), reversed(head.heights()), headEnd, junction(j, lo, tailEnd), old.tier(),
                    road, next, out);
        for (int i = 0; i < old.legCount(); i++) {
            var leg = old.leg(i);
            boolean turned = old.reversed(i);
            int a = Math.max(lo, old.from(i)), b = Math.min(hi, old.from(i) + leg.length() - 1);
            if (b <= a) continue;
            var enter = a == lo && head != null ? junction(j, a, headEnd)
                    : a == old.from(i) ? (turned ? leg.last() : leg.first()) : junction(j, a, headEnd);
            var leave = b == hi && tail != null ? junction(j, b, tailEnd)
                    : b == old.from(i) + leg.length() - 1 ? (turned ? leg.first() : leg.last())
                            : junction(j, b, tailEnd);
            int ra = old.row(i, a), rb = old.row(i, b);
            var cut = leg.cut(Math.min(ra, rb), Math.max(ra, rb), id(next), turned ? leave : enter,
                    turned ? enter : leave, road);
            road.add(cut, turned);
            out.add(cut);
        }
        if (tail != null)
            branch(tail.branch(), tail.heights(), junction(j, hi, headEnd), tailEnd, old.tier(), road, next, out);
        return List.copyOf(out);
    }

    private static Route.Terminal junction(Line j, int at, Route.Terminal toward) {
        return new Route.Terminal(Route.End.JUNCTION, j.points[at], j.elevation(at), toward.target(), toward.label());
    }

    private static void branch(List<Point> blocks, int[] heights, Route.Terminal enter, Route.Terminal leave,
            Route.Tier tier,
            RouteChain road, long[] next, List<Route> out) {
        int n = blocks.size(), count = (n - 1 + RoutePlanner.STEP - 1) / RoutePlanner.STEP + 1;
        int[] stations = new int[count], elevations = new int[count];
        for (int i = 0; i < count; i++) {
            int k = Math.min(i * RoutePlanner.STEP, n - 1);
            stations[i] = k;
            elevations[i] = heights[k];
        }
        var legs = PlannedLeg.split(blocks, stations, elevations);
        for (int i = 0; i < legs.size(); i++) {
            var leg = legs.get(i);
            var in = i == 0 ? enter
                    : new Route.Terminal(Route.End.JUNCTION, leg.near(), leg.height(leg.near()), enter.target(),
                            enter.label());
            var to = i == legs.size() - 1 ? leave
                    : new Route.Terminal(Route.End.JUNCTION, leg.far(), leg.height(leg.far()), leave.target(),
                            leave.label());
            var route = new Route(id(next), tier, leg.eastWest(), leg.start(), leg.centers(), leg.stations(),
                    leg.elevations(),
                    leg.reversed() ? to : in, leg.reversed() ? in : to, road);
            road.add(route, leg.reversed());
            out.add(route);
        }
    }

    // Match Places without loading Minecraft registries in the geometry tests.
    private static long distance2(Point a, Point b) {
        long dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static long mix(long z) {
        z = (z ^ (z >>> 30)) * 0xbf58476d1ce4e5b9L;
        z = (z ^ (z >>> 27)) * 0x94d049bb133111ebL;
        return z ^ (z >>> 31);
    }

    private static int id(long[] next) { return (int) mix(next[0]++); }

    private static List<Point> reversed(List<Point> list) {
        var out = new ArrayList<>(list);
        java.util.Collections.reverse(out);
        return out;
    }

    private static int[] reversed(int[] a) {
        int[] out = new int[a.length];
        for (int i = 0; i < a.length; i++)
            out[i] = a[a.length - 1 - i];
        return out;
    }
}
