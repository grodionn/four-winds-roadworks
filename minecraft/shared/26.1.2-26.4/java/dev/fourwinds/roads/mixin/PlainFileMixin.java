package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Convert stored entity inventories before loading them on a server without rammer items. */
@Mixin(RegionFileStorage.class)
abstract class PlainFileMixin {
    @Inject(method = "read", at = @At("RETURN"))
    private void fourwinds$plain(ChunkPos pos, CallbackInfoReturnable<CompoundTag> ci) { PlainServer.plain(ci.getReturnValue()); }
}
