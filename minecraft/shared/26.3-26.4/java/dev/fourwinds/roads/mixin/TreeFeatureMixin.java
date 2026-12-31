package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.gen.RoadClearance;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Keep trunks and canopies clear of planned roads. Cutting through them later would leave partial trees.
@Mixin(TreeFeature.class)
abstract class TreeFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$clearOfRoads(WorldGenLevel level, ChunkGenerator generator, RandomSource random, BlockPos origin,
            CallbackInfoReturnable<Boolean> callback) {
        if (RoadClearance.keepsTreeOff(level, origin)) callback.setReturnValue(false);
    }
}
