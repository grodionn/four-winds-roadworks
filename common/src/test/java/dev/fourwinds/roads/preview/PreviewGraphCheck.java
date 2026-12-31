package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import dev.fourwinds.roads.network.SettlementLinks;
import dev.fourwinds.roads.network.VillageLinks;
import java.util.List;

/** A missing blocker on a survey boundary must never invent a road. */
final class PreviewGraphCheck {
    private static Hub site(long key, int x, int z) {
        return new Hub(key, key == 2 ? Kind.WAYPOINT : Kind.VILLAGE, new Point(x, z), "", null, null);
    }

    private static void villageConnections() {
        Hub west = site(1, 0, 0), fork = site(2, 100, 0), east = site(3, 250, 0), hill = site(4, 220, 50);
        var second = new Hub(5, Kind.WAYPOINT, new Point(175, 0), "", null, null);
        var near = java.util.Map.of(west, List.of(fork, hill, east), fork, List.of(west, second),
                second, List.of(fork, east));
        var reached = VillageLinks.choose(west, near::get, (a, b) -> a != west || b == fork, b -> {
            throw new AssertionError("there is already a road via two crossroads");
        });
        assert reached.isEmpty();

        // The first junction has a road back to the start. That alone does not connect two villages.
        var tried = new java.util.ArrayList<Hub>();
        var rescue = VillageLinks.choose(west, near::get, (a, b) -> a == west && b == fork, b -> {
            tried.add(b);
            return b != hill;
        });
        assert tried.equals(List.of(hill, east));
        assert rescue.orElseThrow().equals(east);
        assert VillageLinks.choose(west, near::get, (a, b) -> a == west && b == east, b -> true).isEmpty();
        assert VillageLinks.choose(west, near::get, (a, b) -> false, b -> false).isEmpty();
    }

    private static void settlementBetweenTwoEnds() {
        var dense = new SettlementLinks(100, 0);
        var sparse = new SettlementLinks(0, 0);
        assert dense.trackReach == 560 && sparse.trackReach == 860;
        Hub west = site(1, -10, 0);
        Hub east = site(2, 10, 0);
        assert dense.reachSquared(west, site(3, 10, 0)) == 900L * 900;
        assert sparse.reachSquared(west, site(3, 10, 0)) == 1500L * 1500;
        assert sparse.reachSquared(west, east) == 900L * 900;
        assert sparse.withinMaxReach(west, site(8, 1490, 0));
        assert !sparse.withinMaxReach(west, site(9, 1491, 0));
        long spanSquared = west.center().distanceSquared(east.center());

        // A place on the line blocks the direct road even at maximum density.
        Hub onRoad = site(3, 0, 0);
        assert SettlementLinks.blocks(west, east, onRoad, 100, spanSquared);
        // 12 blocks off the line, the third place matters only on sparser maps.
        Hub offRoad = site(4, 0, 12);
        assert SettlementLinks.blocks(west, east, offRoad, 0, spanSquared);
        assert SettlementLinks.blocks(east, west, offRoad, 50, spanSquared);
        assert !SettlementLinks.blocks(west, east, offRoad, 100, spanSquared);

        // The distance to the west end is exactly 20. A tie leaves the link open.
        Hub tie = site(5, 2, 16);
        assert !SettlementLinks.blocks(west, east, tie, 0, spanSquared);
        assert SettlementLinks.blocks(west, east, site(6, 2, 15), 0, spanSquared);

        Hub negative = site(7, -13, -1);
        assert SettlementLinks.midpoint(negative, west).equals(new Point(-11, 0));
        assert SettlementLinks.searchRadius(spanSquared) == 20;
    }

    static void check() {
        settlementBetweenTwoEnds();
        villageConnections();
        var graph = new PreviewGraph();
        var old = graph.new Window();
        var next = graph.new Window();
        Hub a = site(1, -110, 200), b = site(2, -90, 200), c = site(3, -100, 201);
        var center = new Point(-100, 200);
        old.offer(center, 100, List.of(a, b), 0);
        assert graph.next() == null;
        graph.enable();
        old.offer(center, 11, List.of(a, b), 0);
        var partial = graph.next();
        assert java.util.Arrays.equals(partial.positions(), new int[]{-10, 0, 10, 0});
        partial.publish(new int[]{-1, 1, 1, -1}, true);
        assert old.linked(a, b, 400) == null;
        old.offer(center, 11, List.of(a, b, c), 0);
        var blocked = graph.next();
        blocked.publish(new int[]{-1, 0, 1, 0, -1, 1, 1, 1, -1}, true);
        assert Boolean.FALSE.equals(old.linked(a, b, 400));
        assert next.linked(a, b, 400) == null;
        assert old.linked(site(1, -109, 200), b, 361) == null;

        next.offer(center, 100, List.of(a, b), 100);
        graph.next().publish(new int[]{-1, 1, 1, -1}, true);
        assert Boolean.TRUE.equals(next.linked(b, a, 400));
        var boundary = site(4, -100, 210);
        assert SettlementLinks.blocks(a, b, boundary, 0, 400);
        assert !SettlementLinks.blocks(a, b, boundary, 100, 400);
        var ties = graph.new Window();
        ties.offer(center, 100, List.of(a, b, boundary), 100);
        graph.next().publish(new int[]{-1, -1, 1, -1, -1, 1, 1, 1, -1}, true);
        assert ties.linked(a, b, 400) == null;
        ties.offer(center, 100, List.of(a, b), 0);
        boolean rejected = false;
        try {
            graph.next().publish(new int[]{-1, 0, 0, -1}, true);
        } catch (IllegalStateException expected) {
            rejected = true;
        }
        assert rejected && ties.linked(a, b, 400) == null;

        old.offer(center, 100, List.of(a, b, a), 0);
        assert graph.next() == null;
        graph.close();
        assert old.linked(a, b, 400) == null && next.linked(a, b, 400) == null;
    }
}
