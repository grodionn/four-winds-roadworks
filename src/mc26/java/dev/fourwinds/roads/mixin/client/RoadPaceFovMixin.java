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
    // Since 1.21.2 the game returns 1 + effectScale * (modifier - 1); the bonus is taken out of the modifier.
    @Inject(method = "getFieldOfViewModifier(ZF)F", at = @At("RETURN"), cancellable = true, require = 0)
    private void fourwinds$steadyView(boolean firstPerson, float effectScale, CallbackInfoReturnable<Float> callback) {
        float factor = RoadPace.fieldOfViewFactor((AbstractClientPlayer)(Object)this);
        if (factor == 1) return;
        float value = callback.getReturnValueF();
        callback.setReturnValue(1 + (value - 1) * factor + effectScale * (factor - 1));
    }
}
