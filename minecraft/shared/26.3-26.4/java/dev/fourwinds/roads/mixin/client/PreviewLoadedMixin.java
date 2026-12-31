package dev.fourwinds.roads.mixin.client;

import com.mojang.blaze3d.platform.SDLEventHandler;
import com.mojang.blaze3d.systems.RenderSystem;
import dev.fourwinds.roads.client.PreviewScreen;
import dev.fourwinds.roads.client.SettingsScreen;
import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** In 26.3 the world loading loop normally discards keyboard and mouse events before rendering. */
@Mixin(Minecraft.class)
abstract class PreviewLoadedMixin {
    @Redirect(method = "doWorldLoad", at = @At(value = "INVOKE", target = "Lcom/mojang/blaze3d/systems/RenderSystem;pumpEvents(Lcom/mojang/blaze3d/platform/SDLEventHandler;)V"), remap = false)
    private void fourwinds$previewInput(SDLEventHandler events) {
        var session = WorldPreview.shown;
        var mc = (Minecraft) (Object) this;
        if (session != null && !session.decision.isDone() && mc.gui.overlay() == null) {
            var screen = mc.gui.screen();
            if (screen instanceof PreviewScreen || screen instanceof SettingsScreen
                    || screen instanceof ConfirmScreen) {
                RenderSystem.pollEvents(events);
                if (mc.getWindow().shouldClose()) {
                    mc.stop();
                    return;
                }
                // doWorldLoad also skips the normal tick that delivers accumulated mouse drags.
                if (mc.gui.screen() == screen && !session.decision.isDone())
                    mc.mouseHandler.handleAccumulatedMovement();
                return;
            }
        }
        RenderSystem.pumpEvents(events);
        if (mc.getWindow().shouldClose()) mc.stop();
    }

    @Inject(method = "doWorldLoad", at = @At("TAIL"))
    private void fourwinds$worldLoaded(CallbackInfo ci) { WorldPreview.worldLoadReturned(); }

    @Inject(method = "stop", at = @At("HEAD"))
    private void fourwinds$stopPreview(CallbackInfo ci) { WorldPreview.clientStopping(); }

    @Inject(method = "close", at = @At("HEAD"), remap = false)
    private void fourwinds$closePreview(CallbackInfo ci) { WorldPreview.clientClosing(); }
}
