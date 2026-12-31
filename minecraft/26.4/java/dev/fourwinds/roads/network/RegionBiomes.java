package dev.fourwinds.roads.network;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.biome.Biome;

public final class RegionBiomes {
    private final WorldGenRegion region;

    public RegionBiomes(WorldGenRegion region) { this.region = region; }

    public Holder<Biome> at(BlockPos pos) { return sample(region, pos.getX(), pos.getY(), pos.getZ()); }

    public static Holder<Biome> sample(WorldGenRegion region, int x, int y, int z) {
        // 26.4 stores biomes per block. WorldGenRegion rejects a chunk request outside the working area
        // even when the caller asks for a read without loading.
        if (region.getCenter().getChessboardDistance(x >> 4, z >> 4) > 1) return region.getUncachedBiome(x, y, z);
        return region.getBiome(x, y, z);
    }
}
