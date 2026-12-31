package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Defer Back until the load loop returns.
 * Leaving earlier would clear the server reference while Minecraft is still using it.
 */
@Mixin(Minecraft.class)
abstract class PreviewLoadedMixin {
    @Inject(method = "doWorldLoad", at = @At("TAIL"))
    private void fourwinds$worldLoaded(CallbackInfo ci) { WorldPreview.worldLoadReturned(); }

    @Inject(method = "stop", at = @At("HEAD"))
    private void fourwinds$stopPreview(CallbackInfo ci) { WorldPreview.clientStopping(); }

    @Inject(method = "close", at = @At("HEAD"), remap = false)
    private void fourwinds$closePreview(CallbackInfo ci) { WorldPreview.clientClosing(); }
}
