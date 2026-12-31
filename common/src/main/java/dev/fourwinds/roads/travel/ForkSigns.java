package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.network.RoadForks;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.network.SettlementLinks;
import dev.fourwinds.roads.route.RouteChain;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;
import static dev.fourwinds.roads.RoadLayout.Point;
import static dev.fourwinds.roads.network.Route.End.*;

/** A bend counts as one road. A T-junction offers both directions on the through road. */
public final class ForkSigns {
    private ForkSigns() {}

    public record Exit(RouteChain chain, int start, int step, int rows, Route.Terminal end) {
        Exit(RouteChain chain, int start, int step) {
            this(chain, start, step, step > 0 ? chain.length() - 1 - start : start,
                    step > 0 ? chain.tail() : chain.head());
        }

        int leg() { return chain.legAt(step > 0 ? start : start - 1); }

        Point at(int distance) {
            int s = start + step * Math.min(rows(), distance), i = chain.legAt(s);
            return chain.leg(i).point(chain.row(i, s), 0);
        }

        // The two legs of a bend share a row. Measure that row once, even walking backwards.
        double distance() {
            double length = 0;
            int s = start, count = rows;
            while (count > 0) {
                int i = chain.legAt(step > 0 ? s : s - 1);
                Route r = chain.leg(i);
                int t = chain.row(i, s), dir = chain.reversed(i) ? -step : step;
                int n = Math.min(count, dir > 0 ? r.end() - t : t - r.start());
                if (n <= 0) throw new IllegalStateException("No rows left before the end of the road");
                for (int k = 0; k < n; k++, t += dir) {
                    int d = r.center(t + dir) - r.center(t);
                    length += d == 0 ? 1 : Math.sqrt(1.0 + d * d);
                }
                count -= n;
                s += step * n;
            }
            return length;
        }
    }

    public record Arm(Route.Terminal end, int bearing, int blocks) {}

    public record Post(RouteChain chain, int step, double offset, Point home) {
        public static Post beside(Route leg, Point sign, Route.Terminal junction, List<Exit> exits) {
            var road = leg.chain();
            int row = road.along(road.index(leg), leg.along(sign));
            for (var exit : exits) {
                if (exit.chain() != road) continue;
                int delta = row - exit.start();
                int step = Integer.signum(delta);
                double distance = new Exit(road, exit.start(), step, Math.abs(delta), junction).distance();
                return new Post(road, step, distance, junction.kind() == VILLAGE ? junction.target() : null);
            }
            throw new IllegalArgumentException("The sign must stand on one of the approaches");
        }

        // A board on the verge can be twenty rows from the actual turn.
        double correction(Exit exit) {
            return chain == exit.chain() && step == exit.step() ? -offset : offset;
        }
    }

    private static boolean publicRoad(Route route) {
        return route.chain().head().kind() != RUIN && route.chain().tail().kind() != RUIN;
    }

    private static boolean joins(Route r, Route.Terminal tee, RoadForks.Lanes lanes) {
        int t = r.along(tee.point());
        return tee.kind() == TEE && r.contains(t) && r.passes(tee.point(), 1)
                && Math.abs(lanes.grade(r, t) - tee.height()) <= 1 && !lanes.raised(r, t);
    }

    // Avoid a second post on a short approach that already has a fork sign.
    private static boolean besideTee(Exit exit, Route.Terminal tee, RoadForks.Lanes lanes) {
        if (tee.kind() != TEE || tee.point().gridStepsTo(exit.at(0)) > 32) return false;
        var road = exit.chain();
        for (int i = 0; i < road.legCount(); i++) {
            Route leg = road.leg(i);
            if (joins(leg, tee, lanes) && Math.abs(road.along(i, leg.along(tee.point())) - exit.start()) <= 32)
                return true;
        }
        return false;
    }

    /** All the chunks round the post consult the same ordered list of roads centred on the junction. */
    public static List<Exit> exits(Route.Terminal here, List<Route> roads, RoadForks.Lanes lanes) {
        var exits = new ArrayList<Exit>();
        for (Route r : roads) {
            if (!publicRoad(r)) continue;
            var chain = r.chain();
            int i = chain.index(r);
            if (i == 0 && chain.head().point().equals(here.point()) && chain.head().kind() != JUNCTION)
                exits.add(new Exit(chain, 0, 1));
            if (i == chain.legCount() - 1 && chain.tail().point().equals(here.point())
                    && chain.tail().kind() != JUNCTION)
                exits.add(new Exit(chain, chain.length() - 1, -1));
            if (joins(r, here, lanes)) {
                int s = chain.along(i, r.along(here.point()));
                if (s > 0 && s < chain.length() - 1) {
                    exits.add(new Exit(chain, s, 1));
                    exits.add(new Exit(chain, s, -1));
                }
            }
        }
        exits.removeIf(e -> e.rows() == 0);
        // A tee on a corner is visible from both legs of the same road.
        var unique = exits.stream().distinct().sorted(Comparator.comparingInt(e -> e.chain().leg(e.leg()).route()))
                .toList();
        if (here.kind() == WAYPOINT && unique.size() <= 2)
            for (var e : unique)
                for (Route r : roads) {
                    if (r.chain() == e.chain() || !publicRoad(r)) continue;
                    if (besideTee(e, r.first(), lanes) || besideTee(e, r.last(), lanes)) return List.of();
                }
        return unique;
    }

    // For two successive forks the shared arm names the next choice. Only use the surveyed roads
    // already at hand. Looking up a distant tile for a sign could start planning a whole new region.
    private static Exit nextFork(Exit exit, List<Route> roads, RoadForks.Lanes lanes) {
        for (var branch : roads) {
            if (branch.chain() == exit.chain() || !publicRoad(branch)) continue;
            for (var end : List.of(branch.first(), branch.last())) {
                if (end.kind() != TEE || end.point().gridStepsTo(exit.at(0)) > 32) continue;
                for (int i = 0; i < exit.chain().legCount(); i++) {
                    Route leg = exit.chain().leg(i);
                    if (!joins(leg, end, lanes)) continue;
                    int s = exit.chain().along(i, leg.along(end.point()));
                    int rows = (s - exit.start()) * exit.step();
                    if (rows > 1 && rows < exit.rows())
                        exit = new Exit(exit.chain(), exit.start(), exit.step(), rows, end);
                }
            }
        }
        return exit;
    }

    private static Exit continuation(Exit e, List<Route> roads) {
        if (e.rows() > 32 || e.end().kind() != WAYPOINT) return null;
        Exit onward = null;
        for (Route r : roads) {
            var chain = r.chain();
            if (chain == e.chain() || !publicRoad(r)) continue;
            boolean head = chain.head().point().equals(e.end().point());
            if (!head && !chain.tail().point().equals(e.end().point())) continue;
            if (onward != null && onward.chain() != chain) return null;
            onward = new Exit(chain, head ? 0 : chain.length() - 1, head ? 1 : -1);
        }
        return onward;
    }

    private record Way(Exit first, Exit next) {
        Point at(int n) { return n <= first.rows() || next == null ? first.at(n) : next.at(n - first.rows()); }

        Route.Terminal end() { return next == null ? first.end() : next.end(); }

        int length() { return (int) Math.round(first.distance() + (next == null ? 0 : next.distance())); }

        // Average several rows, so one step of the block staircase cannot turn a board by a full notch.
        double bearing(int reach) {
            var origin = first.at(0);
            int dx = 0, dz = 0;
            for (int n = reach - 4; n <= reach + 4; n += 2) {
                Point p = at(n);
                dx += p.x() - origin.x();
                dz += p.z() - origin.z();
            }
            return Math.atan2(-dx, dz) * 8 / Math.PI;
        }
    }

    // A common approach is one exit until the two carriageways are apart for several consecutive rows.
    private static int split(Way a, Way b) {
        int clear = 0;
        for (int d = 4; d <= 48; d++) {
            if (a.at(d).gridStepsTo(b.at(d)) >= 5) {
                if (++clear == 4) return d;
            } else
                clear = 0;
        }
        return 0;
    }

    public static List<Arm> arms(List<Exit> exits, List<Route> roads, RoadForks.Lanes lanes) {
        return arms(exits, roads, lanes, new Post(null, 0, 0, null), end -> List.of());
    }

    // The bearing stays on the first road. Look past one fork for the nearest village on a connected arm.
    // Do not turn back towards the village we just left or ask for an unbounded part of the network.
    private static Arm direction(Way way, int step, int blocks, Post post,
            Function<Route.Terminal, List<Exit>> onward) {
        var end = way.end();
        double distance = blocks + post.correction(way.first());
        if ((end.kind() == WAYPOINT || end.kind() == TEE) && distance <= SettlementLinks.CROSSROADS_REACH) {
            var incoming = way.next() == null ? way.first() : way.next();
            double shortest = Double.POSITIVE_INFINITY;
            for (var exit : onward.apply(end)) {
                var destination = exit.end();
                if (destination.kind() != VILLAGE || destination.target() == null
                        || destination.target().equals(post.home())) continue;
                if (incoming.chain().leg(0).route() == exit.chain().leg(0).route()
                        && incoming.step() != exit.step()) continue;
                double length = exit.distance();
                if (length < shortest) {
                    shortest = length;
                    end = destination;
                }
            }
            if (Double.isFinite(shortest)) distance += shortest;
        }
        return new Arm(end, step, Math.max(1, (int) Math.round(distance)));
    }

    /** Bearings use the sixteen steps of a standing sign. */
    public static List<Arm> arms(List<Exit> exits, List<Route> roads, RoadForks.Lanes lanes, Post post,
            Function<Route.Terminal, List<Exit>> onward) {
        var ways = new ArrayList<Way>();
        for (var exit : exits) {
            var first = nextFork(exit, roads, lanes);
            ways.add(new Way(first, continuation(first, roads)));
        }
        var arms = new ArrayList<Arm>();
        int taken = 0;
        int[] lengths = ways.stream().mapToInt(Way::length).toArray();
        for (int i = 0; i < ways.size(); i++) {
            Way way = ways.get(i);
            int reach = 22;
            boolean shared = false;
            for (int j = 0; j < ways.size(); j++)
                if (i != j) {
                    int apart = split(way, ways.get(j));
                    if (apart == 0) {
                        if (lengths[j] < lengths[i] || lengths[j] == lengths[i] && j < i) {
                            shared = true;
                            break;
                        }
                    } else
                        reach = Math.max(reach, apart);
                }
            if (shared) continue;
            double angle = way.bearing(reach);
            int step = (int) Math.round(angle) & 15;
            // Keep two distinct exits that round to the same notch separate.
            for (int offset = 1; offset < 16 && (taken & 1 << step) != 0; offset++) {
                int side = angle >= Math.round(angle) ? 1 : -1;
                step = ((int) Math.round(angle) + side * ((offset + 1) / 2) * (offset % 2 == 1 ? 1 : -1)) & 15;
            }
            taken |= 1 << step;
            arms.add(direction(way, step, lengths[i], post, onward));
        }
        arms.sort(Comparator.comparingInt(Arm::bearing));
        return arms;
    }
}
