package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.travel.RoadMaps;
import net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(WanderingTrader.class)
abstract class RoadMapTraderMixin {
    @Inject(method = "updateTrades", at = @At("RETURN"))
    private void fourwinds$roadMap(CallbackInfo ci) {
        var self = (WanderingTrader) (Object) this;
        RoadMaps.trader(self, self.getOffers());
    }
}
