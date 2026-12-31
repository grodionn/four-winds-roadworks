package dev.fourwinds.roads.network;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.bridge.BridgeSharing;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import dev.fourwinds.roads.network.Places.Layout;
import dev.fourwinds.roads.preview.PreviewLattice;
import dev.fourwinds.roads.route.PlannedLeg;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.RouteSearch;
import dev.fourwinds.roads.route.Switchbacks;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Chooses the endpoints, width and legs of a connection.
 * Two legs of the same road meet at a bend, without a junction sign.
 */
final class LinkPlanner {
    // Every eight blocks passed beside a building cost as much as this many blocks of level road.
    private static final int NEAR_BUILDINGS = 480;
    // Charge less for a small waterfall. A long detour can exhaust the route's search budget.
    private static final int GREAT_FALL = 480, SMALL_FALL = 40;
    private final Landforms landforms;
    private final RoadNetwork network;
    private final boolean careful;
    private final boolean winding;
    private final boolean softBends;
    private final boolean scenic;
    private final Places places;
    private final GroundSurvey ground;
    private final int floor, sea;
    private volatile Terrain preview;

    // Cache the terrain search before applying edits. The same endpoints can have different cuts, branches or
    // forced detours in another plan.
    private record Search(long a, long b, Point from, Point to, int width, int first, int last) {}

    private record Attempt(List<PlannedLeg> line, String refusal) {}

    private static final class Terrain {
        final PreviewLattice lattice;
        final Cache<Search, Attempt> searches = CacheBuilder.newBuilder().maximumSize(512).build();

        Terrain(GroundSurvey ground, Places places, int sea) {
            lattice = new PreviewLattice(ground::estimate, ground::wet, (x, z) -> places.ocean(x, sea, z));
        }

        List<PlannedLeg> ordinary(Search key, long salt, RoutePlanner.Ground land) {
            var result = Caches.once(searches, key, () -> {
                var line = RoutePlanner.plan(key.from, key.to, key.width, salt, key.first, key.last, land);
                return new Attempt(line, line == null ? RoutePlanner.lastRefusal() : null);
            });
            // On a cache hit the planner never ran on this thread. Restore its refusal reason for the caller.
            if (result.line == null) RoutePlanner.setRefusal(result.refusal);
            return result.line;
        }
    }

    LinkPlanner(RoadNetwork network, int floor, int sea, LinkPlanner previous) {
        this.network = network;
        this.floor = floor;
        this.sea = sea;
        places = network.places;
        ground = network.ground;
        careful = RoadConfig.NATURAL_ROUTES.get();
        scenic = RoadConfig.SCENIC_ROUTES.get();
        winding = RoadConfig.GENTLE_CLIMBS.get();
        softBends = !network.tfc && RoadConfig.styles() && RoadConfig.NEW_LOOKS.get();
        landforms = places.landforms;
        if (previous != null) preview = previous.preview;
    }

    // Only the editor searches many overlapping links at once. Closing it releases the
    // shared samples as soon as any unfinished link stops using them.
    synchronized void previewTerrain(boolean enable) {
        if (!enable)
            preview = null;
        else if (preview == null) preview = new Terrain(ground, places, sea);
    }

    List<Route> plan(Hub a, Hub b) { return plan(a, b, true); }

    /** With {@code toTrunks} disabled, continue past the first trunk road to the crossroads. */
    List<Route> plan(Hub a, Hub b, boolean toTrunks) {
        // A side road is laid from its own end toward the crossroads, so it can stop where it meets a trunk road.
        if (a.kind() == Kind.WAYPOINT && b.kind() != Kind.WAYPOINT) {
            var swap = a;
            a = b;
            b = swap;
        }
        var trunks = toTrunks && b.kind() == Kind.WAYPOINT && a.kind() != Kind.WAYPOINT ? network.trunks(b, false)
                : List.<Route>of();
        return plan(a, b, trunks, Line.ORDINARY);
    }

    /** Retry a failed link with switchbacks and at most a lane's width. */
    List<Route> climb(Hub a, Hub b, List<Route> roads) {
        if (a.kind() == Kind.WAYPOINT && b.kind() != Kind.WAYPOINT) {
            var swap = a;
            a = b;
            b = swap;
        }
        var trunks = new ArrayList<Route>(
                b.kind() == Kind.WAYPOINT && a.kind() != Kind.WAYPOINT ? network.trunks(b, true) : List.of());
        trunks.addAll(roads);
        return plan(a, b, trunks, Line.CLIMB);
    }

    /** Start at the ruins so a junction with an existing road can end the track early. */
    List<Route> forgotten(Hub ruin, Hub home, List<Route> roads) {
        return plan(ruin, home, roads, Line.FORGOTTEN);
    }

    /** Extend a dead end from {@code from} until it reaches a road or its destination. */
    List<Route> onward(Hub from, Hub toward, List<Route> roads, boolean climb) {
        return plan(from, toward, roads, climb ? Line.CLIMB : Line.ONWARD);
    }

    /**
     * A drawn endpoint may join a road without belonging to a settlement. {@code teeFrom} and {@code teeTo}
     * distinguish those junctions from open ends.
     */
    List<Route> path(Hub from, Hub toward, boolean teeFrom, boolean teeTo, Route.Tier tier, int yFrom, int yTo) {
        var start = new Endpoint(from, yFrom, teeFrom);
        var end = new Endpoint(toward, yTo, teeTo);
        return plan(new Link(start, end, List.of(), Line.PATH, tier, null), null);
    }

    private enum Line {
        ORDINARY(0), CLIMB(0x5e7a9b1cL), FORGOTTEN(0xf0e6077eL), ONWARD(0x0a7a2d5eL), PATH(0x7061746868L);

        final long salt;

        Line(long salt) { this.salt = salt; }
    }

    private record Gates(VillageStreets.Exit start, VillageStreets.Exit end) {}

    private record Endpoint(Hub hub, int height, boolean tee) {
        Endpoint(Hub hub) { this(hub, RoutePlanner.UNKNOWN, false); }
    }

    // Keep the requested heights separate from the terrain. A second gate may be at a different height.
    private record Link(Endpoint start, Endpoint end, List<Route> trunks, Line kind, Route.Tier chosen,
            BridgeSharing.Join fork) {
        long salt(long seed) {
            long value = Places.mix(seed ^ Places.mix(start.hub.key()) ^ end.hub.key());
            return kind == Line.ORDINARY ? value : Places.mix(value ^ kind.salt);
        }

        Route.Tier tier(double distance) {
            if (kind == Line.PATH) return chosen == null ? Route.Tier.LANE : chosen;
            var tier = LinkPlanner.tier(start.hub, end.hub, distance);
            return kind == Line.CLIMB ? narrow(tier) : tier;
        }

        Link toLanding(int height, Route.Tier tier, BridgeSharing.Join join) {
            return new Link(new Endpoint(start.hub, height, start.tee), new Endpoint(end.hub, join.grade(), true),
                    List.of(), kind, tier, join);
        }
    }

    private List<Route> plan(Hub a, Hub b, List<Route> trunks, Line kind) {
        return plan(new Link(new Endpoint(a), new Endpoint(b), trunks, kind, null, null), null);
    }

    private List<Route> plan(Link link, Gates retry) {
        var a = link.start.hub;
        var b = link.end.hub;
        var layoutA = places.layout(a);
        var layoutB = places.layout(b);
        var gates = retry == null ? gates(link, layoutA, layoutB) : retry;
        Point from = gates.start != null ? gates.start.at() : door(layoutA, b.center());
        Point to = link.fork != null ? link.fork.point()
                : gates.end != null ? gates.end.at() : door(layoutB, a.center());
        double direct = Math.sqrt(Places.distance2(from, to));
        var tier = link.tier(direct);
        var search = new Search(a.key(), b.key(), from, to, tier.width, height(link.start, layoutA, from),
                height(link.end, link.fork == null ? layoutB : null, to));
        long salt = link.salt(network.seed);
        var land = new LinkGround(from, to, List.of(layoutA, layoutB), nearbyVillages(search, direct),
                link.trunks, link.kind != Line.ORDINARY, gates.start, gates.end);
        var legs = firstAttempt(link, search, salt, land);
        if (legs == null && canRetryVillageRoad(link)) {
            // The nearest street can end against a cliff. Switch gates only if we couldn't take a single step.
            if (retry == null && gates.start != null && RouteSearch.BLOCKED_EXIT.equals(RoutePlanner.lastRefusal())) {
                var next = exit(layoutA, b.center(), gates.start);
                if (next != null) return plan(link, new Gates(next, gates.end));
            }
            legs = RoutePlanner.riverLink(from, to, tier.width, search.first, search.last, land);
        }

        boolean drawn = link.kind == Line.PATH;
        if (legs == null && (drawn || link.kind == Line.ORDINARY && network.planEdits().forced(a, b))) {
            var detour = detour(search, tier, land, drawn);
            legs = detour.legs;
            tier = detour.tier;
        }
        if (legs == null) return List.of();
        if (!drawn && landforms != null && through(legs, from, to)) {
            RoutePlanner.setRefusal("landform");
            return List.of();
        }

        // If a detour brought us back past the houses, a different street may save the trip round.
        if (retry == null && (gates.start != null || gates.end != null)) {
            var other = reconsider(gates, layoutA, layoutB, legs);
            if (!gates.equals(other)) {
                String refusal = RoutePlanner.lastRefusal();
                var better = plan(link, other);
                if (!better.isEmpty()) return better;
                RoutePlanner.setRefusal(refusal);
            }
        }
        var routes = assemble(link, search, salt, tier, legs);
        return joinTrunks(link, search, tier, routes);
    }

    private boolean canRetryVillageRoad(Link link) {
        var a = link.start.hub;
        var b = link.end.hub;
        return network.villageLinks && link.kind == Line.ORDINARY
                && a.kind() == Kind.VILLAGE && b.kind() == Kind.VILLAGE && !network.planEdits().forced(a, b);
    }

    private Gates gates(Link link, Layout a, Layout b) {
        // A junction on another road has no street of its own.
        var start = careful && !link.start.tee ? exit(a, link.end.hub.center(), null) : null;
        var end = careful && !link.end.tee && link.fork == null ? exit(b, link.start.hub.center(), null) : null;
        return new Gates(start, end);
    }

    private Gates reconsider(Gates gates, Layout a, Layout b, List<PlannedLeg> legs) {
        var turnA = doubled(gates.start, legs, false);
        var turnB = doubled(gates.end, legs, true);
        return new Gates(turnA == null ? gates.start : exit(a, turnA, null),
                turnB == null ? gates.end : exit(b, turnB, null));
    }

    private int height(Endpoint end, Layout layout, Point at) {
        if (end.height != RoutePlanner.UNKNOWN) return end.height;
        if (layout != null && layout.threshold() != RoutePlanner.UNKNOWN) return layout.threshold();
        return deck(at);
    }

    private List<Point> nearbyVillages(Search search, double distance) {
        // We have building footprints at both ends. Elsewhere, steer clear of the village centre.
        var others = new ArrayList<Point>();
        var middle = new Point((search.from.x() + search.to.x()) / 2, (search.from.z() + search.to.z()) / 2);
        for (Hub h : places.hubs(middle, (int) (distance * 0.85) + 64))
            if (h.kind() == Kind.VILLAGE && h.key() != search.a && h.key() != search.b) others.add(h.center());
        return others;
    }

    private List<PlannedLeg> firstAttempt(Link link, Search search, long salt, RoutePlanner.Ground land) {
        RoutePlanner.setRefusal("line");
        var terrain = preview;
        if (link.kind == Line.CLIMB)
            return Switchbacks.plan(search.from, search.to, search.width, search.first, search.last, land);
        if (terrain != null && link.kind == Line.ORDINARY && link.trunks.isEmpty() && link.fork == null)
            return terrain.ordinary(search, salt, land);
        return RoutePlanner.plan(search.from, search.to, search.width, salt, search.first, search.last, land);
    }

    private record Detour(List<PlannedLeg> legs, Route.Tier tier) {}

    private static Route.Tier narrow(Route.Tier tier) {
        return tier == Route.Tier.TRUNK ? Route.Tier.LANE : tier;
    }

    private static boolean canClimb() {
        return RoadConfig.SWITCHBACKS.get() && RoadNetwork.steep(RoutePlanner.lastRefusal());
    }

    private static Detour detour(Search search, Route.Tier tier, RoutePlanner.Ground land, boolean drawn) {
        // Try climbs in the original order so old plans still take the same route.
        var narrow = narrow(tier);
        boolean triedClimb = drawn && canClimb();
        if (triedClimb) {
            var climb = Switchbacks.plan(search.from, search.to, narrow.width, search.first, search.last, land);
            if (climb != null) return new Detour(climb, narrow);
        }
        var legs = RoutePlanner.detour(search.from, search.to, tier.width, search.first, search.last, land);
        if (legs != null || !drawn) return new Detour(legs, tier);
        boolean limited = "search limit".equals(RoutePlanner.lastRefusal());
        // The way around the water can be steeper than the original line.
        if (!triedClimb && canClimb()) {
            var climb = Switchbacks.plan(search.from, search.to, narrow.width, search.first, search.last, land);
            if (climb != null) return new Detour(climb, narrow);
        }
        if (limited) legs = RoutePlanner.directCrossing(search.from, search.to, tier.width, search.first, search.last, land);
        return new Detour(legs, tier);
    }

    private List<Route> assemble(Link link, Search search, long salt, Route.Tier tier, List<PlannedLeg> legs) {
        var head = terminal(link.start, search.from, search.first, link.kind);
        var tail = terminal(link.end, search.to, search.last, link.kind);
        var lastLeg = legs.get(legs.size() - 1);
        Point end = lastLeg.far();
        if (link.fork != null || !end.equals(search.to))
            tail = new Route.Terminal(Route.End.TEE, end, lastLeg.height(end), link.end.hub.center(), link.end.hub.label());
        var routes = new ArrayList<Route>();
        var road = new RouteChain(head, tail, tier).plan(link.kind.name().toLowerCase(java.util.Locale.ROOT));
        for (int i = 0; i < legs.size(); i++) {
            var leg = legs.get(i);
            var enter = i == 0 ? head : junction(leg, leg.near(), head);
            var leave = i == legs.size() - 1 ? tail : junction(leg, leg.far(), tail);
            int id = (int) (i == 0 ? salt ^ (salt >>> 32) : Places.mix(salt + i));
            var route = new Route(id, tier, leg.eastWest(), leg.start(), leg.centers(), leg.stations(), leg.elevations(),
                    leg.reversed() ? leave : enter, leg.reversed() ? enter : leave, road);
            road.add(route, leg.reversed());
            routes.add(route);
        }
        return List.copyOf(routes);
    }

    private List<Route> joinTrunks(Link link, Search search, Route.Tier tier, List<Route> routes) {
        if (!RoadConfig.MERGE_ROADS.get() || link.trunks.isEmpty()) return routes;
        var hit = BridgeSharing.conflict(network, routes, link.trunks);
        if (hit == null) return routes;
        // Move a junction off the bridge. Keep the original destination for the signpost.
        var join = BridgeSharing.landing(network, hit.road(), hit.at(), search.from);
        if (join != null && !join.point().equals(search.from)) {
            var feeder = plan(link.toLanding(search.first, tier, join), null);
            if (!feeder.isEmpty() && BridgeSharing.conflict(network, feeder, link.trunks) == null) return feeder;
        }
        RoutePlanner.setRefusal("water at junction");
        return List.of();
    }

    private Route.Terminal terminal(Endpoint end, Point at, int height, Line kind) {
        return kind == Line.PATH ? pathEnd(end.hub, at, height, end.tee) : terminal(end.hub, at, height);
    }

    private boolean through(List<PlannedLeg> legs, Point from, Point to) {
        if (landforms.blocks(from.x(), from.z(), true) || landforms.blocks(to.x(), to.z(), true)) return false;
        for (var leg : legs)
            for (int t = leg.start(); t <= leg.end(); t += 4) {
                int c = leg.centers()[t - leg.start()];
                if (landforms.blocks(leg.eastWest() ? t : c, leg.eastWest() ? c : t, true)) return true;
            }
        return false;
    }

    private Route.Terminal pathEnd(Hub hub, Point at, int height, boolean tee) {
        if (tee) return new Route.Terminal(Route.End.TEE, at, height, hub.center(), hub.label());
        if (network.places.at(hub.center()) != null) return terminal(hub, at, height);
        return new Route.Terminal(Route.End.LANDMARK, at, height, hub.center(), "path_end");
    }

    private static Route.Tier tier(Hub a, Hub b, double direct) {
        if (!a.settlement() || !b.settlement()) return Route.Tier.TRACK;
        boolean crossroads = a.kind() == Kind.WAYPOINT && b.kind() == Kind.WAYPOINT;
        return crossroads || direct >= 640 ? Route.Tier.TRUNK : Route.Tier.LANE;
    }

    private static Route.Terminal junction(PlannedLeg leg, Point at, Route.Terminal toward) {
        return new Route.Terminal(Route.End.JUNCTION, at, leg.height(at), toward.target(), toward.label());
    }

    private Route.Terminal terminal(Hub hub, Point at, int height) {
        Route.End kind = switch (hub.kind()) {
            case VILLAGE -> Route.End.VILLAGE;
            case PIXIES -> Route.End.PIXIES;
            case LANDMARK -> Route.End.LANDMARK;
            case WAYPOINT -> Route.End.WAYPOINT;
            case RUIN -> Route.End.RUIN;
        };
        return new Route.Terminal(kind, at, height, hub.center(), hub.label(), hub.structureKey());
    }

    // Prefer dry street ends. A street on planks over a lake gives the bridge no bank to land on.
    private Point door(Layout layout, Point toward) {
        var doors = new ArrayList<>(layout.doors());
        doors.sort(Comparator.comparingLong(door -> Places.distance2(door, toward)));
        for (Point door : doors)
            if (!Column.wet(ground.endpoint(door.x(), door.z()))) return door;
        return doors.get(0);
    }

    private static final int LEAD = 16, ACROSS = 64;

    // Score the direction as well as the distance so the road leaves along the street.
    private VillageStreets.Exit exit(Layout layout, Point toward, VillageStreets.Exit blocked) {
        VillageStreets.Exit best = null;
        double least = Double.POSITIVE_INFINITY;
        for (var exit : layout.exits()) {
            if (exit.equals(blocked)) continue;
            Point at = exit.at(), lead = lead(exit);
            int start = ground.endpoint(at.x(), at.z());
            if (Column.wet(start) || lead == null) continue;
            double dx = toward.x() - at.x(), dz = toward.z() - at.z(), far = Math.max(1, Math.hypot(dx, dz));
            double cost = far + ACROSS * (1 - (dx * exit.dx() + dz * exit.dz()) / far)
                    + 8 * Math.max(0,
                            Math.abs(Column.top(ground.estimate(lead.x(), lead.z())) - Column.top(start)) - 3);
            if (cost < least) {
                least = cost;
                best = exit;
            }
        }
        return best;
    }

    private static final int AWAY = 96;

    private static Point doubled(VillageStreets.Exit exit, List<PlannedLeg> legs, boolean fromFar) {
        if (exit == null) return null;
        Point at = exit.at(), out = null;
        for (int i = 0; i < legs.size() && out == null; i++) {
            var leg = legs.get(fromFar ? legs.size() - 1 - i : i);
            boolean down = leg.reversed() != fromFar;
            for (int t = down ? leg.end() : leg.start(); t >= leg.start() && t <= leg.end(); t += down ? -4 : 4) {
                int c = leg.centers()[t - leg.start()];
                Point p = leg.eastWest() ? new Point(t, c) : new Point(c, t);
                if (p.gridStepsTo(at) >= AWAY) {
                    out = p;
                    break;
                }
            }
        }
        if (out == null) return null;
        double dx = out.x() - at.x(), dz = out.z() - at.z();
        return dx * exit.dx() + dz * exit.dz() < 0.35 * Math.hypot(dx, dz) ? out : null;
    }

    private Point lead(VillageStreets.Exit exit) {
        for (int d = 4; d <= LEAD; d += 4)
            if (ground.wet(exit.at().x() + exit.dx() * d, exit.at().z() + exit.dz() * d)) return null;
        return new Point(exit.at().x() + exit.dx() * LEAD, exit.at().z() + exit.dz() * LEAD);
    }

    private int deck(Point p) {
        int s = ground.endpoint(p.x(), p.z());
        return Column.top(s) + (Column.wet(s) ? 2 : 0);
    }

    /** Search on the estimated surface. The bridge and cutting surveys need exact heights later. */
    private final class LinkGround implements RoutePlanner.Ground {
        private final PreviewLattice lattice;
        private final Point from, to;
        private final List<Layout> ends;
        private final List<Point> others;
        private final List<Route> trunks;
        private final boolean added;
        private final VillageStreets.Exit exitA, exitB;

        LinkGround(Point from, Point to, List<Layout> ends, List<Point> others, List<Route> trunks, boolean added,
                VillageStreets.Exit exitA, VillageStreets.Exit exitB) {
            this.exitA = exitA;
            this.exitB = exitB;
            this.from = from;
            this.to = to;
            this.ends = ends;
            this.others = others;
            this.trunks = trunks;
            this.added = added;
            var terrain = preview;
            lattice = terrain == null ? null : terrain.lattice;
        }

        private int estimate(int x, int z) { return lattice == null ? ground.estimate(x, z) : lattice.column(x, z); }

        @Override
        public int height(int x, int z) { return Math.max(Column.top(estimate(x, z)), floor); }

        @Override
        public boolean cachesWaterline() { return lattice != null; }

        @Override
        public boolean wet(int x, int z) { return lattice == null ? ground.wet(x, z) : lattice.wet(x, z); }

        @Override
        public int column(int x, int z) {
            int value = estimate(x, z);
            return Column.pack(Math.max(Column.top(value), floor), Column.wet(value));
        }

        @Override
        public boolean sea(int x, int z) { return lattice == null ? places.ocean(x, sea, z) : lattice.sea(x, z); }

        @Override
        public boolean shaped() { return landforms != null; }

        @Override
        public int barred(int x, int z) {
            return landforms == null || clear(x, z) ? 0 : landforms.weight(x, z, GREAT_FALL, SMALL_FALL);
        }

        // The last blocks of a road belong to the place it leads to.
        private boolean clear(int x, int z) {
            var p = new Point(x, z);
            return p.gridStepsTo(from) <= 12 || p.gridStepsTo(to) <= 12;
        }

        @Override
        public int occupied(int x, int z, int y) {
            if (landforms != null && !clear(x, z) && landforms.blocks(x, z, true)) return GREAT_FALL;
            var p = new Point(x, z);
            for (Point village : others)
                if (p.gridStepsTo(village) <= 56) return NEAR_BUILDINGS;
            int free = careful ? 10 : 24, margin = careful ? 5 : 3;
            if (p.gridStepsTo(from) <= free || p.gridStepsTo(to) <= free) return 0;
            // A road can follow existing streets through the village. Only the buildings limit its path.
            for (var layout : ends)
                for (var parcel : layout.parcels())
                    if (!parcel.street() && parcel.intersects(x - margin, z - margin, x + margin, z + margin)
                            && y + 8 >= parcel.bottom() && y - 3 <= parcel.top())
                        return NEAR_BUILDINGS;
            return 0;
        }

        @Override
        public boolean careful() { return careful; }

        @Override
        public boolean winding() { return winding; }

        @Override
        public boolean softBends() { return softBends && !added; }

        // Favour shorter links for additions that must fit between existing roads.
        @Override
        public boolean scenic(long salt, int width) {
            return scenic && !added && roll(salt ^ 0x7363656eL, width, 11, 100) < (width >= 5 ? 30 : 50);
        }

        @Override
        public Point lead(Point end) {
            var exit = end.equals(from) ? exitA : end.equals(to) ? exitB : null;
            return exit == null ? end : LinkPlanner.this.lead(exit);
        }

        @Override
        public int meet(int x, int z) {
            var p = new Point(x, z);
            for (Route r : trunks) {
                int t = r.along(p);
                if (!r.contains(t) || r.fromEnd(t) < 16 || !r.passes(p, 2)) continue;
                var lane = network.survey(r);
                // Never on a bridge or its approach.
                boolean clear = true;
                for (int d = -12; d <= 12 && clear; d += 4)
                    clear = !lane.raised(t + d);
                // Keep the dirt at a junction off stone approaches, culverts and paved crossroads.
                for (int d = -8; d <= 8 && clear && added; d++)
                    clear = lane.quality(t + d) < (DRESSED_STONE - 1) * FADE;
                if (clear) return lane.grade(t);
            }
            return RoutePlanner.UNKNOWN;
        }
    }
}
