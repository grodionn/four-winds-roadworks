package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.gen.RoadClearance;
import net.minecraft.world.level.levelgen.feature.BlockBlobFeature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// A boulder can replace the ground supporting a planned road and leave a hole underneath it.
@Mixin(BlockBlobFeature.class)
abstract class BlockBlobFeatureMixin {
    @Inject(method = "place", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$clearOfRoads(FeaturePlaceContext<?> context,
            CallbackInfoReturnable<Boolean> callback) {
        if (RoadClearance.keepsBoulderOff(context.level(), context.origin())) callback.setReturnValue(false);
    }
}
