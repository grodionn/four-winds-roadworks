package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.network.PlanEdits;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.Point;

/** Finds a long parallel run in a proposed hand-drawn road. Never used by world generation. */
final class PreviewBranch {
    private PreviewBranch() {}

    private static final int STEP = 4, RANGE = 24, MIN_RUN = 64, LEAD = 12;

    record Span(Route host, Point enter, Point leave, int saved) {}

    // Follow the proposal from the player's first click, including reversed and bent legs.
    // Multiple disconnected chains already use a crossing or a bridge. Leave those alone.
    static Span find(Point from, Point to, List<Route> path, List<Route> existing) {
        if (path.isEmpty() || existing.isEmpty()) return null;
        var chain = path.get(0).chain();
        if (chain.length() < MIN_RUN + 2 * LEAD) return null;
        for (var leg : path)
            if (leg.chain() != chain) return null;
        boolean reverse = distance2(from, point(chain, 0)) > distance2(from, point(chain, chain.length() - 1));
        var samples = new ArrayList<Point>();
        for (int i = 0; i < chain.length(); i += STEP)
            samples.add(point(chain, reverse ? chain.length() - 1 - i : i));
        Span best = null;
        for (var road : existing) {
            if (road.chain() == chain || road.length() < MIN_RUN) continue;
            int start = -1, direction = 0;
            for (int i = 0; i <= samples.size(); i++) {
                int dir = i < samples.size() ? parallel(samples, i, road) : 0;
                if (dir == direction) continue;
                if (start >= 0 && (i - 1 - start) * STEP >= MIN_RUN) {
                    // Move both joins into the overlap for room to turn onto the existing bed.
                    int a = start + LEAD / STEP, b = i - 1 - LEAD / STEP;
                    while (a < b && distance2(from, on(road, samples.get(a))) < 24L * 24)
                        a++;
                    while (b > a && distance2(to, on(road, samples.get(b))) < 24L * 24)
                        b--;
                    var entry = on(road, samples.get(a));
                    var exit = on(road, samples.get(b));
                    int span = Math.abs(road.along(exit) - road.along(entry));
                    if (span >= 40 && span * 2 >= (b - a) * STEP && (best == null || span > best.saved))
                        best = new Span(road, entry, exit, span);
                }
                start = dir == 0 ? -1 : i;
                direction = dir;
            }
        }
        return best;
    }

    // Keep this geometric check independent of the Minecraft registries initialized by Places.
    private static long distance2(Point a, Point b) {
        long dx = a.x() - b.x(), dz = a.z() - b.z();
        return dx * dx + dz * dz;
    }

    private static Point point(RouteChain chain, int at) {
        int leg = chain.legAt(at);
        return chain.leg(leg).point(chain.row(leg, at), 0);
    }

    private static Point on(Route road, Point p) { return road.point(road.along(p), 0); }

    private static int parallel(List<Point> samples, int i, Route road) {
        var p = samples.get(i);
        int t = road.along(p);
        if (!road.contains(t) || !road.passes(p, RANGE)) return 0;
        var a = samples.get(Math.max(0, i - 2));
        var b = samples.get(Math.min(samples.size() - 1, i + 2));
        var c = road.point(Math.max(road.start(), t - 8), 0);
        var d = road.point(Math.min(road.end(), t + 8), 0);
        long dx = b.x() - a.x(), dz = b.z() - a.z(), hx = d.x() - c.x(), hz = d.z() - c.z();
        long dot = dx * hx + dz * hz;
        if (dot == 0 || 4 * dot * dot < 3 * (dx * dx + dz * dz) * (hx * hx + hz * hz)) return 0;
        return dot > 0 ? 1 : -1;
    }

    // Use ordinary PATH edits, so a server, the export and a reopened world see the same joins.
    static List<PlanEdits.Edit> connectors(PlanEdits.Edit edit, Span span) {
        int left = (edit.tees() & PlanEdits.AT_ROAD) | PlanEdits.TO_ROAD;
        int right = PlanEdits.AT_ROAD | (edit.tees() & PlanEdits.TO_ROAD);
        var result = new ArrayList<PlanEdits.Edit>(2);
        if (!(edit.atRoad() && onHost(span.host, edit.at())))
            result.add(new PlanEdits.Edit(PlanEdits.Type.PATH, edit.at(), span.enter, null, left, edit.tier()));
        if (!(edit.toRoad() && onHost(span.host, edit.to())))
            result.add(new PlanEdits.Edit(PlanEdits.Type.PATH, span.leave, edit.to(), null, right, edit.tier()));
        return List.copyOf(result);
    }

    private static boolean onHost(Route host, Point p) {
        return host.contains(host.along(p)) && host.passes(p, 0);
    }
}
