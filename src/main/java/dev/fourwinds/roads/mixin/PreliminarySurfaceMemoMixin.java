package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.HeightMemo;
import net.minecraft.world.level.levelgen.NoiseChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The rough surface level shared by the noise columns of one village layout prediction; see HeightMemo.
// Only a speed-up: if another mod replaces this method, the injection is skipped.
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
