package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.network.HeightMemo;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Reuse the preliminary surface across columns of one village prediction. If the optional injection fails,
// vanilla computes the height normally.
@Mixin(NoiseChunk.class)
abstract class PreliminarySurfaceMemoMixin {
    @Inject(method = "computePreliminarySurfaceLevel", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$known(long column, CallbackInfoReturnable<Integer> callback) {
        Integer known = HeightMemo.knownSurface(column);
        if (known != null) callback.setReturnValue(known);
    }

    @Inject(method = "computePreliminarySurfaceLevel", at = @At("RETURN"), require = 0)
    private void fourwinds$remember(long column, CallbackInfoReturnable<Integer> callback) {
        HeightMemo.rememberSurface(column, callback.getReturnValue());
    }
}
