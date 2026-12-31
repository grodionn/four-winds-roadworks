package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;

/** Survey a private chunk so sampling the generator never publishes a half-built chunk. */
public final class ScratchChunk {
    private ScratchChunk() {}

    /**
     * Store surface and ocean-floor heights at {@code x | (z << 4)}. Ignore blocks below {@code from}. Return
     * false when the generator doesn't support a noise survey.
     */
    public static boolean heights(ServerLevel level, int cx, int cz, int from, int[] top, int[] bed) {
        var height = LevelHeightAccessor.create(from, RoadGame.maxY(level) - from);
        var chunk = new ProtoChunk(new ChunkPos(cx, cz), UpgradeData.EMPTY, height,
                PalettedContainerFactory.create(level.registryAccess()), null);
        if (!RoadVersion.fillNoise(level, chunk)) return false;
        for (int i = 0; i < 256; i++) {
            top[i] = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, i & 15, i >> 4);
            bed[i] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, i & 15, i >> 4);
        }
        return true;
    }
}
