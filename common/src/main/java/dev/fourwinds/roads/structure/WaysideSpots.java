package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteSurvey;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Choose a plot and a path to the road using the original terrain. A path may cross several chunks, so each
 * chunk has to find the same plot before any of them place blocks.
 */
public final class WaysideSpots {
    enum Taste { ROADSIDE, GLADE, RISE, WATER, ROCK }

    /** One tile of a footpath: its ground, and the way on, toward the road. */
    public record Step(Point p, int y, int dx, int dz) {}

    /** Measure the gap from the road edge to the front of the plot. REACH is measured from the centreline. */
    private static final int NEAREST = 10, FURTHEST = 33;
    static final int REACH = 52;
    private static final int CLIMB = 14;
    /** Limits per road segment. TILES bounds a single path search. */
    private static final int CLOSE = 5, PATHS = 3, TILES = 2600, LONGEST = 84;

    private record View(int cx, int cz, int side, double rise, int wall, int spread, int wet, int high) {
        double suits(Taste taste) {
            return switch (taste) {
                case RISE -> rise < 2.5 ? 0 : Math.min(rise, 8) * 2 + (high > 0 ? 2 : 0);
                case WATER -> wet == 0 || wet > 5 ? 0 : 6 + wet;
                case ROCK -> wall < 5 ? 0 : Math.min(wall, 12);
                default -> spread > 9 ? 0 : 11 - spread;
            };
        }
    }

    private final RoadTerrain terrain;
    private final RoadNetwork network;
    private final Route route;
    private final RouteSurvey lane;
    private final long salt;
    private final int from, to, middle;

    /** {@code from..to} are the rows this stretch may use, for the build and its path alike. */
    WaysideSpots(RoadTerrain terrain, Route route, int from, int to, int middle, long salt) {
        this.terrain = terrain;
        this.route = route;
        this.from = from;
        this.to = to;
        this.middle = middle;
        this.salt = salt;
        network = terrain.network;
        lane = terrain.survey(route);
    }

    private Point point(int t, int across) { return route.eastWest() ? new Point(t, across) : new Point(across, t); }

    private int along(Point p) { return route.eastWest() ? p.x() : p.z(); }

    private List<View> views() {
        var out = new ArrayList<View>();
        int grade = lane.grade(middle), centre = lane.center(middle);
        for (int side = -1; side <= 1; side += 2) {
            int a = Math.floorDiv(centre + side * (NEAREST + 4), 16),
                    b = Math.floorDiv(centre + side * (FURTHEST + 8), 16);
            for (int i = Math.floorDiv(from, 16); i <= Math.floorDiv(to, 16); i++)
                for (int j = Math.min(a, b); j <= Math.max(a, b); j++) {
                    int cx = route.eastWest() ? i : j, cz = route.eastWest() ? j : i, x = cx * 16 + 8, z = cz * 16 + 8;
                    int here = network.ground.estimate(x, z), h = Column.top(here);
                    if (Column.wet(here) || Math.abs(h - grade) > CLIMB) continue;
                    // Compare the centre with the eight surrounding chunks before surveying individual blocks.
                    int sum = 0, least = h, most = h, wet = 0;
                    for (int dx = -1; dx <= 1; dx++)
                        for (int dz = -1; dz <= 1; dz++) {
                            if (dx == 0 && dz == 0) continue;
                            int at = network.ground.estimate(x + 16 * dx, z + 16 * dz), top = Column.top(at);
                            if (Column.wet(at)) wet++;
                            sum += top;
                            least = Math.min(least, top);
                            most = Math.max(most, top);
                        }
                    out.add(new View(cx, cz, side, h - sum / 8.0, most - h, most - least, wet, h - grade));
                }
        }
        return out;
    }

    /**
     * Try each structure on its preferred terrain first. On the second pass allow a clearing, except for
     * structures that need water.
     */
    Waysides.Plot find(List<WaysideKind> kinds, RoadStyle style) {
        var views = views();
        if (views.isEmpty()) return SiteDump.no("steep or wet");
        int close = 0, paths = 0;
        for (int pass = 0; pass < 2; pass++)
            for (int i = 0; i < kinds.size() && close < CLOSE * (pass + 1); i++) {
                var kind = kinds.get(i);
                var taste = pass == 0 ? kind.taste() : Taste.GLADE;
                if (pass == 1 && kind.taste() == Taste.WATER) continue;
                var best = new ArrayList<View>();
                for (var view : views)
                    if (view.suits(taste) > 0) best.add(view);
                int k = i;
                best.sort(java.util.Comparator
                        .comparingDouble((View v) -> -v.suits(taste) - roll(salt + 61 + k, v.cx(), v.cz(), 50) / 10.0)
                        .thenComparingInt(View::cx).thenComparingInt(View::cz));
                for (int n = 0; n < Math.min(2, best.size()) && close < CLOSE * (pass + 1); n++) {
                    close++;
                    var plot = fit(kind, style, best.get(n), taste, salt + i);
                    if (plot == null) {
                        SiteDump.no("no level spot");
                        continue;
                    }
                    if (paths++ >= PATHS) return SiteDump.no("paths tried");
                    var way = path(plot);
                    if (way != null) return plot.with(way);
                    SiteDump.no("no footpath");
                }
            }
        return null;
    }

    private Waysides.Plot fit(WaysideKind kind, RoadStyle style, View view, Taste taste, long plotSalt) {
        boolean ew = route.eastWest();
        int side = view.side(), flip = roll(plotSalt + 4, view.cx(), view.cz(), 2) == 0 ? -1 : 1;
        int row0 = (ew ? view.cx() : view.cz()) * 16, across0 = (ew ? view.cz() : view.cx()) * 16;
        int wish = NEAREST + 3 + roll(plotSalt + 5, view.cx(), view.cz(), 14);
        double least = Double.MAX_VALUE;
        Waysides.Plot best = null;
        int[] us = {0, kind.w / 4, kind.w / 2, kind.w * 3 / 4, kind.w - 1}, vs = {0, kind.d / 2, kind.d - 1};
        var tops = new int[us.length * vs.length];
        int beside = margin(kind.w), before = margin(kind.d);
        for (int row = Math.max(row0, from); row + kind.w <= Math.min(row0 + 16, to + 1); row++) {
            int edge = edge(row, row + kind.w - 1, side);
            if (edge == Integer.MIN_VALUE) continue;
            for (int a = 0; a + kind.d <= 16; a++) {
                // Penalise missing space at the chunk edge.
                // Only this chunk can grade the ground around the plot.
                int tight = Math.max(0, beside - Math.min(row - row0, row0 + 16 - row - kind.w))
                        + Math.max(0, before - Math.min(a, 16 - a - kind.d));
                int front = side > 0 ? across0 + a : across0 + 15 - a, gap = (front - edge) * side;
                if (gap < NEAREST || gap > FURTHEST) continue;
                var plot = new Waysides.Plot(kind, style, point(flip > 0 ? row : row + kind.w - 1, front), 0, ew, side,
                        flip, plotSalt, List.of());
                int n = 0, low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
                ground: for (int v : vs)
                    for (int u : us) {
                        int ground = terrain.surveyed(plot.at(u, v)), top = Column.top(ground);
                        low = Math.min(low, top);
                        high = Math.max(high, top);
                        if (Column.wet(ground) || high - low > 3) break ground;
                        tops[n++] = top;
                    }
                if (n != tops.length) continue;
                Arrays.sort(tops);
                int base = base(tops);
                if (high - base > 1 || base - low > 2 || terrain.falls(plot.at(0, 0), plot.at(kind.w - 1, kind.d - 1)))
                    continue;
                double cost = 0;
                for (int top : tops)
                    cost += Math.abs(top - base);
                cost += Math.abs(gap - wish) * .35 + roll(plotSalt + 6, row, front, 100) / 60.0 + tight * 2.5;
                if (taste == Taste.RISE) cost -= base * 1.2;
                if (taste == Taste.WATER) cost -= shore(plot) * 3;
                if (cost >= least) continue;
                int bank = bank(terrain, plot.on(base), taste == Taste.ROCK);
                if (bank < 0 || (cost += bank * 2.5) >= least) continue;
                least = cost;
                best = plot.on(base);
            }
        }
        return best != null && mine(best) ? best : null;
    }

    static int margin(int size) { return Math.min(2, (16 - size) / 2); }

    /** Use the upper third of the sorted samples and cut at most one block off the highest point. */
    static int base(int[] tops) {
        return Math.max(tops[tops.length * 2 / 3], tops[tops.length - 1] - 1);
    }

    /**
     * Reject an enclosed plot with -1. A sheltered structure can back onto a slope, but its entrance still
     * needs to face open ground.
     */
    static int bank(RoadTerrain terrain, Waysides.Plot plot, boolean sheltered) {
        int w = plot.kind().w, d = plot.kind().d, sum = 0;
        int[][] round = {{0, -3}, {w / 2, -3}, {w - 1, -3}, {-3, 0}, {-3, d / 2}, {-3, d - 1}, {w + 2, 0},
                {w + 2, d / 2}, {w + 2, d - 1}, {0, d + 2}, {w / 2, d + 2}, {w - 1, d + 2}};
        for (int i = 0; i < round.length; i++) {
            int ground = terrain.surveyed(plot.at(round[i][0], round[i][1]));
            int over = Column.wet(ground) ? 0 : Column.top(ground) - plot.base();
            if (over <= 0) continue;
            boolean behind = i >= 9;
            if (over > (i < 3 ? 1 : behind ? sheltered ? 9 : 3 : 2)) return -1;
            sum += behind && sheltered ? 0 : i < 3 ? 2 * over : over;
        }
        return sum;
    }

    private int shore(Waysides.Plot plot) {
        int n = 0, w = plot.kind().w, d = plot.kind().d;
        for (int[] at : new int[][]{{w / 2, d + 2}, {-3, d / 2}, {w + 2, d / 2}, {w / 2, -4}})
            if (Column.wet(terrain.surveyed(plot.at(at[0], at[1])))) n++;
        return Math.min(n, 2);
    }

    // A stop, bridge or missing row rules out the whole frontage.
    private int edge(int a, int b, int side) {
        int edge = side > 0 ? Integer.MIN_VALUE : Integer.MAX_VALUE;
        for (int t = a - 6; t <= b + 6; t += 3) {
            if (!route.contains(t)) return Integer.MIN_VALUE;
            int across = lane.center(t) + RoadLayout.edge(route.width(), side);
            edge = side > 0 ? Math.max(edge, across) : Math.min(edge, across);
        }
        return edge;
    }

    // Give the plot to the closest road. Break ties by route and start row, independent of chunk order.
    private boolean mine(Waysides.Plot plot) {
        var middle = plot.at(plot.kind().w / 2, plot.kind().d / 2);
        int own = away(route, middle);
        int[] land = plot.land();
        for (Route other : network.near(new net.minecraft.world.level.ChunkPos(middle.x() >> 4, middle.z() >> 4),
                REACH)) {
            if (other.equals(route)) continue;
            int far = away(other, middle);
            if (far < own || far == own && (other.route() < route.route()
                    || other.route() == route.route() && other.start() < route.start()))
                return false;
            for (int x = land[0] - 2; x <= land[2] + 2; x += 2)
                for (int z = land[1] - 2; z <= land[3] + 2; z += 2) {
                    var p = new Point(x, z);
                    if (other.mayReach(p, 6) && terrain.onRoad(other, p, 2)) return false;
                }
        }
        return true;
    }

    private static int away(Route route, Point p) {
        int t = route.along(p), in = clamp(t, route.start(), route.end());
        return Math.abs(p.across(route.eastWest()) - route.center(in)) + Math.abs(t - in);
    }

    private static final int[][] WAYS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

    /** {@code run} counts the steps climbed without a level tile between them. */
    private record Node(Point p, int way, int cost, int guess, int run) {}

    /** Count consecutive steps separately from the total climb over ten tiles. */
    private static final int FLIGHT = 3, STEEP = 5;

    /**
     * Trace a dry path from the entrance towards the road.
     * Return null if it can't reach the verge within budget.
     */
    List<Step> path(Waysides.Plot plot) {
        int[] land = plot.land();
        beside = plot;
        var door = plot.at(plot.kind().w / 2, -1);
        int height = surface(door);
        if (height == Integer.MIN_VALUE || Math.abs(height - plot.base()) > 2) return null;
        var costs = new HashMap<Point, Integer>();
        var back = new HashMap<Point, Point>();
        var open = new PriorityQueue<Node>(java.util.Comparator.comparingInt(Node::guess)
                .thenComparingInt((Node n) -> n.p().x()).thenComparingInt((Node n) -> n.p().z()));
        int out = route.eastWest() ? (plot.side() > 0 ? 3 : 2) : plot.side() > 0 ? 1 : 0;
        costs.put(door, 0);
        open.add(new Node(door, out, 0, 0, 0));
        var done = new java.util.HashSet<Point>();
        while (!open.isEmpty() && done.size() < TILES) {
            var node = open.poll();
            var p = node.p();
            if (!done.add(p)) continue;
            int here = surface(p);
            if (arrives(p, here)) return trace(back, p);
            for (int way = 0; way < 4; way++) {
                var next = new Point(p.x() + WAYS[way][0], p.z() + WAYS[way][1]);
                int t = along(next);
                if (t < from || t > to || done.contains(next)) continue;
                if (next.x() >= land[0] && next.x() <= land[2] && next.z() >= land[1] && next.z() <= land[3]
                        && next.gridStepsTo(door) > 1)
                    continue;
                int top = surface(next);
                if (top == Integer.MIN_VALUE || Math.abs(top - here) > 1) continue;
                int run = top == here ? 0 : node.run() + 1;
                if (run > FLIGHT) continue;
                // Each extra stair costs more than the previous one. A level tile resets the penalty.
                int cost = node.cost() + 10 + (top == here ? 0 : 9 + 9 * run) + (way == node.way() ? 0 : 5)
                        + field(salt + 71, next.x(), next.z(), 6, 6) / 3;
                var known = costs.get(next);
                if (known != null && known <= cost) continue;
                costs.put(next, cost);
                back.put(next, p);
                int left = Math.max(0,
                        Math.abs(next.across(route.eastWest()) - lane.center(clamp(t, route.start(), route.end())))
                                - route.width() / 2 - 1);
                open.add(new Node(next, way, cost, cost + 10 * left, run));
            }
        }
        return null;
    }

    // Use the planned floor level where this plot will change the terrain.
    private Waysides.Plot beside;

    private int surface(Point p) {
        int ground = terrain.surveyed(p);
        if (Column.wet(ground) || terrain.falls(p)) return Integer.MIN_VALUE;
        int top = Column.top(ground);
        if (beside == null) return top;
        // land() is a step wider than the build. Only its own chunk eases the land round it.
        int[] a = beside.land();
        int dx = Math.max(0, Math.max(a[0] + 1 - p.x(), p.x() - a[2] + 1)),
                dz = Math.max(0, Math.max(a[1] + 1 - p.z(), p.z() - a[3] + 1));
        int d = dx + dz, y = d == 0 || d > 2 ? top : BuildSketch.eased(top, beside.base(), d);
        boolean same = (p.x() >> 4) == (beside.front().x() >> 4) && (p.z() >> 4) == (beside.front().z() >> 4);
        return same && Math.abs(y - top) <= 3 ? y : top;
    }

    private boolean arrives(Point p, int ground) {
        int t = route.along(p);
        if (!route.contains(t) || !route.mayReach(p, 6) || !terrain.onRoad(route, p, 1)) return false;
        return !lane.raised(t) && !lane.surveyedWet(t) && Math.abs(lane.grade(t) - ground) <= 2;
    }

    private static List<Step> steps(List<Point> points, java.util.function.ToIntFunction<Point> height) {
        var out = new ArrayList<Step>();
        for (int i = 0; i < points.size(); i++) {
            var p = points.get(i);
            var q = points.get(Math.min(i + 1, points.size() - 1));
            if (i == points.size() - 1 && i > 0) {
                p = points.get(i - 1);
                q = points.get(i);
            }
            out.add(new Step(points.get(i), height.applyAsInt(points.get(i)), q.x() - p.x(), q.z() - p.z()));
        }
        return List.copyOf(out);
    }

    private List<Step> trace(Map<Point, Point> back, Point end) {
        var points = new ArrayList<Point>();
        for (var p = end; p != null; p = back.get(p))
            points.add(p);
        if (points.size() > LONGEST) return null;
        java.util.Collections.reverse(points);
        // Reject a steep stretch even when short landings split it into separate flights.
        for (int i = 10; i < points.size(); i++)
            if (Math.abs(surface(points.get(i)) - surface(points.get(i - 10))) > STEEP) return null;
        return steps(points, this::surface);
    }
}
