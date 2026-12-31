package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.Generation116;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// The Overworld is opened before any of its chunks is generated and before a new world is given its spawn point.
@Mixin(ServerLevel.class)
abstract class ServerLevelOpenMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void fourwinds$opened(CallbackInfo ci) {
        var level = (ServerLevel)(Object)this;
        if (level.dimension() == Level.OVERWORLD) Generation116.opened(level);
    }
}
