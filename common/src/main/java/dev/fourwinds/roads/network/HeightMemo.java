package dev.fourwinds.roads.network;

import dev.fourwinds.roads.*; // 1.16.5 defines Holder here.
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.function.Supplier;
import net.minecraft.core.*;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.StructureStart;

/**
 * Jigsaw placement can ask for the same column many times while trying pieces. Scope samples to the current
 * thread and search. Only an accepted village can reuse heights during assembly.
 */
public final class HeightMemo {
    private static final ThreadLocal<HeightMemo> ACTIVE = new ThreadLocal<>();
    // Most candidate biomes are rejected before querying either table.
    private Long2ObjectOpenHashMap<Integer> heights, surfaces;
    private Guess guess;
    private boolean preview;
    // Only point probes and getBaseHeight select one column. Whole scratch
    // chunks and the generator's public getBaseColumn still see the full cell.
    private int column = -1;

    public static int previewColumn() {
        var memo = ACTIVE.get();
        return memo == null ? -1 : memo.column;
    }

    public static <T> T single(int x, int z, Supplier<T> create) {
        var memo = new HeightMemo().preview(true);
        // The sampler numbers the 16 columns of a 4×4 cell in X-major order.
        memo.column = (x & 3) * 4 + (z & 3);
        return memo.during(null, create);
    }

    interface Guess { int height(int x, int z); }

    static HeightMemo guessing(Guess guess) {
        var memo = new HeightMemo();
        memo.guess = guess;
        return memo;
    }

    HeightMemo preview(boolean enabled) {
        preview = enabled;
        return this;
    }

    public static boolean previewing() {
        var memo = ACTIVE.get();
        return memo != null && memo.preview;
    }

    private WeakReference<StructureStart> assembled;
    private Biomes<Holder<Biome>> candidates;

    // Several village types can test the same placement. Share the biome within one cell scan
    // only. Keep Y, including negative and cave samples, and still test each structure's biomes.
    static final class Biomes<T> {
        private record Quart(int x, int y, int z) {}

        private final HashMap<Quart, T> samples = new HashMap<>();

        T at(int x, int y, int z, Supplier<T> sample) {
            return samples.computeIfAbsent(new Quart(x, y, z), ignored -> sample.get());
        }
    }

    static Holder<Biome> biome(ServerChunkCache source, int x, int y, int z) {
        var memo = ACTIVE.get();
        if (memo == null || memo.candidates == null) return RoadGame.biome(source, x, y, z);
        return memo.candidates.at(x, y, z, () -> RoadGame.biome(source, x, y, z));
    }

    // 1.16.5 through 1.19.2 already assembled a complete start to obtain its first piece.
    // Never keep a structure or any references it might have to its world alive for this.
    static void assembled(StructureStart start) {
        var memo = ACTIVE.get();
        if (memo != null && memo.candidates != null) memo.assembled = new WeakReference<>(start);
    }

    StructureStart layout(Supplier<StructureStart> generate) {
        var found = assembled == null ? null : assembled.get();
        if (found != null && !found.getPieces().isEmpty()) return found;
        return during(null, generate);
    }

    boolean reusable() {
        // Old starts can have queried hundreds of columns. A modern generation point
        // only needs a handful. Discard large scratch tables before the handoff.
        if (assembled != null) {
            heights = null;
            surfaces = null;
            return true;
        }
        int size = (heights == null ? 0 : heights.size()) + (surfaces == null ? 0 : surfaces.size());
        return size > 0 && size <= 256;
    }

    static <T> T during(Supplier<T> work) { return new HeightMemo().during(null, work); }

    <T> T during(Biomes<Holder<Biome>> candidates, Supplier<T> work) {
        var previous = ACTIVE.get();
        this.candidates = candidates;
        ACTIVE.set(this);
        try {
            return work.get();
        } finally {
            this.candidates = null;
            column = -1;
            if (previous == null)
                ACTIVE.remove();
            else
                ACTIVE.set(previous);
        }
    }

    private static long key(int x, int z, Heightmap.Types type) {
        return ((((long) (x & 0x3FFFFFF)) << 26 | (z & 0x3FFFFFF)) << 4) | type.ordinal();
    }

    public static Integer known(int x, int z, Heightmap.Types type) {
        var memo = ACTIVE.get();
        if (memo == null) return null;
        if (memo.guess != null) return memo.guess.height(x, z);
        var known = memo.heights == null ? null : memo.heights.get(key(x, z, type));
        if (memo.preview) memo.column = known == null ? (x & 3) * 4 + (z & 3) : -1;
        return known;
    }

    public static void remember(int x, int z, Heightmap.Types type, int height) {
        var memo = ACTIVE.get();
        if (memo == null) return;
        memo.column = -1;
        if (memo.heights == null) memo.heights = new Long2ObjectOpenHashMap<>(4);
        memo.heights.put(key(x, z, type), Integer.valueOf(height));
    }

    /** Cached aquifer surface height for a packed column, or null outside {@link #during}. */
    public static Integer knownSurface(long column) {
        var memo = ACTIVE.get();
        return memo == null || memo.surfaces == null ? null : memo.surfaces.get(column);
    }

    public static void rememberSurface(long column, int level) {
        var memo = ACTIVE.get();
        if (memo == null) return;
        if (memo.surfaces == null) memo.surfaces = new Long2ObjectOpenHashMap<>(8);
        memo.surfaces.put(column, Integer.valueOf(level));
    }
}
