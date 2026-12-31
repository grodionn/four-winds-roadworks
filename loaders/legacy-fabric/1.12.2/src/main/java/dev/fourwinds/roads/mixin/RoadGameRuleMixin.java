package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricRoadSwitch;
import net.minecraft.world.GameRuleManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The game rule {@code generateFourWindsRoads}, true unless set. */
@Mixin(GameRuleManager.class)
abstract class RoadGameRuleMixin {
    @Inject(method = "<init>", at = @At("TAIL"))
    private void fourwinds$addRule(CallbackInfo ci) { FabricRoadSwitch.addRule((GameRuleManager) (Object) this); }
}
