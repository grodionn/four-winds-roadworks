package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.Minecraft;
import net.minecraft.util.thread.ReentrantBlockableEventLoop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * During world loading, {@code runTick(false)} renders the map but leaves input tasks queued.
 * Drain the queue while the preview is open.
 * Defer Back until the first full tick because the load loop still reads the integrated server.
 * Hook runTick instead of the load method.
 * Forge 1.18.2 changes the latter's signature, leaving it without an SRG name.
 */
@Mixin(Minecraft.class)
abstract class PreviewWaitMixin extends ReentrantBlockableEventLoop<Runnable> {
    PreviewWaitMixin(String name) { super(name); }

    @Inject(method = "runTick", at = @At("HEAD"))
    private void fourwinds$previewTasks(boolean renderLevel, CallbackInfo ci) {
        if (renderLevel)
            WorldPreview.worldLoadReturned();
        else if (WorldPreview.shown != null) runAllTasks();
    }

    @Inject(method = "stop", at = @At("HEAD"))
    private void fourwinds$stopPreview(CallbackInfo ci) { WorldPreview.clientStopping(); }

    @Inject(method = "close", at = @At("HEAD"), remap = false)
    private void fourwinds$closePreview(CallbackInfo ci) { WorldPreview.clientClosing(); }
}
