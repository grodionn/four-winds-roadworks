package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeManager;

public final class RegionBiomes {
    private final BiomeManager biomes;

    public RegionBiomes(WorldGenRegion region) {
        var chunk = RoadCompat.center(region);
        var source = region.getLevel().getChunkSource();
        // Biome zoom can reach past the chunks available during decoration. Ask the generator there.
        biomes = region.getBiomeManager().withDifferentSource((x, y, z) -> {
            if (Math.abs((x >> 2) - RoadGame.chunkX(chunk)) <= 1 && Math.abs((z >> 2) - RoadGame.chunkZ(chunk)) <= 1)
                return region.getNoiseBiome(x, y, z);
            return RoadGame.biome(source, x, y, z);
        });
    }

    public Holder<Biome> at(BlockPos pos) { return biomes.getBiome(pos); }

    public static Holder<Biome> sample(WorldGenRegion region, int x, int y, int z) {
        return region.getNoiseBiome(x >> 2, y >> 2, z >> 2);
    }
}
