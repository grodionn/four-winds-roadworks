package dev.fourwinds.roads.roadside;

import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * Keep the crown within two blocks of the trunk so the avenue planner can fit the entire tree in one chunk.
 */
final class RoadsideTrees {
    /**
     * Offsets start at ground level under the trunk. A distance of zero marks the trunk. For leaves, use the
     * distance to the trunk.
     */
    interface Block {
        void at(int dx, int dy, int dz, int distance);
    }

    private RoadsideTrees() {}

    static int height(RoadsideFlora.Wood wood, boolean young, int pick) {
        if (young) return 3 + pick % 2;
        return switch (wood) {
            case SPRUCE -> 6 + pick % 3;
            case BIRCH -> 6 + pick % 2;
            default -> 5 + pick % 2;
        };
    }

    static void grow(RoadsideFlora.Wood wood, boolean young, int height, long salt, Block out) {
        for (int y = 1; y <= height; y++)
            out.at(0, y, 0, 0);
        int top = height;
        switch (wood) {
            case SPRUCE -> {
                out.at(0, top + 1, 0, 1);
                ring(out, top, 1, true, salt);
                int lowest = Math.max(3, young ? top - 2 : 2);
                for (int y = top - 1; y >= lowest; y--)
                    ring(out, y, young || (top - y) % 2 == 1 ? 1 : 2, false, salt);
            }
            case ACACIA -> {
                if (young) {
                    ring(out, top, 1, false, salt);
                    out.at(0, top + 1, 0, 1);
                    return;
                }
                ring(out, top, 2, false, salt);
                ring(out, top + 1, 1, true, salt, 1);
            }
            default -> {
                if (young) {
                    ring(out, top - 1, 1, false, salt);
                    ring(out, top, 1, true, salt);
                    out.at(0, top + 1, 0, 1);
                    return;
                }
                ring(out, top - 2, 2, false, salt);
                ring(out, top - 1, 2, false, salt);
                ring(out, top, 1, false, salt);
                out.at(0, top + 1, 0, 1);
                ring(out, top + 1, 1, true, salt, 1);
            }
        }
    }

    private static void ring(Block out, int y, int reach, boolean cross, long salt) {
        ring(out, y, reach, cross, salt, 0);
    }

    // Include the height above the last log when calculating leaf distance in the top layers.
    private static void ring(Block out, int y, int reach, boolean cross, long salt, int lift) {
        for (int dx = -reach; dx <= reach; dx++)
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx == 0 && dz == 0) continue;
                int ax = Math.abs(dx), az = Math.abs(dz);
                if (cross && ax + az > 1) continue;
                if (reach == 2 && ax == 2 && az == 2) continue;
                boolean edge = reach == 2 ? ax + az == 3 : ax + az == 2;
                if (edge && roll(salt, dx * 7 + dz, y, 100) < 40) continue;
                out.at(dx, y, dz, ax + az + lift);
            }
    }
}
