package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.travel.RoadPace;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// The road speed bonus is decided on the server, once a tick for each player.
@Mixin(ServerPlayer.class)
abstract class RoadPaceMixin {
    @Unique private RoadPace fourwinds$pace;

    @Inject(method = "tick()V", at = @At("TAIL"), require = 0)
    private void fourwinds$pace(CallbackInfo ci) {
        if (fourwinds$pace == null) fourwinds$pace = new RoadPace();
        fourwinds$pace.tick((ServerPlayer)(Object)this);
    }
}
