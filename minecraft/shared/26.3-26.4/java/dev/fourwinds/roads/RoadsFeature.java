package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import dev.fourwinds.roads.gen.RoadGeneration;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.Feature;

record RoadsFeature() implements Feature {
    static final MapCodec<RoadsFeature> CODEC = MapCodec.unit(RoadsFeature::new);

    @Override public MapCodec<RoadsFeature> codec() { return CODEC; }

    @Override public boolean place(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin) {
        return RoadGeneration.place(level);
    }
}
