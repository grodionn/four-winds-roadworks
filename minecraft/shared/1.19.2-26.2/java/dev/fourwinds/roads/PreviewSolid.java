package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import static net.minecraft.world.level.levelgen.DensityFunctions.*;

/**
 * Column.surface asks only for a sign. In the standard overworld, caves cannot fill
 * empty air above the lower slide. Skip the second half of a minimum once its
 * first side already proves air. Never substitute the sign for density in a chunk.
 */
final class PreviewSolid {
    static final ColumnDensity.Samples CPU = BlendedNoise::compute;
    private static final ThreadLocal<PreviewSolid> LOCAL = new ThreadLocal<>();
    private final DensityFunction density;
    private final Layers layers;
    private final Caves caves;

    private PreviewSolid(DensityFunction density) {
        this.density = density;
        layers = recognise(density, false);
        caves = layers == null ? null : Caves.recognise(layers);
    }

    static PreviewSolid of(DensityFunction density) {
        var current = LOCAL.get();
        if (current == null || current.density != density) {
            current = new PreviewSolid(density);
            LOCAL.set(current);
        }
        return current;
    }

    private record Layers(DensityFunction slope, DensityFunction entrance, DensityFunction deep, DensityFunction noodle,
            PreviewBand band) {}

    // These vanilla records are package-private. Names are loader-specific.
    // Rebuild both slide gradients, the full outer expression and range choice
    // with the public factories and require equality before using any shortcut.
    private static DensityFunction[] inputs(DensityFunction f, int count) throws IllegalAccessException {
        var fields = PreviewNoise.fields(f.getClass(), DensityFunction.class, count);
        var args = new DensityFunction[count];
        for (int i = 0; i < count; i++)
            args[i] = (DensityFunction) fields[i].get(f);
        return args;
    }

    private static DensityFunction input(DensityFunction f) throws IllegalAccessException { return inputs(f, 1)[0]; }

    // Indexing has already replaced the interpolation markers. Require a
    // real minimum before using its first operand as an upper bound.
    static DensityFunction upperBound(DensityFunction density) {
        try {
            var pair = inputs(density, 2);
            return min(pair[0], pair[1]).equals(density) ? pair[0] : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return null;
        }
    }

    static DensityFunction gradient(DensityFunction density) {
        var layers = recognise(density, true);
        return layers == null ? null : layers.band.base;
    }

    private static Layers recognise(DensityFunction density, boolean indexed) {
        try {
            var root = inputs(density, 2);
            var point = input(input(root[0]));
            DensityFunction blend;
            if (indexed) {
                if (!(PreviewRouter.unwrap(point) instanceof MarkerOrMarked marker)
                        || !"Interpolated".equals(String.valueOf((Object) marker.type())))
                    return null;
                blend = marker.wrapped();
            } else
                blend = ColumnDensity.pointInput(point);
            var lower = input(blend);
            var upper = input(inputs(input(lower), 2)[1]);
            var choice = input(inputs(input(upper), 2)[1]);
            var branches = inputs(choice, 3);
            var slope = branches[0];
            var entrance = inputs(branches[1], 2)[1];
            var range = rangeChoice(slope, -1000000.0, 1.5625, min(slope, entrance), branches[2]);
            var high = lerp(yClampedGradient(240, 256, 1, 0), -0.078125, range);
            var low = lerp(yClampedGradient(-64, -40, 0, 1), 0.1171875, high);
            if (!blendDensity(low).equals(blend)
                    || !min(mul(point, constant(0.64)).squeeze(), root[1]).equals(density))
                return null;
            var expression = indexed ? PreviewRouter.unwrap(slope) : slope;
            var pair = inputs(expression, 2);
            var core = indexed ? PreviewRouter.unwrap(pair[1]) : ColumnDensity.pointInput(pair[1]);
            if (core.getClass() != BlendedNoise.class || !add(pair[0], pair[1]).equals(expression)) return null;
            return new Layers(slope, entrance, branches[2], root[1], new PreviewBand(pair[0], (BlendedNoise) core));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return null;
        }
    }

    // The column needs only the sign after both slides. For min, every
    // operand must pass. For max, one passing operand suffices. Preserve the
    // order of the arithmetic within each operand, including near zero.
    private record Caves(DensityFunction opening, DensityFunction rough, DensityFunction thickness,
            DensityFunction first, DensityFunction second, DensityFunction cheese,
            DensityFunction tunnels, DensityFunction pillars, DensityFunction selector,
            DensityFunction width, DensityFunction ridgeA, DensityFunction ridgeB) {
        static Caves recognise(Layers layers) {
            try {
                var entrance = input(layers.entrance);
                var sides = inputs(ColumnDensity.pointInput(entrance), 2);
                var terms = inputs(sides[1], 2);
                var sum = inputs(input(terms[1]), 2);
                var pair = inputs(sum[0], 2);
                var line = add(max(pair[0], pair[1]), sum[1]).clamp(-1, 1);
                var raw = min(sides[0], add(terms[0], line));
                if (!raw.equals(ColumnDensity.pointInput(entrance))
                        || !mul(constant(5), entrance).equals(layers.entrance))
                    return null;
                var roots = inputs(layers.deep, 2);
                var deep = inputs(roots[0], 2);
                var cheese = inputs(deep[0], 2)[0];
                if (!max(min(min(cheese, entrance), deep[1]), roots[1]).equals(layers.deep)) return null;
                var branches = inputs(layers.noodle, 3);
                var noodle = inputs(branches[2], 2);
                var ridges = inputs(input(noodle[1]), 2);
                var ridge = mul(constant(1.5), max(ridges[0], ridges[1]));
                if (!rangeChoice(branches[0], -1000000, 0, constant(64), add(noodle[0], ridge)).equals(layers.noodle))
                    return null;
                return new Caves(sides[0], terms[0], sum[1], pair[0], pair[1], cheese, deep[1], roots[1],
                        branches[0], noodle[0], ridges[0], ridges[1]);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
                return null;
            }
        }

        private static boolean positive(double value) {
            double high = -0.078125 + (value + 0.078125);
            return 0.1171875 + (high - 0.1171875) > 0;
        }

        private boolean entrance(DensityFunction.FunctionContext at, double scale) {
            if (!positive(scale * opening.compute(at))) return false;
            double r = rough.compute(at), t = thickness.compute(at);
            return positive(scale * (r + Math.max(-1, Math.min(1, first.compute(at) + t))))
                    || positive(scale * (r + Math.max(-1, Math.min(1, second.compute(at) + t))));
        }

        private boolean underground(DensityFunction.FunctionContext at) {
            return positive(cheese.compute(at)) && entrance(at, 1) && positive(tunnels.compute(at))
                    || positive(pillars.compute(at));
        }

        private boolean solid(DensityFunction.FunctionContext at) {
            double a = 1.5 * ridgeA.compute(at);
            if (a + width.minValue() > 0) return true;
            double w = width.compute(at);
            if (w + a > 0 || w + 1.5 * ridgeB.compute(at) > 0) return true;
            double value = selector.compute(at);
            return value >= -1000000 && value < 0;
        }
    }

    boolean at(int x, int y, int z, PreviewNoise samples) {
        var at = new DensityFunction.SinglePointContext(x, y, z);
        if (layers == null || y < -40) return density.compute(at) > 0;
        if (y >= 256) return false;
        int band = layers.band.test(at, samples);
        if (band == PreviewBand.AIR) return false;
        if (caves != null && y <= 240) {
            if (band == PreviewBand.CAVES) return caves.entrance(at, 5) && caves.solid(at);
            if (band == PreviewBand.DEEP) return caves.underground(at) && caves.solid(at);
        }
        double value;
        if (band == PreviewBand.CAVES && y <= 240)
            value = layers.entrance.compute(at);
        else if (band == PreviewBand.DEEP)
            value = layers.deep.compute(at);
        else {
            value = layers.slope.compute(at);
            if (value >= -1000000 && value < 1.5625) {
                if (value <= 0) return false;
                // The band test sometimes needs the exact slope. Once it
                // selects a branch, the same sign checks still apply. A
                // very small positive slope can round to zero in the slides.
                if (caves != null && y <= 240)
                    return Caves.positive(value) && caves.entrance(at, 5) && caves.solid(at);
                if (value >= layers.entrance.minValue()) value = Math.min(value, layers.entrance.compute(at));
            } else if (caves != null && y <= 240)
                return caves.underground(at) && caves.solid(at);
            else
                value = layers.deep.compute(at);
        }
        if (!(value > 0)) return false;
        // Keep the rounding of the two lerps, even where their weights are 1.
        double t = y <= 240 ? 1 : (256 - y) / 16.0;
        double upper = -0.078125 + t * (value + 0.078125);
        double lower = 0.1171875 + (upper - 0.1171875);
        return lower > 0 && (caves == null ? layers.noodle.compute(at) > 0 : caves.solid(at));
    }
}
