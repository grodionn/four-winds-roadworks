package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.NoiseCornerAccess;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.NoiseLattice;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

public final class PreviewCorners implements NoiseLattice.Source {
    private final NoiseCornerAccess noise;
    private final NoiseLattice.Shape shape;

    private PreviewCorners(NoiseCornerAccess noise, NoiseLattice.Shape shape) {
        this.noise = noise;
        this.shape = shape;
    }

    /** Return null for generators that don't use this noise grid. */
    public static NoiseLattice open(WorldPreview.Session session) throws ReflectiveOperationException {
        if (!(session.level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator)) return null;
        var noise = (NoiseCornerAccess) (Object) generator;
        if (noise.fourwinds$width() != 4) return null;
        var sampling = noise.fourwinds$settings().get().noiseSettings().noiseSamplingSettings();
        double xz = 684.412 * sampling.xzScale(), y = 684.412 * sampling.yScale();
        return new NoiseLattice(session, new PreviewCorners(noise, new NoiseLattice.Shape(
                xz, y, xz / sampling.xzFactor(), y / sampling.yFactor(), y, y / sampling.yFactor(), 0, 0,
                noise.fourwinds$cells() + 1)));
    }

    @Override
    public void tables(int[] permutations, double[] offsets) throws ReflectiveOperationException {
        NoiseTables.copy(new PerlinNoise[]{noise.fourwinds$low(), noise.fourwinds$high(), noise.fourwinds$main()},
                permutations, offsets);
    }

    @Override
    public double value(int x, int y, int z) {
        return noise.fourwinds$corner(x, y, z, shape.xz(), shape.y(), shape.mainXz(), shape.mainY());
    }

    @Override
    public double combine(double lo, double hi, double weight) { return NoiseLattice.blend(lo, hi, weight, 512); }

    @Override
    public Object owner() { return noise; }

    @Override
    public NoiseLattice.Shape shape() { return shape; }
}
