package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.network.Places;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.RouteSurvey;
import java.util.List;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;
import static dev.fourwinds.roads.RoadLayout.Point;

/** Leave the through road intact. A joining road ends on its own bank at the finished road level. */
public final class BridgeSharing {
    private BridgeSharing() {}

    public record Join(Point point, int grade) {}

    private static final int LANDING = 12, LIMIT = 160;

    // A dry island between two spans is only usable if the whole mouth clears both approaches.
    // Prefer a level row to cutting a step across the slope of the through road.
    static int bank(int start, int direction, int length, IntPredicate blocked, IntUnaryOperator grade) {
        int dry = 0, best = -1, cost = Integer.MAX_VALUE;
        for (int d = 0; d <= LIMIT + LANDING; d++) {
            int s = start + d * direction;
            if (s < 0 || s >= length) break;
            if (blocked.test(s)) {
                if (best >= 0) break;
                dry = 0;
                continue;
            }
            if (++dry < 2 * LANDING + 1) continue;
            int row = s - LANDING * direction;
            if (best >= 0 && Math.abs(row - best) > 24) break;
            int rise = 0, y = grade.applyAsInt(row);
            for (int i = -3; i <= 3; i++)
                rise = Math.max(rise, Math.abs(y - grade.applyAsInt(row + i)));
            if (rise > 1) continue;
            int score = d + 16 * rise;
            if (score < cost) {
                best = row;
                cost = score;
            }
            if (rise == 0) break;
        }
        return best;
    }

    public record Encounter(Route road, Point at) {}

    /** Also check the deck itself. Two overlapping spans can meet inside the normal junction tolerance. */
    public static Encounter conflict(RoadNetwork world, List<Route> incoming, List<Route> hosts) {
        for (Route leg : incoming) {
            var near = leg.nearby(hosts, 18);
            if (near.isEmpty()) continue;
            RouteSurvey side = null;
            for (int t = leg.start(); t <= leg.end(); t++) {
                Point p = leg.point(t, 0);
                for (Route host : near) {
                    int u = host.along(p);
                    if (!host.contains(u) || !host.passes(p, 18)) continue;
                    // Do not survey entire roads on dry land for the sake of a possible crossing.
                    Point q = host.point(u, 0);
                    if (!world.ground.wet(q.x(), q.z()) && !world.ground.wet(p.x(), p.z())) continue;
                    var through = world.survey(host);
                    if (through.deckWidth(u) == 0) continue;
                    if (side == null) side = world.survey(leg);
                    Point actual = side.point(t, 0);
                    u = host.along(actual);
                    if (!host.contains(u) || through.deckWidth(u) == 0) continue;
                    int across = through.offset(actual);
                    // Include the outer stones on both sides, including a diagonal's extra step.
                    for (int d = -3; d <= 3; d++) {
                        if (through.deckDepth(u, across + d) >= 0) return new Encounter(host, host.point(u, 0));
                    }
                }
            }
        }
        return null;
    }

    public static Join landing(RoadNetwork world, Route road, Point at, Point from) {
        RouteChain chain = road.chain();
        int row = chain.along(chain.index(road), road.along(at));
        var surveys = new RouteSurvey[chain.legCount()];
        java.util.function.IntFunction<RouteSurvey> get = i -> {
            if (surveys[i] == null) surveys[i] = world.survey(chain.leg(i));
            return surveys[i];
        };
        IntPredicate blocked = s -> {
            int i = chain.legAt(s), t = chain.row(i, s);
            RouteSurvey survey = get.apply(i);
            return survey.raised(t) || survey.surveyedWet(t);
        };
        IntUnaryOperator grade = s -> {
            int i = chain.legAt(s);
            return get.apply(i).grade(chain.row(i, s));
        };
        for (int d = 0; d <= LANDING; d++) {
            int k = row - d >= 0 && blocked.test(row - d) ? row - d
                    : row + d < chain.length() && blocked.test(row + d) ? row + d : -1;
            if (k < 0) continue;
            int left = bank(k, -1, chain.length(), blocked, grade), right = bank(k, 1, chain.length(), blocked, grade);
            Point a = point(world, chain, Math.max(0, left));
            Point b = point(world, chain, right < 0 ? chain.length() - 1 : right);
            boolean before = Places.distance2(a, from) <= Places.distance2(b, from);
            int s = before ? left : right;
            return s < 0 ? null : new Join(before ? a : b, grade.applyAsInt(s));
        }
        return new Join(at, RoutePlanner.UNKNOWN);
    }

    private static Point point(RoadNetwork world, RouteChain chain, int row) {
        int i = chain.legAt(row);
        return world.survey(chain.leg(i)).point(chain.row(i, row), 0);
    }
}
