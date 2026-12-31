package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.SavedWorldEditor;
import dev.fourwinds.roads.client.SettingsGui;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.worldselection.EditWorldScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelStorageSource.LevelStorageAccess;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EditWorldScreen.class)
abstract class EditWorldButtonMixin extends Screen {
    @Shadow @Final private LevelStorageAccess levelAccess;

    private EditWorldButtonMixin(Component title) { super(title); }

    @Inject(method = "init", at = @At("TAIL"))
    private void fourwinds$addButton(CallbackInfo ci) {
        Button.OnPress press = b -> SavedWorldEditor.open(this, levelAccess,
                (list, id) -> minecraft.createWorldOpenFlows().openWorld(id,
                        () -> SettingsGui.show(minecraft, list)),
                list -> minecraft.disconnect(list, false));
        addRenderableWidget(Button.builder(SavedWorldEditor.label(), press).bounds(5, 5, 88, 20).build());
    }
}
