package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.gen.RoadClearance;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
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
    private void fourwinds$clearOfRoads(FeaturePlaceContext<TreeConfiguration> context,
            CallbackInfoReturnable<Boolean> callback) {
        if (RoadClearance.keepsTreeOff(context.level(), context.origin())) callback.setReturnValue(false);
    }
}
