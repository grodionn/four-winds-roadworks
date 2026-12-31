package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.ServerHooks;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Open the world's settings before its first level loads and release them on shutdown. Omit target arguments
 * because 26.x dropped the progress listener from {@code createLevels}.
 */
@Mixin(MinecraftServer.class)
abstract class WorldSettingsMixin {
    @Inject(method = "createLevels", at = @At("HEAD"))
    private void fourwinds$openSettings(CallbackInfo ci) {
        ServerHooks.creatingLevels((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("TAIL"))
    private void fourwinds$closeSettings(CallbackInfo ci) {
        ServerHooks.stopped((MinecraftServer) (Object) this);
    }
}
