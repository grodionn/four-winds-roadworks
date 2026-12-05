package dev.fourwinds.roads;

import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * How much traffic a road carries, and so how well it is kept. Worked out per road ({@link RouteChain}) from its tier,
 * the kinds of its two real ends and seeded rolls on their positions. Nothing here depends on which links were planned
 * before, so every leg of a road, in every chunk, in every exploration order, gets the same answer.
 *
 * <p>Plain Java.
 */
enum RouteImportance {
    /** Trunk roads, and any road from one village to another. */
    MAIN,
    /** Lanes between a village and a crossroads, and everything else between two settlements. */
    ORDINARY,
    /** Tracks to landmarks and pixie villages: anything whose end is not a village or crossroads. */
    MINOR,
    /** A forgotten road: one end lies at ruins ({@link Route.End#RUIN}). Overgrown, broken, sunken paving. */
    ANCIENT;

    /** The crossroads grid: one crossroads in every square of this many blocks ({@code Places.MACRO}). */
    static final int GRID=640;
    /** Percent of the grid's rows, and of its columns, that carry an imperial highway. */
    static final int IMPERIAL_SHARE=22;
    private static final long IMPERIAL_ROWS=0x1e7a11ab0c0ffeeL, IMPERIAL_COLUMNS=0x2c01dd5eedL;

    static RouteImportance of(RouteChain road) {
        var head=road.head().kind();
        var tail=road.tail().kind();
        if (head==Route.End.RUIN || tail==Route.End.RUIN) return ANCIENT;
        for (var leg:road.legsInOrder())
            if (leg.first().kind()==Route.End.RUIN || leg.last().kind()==Route.End.RUIN) return ANCIENT;
        if (road.tier()==Route.Tier.TRACK || !settlement(head) || !settlement(tail)) return MINOR;
        if (road.tier()==Route.Tier.TRUNK || head==Route.End.VILLAGE && tail==Route.End.VILLAGE) return MAIN;
        return ORDINARY;
    }

    // A road can end on a trunk road (TEE) instead of at the crossroads it was planned to.
    private static boolean settlement(Route.End end) {
        return end==Route.End.VILLAGE || end==Route.End.WAYPOINT || end==Route.End.TEE;
    }

    /**
     * True for an imperial highway: a trunk road that runs along one row (east-west) or one column (north-south) of
     * the crossroads grid, when the seed has chosen that row or column. Every trunk road along a chosen row is
     * imperial, so the highway runs on through crossroads after crossroads. Decided from the positions of the places
     * at the two ends alone.
     */
    static boolean imperial(long seed,RouteChain road) {
        if (road.tier()!=Route.Tier.TRUNK || of(road)!=MAIN) return false;
        var a=road.head().target();
        var b=road.tail().target();
        int dx=Math.abs(b.x()-a.x()),dz=Math.abs(b.z()-a.z());
        if (dx>=dz) {
            int row=Math.floorDiv(a.z(),GRID);
            return row==Math.floorDiv(b.z(),GRID) && roll(seed^IMPERIAL_ROWS,row,0,100)<IMPERIAL_SHARE;
        }
        int column=Math.floorDiv(a.x(),GRID);
        return column==Math.floorDiv(b.x(),GRID) && roll(seed^IMPERIAL_COLUMNS,0,column,100)<IMPERIAL_SHARE;
    }
}
