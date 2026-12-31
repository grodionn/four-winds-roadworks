package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.RoadLayout.Point;
import java.util.List;

/** Locates both entrances to an Abridged bridge from its structure pieces. */
public final class BridgeApproach {
    private int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, x1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;

    private int floor = Integer.MAX_VALUE;

    public void include(int minX, int minZ, int maxX, int maxZ, int bottom) {
        // The bridge pieces span 16 blocks inclusive.
        // Smaller pieces anchor the terrain and would shift the centre.
        if (Math.max(maxX - minX, maxZ - minZ) < 15) return;
        floor = Math.min(floor, bottom);
        x0 = Math.min(x0, minX);
        z0 = Math.min(z0, minZ);
        x1 = Math.max(x1, maxX);
        z1 = Math.max(z1, maxZ);
    }

    public boolean empty() { return x0 > x1; }

    // Abridged's entry step is one block above the template base. Its terrain adaptation can
    // lower the bank several blocks below the height the unmodified generator would give here.
    public int threshold() { return floor + 1; }

    public List<Point> ends() {
        int x = x0 + (x1 - x0) / 2, z = z0 + (z1 - z0) / 2;
        return x1 - x0 > z1 - z0 ? List.of(new Point(x0 - 1, z), new Point(x1 + 1, z))
                : List.of(new Point(x, z0 - 1), new Point(x, z1 + 1));
    }
}
