package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricRoadSwitch;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The settings file, read before the worlds load. */
@Mixin(MinecraftServer.class)
abstract class RoadSettingsMixin {
    @Inject(method = "run", at = @At("HEAD"))
    private void fourwinds$aboutToStart(CallbackInfo ci) { FabricRoadSwitch.serverAboutToStart(); }
}
