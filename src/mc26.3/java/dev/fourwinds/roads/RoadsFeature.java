package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

/** The roads as a world generation feature. On 26.x a feature is a value of its own type, with no settings here. */
record RoadsFeature() implements Feature {
    static final MapCodec<RoadsFeature> CODEC = MapCodec.unit(RoadsFeature::new);

    @Override public MapCodec<RoadsFeature> codec() { return CODEC; }

    @Override public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        return RoadFeature.place(level);
    }
}
