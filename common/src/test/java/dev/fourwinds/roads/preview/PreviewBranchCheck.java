package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.network.PlanEdits;
import dev.fourwinds.roads.network.Route;
import java.util.Arrays;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.Point;

public final class PreviewBranchCheck {
    private static Route straight(int id, int z, int length, boolean east) {
        int[] c = new int[length + 1];
        Arrays.fill(c, z);
        Point a = east ? new Point(0, z) : new Point(z, 0), b = east ? new Point(length, z) : new Point(z, length);
        return new Route(id, Route.Tier.LANE, east, 0, c, new int[]{0, length}, new int[]{70, 70},
                new Route.Terminal(Route.End.WAYPOINT, a, 70, a, "a"),
                new Route.Terminal(Route.End.WAYPOINT, b, 70, b, "b"));
    }

    public static void check() {
        var p = new Point(0, 12);
        var q = new Point(240, 12);
        var path = List.of(straight(1, 12, 240, true));
        var road = straight(2, 0, 240, true);
        var parallel = List.of(road);
        // A tie is resolved by travel order, including a candidate exactly on the margin.
        var along = straight(80, 18, 240, true);
        var across = straight(81, 22, 260, false);
        var outside = straight(82, 19, 240, true);
        var candidates = List.of(outside, across, along, road);
        assert path.get(0).nearby(candidates, 6).equals(List.of(across, along));
        assert path.get(0).nearby(candidates, 18).equals(candidates);
        assert road.nearby(candidates, 18).equals(List.of(across, along, road));
        var span = PreviewBranch.find(p, q, path, parallel);
        assert span != null && span.saved() >= 160 && span.enter().z() == 0 && span.leave().z() == 0;
        var reverse = PreviewBranch.find(q, p, path, parallel);
        assert reverse.enter().equals(span.leave()) && reverse.leave().equals(span.enter());
        assert PreviewBranch.find(p, q, path, List.of(straight(3, 112, 240, false))) == null;
        assert PreviewBranch.find(p, q, path, List.of(straight(4, 50, 240, true))) == null;
        assert PreviewBranch.find(p, q, path, List.of(straight(5, 7, 42, true))) == null;
        var edit = new PlanEdits.Edit(PlanEdits.Type.PATH, p, q, null, 0, Route.Tier.TRACK);
        var pieces = PreviewBranch.connectors(edit, span);
        assert pieces.size() == 2 && pieces.get(0).toRoad() && pieces.get(1).atRoad();
        assert pieces.get(0).at().equals(p) && pieces.get(1).to().equals(q);
        for (var piece : pieces)
            assert piece.equals(PlanEdits.parse(piece.text()));
    }
}
