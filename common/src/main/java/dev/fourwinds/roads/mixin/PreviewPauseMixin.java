package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pause between level creation and spawn selection, before any spawn chunks generate. The target methods take
 * different arguments across Minecraft versions, so the handlers only request the callback.
 */
@Mixin(MinecraftServer.class)
abstract class PreviewPauseMixin {
    @Inject(method = "createLevels", at = @At("HEAD"))
    private void fourwinds$creatingLevels(CallbackInfo ci) {
        WorldPreview.creatingLevels((MinecraftServer) (Object) this);
    }

    @Inject(method = "setInitialSpawn", at = @At("HEAD"), cancellable = true)
    private static void fourwinds$beforeSpawn(CallbackInfo ci) {
        if (WorldPreview.beforeSpawn()) ci.cancel();
    }

    @Inject(method = "setInitialSpawn", at = @At("RETURN"))
    private static void fourwinds$afterSpawn(CallbackInfo ci) {
        WorldPreview.afterSpawn();
    }

    @Inject(method = "prepareLevels", at = @At("HEAD"), cancellable = true)
    private void fourwinds$spawnArea(CallbackInfo ci) {
        if (WorldPreview.skipSpawnArea()) ci.cancel();
    }

    @Inject(method = "prepareLevels", at = @At("TAIL"))
    private void fourwinds$spawnAreaBuilt(CallbackInfo ci) {
        WorldPreview.afterSpawnArea();
    }
}
