package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.PlainServer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Translate saved road blocks before palette lookup when the server has disabled rammer content. */
@Mixin(SerializableChunkData.class)
abstract class PlainChunkMixin {
    @ModifyVariable(method = "parse", at = @At("HEAD"), argsOnly = true)
    private static CompoundTag fourwinds$plain(CompoundTag tag) { return PlainServer.plain(tag); }
}
