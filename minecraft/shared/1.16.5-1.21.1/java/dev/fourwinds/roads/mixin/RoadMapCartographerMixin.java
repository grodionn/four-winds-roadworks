package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.travel.RoadMaps;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.entity.npc.VillagerProfession;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// updateTrades runs once per profession level. Offer the road map at just one level.
@Mixin(Villager.class)
abstract class RoadMapCartographerMixin {
    @Inject(method = "updateTrades", at = @At("RETURN"))
    private void fourwinds$roadMap(CallbackInfo ci) {
        var self = (Villager) (Object) this;
        var data = self.getVillagerData();
        if (data.getProfession() == VillagerProfession.CARTOGRAPHER) RoadMaps.cartographer(self, data.getLevel(), self.getOffers());
    }
}
