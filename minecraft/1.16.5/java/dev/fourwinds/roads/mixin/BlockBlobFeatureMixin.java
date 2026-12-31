package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.Generation116;
import dev.fourwinds.roads.gen.RoadClearance;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;
import net.minecraft.world.level.levelgen.feature.configurations.BlockStateConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// A boulder can replace the ground supporting a planned road and leave a hole underneath it.
@Mixin(BlockBlobFeature.class)
abstract class BlockBlobFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$clearOfRoads(WorldGenLevel level, ChunkGenerator generator, Random random, BlockPos origin,
            BlockStateConfiguration config, CallbackInfoReturnable<Boolean> callback) {
        // Classic worlds have no network plan to query.
        if (!Generation116.classic(level.getLevel()) && RoadClearance.keepsBoulderOff(level, origin)) callback.setReturnValue(false);
    }
}
