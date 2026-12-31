package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Convert carried tools before entity inventories resolve their item ids on a plain server. */
@Mixin(Entity.class)
abstract class PlainEntityMixin {
    @ModifyVariable(method = "load", at = @At("HEAD"), argsOnly = true)
    private CompoundTag fourwinds$plain(CompoundTag tag) { return PlainServer.plain(tag); }
}
