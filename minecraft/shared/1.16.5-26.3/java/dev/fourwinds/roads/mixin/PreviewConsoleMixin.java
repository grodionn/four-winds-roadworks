package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.dedicated.DedicatedServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The server thread is waiting for the preview, so preview commands must run on the console thread. Leave all
 * other commands queued for normal startup.
 */
@Mixin(DedicatedServer.class)
abstract class PreviewConsoleMixin {
    @Inject(method = "handleConsoleInput", at = @At("HEAD"), cancellable = true)
    private void fourwinds$previewLine(String line, CommandSourceStack source, CallbackInfo ci) {
        if (WorldPreview.consoleLine(line, source)) ci.cancel();
    }
}
