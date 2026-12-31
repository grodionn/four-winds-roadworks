package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.route.RouteSearch;

/** Inclusive block coordinates used to find roads that can enter a tile or a smaller patch of ground. */
record RoadArea(int minX, int minZ, int maxX, int maxZ) {
    static final int TILE = 256;
    static final int MARGIN = 32;
    static final int TILE_RADIUS = TILE / 2 + MARGIN;

    static int tileAt(int block) {
        return Math.floorDiv(block, TILE);
    }

    static RoadArea tile(int tileX, int tileZ) {
        int x = tileX * TILE;
        int z = tileZ * TILE;
        return new RoadArea(x, z, x + TILE - 1, z + TILE - 1);
    }

    // The search for places starts 128 blocks into a tile. The final route filter has always used
    // the average of its inclusive edges. For blocks 0..255 these are 128 and 127 respectively.
    Point surveyCenter() {
        return new Point(minX + TILE / 2, minZ + TILE / 2);
    }

    int centerX() { return (minX + maxX) / 2; }
    int centerZ() { return (minZ + maxZ) / 2; }

    int radius() {
        return Math.max(maxX - minX, maxZ - minZ) / 2 + 1;
    }

    boolean mayContainLink(Point from, Point to, boolean merging) {
        int bends = RouteSearch.wander(Math.sqrt(from.distanceSquared(to)));
        int fork = merging ? RoadForks.REACH : 0;
        return intersects(from, to, bends + MARGIN + fork);
    }

    // A player-drawn line can detour farther than an ordinary link.
    boolean mayContainEdit(Point from, Point to) {
        return intersects(from, to, RouteSearch.DETOUR + TILE);
    }

    boolean mayContainPath(PlanEdits.Edit path) {
        Point previous = path.at();
        for (Point point : path.via()) {
            if (mayContainEdit(previous, point)) return true;
            previous = point;
        }
        return mayContainEdit(previous, path.to());
    }

    boolean intersects(Point from, Point to, int margin) {
        return Math.max(from.x(), to.x()) + margin >= minX && Math.min(from.x(), to.x()) - margin <= maxX
                && Math.max(from.z(), to.z()) + margin >= minZ && Math.min(from.z(), to.z()) - margin <= maxZ;
    }

    boolean contains(Point point) {
        return point.x() >= minX && point.x() <= maxX && point.z() >= minZ && point.z() <= maxZ;
    }

    static RoadArea corridor(Point from, Point to, int margin) {
        return new RoadArea(Math.min(from.x(), to.x()) - margin, Math.min(from.z(), to.z()) - margin,
                Math.max(from.x(), to.x()) + margin, Math.max(from.z(), to.z()) + margin);
    }
}
