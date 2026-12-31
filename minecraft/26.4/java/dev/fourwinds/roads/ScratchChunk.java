package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.context.ContextMap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;

/**
 * Evaluate density and aquifers without placing blocks.
 * The survey only needs the surface and ocean-floor heights.
 */
public final class ScratchChunk {
    private ScratchChunk() {}

    /**
     * Store each column at {@code x | (z << 4)}. An empty column reads {@code from - 1}. Return false if this
     * generator doesn't support a noise survey.
     */
    public static boolean heights(ServerLevel level, int cx, int cz, int from, int[] top, int[] bed) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator generator)) return false;
        sample(generator.generatorSettings().value(), source.randomState(), cx, cz, from, RoadGame.maxY(level), top, bed);
        return true;
    }

    static void sample(NoiseGeneratorSettings settings, RandomState state, int cx, int cz, int from, int to,
            int[] top, int[] bed) {
        int minX = cx << 4, minZ = cz << 4, height = to - from;
        var volume = new DensityVolume(16, height, 16, minX, from, minZ);
        int sea = settings.seaLevel();
        var lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        var water = new Aquifer.FluidStatus(sea, settings.defaultFluid());
        Aquifer.FluidPicker fluids = (x, y, z) -> y < Math.min(-54, sea) ? lava : water;
        // prepareColumn reuses one mutable column. Copy the two heights before advancing to the next one.
        try (var noise = new NoiseChunk(state, volume, ContextMap.EMPTY,
                settings.noiseRouter().finalDensity(), settings.aquifers().orElse(null), fluids)) {
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    var column = noise.prepareColumn(x, z);
                    int index = x | z << 4;
                    top[index] = column.topBlockY();
                    bed[index] = column.findTopSolidBlockY();
                }
        }
    }
}
