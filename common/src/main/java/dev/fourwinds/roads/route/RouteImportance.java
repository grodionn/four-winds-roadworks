package dev.fourwinds.roads.route;

import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.structure.RoadSites;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * Classify the entire link from its tier and endpoints. The order also breaks ties between competing inn sites
 * in {@link RoadSites}.
 */
public enum RouteImportance {
    MAIN,
    ORDINARY,
    MINOR,
    ANCIENT;

    // Keep this cell size in sync with Places.MACRO.
    static final int GRID = 640;
    public static final int IMPERIAL_SHARE = 22;
    private static final long IMPERIAL_ROWS = 0x1e7a11ab0c0ffeeL, IMPERIAL_COLUMNS = 0x2c01dd5eedL;

    public static RouteImportance of(RouteChain road) {
        var head = road.head().kind();
        var tail = road.tail().kind();
        if (head == Route.End.RUIN || tail == Route.End.RUIN) return ANCIENT;
        for (var leg : road.legsInOrder())
            if (leg.first().kind() == Route.End.RUIN || leg.last().kind() == Route.End.RUIN) return ANCIENT;
        if (road.tier() == Route.Tier.TRACK || !settlement(head) || !settlement(tail)) return MINOR;
        if (road.tier() == Route.Tier.TRUNK || head == Route.End.VILLAGE && tail == Route.End.VILLAGE) return MAIN;
        return ORDINARY;
    }

    // A road can end on a trunk road (TEE) instead of at the crossroads it was planned to.
    private static boolean settlement(Route.End end) {
        return end == Route.End.VILLAGE || end == Route.End.WAYPOINT || end == Route.End.TEE;
    }

    /** Roll once per grid row or column so an imperial highway continues through successive crossroads. */
    public static boolean imperial(long seed, RouteChain road) {
        return imperial(seed, road, IMPERIAL_SHARE);
    }

    public static boolean imperial(long seed, RouteChain road, int share) {
        if (road.tier() != Route.Tier.TRUNK || of(road) != MAIN) return false;
        var a = road.head().target();
        var b = road.tail().target();
        int dx = Math.abs(b.x() - a.x()), dz = Math.abs(b.z() - a.z());
        if (dx >= dz) {
            int row = Math.floorDiv(a.z(), GRID);
            return row == Math.floorDiv(b.z(), GRID) && roll(seed ^ IMPERIAL_ROWS, row, 0, 100) < share;
        }
        int column = Math.floorDiv(a.x(), GRID);
        return column == Math.floorDiv(b.x(), GRID) && roll(seed ^ IMPERIAL_COLUMNS, 0, column, 100) < share;
    }
}
