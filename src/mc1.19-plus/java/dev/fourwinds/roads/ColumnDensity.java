package dev.fourwinds.roads;

import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

/**
 * A generator's density, set up to be asked about many heights of one column in a row. Parts the generator
 * marks as depending on X and Z only (continents, erosion, the terrain splines) are worked out once per column,
 * and a part the density reaches by several paths is worked out once per point. The answers are the same as
 * asking the density directly, only cheaper: the generator's own chunk filler caches the same parts.
 *
 * <p>The caches belong to one thread, so each thread keeps its own copy. A density another mod has compiled and
 * that refuses the caches is asked directly.
 */
final class ColumnDensity {
    private static final ThreadLocal<ColumnDensity> LOCAL=new ThreadLocal<>();
    private final DensityFunction source;
    private final DensityFunction cached;

    private ColumnDensity(DensityFunction source) {
        this.source=source;
        cached=cache(source);
    }

    // A mod that compiles the density into a class of its own, such as C2ME, keeps its caches in fields of its own
    // types and turns ours away. Its answers are the same and already quick, so it is asked directly.
    private static DensityFunction cache(DensityFunction source) {
        try {
            // mapAll visits common subexpressions more than once. Reuse a single memo for equal
            // markers throughout this thread's graph, including repeated terrain spline inputs.
            var shared=new java.util.HashMap<DensityFunction,DensityFunction>();
            // The overworld tests sloped cheese, then evaluates it again in the chosen branch.
            // Its unmarked 3D noise runs up to 40 octaves. Reuse only the exact same seeded
            // vanilla leaf at the same XYZ, inside this thread's copy of this density graph.
            var noise=new java.util.IdentityHashMap<DensityFunction,DensityFunction>();
            return source.mapAll(f->{
                if (f.getClass()==BlendedNoise.class) return noise.computeIfAbsent(f,Point::new);
                return f instanceof DensityFunctions.MarkerOrMarked?shared.computeIfAbsent(f,ColumnDensity::wrap):f;
            });
        }
        catch (RuntimeException e) { return source; }
    }

    static DensityFunction of(DensityFunction density) {
        var known=LOCAL.get();
        if (known==null || known.source!=density) { known=new ColumnDensity(density); LOCAL.set(known); }
        return known.cached;
    }

    private static DensityFunction wrap(DensityFunction f) {
        if (!(f instanceof DensityFunctions.MarkerOrMarked marker)) return f;
        // The marker's type is not visible outside the game's package; its name is.
        String type=String.valueOf((Object)marker.type());
        return type.equals("FlatCache") || type.equals("Cache2D")?new Flat(marker.wrapped()):new Point(marker.wrapped());
    }

    private abstract static class Cached implements DensityFunction {
        final DensityFunction wrapped;
        Cached(DensityFunction wrapped) { this.wrapped=wrapped; }
        @Override public void fillArray(double[] values,ContextProvider context) { context.fillAllDirectly(values,this); }
        @Override public DensityFunction mapAll(Visitor visitor) { return visitor.apply(this); }
        @Override public double minValue() { return wrapped.minValue(); }
        @Override public double maxValue() { return wrapped.maxValue(); }
        @Override public KeyDispatchDataCodec<? extends DensityFunction> codec() { return wrapped.codec(); }
    }

    /** Depends on X and Z only. */
    private static final class Flat extends Cached {
        private int x=Integer.MIN_VALUE,z;
        private double value;
        Flat(DensityFunction wrapped) { super(wrapped); }
        @Override public double compute(FunctionContext at) {
            if (at.blockX()!=x || at.blockZ()!=z || x==Integer.MIN_VALUE) { value=wrapped.compute(at); x=at.blockX(); z=at.blockZ(); }
            return value;
        }
    }

    /** The last point asked about. */
    private static final class Point extends Cached {
        private int x=Integer.MIN_VALUE,y,z;
        private double value;
        Point(DensityFunction wrapped) { super(wrapped); }
        @Override public double compute(FunctionContext at) {
            if (at.blockX()!=x || at.blockY()!=y || at.blockZ()!=z || x==Integer.MIN_VALUE) {
                value=wrapped.compute(at); x=at.blockX(); y=at.blockY(); z=at.blockZ();
            }
            return value;
        }
    }
}
