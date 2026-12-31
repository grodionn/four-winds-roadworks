package dev.fourwinds.roads;

import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.NoiseLattice;
import java.lang.reflect.Field;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.util.Mth;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.densityfunction.DensityBuffer;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.densityfunction.generator.NoiseFunction;
import net.minecraft.world.level.levelgen.densityfunction.op.LerpFunction;
import net.minecraft.world.level.levelgen.synth.GradientNoise;
import net.minecraft.world.level.levelgen.synth.NoiseStack;
import net.minecraft.world.level.levelgen.synth.SmearedPerlinNoise;

/**
 * Intercept the compiled base-noise sampler on 26.3. Ask the original sampler for anything
 * outside {@link NoiseLattice}, including requests that aren't aligned to cell corners.
 */
public final class PreviewCorners implements DensitySampler, NoiseLattice.Source {
    private static final ThreadLocal<PreviewCorners[]> PROBE = new ThreadLocal<>();

    // A world may compile the same noise more than once. Share the lattice owner across equivalent samplers.
    private record Seed(double low, double high, double main, double xz, double y) {}

    private static final ConcurrentHashMap<Seed, Seed> SEEDS = new ConcurrentHashMap<>();

    private final DensitySampler original;
    private final NoiseFunction.Sampler low, high, main;
    private final Object owner;
    private NoiseLattice.Shape shape;

    private PreviewCorners(DensitySampler original, NoiseFunction.Sampler low, NoiseFunction.Sampler high,
            NoiseFunction.Sampler main)
            throws ReflectiveOperationException {
        this.original = original;
        this.low = low;
        this.high = high;
        this.main = main;
        owner = SEEDS.computeIfAbsent(new Seed(start(low), start(high), start(main), low.xzScale(), low.yScale()),
                k -> k);
    }

    private static NoiseStack stack(NoiseFunction.Sampler sampler) { return (NoiseStack) sampler.noise(); }

    private static Object read(Class<?> type, String name, Object from) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(from);
    }

    private static double start(NoiseFunction.Sampler sampler) throws ReflectiveOperationException {
        return (double) read(GradientNoise.class, "offsetX", stack(sampler).getLayer(0));
    }

    /** Leave the original sampler in place if the interpolation graph doesn't match. */
    public static DensitySampler wrap(DensitySampler sampler, DensitySampler choice) {
        try {
            if (sampler instanceof LerpFunction.Sampler lerp && lerp.first() instanceof NoiseFunction.Sampler low
                    && lerp.second() instanceof NoiseFunction.Sampler high
                    && choice instanceof NoiseFunction.Sampler main)
                return new PreviewCorners(sampler, low, high, main);
        } catch (ReflectiveOperationException | RuntimeException e) {
            RoadLog.failed("Preparing the editor's noise", e);
        }
        return sampler;
    }

    public static NoiseLattice open(WorldPreview.Session session) throws ReflectiveOperationException {
        var source = session.level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator generator)) return null;
        var settings = generator.generatorSettings().value();
        var found = new PreviewCorners[1];
        // Probe the final density function to find the sampler this world actually uses.
        // Clear the probe even if sampling fails.
        PROBE.set(found);
        try {
            var density = source.randomState().getSampler(settings.noiseRouter().finalDensity());
            for (int y = settings.seaLevel() & ~7; found[0] == null && y < settings.seaLevel() + 128; y += 8)
                density.sampleValue(SamplerContext.EMPTY_UNCACHED, 0, y, 0);
        } finally {
            PROBE.remove();
        }
        var corners = found[0];
        var cells = settings.noiseSettings();
        if (corners == null || ((cells.minY() | cells.height()) & 7) != 0) return null;
        // Convert cell coordinates to blocks. One cell spans 4 × 8 × 4 blocks.
        corners.shape = new NoiseLattice.Shape(corners.low.xzScale() * 4, corners.low.yScale() * 8,
                corners.main.xzScale() * 4, corners.main.yScale() * 8,
                smear(corners.low), smear(corners.main), 1.0E-7F, cells.minY() >> 3, (cells.height() >> 3) + 1);
        return new NoiseLattice(session, corners);
    }

    private static double smear(NoiseFunction.Sampler sampler) throws ReflectiveOperationException {
        return (double) read(SmearedPerlinNoise.class, "fudgeYScale", stack(sampler).getLayer(0));
    }

    @Override
    public void tables(int[] permutations, double[] offsets) throws ReflectiveOperationException {
        var banks = new NoiseStack[]{stack(low), stack(high), stack(main)};
        for (int i = 0; i < 40; i++) {
            Object layer = ((Object[]) read(NoiseStack.class, "layers", banks[i / 16]))[i % 16];
            var noise = banks[i / 16].getLayer(i % 16);
            if (noise.getClass() != SmearedPerlinNoise.class
                    || (double) read(layer.getClass(), "frequency", layer) != Math.scalb(1.0, -(i % 16)))
                throw new IllegalArgumentException("Unrecognised octaves");
            float amplitude = (float) read(layer.getClass(), "amplitude", layer);
            int first = i < 32 ? 509 : 508;
            if (i == 0 || i == 32)
                offsets[first] = amplitude;
            else if (amplitude != Math.scalb((float) offsets[first], i % 16))
                throw new IllegalArgumentException("Unrecognised octaves");
            offsets[i * 3] = (double) read(GradientNoise.class, "offsetX", noise);
            offsets[i * 3 + 1] = (double) read(GradientNoise.class, "offsetY", noise);
            offsets[i * 3 + 2] = (double) read(GradientNoise.class, "offsetZ", noise);
            byte[] values = (byte[]) read(GradientNoise.class, "perms", noise);
            for (int j = 0; j < 256; j++)
                permutations[i * 256 + j] = values[j] & 255;
        }
    }

    @Override
    public String shader() { return "noise32"; }

    @Override
    public double combine(double lo, double hi, double weight) {
        float choice = Math.clamp((float) weight + 0.5F, 0.0F, 1.0F);
        return choice == 0 ? (float) lo : choice == 1 ? (float) hi : Mth.lerp(choice, (float) lo, (float) hi);
    }

    @Override
    public double value(int x, int y, int z) {
        return original.sampleValue(SamplerContext.EMPTY_UNCACHED, x * 4, y * 8, z * 4);
    }

    @Override
    public Object owner() { return owner; }

    @Override
    public NoiseLattice.Shape shape() { return shape; }

    @Override
    public float sampleValue(SamplerContext context, int x, int y, int z) {
        if (NoiseLattice.current != null && ((x | z) & 3) == 0 && (y & 7) == 0) {
            double value = NoiseLattice.at(owner, x >> 2, y >> 3, z >> 2);
            if (!Double.isNaN(value)) return (float) value;
        }
        var probe = PROBE.get();
        if (probe != null) probe[0] = this;
        return original.sampleValue(context, x, y, z);
    }

    private static boolean whole(int size, int first, int step, int cell) {
        return (first & cell - 1) == 0 && (size == 1 || step == cell);
    }

    @Override
    public void sampleVolume(SamplerContext context, DensityBuffer output, DensityVolume volume) {
        if (NoiseLattice.current == null || !whole(volume.sizeX(), volume.minBlockX(), volume.stepBlockX(), 4)
                || !whole(volume.sizeY(), volume.minBlockY(), volume.stepBlockY(), 8)
                || !whole(volume.sizeZ(), volume.minBlockZ(), volume.stepBlockZ(), 4) || !read(output, volume))
            original.sampleVolume(context, output, volume);
    }

    // A cache miss invalidates the whole volume. The fallback sampler starts writing at index zero.
    private boolean read(DensityBuffer output, DensityVolume volume) {
        int index = 0;
        for (int z = 0; z < volume.sizeZ(); z++)
            for (int x = 0; x < volume.sizeX(); x++)
                for (int y = 0; y < volume.sizeY(); y++) {
                    double value = NoiseLattice.at(owner, volume.blockX(x) >> 2, volume.blockY(y) >> 3,
                            volume.blockZ(z) >> 2);
                    if (Double.isNaN(value)) return false;
                    output.set(index++, (float) value);
                }
        return true;
    }
}
