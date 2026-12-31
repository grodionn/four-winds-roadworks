package dev.fourwinds.roads.network;

import dev.fourwinds.roads.route.PlannedLeg;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteLine;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.travel.ForkSigns;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Two roads approaching the same junction can share their final stretch. The branch must retain its original
 * blocks up to the fork and join the trunk on dry land.
 */
public final class RoadForkCheck {
    private RoadForkCheck() {}

    private static final Point CROSSROADS = new Point(0, 0), WEST = new Point(-800, -100),
            VILLAGE = new Point(-700, 200);
    private static final RoadForks.Site DRY = (p, y) -> true;

    public static void check() {
        signposts();
        oneBridge();
        for (int distance = 170; distance <= 245; distance++) {
            var end = new Point(-distance, 0);
            var chain = road(50, Route.Tier.LANE, place(Route.End.WAYPOINT, CROSSROADS), place(Route.End.VILLAGE, end),
                    CROSSROADS, end).get(0).chain();
            // At even lengths the centre belongs to neither half.
            for (boolean head : new boolean[]{false, true}) {
                var a = head ? CROSSROADS : end;
                var b = head ? end : CROSSROADS;
                assert RoadForks.canFork(chain, head, a, b, false, false) == (distance >= 239);
                assert RoadForks.canFork(chain, head, a, b, false, true);
                assert RoadForks.canShare(chain, head, a, b, false) == (distance >= 239);
                assert RoadForks.canShare(chain, head, a, b, true) == (distance >= 175);
            }
        }
        // For the last 300 blocks the village road runs 12 blocks from the trunk.
        var trunk = new RoadForks.Line(
                road(100, Route.Tier.TRUNK, place(Route.End.WAYPOINT, CROSSROADS), place(Route.End.WAYPOINT, WEST),
                        CROSSROADS, WEST).get(0).chain());
        var lane = road(200, Route.Tier.LANE, place(Route.End.VILLAGE, VILLAGE), place(Route.End.WAYPOINT, CROSSROADS),
                VILLAGE, new Point(-360, -33), new Point(-60, 4), CROSSROADS);
        var line = new RoadForks.Line(lane.get(0).chain());
        assert RoadForks.canShare(line.chain, false, CROSSROADS, VILLAGE, false);
        var fork = RoadForks.branch(line, false, CROSSROADS, VILLAGE, trunk, WEST, level(-1), DRY, false);
        assert fork != null
                : "a road running beside the trunk road into the crossroads does not fork: " + RoadForks.WHY.get();
        assert !fork.atHead();
        assert trunk.chain.index(fork.onto()) >= 0 : "the fork does not end on the trunk road";
        assert fork.junction().gridStepsTo(CROSSROADS) >= RoadForks.CLEAR_OF_PLACE : "the fork is in the crossroads";
        // Fork where the roads first start running together.
        assert line.points[fork.keep()].x() < -250 : "the road forks late, at " + line.points[fork.keep()].x();
        assert fork.branch().size() <= RoadForks.REACH : "the branch is " + fork.branch().size() + " blocks long";
        checkBounds(line, fork);
        var again = RoadForks.branch(new RoadForks.Line(lane.get(0).chain()), false, CROSSROADS, VILLAGE, trunk, WEST,
                level(-1), DRY, false);
        assert again != null && again.keep() == fork.keep() && again.junction().equals(fork.junction())
                && again.branch().equals(fork.branch())
                : "the fork is not always the same";

        var built = RoadForks.assemble(line, null, fork, 7);
        var road = built.get(0).chain();
        assert road.head().equals(lane.get(0).chain().head()) : "the village end moved";
        assert road.tail().kind() == Route.End.TEE && road.tail().point().equals(fork.junction())
                : "the road does not end on the trunk road";
        assert road.tail().target().equals(CROSSROADS) : "the signpost at the fork no longer names the crossroads";
        var kept = new RoadForks.Line(road);
        for (int i = 0; i <= fork.keep(); i++)
            assert kept.points[i].equals(line.points[i]) && kept.elevation(i) == line.elevation(i)
                    : "the road moved before the fork, at " + i;
        assert kept.size() == fork.keep() + fork.branch().size() : "the branch is not joined to the road";
        for (int i = 1; i < kept.size(); i++) {
            Point a = kept.points[i - 1], b = kept.points[i];
            assert Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1 : "the forked road has a gap at " + i;
        }
        for (Route leg : built)
            assert leg.length() >= 2;

        // A bridge on the trunk road where the fork would land: the fork lands clear of it, or not at all.
        int bridge = fork.junction().x();
        var bridged = RoadForks.branch(line, false, CROSSROADS, VILLAGE, trunk, WEST, level(bridge), DRY, false);
        assert bridged == null || Math.abs(bridged.junction().x() - bridge) > 12 : "the fork lands on the bridge";

        assert RoadForks.branch(line, false, CROSSROADS, VILLAGE, trunk, WEST, level(-1), (p, y) -> false,
                false) == null : "a branch across water";

        // A perpendicular approach only touches the trunk at the junction. Leave it intact.
        var north = road(300, Route.Tier.LANE, place(Route.End.VILLAGE, new Point(-100, -700)),
                place(Route.End.WAYPOINT, CROSSROADS),
                new Point(-100, -700), CROSSROADS);
        assert RoadForks.branch(new RoadForks.Line(north.get(0).chain()), false, CROSSROADS, new Point(-100, -700),
                trunk, WEST, level(-1), DRY, false) == null
                : "a road that does not share the trunk road's way forks";

        // A landmark can't host a fork, so its track may join the trunk even on the far half. Check both search
        // rules against the same geometry.
        var landmark = new Point(-560, -80);
        var track = road(500, Route.Tier.TRACK, place(Route.End.LANDMARK, landmark),
                place(Route.End.WAYPOINT, CROSSROADS),
                landmark, new Point(-500, -50), new Point(-250, -19), new Point(-150, 60), CROSSROADS);
        var trackLine = new RoadForks.Line(track.get(0).chain());
        assert RoadForks.branch(trackLine, false, CROSSROADS, landmark, trunk, WEST, level(-1), DRY, false) == null
                : "a road forks on the half away from its place";
        var far = RoadForks.branch(trackLine, false, CROSSROADS, landmark, trunk, WEST, level(-1), DRY, true);
        assert far != null : "a track beside the trunk road on its far half does not fork: " + RoadForks.WHY.get();
        assert trunk.chain.index(far.onto()) >= 0 && far.junction().x() < -250
                : "the track's fork is not out on the trunk road";
        assert far.junction().x() > -400 : "the track's fork lands on the trunk road's far half";
        checkBounds(trackLine, far);

        // A hairpin, a narrow island and a second crossing inside CLEAR_OF_PLACE.
        for (int offset : new int[]{2, 6, -7}) {
            var stem = new RoadForks.Line(road(510, Route.Tier.TRUNK, place(Route.End.WAYPOINT, CROSSROADS),
                    place(Route.End.WAYPOINT, WEST), CROSSROADS, new Point(-200, 0), WEST).get(0).chain());
            var points = List.of(CROSSROADS, new Point(-19, offset), new Point(-41, offset == 2 ? 0 : -2),
                    new Point(-70, 29), VILLAGE);
            var minor = new RoadForks.Line(road(520, Route.Tier.LANE, place(Route.End.WAYPOINT, CROSSROADS),
                    place(Route.End.VILLAGE, VILLAGE), points.toArray(Point[]::new)).get(0).chain());
            var clean = RoadForks.branch(minor, true, CROSSROADS, VILLAGE, stem, WEST, level(-1), DRY, false);
            assert clean != null && clean.keep() > 41 && clean.junction().x() < -12 : "double junction " + offset;
            var builtOnce = RoadForks.assemble(minor, clean, null, 37).get(0).chain();
            var simplified = new RoadForks.Line(builtOnce);
            for (int k = 7; k < 45; k++)
                assert simplified.points[k].z() > 3 : "fork crossed its host twice";
            assert RoadForks.branch(minor, true, CROSSROADS, VILLAGE, stem, WEST, level(-1), (p, y) -> false,
                    false) == null;
        }

        var carrier = new RoadForks.Line(road(530, Route.Tier.TRUNK, place(Route.End.WAYPOINT, CROSSROADS),
                place(Route.End.WAYPOINT, WEST), CROSSROADS, new Point(-200, 0), WEST).get(0).chain());
        Point end = new Point(-40, 0);
        var returning = new RoadForks.Line(road(531, Route.Tier.LANE, place(Route.End.VILLAGE, VILLAGE),
                place(Route.End.TEE, end), VILLAGE, new Point(-100, 25), new Point(-77, 0), new Point(-56, 5), end)
                .get(0).chain());
        var tee = RoadForks.alongside(returning, List.of(carrier), level(-1), DRY);
        assert tee != null && returning.points[tee.keep()].x() < -77 : "second contact beside T-junction";

        // The branch leaves its own half just before crossing its host. It must trim
        // beyond the contact, not create a second little fork behind the first.
        Point shallow = new Point(-290, 70);
        var approach = new RoadForks.Line(road(537, Route.Tier.LANE, place(Route.End.WAYPOINT, CROSSROADS),
                place(Route.End.VILLAGE, shallow), CROSSROADS, new Point(-136, 8), new Point(-158, -2),
                new Point(-190, 30), shallow).get(0).chain());
        var last = RoadForks.branch(approach, true, CROSSROADS, shallow, carrier, WEST, level(-1), DRY, false);
        assert last != null && last.keep() > 158 : "a fork kept the last contact";
        Point in = new Point(-90, 0), out = new Point(-50, 0);
        var loop = road(541, Route.Tier.LANE, place(Route.End.TEE, in), place(Route.End.TEE, out),
                in, new Point(-72, -12), new Point(-60, -12), out).get(0).chain();
        assert RoadForks.redundant(loop, carrier.chain.legsInOrder());
        assert !RoadForks.redundant(loop, List.of());
        assert !RoadForks.redundant(returning.chain, carrier.chain.legsInOrder());

        // A hand-drawn road should merge at an angle ahead of the first parallel section.
        var added = road(400, Route.Tier.TRACK, place(Route.End.WAYPOINT, new Point(-760, -40)),
                place(Route.End.WAYPOINT, CROSSROADS),
                new Point(-760, -40), new Point(-600, -60), new Point(-200, -13), CROSSROADS);
        var addedLine = new RoadForks.Line(added.get(0).chain());
        var side = RoadForks.alongside(addedLine, List.of(trunk), level(-1), DRY);
        assert side != null : "an added road running beside the trunk road does not end on it";
        assert side.junction().x() > addedLine.points[side.keep()].x()
                : "the added road joins the trunk road backwards";
        checkBounds(addedLine, side);
    }

    private static void villageDirections() {
        var home = place(Route.End.VILLAGE, new Point(0, -100));
        var turn = place(Route.End.WAYPOINT, CROSSROADS);
        var east = place(Route.End.VILLAGE, new Point(100, 100));
        var far = place(Route.End.VILLAGE, new Point(-350, 0));
        var roads = new ArrayList<Route>();
        roads.addAll(road(301, Route.Tier.LANE, home, turn, home.point(), CROSSROADS));
        roads.addAll(road(302, Route.Tier.LANE, turn, far, CROSSROADS, far.point()));
        roads.addAll(road(303, Route.Tier.LANE, turn, east, CROSSROADS, new Point(100, 0), east.point()));
        var exits = ForkSigns.exits(home, roads, level(-1));
        var post = ForkSigns.Post.beside(roads.get(0), new Point(3, -90), home, exits);
        var arms = ForkSigns.arms(exits, roads, level(-1), post, end -> ForkSigns.exits(end, roads, level(-1)));
        assert arms.equals(List.of(new ForkSigns.Arm(east, 0, 290))) : arms;
        assert ForkSigns.arms(exits, roads, level(-1), post, end -> List.of())
                .equals(List.of(new ForkSigns.Arm(turn, 0, 90))) : "named a village beyond a missing road";

        var atTurn = ForkSigns.exits(turn, roads, level(-1));
        var north = ForkSigns.Post.beside(roads.get(0), new Point(3, -10), turn, atTurn);
        var boards = ForkSigns.arms(atTurn, roads, level(-1), north, end -> List.of());
        assert boards.contains(new ForkSigns.Arm(home, 8, 90)) : boards;
        assert boards.contains(new ForkSigns.Arm(east, 12, 210)) : boards;
    }

    private static void signposts() {
        villageDirections();
        var centre = place(Route.End.WAYPOINT, CROSSROADS);
        var join = place(Route.End.TEE, new Point(0, 24));
        var north = place(Route.End.WAYPOINT, new Point(0, -100));
        var south = place(Route.End.VILLAGE, new Point(0, 120));
        var west = place(Route.End.WAYPOINT, new Point(-50, 74));
        var roads = new ArrayList<Route>();
        roads.addAll(road(1010, Route.Tier.TRUNK, south, centre, south.point(), CROSSROADS));
        roads.addAll(road(1020, Route.Tier.LANE, centre, north, CROSSROADS, north.point()));
        roads.addAll(road(1030, Route.Tier.LANE, west, join, west.point(), new Point(-50, 24), join.point()));
        assert ForkSigns.exits(centre, roads, level(-1)).isEmpty() : "two posts at one fork";
        var exits = ForkSigns.exits(join, roads, level(-1));
        var arms = ForkSigns.arms(exits, roads, level(-1));
        assert arms.equals(List.of(new ForkSigns.Arm(south, 0, 96), new ForkSigns.Arm(west, 4, 100),
                new ForkSigns.Arm(north, 8, 124))) : arms;
        java.util.Collections.reverse(roads);
        assert ForkSigns.arms(ForkSigns.exits(join, roads, level(-1)), roads, level(-1)).equals(arms);
        assert ForkSigns.exits(join, roads, level(0)).size() == 1 : "an overpass has turnings";
        assert ForkSigns.exits(centre, roads, level(0)).size() == 2;
        var elevated = new Route.Terminal(Route.End.TEE, join.point(), 80, join.point(), "crossing");
        assert ForkSigns.exits(elevated, roads, level(-1)).stream()
                .noneMatch(e -> e.chain().tier() == Route.Tier.TRUNK);

        // Two separate turns on the same trunk. The first post gives the distance to the second.
        var nextFork = place(Route.End.TEE, new Point(0, 54));
        var east = place(Route.End.WAYPOINT, new Point(100, 54));
        roads.addAll(road(1040, Route.Tier.LANE, nextFork, east, nextFork.point(), east.point()));
        assert ForkSigns.arms(exits, roads, level(-1)).contains(new ForkSigns.Arm(nextFork, 0, 30));
        var back = ForkSigns.exits(nextFork, roads, level(-1));
        assert ForkSigns.arms(back, roads, level(-1)).contains(new ForkSigns.Arm(join, 8, 30));
        assert ForkSigns.arms(exits, roads, level(0)).equals(arms) : "counted a bridge as a fork";

        var southWest = place(Route.End.WAYPOINT, new Point(-100, 100));
        var next = place(Route.End.WAYPOINT, new Point(-15, 120));
        roads.clear();
        roads.addAll(road(1050, Route.Tier.LANE, centre, southWest, CROSSROADS, southWest.point()));
        roads.addAll(road(1060, Route.Tier.LANE, centre, south, CROSSROADS, south.point()));
        roads.addAll(road(1070, Route.Tier.LANE, centre, next, CROSSROADS, next.point()));
        var fan = ForkSigns.arms(ForkSigns.exits(centre, roads, level(-1)), roads, level(-1));
        assert fan.size() == 3 && fan.stream().map(ForkSigns.Arm::bearing).distinct().count() == 3 : fan;
        assert fan.contains(new ForkSigns.Arm(southWest, 2, 141)) : fan;
        var same = place(Route.End.WAYPOINT, new Point(-120, 120));
        roads.addAll(road(1080, Route.Tier.LANE, centre, same, CROSSROADS, same.point()));
        assert ForkSigns.arms(ForkSigns.exits(centre, roads, level(-1)), roads, level(-1)).equals(fan);
    }

    // A tile containing just the new branch must still find its uncut road in the initial search.
    private static void checkBounds(RoadForks.Line line, RoadForks.Fork fork) {
        var leg = line.leg(fork.keep());
        for (Point point : fork.branch())
            assert leg.near(point.x(), point.z(), RoadForks.BRANCH_BOUNDS) : "fork outside the search at " + point;
    }

    // Level test roads at y = 70, split into legs at each corner.
    private static List<Route> road(int id, Route.Tier tier, Route.Terminal head, Route.Terminal tail,
            Point... corners) {
        var blocks = RouteLine.raster(List.of(corners));
        int n = blocks.size(), count = (n - 1 + RoutePlanner.STEP - 1) / RoutePlanner.STEP + 1;
        int[] stations = new int[count], elevations = new int[count];
        for (int i = 0; i < count; i++) {
            stations[i] = Math.min(i * RoutePlanner.STEP, n - 1);
            elevations[i] = 70;
        }
        var plans = PlannedLeg.split(blocks, stations, elevations);
        var chain = new RouteChain(head, tail, tier);
        var out = new ArrayList<Route>();
        for (int i = 0; i < plans.size(); i++) {
            var leg = plans.get(i);
            var in = i == 0 ? head
                    : new Route.Terminal(Route.End.JUNCTION, leg.near(), 70, head.target(), head.label());
            var to = i == plans.size() - 1 ? tail
                    : new Route.Terminal(Route.End.JUNCTION, leg.far(), 70, tail.target(), tail.label());
            var route = new Route(id + i, tier, leg.eastWest(), leg.start(), leg.centers(), leg.stations(),
                    leg.elevations(),
                    leg.reversed() ? to : in, leg.reversed() ? in : to, chain);
            chain.add(route, leg.reversed());
            out.add(route);
        }
        return out;
    }

    private static Route.Terminal place(Route.End kind, Point at) {
        return new Route.Terminal(kind, at, 70, at, kind.name().toLowerCase(Locale.ROOT));
    }

    // The two crossings are 40 blocks apart on a 24-block river. The roads are too far apart to merge by
    // proximity but can still share the bridge.
    private static void oneBridge() {
        var trunk = new RoadForks.Line(
                road(700, Route.Tier.TRUNK, place(Route.End.WAYPOINT, CROSSROADS), place(Route.End.WAYPOINT, WEST),
                        CROSSROADS, WEST).get(0).chain());
        var lane = road(800, Route.Tier.LANE, place(Route.End.VILLAGE, VILLAGE), place(Route.End.WAYPOINT, CROSSROADS),
                VILLAGE, new Point(-300, 30), new Point(-150, 10), CROSSROADS);
        var line = new RoadForks.Line(lane.get(0).chain());
        var river = river(-214, -190, Integer.MIN_VALUE);
        var hosts = List.of(RoadForks.Host.near(trunk, CROSSROADS, WEST));
        var fork = RoadForks.oneBridge(line, false, CROSSROADS, VILLAGE, false, hosts, river, DRY);
        assert fork != null : "two bridges side by side over one river";
        assert !fork.atHead() && line.points[fork.keep()].x() < -214 && fork.junction().x() < -214 - 12
                : "the lane goes over on the wrong bank";
        checkBounds(line, fork);
        for (Point p : fork.branch())
            assert !river.water(p) : "the way to the bridge is in the river";
        var built = RoadForks.assemble(line, null, fork, 9);
        var kept = new RoadForks.Line(built.get(0).chain());
        assert kept.chain.tail().kind() == Route.End.TEE && kept.chain.tail().target().equals(CROSSROADS);
        for (int i = 1; i < kept.size(); i++) {
            Point a = kept.points[i - 1], b = kept.points[i];
            assert Math.abs(a.x() - b.x()) <= 1 && Math.abs(a.z() - b.z()) <= 1 : "the lane has a gap at " + i;
            assert !river.water(b) : "the lane still crosses the river";
        }
        // Reverse travel and allow the branch to stop at the trunk.
        var back = new RoadForks.Line(
                road(900, Route.Tier.LANE, place(Route.End.WAYPOINT, CROSSROADS), place(Route.End.VILLAGE, VILLAGE),
                        CROSSROADS, new Point(-150, 10), new Point(-300, 30), VILLAGE).get(0).chain());
        var out = RoadForks.oneBridge(back, true, CROSSROADS, VILLAGE, false, hosts, river, DRY);
        assert out != null && out.atHead() && back.points[out.keep()].x() < -214 && out.junction().x() < -214 - 12;
        checkBounds(back, out);
        var end = RoadForks.oneBridge(line, false, null, null, false, List.of(new RoadForks.Host(trunk)), river, DRY);
        assert end != null && end.junction().equals(fork.junction());
        // No river, no way along the bank, no bridge on the trunk road, or the crossroads on another bank: nothing changes.
        assert RoadForks.oneBridge(line, false, CROSSROADS, VILLAGE, false, hosts, level(-1), DRY) == null;
        assert RoadForks.oneBridge(line, false, CROSSROADS, VILLAGE, false, hosts, river, (p, y) -> false) == null;
        assert RoadForks.oneBridge(line, false, CROSSROADS, VILLAGE, false, hosts, river(-214, -190, 100), DRY) == null
                : "a bridge that is not there";
        assert RoadForks.oneBridge(line, false, CROSSROADS, VILLAGE, false, List.of(new RoadForks.Host(trunk, 0, 150)),
                river, DRY) == null
                : "the bridge is on a part of the trunk road that is not built";
    }

    // The river spans the given X interval. Only crossings south of z have a bridge.
    private static RoadForks.Lanes river(int west, int east, int z) {
        return new RoadForks.Lanes() {
            @Override
            public boolean water(Point p) { return p.x() >= west && p.x() <= east; }

            @Override
            public boolean raised(Route road, int t) {
                var p = road.point(t, 0);
                return water(p) && p.z() >= z;
            }

            @Override
            public int grade(Route road, int t) { return 70; }

            @Override
            public int quality(Route road, int t) { return 0; }
        };
    }

    // Pass -1 for flat ground without a bridge.
    private static RoadForks.Lanes level(int bridge) {
        return new RoadForks.Lanes() {
            @Override
            public boolean raised(Route road, int t) {
                if (bridge == -1) return false;
                Point p = road.point(t, 0);
                return Math.abs(p.x() - bridge) <= 10;
            }

            @Override
            public int grade(Route road, int t) { return 70; }

            @Override
            public int quality(Route road, int t) { return 0; }
        };
    }
}
