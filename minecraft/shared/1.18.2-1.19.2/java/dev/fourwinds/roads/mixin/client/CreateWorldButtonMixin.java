package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.SettingsScreen;
import dev.fourwinds.roads.config.SettingsLink;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reset the pending road settings for each new create-world screen
 * so one world doesn't inherit a cancelled setup.
 */
@Mixin(CreateWorldScreen.class)
abstract class CreateWorldButtonMixin extends Screen {
    private CreateWorldButtonMixin(Component title) { super(title); }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void fourwinds$forget(CallbackInfo ci) { SettingsLink.forNewWorld(null); }

    // The two centred vanilla buttons occupy 310 pixels.
    @Inject(method = "init", at = @At("TAIL"))
    private void fourwinds$addButton(CallbackInfo ci) {
        addRenderableWidget(SettingsScreen.createWorldButton(this, 5, height - 28, Math.max(20, Math.min(100, width / 2 - 165))));
    }
}
