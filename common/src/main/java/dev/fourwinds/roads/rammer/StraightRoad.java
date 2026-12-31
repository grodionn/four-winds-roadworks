package dev.fourwinds.roads.rammer;

/**
 * A rammer's fixed bearing. A diagonal has two transverse rows per diagonal block,
 * with alternating parity, so each column belongs to exactly one row.
 * Heights are the top of the road in half blocks. This class never edits the world.
 */
final class StraightRoad {
    private static final int[] EAST = {0, -1, -1, -1, 0, 1, 1, 1};
    private static final int[] SOUTH = {1, 1, 0, -1, -1, -1, 0, 1};
    // A cardinal row advances one block. On a diagonal, two rows cover the diagonal of one square.
    private final int x0, z0, dx, dz, norm;
    private final double x, z, scale;
    final int left, right, span;

    StraightRoad(double x, double z, float yaw, int width) {
        this.x = x;
        this.z = z;
        x0 = (int)Math.floor(x);
        z0 = (int)Math.floor(z);
        int bearing = Math.floorMod(Math.round(yaw / 45f), 8);
        dx = EAST[bearing];
        dz = SOUTH[bearing];
        norm = dx * dx + dz * dz;
        scale = Math.sqrt(norm);
        int lanes = (int)Math.round(width * scale);
        // Round around the player's actual position within the block, including at negative coordinates.
        double offset = (z - z0 - 0.5) * dx - (x - x0 - 0.5) * dz;
        left = (int)Math.round(offset - (lanes - 1) / 2.0);
        right = left + lanes - 1;
        span = (int)Math.round(24 * scale);
    }

    // Odd rows along a diagonal fall between the cells of even rows. Alternate the first side.
    int first(int row) { return left + Math.floorMod(row - left, norm); }
    int stride() { return norm; }
    int x(int row, int side) { return x0 + (row * dx - side * dz) / norm; }
    int z(int row, int side) { return z0 + (row * dz + side * dx) / norm; }

    int reach(double px, double pz, double lead) {
        return (int)Math.floor((px - x) * dx + (pz - z) * dz + lead * scale);
    }

    boolean inside(double px, double pz) {
        double side = (pz - z0 - 0.5) * dx - (px - x0 - 0.5) * dz;
        return side >= left - 0.5 && side <= right + 0.5;
    }

    @FunctionalInterface
    interface Ground { double height(int x, int z, double near); }

    @FunctionalInterface
    interface Paved { boolean at(int x, int z, int height); }

    int[] survey(int start, int height, double slope, int cut, int fill, Ground ground) {
        return survey(start, height, slope, cut, fill, ground, (x, z, y) -> false);
    }

    /**
     * Stop at unloaded ground or an existing road. Match that road's height and start the next survey beyond it
     * so terrain on the far side can't distort the junction.
     */
    int[] survey(int start, int height, double slope, int cut, int fill, Ground ground, Paved paved) {
        int[] raw = new int[span + 1];
        raw[0] = height;
        int count = 0, entry = -1, exit = -1;
        for (int i = 1; i <= span; i++) {
            int row = start + i;
            int centre = norm == 1 || row % 2 == 0 ? 0 : (left + right < 0 ? -1 : 1);
            int x = x(row, centre), z = z(row, centre);
            double sample = ground.height(x, z, raw[count]);
            if (Double.isNaN(sample)) break;
            // A cliff beyond the tool's reach is not a destination. Otherwise a distant wall can
            // make a perfectly flat approach climb into the air well before the wall is reached.
            if (sample - raw[count] > 2 * cut || raw[count] - sample > 2 * fill) break;
            int here = (int)Math.round(sample);
            if (paved.at(x, z, here)) {
                if (entry < 0) entry = i;
                exit = i;
            } else if (entry >= 0) break;
            raw[++count] = here;
        }
        if (count == 0) return new int[]{height};
        double step = slope / scale;
        if (entry < 0) return RammerHeights.fit(RammerHeights.grade(raw, count, step, cut, fill, false), raw, step, cut, fill);

        // The corners of a wide road reach the other road before its centre line does, and leave it later.
        int corner = (right - left) / 2;
        int meet = Math.max(1, entry - corner), last = Math.min(span, exit + corner);
        int[] levels = new int[last + 1];
        int[] approach = raw.clone();
        approach[meet] = raw[entry];
        int[] plan = RammerHeights.fit(RammerHeights.grade(approach, meet, step, cut, fill, true), approach, step, cut, fill);
        System.arraycopy(plan, 0, levels, 0, meet + 1);
        double y = levels[meet];
        for (int i = meet + 1; i <= last; i++) {
            double to = raw[Math.max(entry, Math.min(exit, i))];
            y += Math.max(-2 * step, Math.min(2 * step, to - y));
            levels[i] = (int)Math.round(y);
        }
        return levels;
    }
}
