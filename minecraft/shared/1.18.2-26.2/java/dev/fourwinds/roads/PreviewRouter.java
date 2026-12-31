package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.network.HeightMemo;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.Column;
import java.util.Arrays;
import java.util.HashMap;
import java.util.concurrent.atomic.AtomicLongArray;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;

/**
 * Index the shared parts of the seeded router once. Each chunk must still create its own interpolators and
 * mutable caches in first-visit order. Never retain a NoiseChunk in the shared template.
 */
final class PreviewRouter {
    private final NoiseRouter source;
    private final NoiseRouter indexed;

    PreviewRouter(NoiseRouter source, PreviewNoise samples) {
        this.source = source;
        // Climate is sampled separately by the biome source. Both ore and the
        // block it replaces have the same opacity on the two generation heightmaps.
        var slots = new HashMap<DensityFunction, Slot>();
        var fields = samples.fields();
        for (int i = 0; i < fields.size(); i++) {
            var root = (Slot) index(fields.get(i), false, slots);
            if (root.source instanceof Slot field && field.source instanceof DensityFunctions.MarkerOrMarked marker
                    && marker.wrapped() instanceof Flat flat) {
                flat.samples = samples;
                flat.field = i;
            }
        }
        indexed = PreviewWorld.terrain(source, index(source.erosion(), false, slots),
                index(source.depth(), false, slots),
                index(PreviewPort.surface(source), false, slots), index(source.finalDensity(), true, slots));
    }

    private static DensityFunction index(DensityFunction original, boolean terrain,
            HashMap<DensityFunction, Slot> slots) {
        DensityFunction density = original.mapAll(f -> {
            if (f.getClass().getEnclosingClass() != DensityFunctions.class &&
                    f.getClass() != net.minecraft.world.level.levelgen.synth.BlendedNoise.class)
                throw new IllegalArgumentException("Nonstandard density function");
            if (f instanceof DensityFunctions.MarkerOrMarked || PreviewPort.held(f) != null
                    || PreviewPort.spline(f))
                return slots.computeIfAbsent(f, key -> {
                    if (key instanceof DensityFunctions.MarkerOrMarked marker
                            && "FlatCache".equals(String.valueOf((Object) marker.type()))) {
                        // Leave the coordinate rounding and range with Minecraft's FlatCache.
                        // Its input at each quart corner can reuse the immutable seeded spline.
                        var flat = new Flat(marker.wrapped());
                        return new Slot(DensityFunctions.flatCache(flat), slots.size());
                    }
                    if (terrain && key instanceof DensityFunctions.MarkerOrMarked marker
                            && "Interpolated".equals(String.valueOf((Object) marker.type()))) {
                        // Full road surveys and village probes use the same corner grid.
                        // A probe reads only the heights reached before finding the bed.
                        return new Slot(key, slots.size()) {
                            private final Cache<Long, AtomicLongArray> corners = CacheBuilder.newBuilder()
                                    .maximumSize(2048).build();

                            @Override
                            public DensityFunction mapAll(Visitor visitor) {
                                if (!(visitor instanceof Pass pass)) return super.mapAll(visitor);
                                var present = pass.nodes[index];
                                if (present != null) return present;
                                var reference = PreviewSurface.CHECK ? super.mapAll(visitor) : null;
                                return pass.nodes[index] = new Probe(map(marker.wrapped(), visitor), corners, reference,
                                        HeightMemo.previewColumn() >= 0);
                            }
                        };
                    }
                    return new Slot(key, slots.size());
                });
            return f;
        });
        int count = slots.size();
        var bound = terrain ? PreviewSolid.upperBound(density) : null;
        var gradient = terrain ? PreviewSolid.gradient(density) : null;
        Cache<Long, Integer> heights = gradient == null ? null : CacheBuilder.newBuilder().maximumSize(8192).build();
        return new Slot(density, -1) {
            @Override
            public DensityFunction mapAll(Visitor visitor) {
                // The final density is visited again when NoiseChunk adds its beardifier.
                // Its own nodes already belong to this chunk. Only the new parent needs wrapping.
                var pass = new Pass(visitor, new DensityFunction[count]);
                var mapped = map(density, pass);
                var upper = bound == null ? null : map(bound, pass);
                var sky = gradient == null ? null : new Sky(map(gradient, pass), heights);
                int column = terrain ? HeightMemo.previewColumn() : -1;
                return new Slot(mapped, -1) {
                    @Override
                    public DensityFunction mapAll(Visitor again) { return this; }

                    @Override
                    public DensityFunction mapChildren(Visitor again) { return this; }

                    @Override
                    public void fillArray(double[] data, ContextProvider context) {
                        // The second operand of min(terrain, caves) cannot fill
                        // dry air. Below the aquifer ceiling even a negative
                        // density can affect pressure, so keep the exact value.
                        if (upper != null && data.length == 128 && context instanceof PreviewSurface sampler
                                && air(upper, sky, context, sampler, data, column)) {
                            if (PreviewSurface.CHECK) {
                                var full = new double[data.length];
                                mapped.fillArray(full, context);
                                for (int i = Math.max(0, column); i < data.length; i += column < 0 ? 1 : 16)
                                    if (!(full[i] <= 0)) throw new AssertionError("Unexpected solid terrain at " + i);
                            }
                            sampler.fourwinds$density(data);
                            return;
                        }
                        if (column < 0 || data.length != 128
                                || !(context instanceof net.minecraft.world.level.levelgen.NoiseChunk)) {
                            mapped.fillArray(data, context);
                            if (terrain && data.length == 128 && context instanceof PreviewSurface sampler)
                                sampler.fourwinds$density(data);
                            return;
                        }
                        // selectCellYZ normally fills 4x8x4 values even though the village
                        // asks for just eight. forIndex keeps Minecraft's exact lerp3 order.
                        for (int i = column; i < data.length; i += 16)
                            data[i] = mapped.compute(context.forIndex(i));
                        if (context instanceof PreviewSurface sampler) sampler.fourwinds$density(data);
                        if (PreviewSurface.CHECK) {
                            var full = new double[data.length];
                            mapped.fillArray(full, context);
                            for (int i = column; i < data.length; i += 16)
                                if (full[i] != data[i])
                                    throw new AssertionError("Village column interpolation mismatch at " + i + ": "
                                            + full[i] + " vs " + data[i]);
                        }
                    }
                };
            }
        };
    }

    private static boolean air(DensityFunction upper, Sky sky, DensityFunction.ContextProvider context,
            PreviewSurface sampler, double[] data, int column) {
        var at = context.forIndex(Math.max(0, column));
        int y = at.blockY() & ~7;
        if (column < 0) {
            if (y < sampler.fourwinds$surveyLimit()) return false;
        } else {
            var session = WorldPreview.shown;
            if (session == null || y < sampler.fourwinds$dryAbove(session.level.getSeaLevel())) return false;
        }
        if (sky != null && y >= sky.above(at.blockX() & ~3, at.blockZ() & ~3)) {
            Arrays.fill(data, -1);
            return true;
        }
        if (column < 0) {
            upper.fillArray(data, context);
            for (double value : data)
                if (!(value <= 0)) return false;
        } else {
            for (int i = column; i < data.length; i += 16) {
                double value = upper.compute(context.forIndex(i));
                if (!(value <= 0)) return false;
                data[i] = value;
            }
        }
        return true;
    }

    // Above the upper slide every corner is negative. Below it, prove
    // negativity independently at every 8-block level, assuming no monotonic
    // terrain. The blended noise contributes at most 2.001 (PreviewBand).
    // Interpolation of eight strictly negative corners cannot create land.
    private static final class Sky {
        private final DensityFunction gradient;
        private final Cache<Long, Integer> heights;
        private int west = Integer.MIN_VALUE, north, above;

        Sky(DensityFunction gradient, Cache<Long, Integer> heights) {
            this.gradient = gradient;
            this.heights = heights;
        }

        int above(int x, int z) {
            if (x != west || z != north) {
                west = x;
                north = z;
                above = Math.max(Math.max(line(x, z), line(x + 4, z)), Math.max(line(x, z + 4), line(x + 4, z + 4)));
            }
            return above;
        }

        private int line(int x, int z) {
            return Caches.once(heights, Column.key(x, z), () -> {
                for (int y = 248; y >= 0; y -= 8) {
                    double value = gradient.compute(new DensityFunction.SinglePointContext(x, y, z));
                    if (!(value > -999997 && value < -2.01)) return y + 8;
                }
                return 0;
            });
        }
    }

    static DensityFunction unwrap(DensityFunction function) {
        while (true) {
            var next = function instanceof Slot slot ? slot.source : PreviewPort.held(function);
            if (next == null) return function;
            function = next;
        }
    }

    // Only horizontal fields of an unblended preview. The preliminary
    // surface repeats them at up to 49 heights outside this chunk's grid.
    // A Cache2D child explicitly promises Y independence. Leave any other
    // input alone outside the ordinary Y=0 samples of FlatCache.
    private static final class Flat extends Slot {
        private static final int MASK = 255;

        private static final class Corners {
            final long[] keys = new long[MASK + 1];
            final double[] values = new double[MASK + 1];

            Corners() { Arrays.fill(keys, Long.MIN_VALUE); }
        }

        private final ThreadLocal<Corners> recent = ThreadLocal.withInitial(Corners::new);
        private final boolean horizontal;
        private PreviewNoise samples;
        private int field;

        Flat(DensityFunction function) {
            super(function, -1);
            // Loaded data packs use holder references even for an inline
            // Cache2D. Inspect the underlying marker, just as NoiseChunk does.
            function = unwrap(function);
            horizontal = function instanceof DensityFunctions.MarkerOrMarked marker
                    && "Cache2D".equals(String.valueOf((Object) marker.type()));
        }

        @Override
        public DensityFunction mapAll(Visitor visitor) { return this; }

        @Override
        public DensityFunction mapChildren(Visitor visitor) { return this; }

        @Override
        public double compute(FunctionContext at) {
            int x = at.blockX(), z = at.blockZ();
            if (!horizontal && samples == null && at.blockY() != 0 || ((x | z) & 3) != 0 || x == Integer.MIN_VALUE)
                return super.compute(at);
            long key = Column.key(x, z);
            int i = (int) (it.unimi.dsi.fastutil.HashCommon.mix(key) >>> 32) & MASK;
            var store = recent.get();
            if (store.keys[i] == key) {
                if (PreviewSurface.CHECK && at.blockY() != 0 && super.compute(at) != store.values[i])
                    throw new AssertionError("Horizontal terrain mismatch at " + x + "," + at.blockY() + "," + z);
                return store.values[i];
            }
            double value = samples == null ? super.compute(at) : samples.field(field, at, super.source);
            store.keys[i] = key;
            return store.values[i] = value;
        }
    }

    // A village probe stops at the first opaque block. Read only the corners with nonzero weights down to that
    // height. Share the samples, keeping each interpolation context local.
    private static final class Probe extends Slot {
        private final Cache<Long, AtomicLongArray> corners;
        private final AtomicLongArray[] lines = new AtomicLongArray[4];
        private final DensityFunction reference;
        private final double[] values = new double[8];
        private final boolean single;
        private int previous = Integer.MIN_VALUE, west = Integer.MIN_VALUE, north;

        Probe(DensityFunction source, Cache<Long, AtomicLongArray> corners, DensityFunction reference, boolean single) {
            super(source, -1);
            this.single = single && reference == null;
            this.corners = corners;
            this.reference = reference;
        }

        @Override
        public DensityFunction mapAll(Visitor visitor) { return this; }

        @Override
        public DensityFunction mapChildren(Visitor visitor) { return this; }

        @Override
        public void fillArray(double[] output, ContextProvider context) {
            if (context instanceof net.minecraft.world.level.levelgen.NoiseChunk)
                context.fillAllDirectly(output, this);
            else
                super.fillArray(output, context);
        }

        private double corner(int i, int x, int y, int z) {
            if (y < -64 || y > 320) return super.compute(new DensityFunction.SinglePointContext(x, y, z));
            var line = lines[i];
            if (line == null) lines[i] = line = Caches.once(corners, Column.key(x, z), () -> new AtomicLongArray(49));
            int k = (y + 64) >> 3;
            long bits = line.get(k);
            if (bits != 0) return Double.longBitsToDouble(bits);
            double value = super.compute(new DensityFunction.SinglePointContext(x, y, z));
            line.set(k, Double.doubleToRawLongBits(value)); // Zero bits mean a cache miss. Recomputing +0.0 is harmless.
            return value;
        }

        @Override
        public double compute(FunctionContext at) {
            if (!(at instanceof net.minecraft.world.level.levelgen.NoiseChunk)) return super.compute(at);
            int x = at.blockX(), y = at.blockY(), z = at.blockZ(), bottom = y & ~7;
            if (west != (x & ~3) || north != (z & ~3)) {
                west = x & ~3;
                north = z & ~3;
                previous = Integer.MIN_VALUE;
                Arrays.fill(lines, null);
            }
            if (previous != bottom) {
                previous = bottom;
                for (int i = 0; i < 4; i++) {
                    // A whole cell or a diagnostic reference needs every corner.
                    if (single && ((i & 1) != 0 && (x & 3) == 0 || (i & 2) != 0 && (z & 3) == 0)) continue;
                    int cx = west + 4 * (i & 1), cz = north + 2 * (i & 2);
                    values[i] = corner(i, cx, bottom, cz);
                    values[i + 4] = corner(i, cx, bottom + 8, cz);
                }
            }
            double v = Mth.lerp3((x & 3) * 0.25, (y & 7) * 0.125, (z & 3) * 0.25, values[0], values[1], values[4],
                    values[5],
                    values[2], values[3], values[6], values[7]);
            if (reference != null && reference.compute(at) != v)
                throw new AssertionError("Village corner mismatch at " + x + "," + y + "," + z + ": " + v + " vs "
                        + reference.compute(at));
            return v;
        }
    }

    boolean owns(NoiseRouter router) { return router == indexed; }

    NoiseRouter forSource(NoiseRouter router) { return source == router ? indexed : router; }

    private static DensityFunction map(DensityFunction function, DensityFunction.Visitor visitor) {
        return PreviewPort.DESCENDS && visitor instanceof Pass pass ? pass.apply(function) : function.mapAll(visitor);
    }

    private record Pass(DensityFunction.Visitor visitor, DensityFunction[] nodes) implements PreviewWorld.Relay {
        @Override
        public DensityFunction apply(DensityFunction f) {
            if (!PreviewPort.DESCENDS) return visited(f);
            return f instanceof Slot slot ? slot.mapAll(this) : visited(PreviewPort.children(f, this));
        }

        private DensityFunction visited(DensityFunction f) {
            // With an empty blender, vanilla leaves ordinary arithmetic alone.
            // Skip hashing the same expression after every visit.
            var held = PreviewPort.held(f);
            if (held != null) return held;
            if (f instanceof DensityFunctions.MarkerOrMarked || f instanceof DensityFunctions.BeardifierOrMarker
                    || f instanceof net.minecraft.world.level.levelgen.synth.BlendedNoise
                    || f == DensityFunctions.blendAlpha() || f == DensityFunctions.blendOffset())
                return visitor.apply(f);
            return f;
        }
    }

    private static class Slot implements PreviewWorld.Node {
        private final DensityFunction source;
        final int index;

        Slot(DensityFunction source, int index) {
            this.source = source;
            this.index = index;
        }

        @Override
        public DensityFunction mapAll(Visitor visitor) {
            if (!(visitor instanceof Pass pass)) return source.mapAll(visitor);
            var nodes = pass.nodes;
            if (nodes[index] == null) nodes[index] = map(source, visitor);
            return nodes[index];
        }

        // Minecraft 26.2 visits the result of mapChildren itself.
        public DensityFunction mapChildren(Visitor visitor) { return PreviewPort.children(source, visitor); }

        @Override
        public double compute(FunctionContext at) { return source.compute(at); }

        @Override
        public void fillArray(double[] values, ContextProvider context) { source.fillArray(values, context); }

        @Override
        public double minValue() { return source.minValue(); }

        @Override
        public double maxValue() { return source.maxValue(); }

        @Override
        public DensityFunction origin() { return source; }
    }
}
