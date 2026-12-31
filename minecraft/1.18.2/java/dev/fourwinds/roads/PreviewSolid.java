package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import static net.minecraft.world.level.levelgen.DensityFunctions.*;

/**
 * Conservative bounds for skipping air during a preview.
 * Never substitute these for the density used to generate a chunk.
 */
final class PreviewSolid {
    private PreviewSolid() {}

    private static DensityFunction[] inputs(DensityFunction f, int count) throws IllegalAccessException {
        var fields = PreviewNoise.fields(f.getClass(), DensityFunction.class, count);
        var args = new DensityFunction[count];
        for (int i = 0; i < count; i++)
            args[i] = (DensityFunction) fields[i].get(f);
        return args;
    }

    private static DensityFunction input(DensityFunction f) throws IllegalAccessException { return inputs(f, 1)[0]; }

    /** min(a, b) cannot exceed a. Check that the operation really is a minimum before using this bound. */
    static DensityFunction upperBound(DensityFunction density) {
        try {
            var pair = inputs(density, 2);
            return min(pair[0], pair[1]).equals(density) ? pair[0] : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return null;
        }
    }

    /**
     * Only remove the 3D noise term if reconstructing the vanilla expression gives the original graph. For a
     * custom graph, return null and sample normally.
     */
    static DensityFunction gradient(DensityFunction density) {
        try {
            var root = inputs(density, 2);
            var point = input(input(root[0]));
            if (!(PreviewRouter.unwrap(point) instanceof MarkerOrMarked marker)
                    || !"Interpolated".equals(String.valueOf((Object) marker.type())))
                return null;
            var blend = marker.wrapped();
            var slide = input(blend);
            var settings = (NoiseSettings) PreviewNoise.fields(slide.getClass(), NoiseSettings.class, 1)[0].get(slide);
            // The upper slide can only reduce positive density with a non-positive target.
            if (settings == null || settings.minY() != -64 || settings.height() != 384 || settings.getCellHeight() != 8
                    || settings.topSlideSettings().target() > 0)
                return null;
            var choice = input(slide);
            var branches = inputs(choice, 3);
            var slope = branches[0];
            var entrance = inputs(branches[1], 2)[1];
            var range = rangeChoice(slope, -1000000.0, 1.5625, min(slope, entrance), branches[2]);
            if (!blendDensity(DensityFunctions.slide(settings, range)).equals(blend)
                    || !min(mul(point, constant(0.64)).squeeze(), root[1]).equals(density))
                return null;
            var expression = PreviewRouter.unwrap(slope);
            var pair = inputs(expression, 2);
            var core = PreviewRouter.unwrap(pair[1]);
            return core.getClass() == BlendedNoise.class && add(pair[0], pair[1]).equals(expression) ? pair[0] : null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unknown) {
            return null;
        }
    }
}
