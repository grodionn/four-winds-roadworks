package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.BlendedNoiseAccess;
import dev.fourwinds.roads.mixin.NoiseFillInvoker;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.NoiseLattice;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

public final class PreviewCorners implements NoiseLattice.Source {
    private final BlendedNoise noise;
    private final BlendedNoiseAccess access;
    private final NoiseLattice.Shape shape;

    private PreviewCorners(BlendedNoise noise, NoiseLattice.Shape shape) {
        this.noise = noise;
        access = (BlendedNoiseAccess) noise;
        this.shape = shape;
    }

    /** Return null for generators that don't use this noise grid. */
    public static NoiseLattice open(WorldPreview.Session session) throws ReflectiveOperationException {
        if (!(session.level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)) return null;
        var fill = (NoiseFillInvoker) (Object) generator;
        var cells = fill.fourwinds$settings().value().noiseSettings();
        BlendedNoise[] found = {null};
        fill.fourwinds$router().finalDensity().mapAll(function -> {
            if (function instanceof BlendedNoise base) found[0] = base;
            return function;
        });
        if (found[0] == null || cells.getCellWidth() != 4) return null;
        var access = (BlendedNoiseAccess) found[0];
        if (access.fourwinds$width() != 4 || access.fourwinds$height() != cells.getCellHeight()) return null;
        return new NoiseLattice(session, new PreviewCorners(found[0], new NoiseLattice.Shape(
                access.fourwinds$xz(), access.fourwinds$y(), access.fourwinds$mainXz(), access.fourwinds$mainY(),
                access.fourwinds$y(), access.fourwinds$mainY(), 1.0E-7F, cells.getMinCellY(),
                cells.getCellCountY() + 1)));
    }

    @Override
    public void tables(int[] permutations, double[] offsets) throws ReflectiveOperationException {
        NoiseTables.copy(new net.minecraft.world.level.levelgen.synth.PerlinNoise[]{
                access.fourwinds$low(), access.fourwinds$high(), access.fourwinds$main()}, permutations, offsets);
    }

    @Override
    public double value(int x, int y, int z) {
        return noise.compute(new DensityFunction.SinglePointContext(x * 4, y * access.fourwinds$height(), z * 4));
    }

    @Override
    public double combine(double lo, double hi, double weight) { return NoiseLattice.blend(lo, hi, weight, 65536); }

    @Override
    public Object owner() { return noise; }

    @Override
    public NoiseLattice.Shape shape() { return shape; }
}
