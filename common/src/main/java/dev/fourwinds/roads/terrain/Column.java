package dev.fourwinds.roads.terrain;

import java.util.function.IntPredicate;

/** Ground before decoration. A single number stores both height and water for each map cell. */
public final class Column {
    private static final int SAMPLE_STEP = 64;

    // A water-only probe can prove dry land without finding the exact height.
    // This even number is outside the range of packed Minecraft heights.
    public static final short DRY_ONLY = Short.MIN_VALUE + 2;

    private Column() {}

    // At Y=62, dry ground is 124 and water is 125. Only the low bit differs.
    public static int pack(int top, boolean wet) {
        return top * 2 + (wet ? 1 : 0);
    }

    public static int top(int column) {
        // Right shift rounds down, so even a wet block at Y=-1 decodes to -1.
        return column >> 1;
    }

    public static boolean wet(int column) {
        return (column & 1) != 0;
    }

    /** Keep all 32 bits of each coordinate, including the sign when x or z is negative. */
    public static long key(int x, int z) {
        return ((long) x << 32) | Integer.toUnsignedLong(z);
    }

    /**
     * Use the same 64-block grid as the full survey. A different sampling height could hit a cave instead of
     * the ground above it, even for a water check.
     */
    public static int surface(int bottom, int top, int sea, boolean waterOnly, IntPredicate solid) {
        int waterY = sea - 1;
        int high = top;
        if (waterOnly) {
            // In a normal overworld this visits 63, 127, 191, 255. Stop on the first dry sample.
            int steps = (top - Math.max(bottom, waterY)) / SAMPLE_STEP;
            if (steps > 0) {
                high = top - steps * SAMPLE_STEP;
                for (int y = high; y < top; y += SAMPLE_STEP) {
                    if (solid.test(y)) return DRY_ONLY;
                }
            }
        }
        if (solid.test(top)) return pack(top, false);

        boolean emptyFloor = false;
        while (high > bottom) {
            int low = Math.max(bottom, high - SAMPLE_STEP);
            // If only the shoreline could still be dry, test it once. Without a solid floor
            // we must keep looking in case the generator has no solid samples at all.
            boolean shoreline = high == sea && low < waterY;
            boolean flooded = shoreline && !solid.test(waterY);
            if (flooded) {
                if (solid.test(bottom)) return pack(waterY, true);
                emptyFloor = true;
            }

            if ((low == bottom && emptyFloor) || !solid.test(low)) {
                high = low;
                continue;
            }
            if (flooded) return pack(waterY, true);
            return refine(low, high, waterY, shoreline, waterOnly, solid);
        }
        return Integer.MIN_VALUE;
    }

    // low is solid and high is empty. Even a known dry shoreline can have a cave below it.
    private static int refine(int low, int high, int waterY, boolean shoreline, boolean waterOnly,
                              IntPredicate solid) {
        while (high - low > 1) {
            if (waterOnly && low >= waterY) return DRY_ONLY;
            if (high <= waterY) return pack(waterY, true);
            int middle = low + (high - low) / 2;
            boolean knownShore = shoreline && middle == waterY;
            if (knownShore || solid.test(middle)) low = middle;
            else high = middle;
        }
        return pack(low, false);
    }
}
