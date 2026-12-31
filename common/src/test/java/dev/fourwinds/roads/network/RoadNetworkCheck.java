package dev.fourwinds.roads.network;

import dev.fourwinds.roads.route.RouteSearch;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

public final class RoadNetworkCheck {
    public static void checkOldPavingRecord() {
        var e = PlanEdits.parse("pave -10 5 to 82 5 via 44 12 as trunk");
        assert e != null && e.type() == PlanEdits.Type.PAVE && e.equals(PlanEdits.parse(e.text()));
    }

    public static void checkRoadTiles() {
        RoadArea area = RoadArea.tile(0, -1);
        assert area.contains(new Point(0, -256)) && area.contains(new Point(255, -1));
        assert !area.contains(new Point(256, -1)) && !area.contains(new Point(0, 0));
        assert RoadArea.tileAt(-1) == -1 && RoadArea.tileAt(-256) == -1 && RoadArea.tileAt(-257) == -2;
        assert area.centerX() == 127 && area.centerZ() == -128;
        assert area.surveyCenter().equals(new Point(128, -128));
        assert area.radius() == 128;

        Point from = new Point(-32, -320);
        Point to = new Point(-32, 16);
        assert !area.intersects(from, to, 31) && area.intersects(to, from, 32);
        assert RoadArea.corridor(from, to, 32).contains(new Point(0, -128));
        assert !RoadArea.corridor(from, to, 31).contains(new Point(0, -128));
        assert area.mayContainEdit(from, to);

        // The straight line misses the tile. Only a fork can reach it.
        int beyond = -(RouteSearch.wander(100) + RoadArea.MARGIN + 1);
        Point north = new Point(beyond, -180);
        Point south = new Point(beyond, -80);
        assert !area.mayContainLink(north, south, false);
        assert area.mayContainLink(north, south, true);

        // Looking only at the two ends would hide the player's bend from the map.
        Point start = new Point(-900, -100);
        Point end = new Point(-900, 100);
        var path = new PlanEdits.Edit(PlanEdits.Type.PATH, start, end, null, 0,
                Route.Tier.LANE, List.of(new Point(10, -100)));
        assert !area.mayContainEdit(start, end);
        assert area.mayContainPath(path);
    }

    // A turn, a gap and two pieces meeting on the same block, west of the origin.
    public static void checkVillageStreets() {
        var streets = new VillageStreets(new ArrayList<>(List.of(new Point(-2, 4), new Point(-3, 4),
                new Point(-2, 3), new Point(-2, 4), new Point(0, 4), new Point(-2, 5))));
        assert streets.rows.size() == 4;
        assert streets.contains(-2, 3) && streets.contains(-2, 5) && streets.contains(-3, 4);
        assert !streets.contains(-1, 4) && !streets.contains(-3, 3);
        assert streets.intersects(-4, 2, -3, 4) && !streets.intersects(1, 1, 3, 8);
        assert !new VillageStreets(new ArrayList<>()).contains(0, 0);
        var fleck = new VillageStreets(new ArrayList<>(List.of(new Point(1, 0), new Point(-1, 0),
                new Point(0, -1), new Point(0, 1))));
        assert fleck.contains(0, 0);
    }

    public static void checkRescue() {
        // Zero through three usable fallbacks, including a failed first attempt.
        var order = List.of(2, 0, 1);
        for (int bits = 0; bits < 8; bits++)
            for (int target = 0; target < order.size(); target++) {
                int mask = bits, first = -1;
                for (int i = 0; i < order.size(); i++)
                    if ((mask & (1 << order.get(i))) != 0 && first < 0) first = i;
                int[] calls = {0};
                boolean chosen = RoadNetwork.firstRescue(order, target, v -> {
                    assert v.equals(order.get(calls[0]));
                    calls[0]++;
                    return (mask & (1 << v)) != 0;
                });
                assert chosen == (first == target);
                assert calls[0] == 1 + (first < 0 ? target : Math.min(target, first));
            }
        var arm = new RoadNetwork.NaturalEnds(Long.MIN_VALUE, false);
        assert !arm.another(arm).multiple();
        var both = arm.another(new RoadNetwork.NaturalEnds(0, false));
        assert both.multiple() && both.another(arm).multiple();
    }
}
