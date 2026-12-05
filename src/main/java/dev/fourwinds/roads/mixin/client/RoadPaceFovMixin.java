package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.RoadPace;
import dev.fourwinds.roads.RoadPaceView;
import net.minecraft.client.player.AbstractClientPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// The road speed bonus leaves the field of view alone: the road is easier underfoot, not a speed potion.
@Mixin(AbstractClientPlayer.class)
abstract class RoadPaceFovMixin {
    // Up to 1.21.1 the game (and the loaders' FOV hooks) return 1 + effectScale * (modifier - 1), with the player's
    // "FOV Effects" setting as effectScale; the bonus is taken out of the modifier, so it also holds below 100 %.
    @Inject(method = "getFieldOfViewModifier()F", at = @At("RETURN"), cancellable = true, require = 0)
    private void fourwinds$steadyView(CallbackInfoReturnable<Float> callback) {
        float factor = RoadPace.fieldOfViewFactor((AbstractClientPlayer)(Object)this);
        if (factor == 1) return;
        float value = callback.getReturnValueF();
        float effectScale = RoadPaceView.effectScale();
        callback.setReturnValue(1 + (value - 1) * factor + effectScale * (factor - 1));
    }
}
