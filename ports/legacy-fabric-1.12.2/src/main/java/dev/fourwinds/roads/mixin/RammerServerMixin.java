package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricTools;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The server's events for the rammers: the settings before the worlds load, every tick, the stop. */
@Mixin(MinecraftServer.class)
abstract class RammerServerMixin {
    @Inject(method = "run", at = @At("HEAD"))
    private void fourwinds$aboutToStart(CallbackInfo ci) { FabricTools.serverAboutToStart(); }

    @Inject(method = "setupWorld()V", at = @At("TAIL"))
    private void fourwinds$tick(CallbackInfo ci) { FabricTools.tick((MinecraftServer)(Object)this); }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void fourwinds$stopped(CallbackInfo ci) { FabricTools.serverStopped(); }
}
