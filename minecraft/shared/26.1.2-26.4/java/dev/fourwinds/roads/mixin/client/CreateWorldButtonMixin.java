package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.SettingsScreen;
import dev.fourwinds.roads.config.SettingsLink;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reset the pending road settings for each new create-world screen
 * so one world doesn't inherit a cancelled setup.
 */
@Mixin(CreateWorldScreen.class)
abstract class CreateWorldButtonMixin extends Screen {
    @Unique private AbstractWidget fourwinds$button;

    private CreateWorldButtonMixin(Component title) { super(title); }

    @Inject(method = "<init>", at = @At("RETURN"))
    private void fourwinds$forget(CallbackInfo ci) { SettingsLink.forNewWorld(null); }

    @Inject(method = "init", at = @At("TAIL"))
    private void fourwinds$addButton(CallbackInfo ci) {
        fourwinds$button = addRenderableWidget(SettingsScreen.createWorldButton(this, 5, height - 26, fourwinds$width()));
    }

    // The create-world screen lays out its widgets again when the window changes size, without init.
    @Inject(method = "repositionElements", at = @At("TAIL"))
    private void fourwinds$moveButton(CallbackInfo ci) {
        if (fourwinds$button == null) return;
        fourwinds$button.setY(height - 26);
        fourwinds$button.setWidth(fourwinds$width());
    }

    // The vanilla buttons occupy the central 308 pixels.
    @Unique private int fourwinds$width() { return Math.max(20, Math.min(100, width / 2 - 164)); }
}
