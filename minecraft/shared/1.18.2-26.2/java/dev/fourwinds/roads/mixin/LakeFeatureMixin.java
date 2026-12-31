package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.gen.RoadClearance;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.LakeFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Check the planned route so lake placement doesn't depend on which feature ran first.
@Mixin(LakeFeature.class)
abstract class LakeFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$clearOfRoads(FeaturePlaceContext<LakeFeature.Configuration> context,
            CallbackInfoReturnable<Boolean> callback) {
        if (RoadClearance.keepsLakeOff(context.level(), context.origin())) callback.setReturnValue(false);
    }
}
