package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.network.HeightMemo;
import dev.fourwinds.roads.terrain.Column;
import it.unimi.dsi.fastutil.longs.LongLinkedOpenHashSet;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.Supplier;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

/**
 * The 4 x 8 x 4 interpolation lattice sampled by vanilla village height probes and road
 * surveys. Each 64-block square owns its west and north edges. A corner shared by several
 * chunks has one address, including at negative coordinates. Only complete squares are read.
 */
final class PreviewCells {
    // Two full 64-block squares per batch. Surface probes usually stop
    // before Y=0. Below it or above Y=248 use the original noise leaf.
    static final int LEVELS = 32, SIDE = 16, SIZE = SIDE * SIDE * LEVELS;
    private static final ThreadLocal<Boolean> SURVEY = new ThreadLocal<>();
    private final Cache<Long, double[]> ready = CacheBuilder.newBuilder().maximumSize(160).build();
    private final LongLinkedOpenHashSet queue = new LongLinkedOpenHashSet();
    private final LongLinkedOpenHashSet urgent = new LongLinkedOpenHashSet();
    final LongAdder village = new LongAdder(), road = new LongAdder();

    static boolean sampling() { return HeightMemo.previewing() || SURVEY.get() != null; }

    static <T> T survey(Supplier<T> create) {
        Boolean before = SURVEY.get();
        SURVEY.set(true);
        try {
            return create.get();
        } finally {
            if (before == null)
                SURVEY.remove();
            else
                SURVEY.set(before);
        }
    }

    void village(RoadLayout.Point center) {
        // Ask for the square with the town centre first, before the jigsaw assembly begins.
        int x = center.x(), z = center.z();
        request(Column.key(x >> 6, z >> 6), false);
        for (int dx = -32; dx <= 32; dx += 64)
            for (int dz = -32; dz <= 32; dz += 64)
                request(Column.key((x + dx) >> 6, (z + dz) >> 6), false);
    }

    private synchronized void request(long key, boolean priority) {
        if (ready.getIfPresent(key) != null) return;
        var requests = priority ? urgent : queue;
        if (requests.size() < (priority ? 32 : 128)) requests.add(key);
    }

    synchronized Long next() {
        while (!urgent.isEmpty() || !queue.isEmpty()) {
            long key = (!urgent.isEmpty() ? urgent : queue).removeFirstLong();
            if (ready.getIfPresent(key) == null) return key;
        }
        return null;
    }

    void publish(long key, double[] values) { ready.put(key, values); }

    synchronized void clear() {
        urgent.clear();
        queue.clear();
        ready.invalidateAll();
    }

    DensityFunction wrap(BlendedNoise source, PreviewNoise cache) {
        boolean layout = HeightMemo.previewing() && SURVEY.get() == null;
        if (!layout && SURVEY.get() == null) return null;
        return new PreviewWorld.Node() {
            // A NoiseChunk walks a vertical column at a time. Avoid per-height map accesses.
            long previous = Long.MIN_VALUE;
            double[] values;

            @Override
            public double compute(FunctionContext at) {
                int x = at.blockX(), y = at.blockY(), z = at.blockZ();
                if (((x | z) & 3) != 0 || (y & 7) != 0 || y < 0 || y >= LEVELS * 8 || !cache.active())
                    return source.compute(at);
                long key = Column.key(x >> 6, z >> 6);
                if (previous != key) {
                    previous = key;
                    values = ready.getIfPresent(key);
                    if (values == null) request(key, true);
                }
                if (values == null) return source.compute(at);
                int column = ((z & 63) >> 2) * SIDE + ((x & 63) >> 2);
                double value = values[column * LEVELS + (y >> 3)];
                return cache.consume(value, at, layout ? village : road);
            }

            @Override
            public double minValue() { return source.minValue(); }

            @Override
            public double maxValue() { return source.maxValue(); }

            @Override
            public void fillArray(double[] data, ContextProvider context) { context.fillAllDirectly(data, this); }

            @Override
            public DensityFunction mapAll(Visitor visitor) { return visitor.apply(this); }

            public DensityFunction mapChildren(Visitor visitor) { return this; }

            @Override
            public DensityFunction origin() { return source; }
        };
    }
}
