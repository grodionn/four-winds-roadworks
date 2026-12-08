package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricPack;
import net.minecraft.entity.Entity;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** A paving pack destroyed on the ground (burnt, blown up) drops what it held, as a bundle does. */
@Mixin(ItemEntity.class)
abstract class RammerPackEntityMixin extends Entity {
    @Shadow private int health;
    @Unique private boolean fourwinds$whole;

    private RammerPackEntityMixin(World world) { super(world); }

    @Inject(method = "damage", at = @At("HEAD"))
    private void fourwinds$before(DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) { fourwinds$whole = !removed; }

    @Inject(method = "damage", at = @At("RETURN"))
    private void fourwinds$after(DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) {
        if (fourwinds$whole && removed && health <= 0) FabricPack.destroyed((ItemEntity)(Object)this);
    }
}
