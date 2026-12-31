package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.rammer.RammerHooks;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.item.ItemEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Release the contents on destruction. This predates vanilla's bundle hook. */
@Mixin(ItemEntity.class)
abstract class PackEntityMixin {
    @Inject(method = "hurt", at = @At("RETURN"))
    private void fourwinds$destroyed(DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) {
        ItemEntity self = (ItemEntity)(Object)this;
        if (self.removed && !self.level.isClientSide) RammerHooks.itemDestroyed(self);
    }
}
