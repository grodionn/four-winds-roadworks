package dev.fourwinds.roads.network;

import dev.fourwinds.roads.Holder;
import dev.fourwinds.roads.RoadGame;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;

public final class RegionBiomes {
    private final BiomeManager biomes;

    public RegionBiomes(WorldGenRegion region) {
        var generator = region.getLevel().getChunkSource().getGenerator();
        biomes = region.getBiomeManager().withDifferentSource(generator.getBiomeSource());
    }

    public Holder<Biome> at(BlockPos pos) { return RoadGame.holder(biomes.getBiome(pos)); }

    public static Holder<Biome> sample(WorldGenRegion region, int x, int y, int z) {
        return RoadGame.holder(region.getNoiseBiome(x >> 2, y >> 2, z >> 2));
    }
}
