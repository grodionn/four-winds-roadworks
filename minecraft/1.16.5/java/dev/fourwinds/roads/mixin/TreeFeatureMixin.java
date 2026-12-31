package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.Generation116;
import dev.fourwinds.roads.gen.RoadClearance;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.feature.TreeFeature;
import net.minecraft.world.level.levelgen.feature.configurations.TreeConfiguration;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Keep trunks and canopies clear of planned roads. Cutting through them later would leave partial trees.
@Mixin(TreeFeature.class)
abstract class TreeFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$clearOfRoads(WorldGenLevel level, ChunkGenerator generator, Random random, BlockPos origin,
            TreeConfiguration config, CallbackInfoReturnable<Boolean> callback) {
        // Classic worlds have no network plan to query.
        if (!Generation116.classic(level.getLevel()) && RoadClearance.keepsTreeOff(level, origin)) callback.setReturnValue(false);
    }
}
