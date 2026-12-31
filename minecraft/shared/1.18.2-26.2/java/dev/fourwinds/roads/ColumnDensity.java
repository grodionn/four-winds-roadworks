package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

/**
 * Cache horizontal density terms once per column and repeated 3D terms at the current point. The caches are
 * mutable, so each thread needs its own copy of the generator's graph.
 */
final class ColumnDensity {
    private static final ThreadLocal<ColumnDensity> LOCAL = new ThreadLocal<>();
    private final DensityFunction source;
    private final DensityFunction cached;

    interface Samples {
        double read(BlendedNoise noise, DensityFunction.FunctionContext at);

        default java.util.List<DensityFunction> fields() { return java.util.List.of(); }

        default double field(int k, DensityFunction.FunctionContext at, DensityFunction fallback) {
            return fallback.compute(at);
        }
    }

    private final Samples samples;

    private ColumnDensity(DensityFunction source, Samples samples) {
        this.samples = samples;
        this.source = source;
        cached = cache(source, samples);
    }

    // Compiled density functions can require their own cache types. Fall back to the original graph if it
    // rejects our wrappers.
    private static DensityFunction cache(DensityFunction source, Samples samples) {
        try {
            // mapAll visits common subexpressions more than once. Reuse a single memo for equal
            // markers throughout this thread's graph, including repeated terrain spline inputs.
            var shared = new java.util.HashMap<DensityFunction, DensityFunction>();
            // The overworld tests sloped cheese, then evaluates it again in the chosen branch.
            // Its unmarked 3D noise runs up to 40 octaves. Reuse only the exact same seeded
            // vanilla leaf at the same XYZ, inside this thread's copy of this density graph.
            var noise = new java.util.IdentityHashMap<DensityFunction, DensityFunction>();
            DensityFunction.Visitor mapper = f -> {
                // A decoded graph can delegate through a holder on every edge.
                // The target has already been visited and wrapped at this point.
                var held = samples == null ? null : PreviewPort.held(f);
                if (held != null) return held;
                if (f.getClass() == BlendedNoise.class) return noise.computeIfAbsent(f, n -> new Point(n, samples));
                return f instanceof DensityFunctions.MarkerOrMarked ? shared.computeIfAbsent(f, ColumnDensity::wrap)
                        : f;
            };
            // Prime the same marker cache used by the final density. An unrecognised
            // field can never replace an unrelated flat function.
            if (samples != null) {
                var fields = samples.fields();
                for (int i = 0; i < fields.size(); i++)
                    if (fields.get(i).mapAll(mapper) instanceof Flat flat) {
                        flat.samples = samples;
                        flat.field = i;
                    }
            }
            return source.mapAll(mapper);
        } catch (RuntimeException e) {
            return source;
        }
    }

    static DensityFunction of(DensityFunction density) {
        return of(density, null);
    }

    static DensityFunction of(DensityFunction density, Samples samples) {
        var known = LOCAL.get();
        if (known == null || known.source != density || known.samples != samples) {
            known = new ColumnDensity(density, samples);
            LOCAL.set(known);
        }
        return known.cached;
    }

    // Inspect the local memo, never an arbitrary mod's density function.
    static DensityFunction pointInput(DensityFunction f) {
        if (!(f instanceof Point p)) throw new IllegalArgumentException("Not a point cache");
        return p.wrapped;
    }

    private static DensityFunction wrap(DensityFunction f) {
        if (!(f instanceof DensityFunctions.MarkerOrMarked marker)) return f;
        // The marker type is package-private. Its name distinguishes horizontal caches from point caches.
        String type = String.valueOf((Object) marker.type());
        return type.equals("FlatCache") || type.equals("Cache2D") ? new Flat(marker.wrapped())
                : new Point(marker.wrapped());
    }

    private abstract static class Cached implements PreviewWorld.Node {
        final DensityFunction wrapped;

        Cached(DensityFunction wrapped) { this.wrapped = wrapped; }

        @Override
        public void fillArray(double[] values, ContextProvider context) { context.fillAllDirectly(values, this); }

        // Treat the cached node as a leaf in both visitor APIs.
        // Minecraft 26.2 calls mapChildren instead of mapAll.
        public DensityFunction mapAll(Visitor visitor) { return visitor.apply(this); }

        public DensityFunction mapChildren(Visitor visitor) { return this; }

        @Override
        public double minValue() { return wrapped.minValue(); }

        @Override
        public double maxValue() { return wrapped.maxValue(); }

        @Override
        public DensityFunction origin() { return wrapped; }
    }

    private static final class Flat extends Cached {
        private int x = Integer.MIN_VALUE, z;
        private double value;
        private Samples samples;
        private int field;

        Flat(DensityFunction wrapped) { super(wrapped); }

        @Override
        public double compute(FunctionContext at) {
            if (at.blockX() != x || at.blockZ() != z || x == Integer.MIN_VALUE) {
                value = samples == null ? wrapped.compute(at) : samples.field(field, at, wrapped);
                x = at.blockX();
                z = at.blockZ();
            }
            return value;
        }
    }

    private static final class Point extends Cached {
        private int x = Integer.MIN_VALUE, y, z;
        private double value;
        private final Samples samples;

        Point(DensityFunction wrapped) { this(wrapped, null); }

        Point(DensityFunction wrapped, Samples samples) {
            super(wrapped);
            this.samples = samples;
        }

        @Override
        public double compute(FunctionContext at) {
            if (at.blockX() != x || at.blockY() != y || at.blockZ() != z || x == Integer.MIN_VALUE) {
                value = samples == null ? wrapped.compute(at) : samples.read((BlendedNoise) wrapped, at);
                x = at.blockX();
                y = at.blockY();
                z = at.blockZ();
            }
            return value;
        }
    }
}
