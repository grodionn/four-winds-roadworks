package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.blending.Blender;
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
        var settings = generator.generatorSettings().value();
        int minX = cx << 4, minZ = cz << 4, height = RoadGame.maxY(level) - from;
        var volume = new DensityVolume(16, height, 16, minX, from, minZ);
        int sea = settings.seaLevel();
        var lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        var water = new Aquifer.FluidStatus(sea, settings.defaultFluid());
        Aquifer.FluidPicker fluids = (x, y, z) -> y < Math.min(-54, sea) ? lava : water;
        var opaque = Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
        try (var noise = new NoiseChunk(source.randomState(), null, settings, fluids, Blender.empty(), volume);
                var density = noise.cachingSamplers().get(settings.noiseRouter().finalDensity()).sampleVolume(volume)) {
            var aquifer = noise.aquifer();
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    int column = x | z << 4, highest = from - 1, floor = from - 1;
                    for (int y = volume.sizeY() - 1; y >= 0 && floor < from; y--) {
                        int blockY = volume.blockY(y);
                        var state = aquifer.computeSubstance(minX + x, blockY, minZ + z,
                                density.get(volume.indexUnchecked(x, y, z)));
                        if (state == null) state = settings.defaultBlock();
                        if (state.isAir()) continue;
                        if (highest < from) highest = blockY;
                        if (opaque.test(state)) floor = blockY;
                    }
                    top[column] = highest;
                    bed[column] = floor;
                }
        }
        return true;
    }
}
