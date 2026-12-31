package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.function.IntBinaryOperator;

/**
 * The terrain common to overlapping editor searches. A hit skips a synchronized survey lookup
 * or a biome query. Shore, occupancy and step costs still depend on the particular search.
 */
public final class PreviewLattice {
    public interface Probe { boolean test(int x, int z); }

    private final IntBinaryOperator columns;
    private final Probe water, ocean;
    // 32 by 32 pages of 256 blocks, allocated on demand. At most 2 MiB of samples.
    private final AtomicReferenceArray<Page> pages = new AtomicReferenceArray<>(32 * 32);

    public PreviewLattice(IntBinaryOperator columns, Probe water, Probe ocean) {
        this.columns = columns;
        this.water = water;
        this.ocean = ocean;
    }

    private static final class Page {
        final int x, z;
        // Per chunk: a signed survey short above the known/sea flags, plus sixteen
        // independent known/wet pairs for the four-block waterline grid.
        final AtomicIntegerArray terrain = new AtomicIntegerArray(256);
        final AtomicIntegerArray waterline = new AtomicIntegerArray(256);

        Page(int x, int z) {
            this.x = x;
            this.z = z;
        }
    }

    private Page page(int x, int z) {
        int px = x >> 8, pz = z >> 8, slot = (px & 31) | ((pz & 31) << 5);
        Page old = pages.get(slot);
        if (old != null && old.x == px && old.z == pz) return old;
        // Replacing a page never repurposes an array underneath another search.
        Page fresh = new Page(px, pz);
        if (!pages.compareAndSet(slot, old, fresh)) {
            Page current = pages.get(slot);
            if (current.x == px && current.z == pz) return current;
        }
        return fresh;
    }

    private static int chunk(int x, int z) { return ((x >> 4) & 15) | (((z >> 4) & 15) << 4); }

    // Independent facts only accumulate. Never hold a lock while consulting the generator.
    private static void remember(AtomicIntegerArray cells, int index, int known, int bits) {
        int old;
        do {
            old = cells.get(index);
            if ((old & known) != 0) return;
        } while (!cells.compareAndSet(index, old, old | known | bits));
    }

    private static final int COLUMN = 1, SEA_KNOWN = 2, SEA = 4;

    public int column(int x, int z) {
        if (((x | z) & 15) != 0) return columns.applyAsInt(x, z);
        var cells = page(x, z).terrain;
        int index = chunk(x, z), word = cells.get(index);
        if ((word & COLUMN) != 0) return word >> 16;
        int value = columns.applyAsInt(x, z);
        if (value == (short) value && value != Column.DRY_ONLY) remember(cells, index, COLUMN, value << 16);
        return value;
    }

    public boolean sea(int x, int z) {
        if (((x | z) & 15) != 0) return ocean.test(x, z);
        var cells = page(x, z).terrain;
        int index = chunk(x, z), word = cells.get(index);
        if ((word & SEA_KNOWN) != 0) return (word & SEA) != 0;
        boolean result = ocean.test(x, z);
        remember(cells, index, SEA_KNOWN, result ? SEA : 0);
        return result;
    }

    public boolean wet(int x, int z) {
        if (((x | z) & 3) != 0) return water.test(x, z);
        // GroundSurvey always estimates a complete column at a search node.
        if (((x | z) & 15) == 0) return Column.wet(column(x, z));
        var cells = page(x, z).waterline;
        int index = chunk(x, z), word = cells.get(index);
        int sample = ((x >> 2) & 3) | (((z >> 2) & 3) << 2), known = 1 << (2 * sample), wet = known << 1;
        if ((word & known) != 0) return (word & wet) != 0;
        boolean result = water.test(x, z);
        remember(cells, index, known, result ? wet : 0);
        return result;
    }
}
