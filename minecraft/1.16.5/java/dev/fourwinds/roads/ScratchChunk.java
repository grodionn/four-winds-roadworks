package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.levelgen.Heightmap;

/** Survey a private chunk so sampling the generator never publishes a half-built chunk. */
public final class ScratchChunk {
    private ScratchChunk() {}

    /**
     * Store surface and floor heights at {@code x | (z << 4)}. Minecraft 1.16.5 always starts at y = 0, so the
     * caller's lower bound is unused.
     */
    public static boolean heights(ServerLevel level, int cx, int cz, int from, int[] top, int[] bed) {
        var chunk = new ProtoChunk(new ChunkPos(cx, cz), UpgradeData.EMPTY);
        if (!RoadVersion.fillNoise(level, chunk)) return false;
        for (int i = 0; i < 256; i++) {
            top[i] = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, i & 15, i >> 4);
            bed[i] = chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, i & 15, i >> 4);
        }
        return true;
    }
}
