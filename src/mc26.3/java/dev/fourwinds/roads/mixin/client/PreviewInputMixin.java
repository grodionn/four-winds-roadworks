package dev.fourwinds.roads.mixin.client;

import com.mojang.blaze3d.platform.SDLEventHandler;
import dev.fourwinds.roads.WorldPreview;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** SDL reuses the event buffer on each poll. Nested world loads defer Minecraft.execute until after polling. */
@Mixin(SDLEventHandler.class)
abstract class PreviewInputMixin {
    @Redirect(method={"handleMouseMotionEvent", "handleMouseButtonEvent", "handleMouseWheelEvent", "handleKeyEvent"},
            at=@At(value="INVOKE", target="Lnet/minecraft/client/Minecraft;execute(Ljava/lang/Runnable;)V"),
            require=4, remap=false)
    private void fourwinds$dispatchInput(Minecraft mc,Runnable action) {
        var session=WorldPreview.shown;
        if (session!=null && !session.decision.isDone() && mc.isSameThread() && mc.gui.overlay()==null) {
            // Motion reads the coordinates and key presses read the window ID from the borrowed SDL event.
            action.run();
        } else {
            mc.execute(action);
        }
    }
}
