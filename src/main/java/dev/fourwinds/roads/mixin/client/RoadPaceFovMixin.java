package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.RoadPace;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The road speed bonus leaves the field of view alone: the road is easier underfoot, not a speed potion.
@Mixin(AbstractClientPlayer.class)
abstract class RoadPaceFovMixin {
    @Inject(method = "getFieldOfViewModifier()F", at = @At("RETURN"), cancellable = true, require = 0)
    private void fourwinds$steadyView(CallbackInfoReturnable<Float> callback) {
        float factor = RoadPace.fieldOfViewFactor((AbstractClientPlayer)(Object)this);
        if (factor != 1) callback.setReturnValue(callback.getReturnValueF() * factor);
    }
}
