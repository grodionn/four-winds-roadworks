package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricChunks;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.ThreadedAnvilChunkStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The ground under the rammers' road ({@link FabricChunks}) is saved and read with the chunk's Level data. */
@Mixin(ThreadedAnvilChunkStorage.class)
abstract class RammerChunkMixin {
    @Inject(method = "putChunk", at = @At("TAIL"))
    private void fourwinds$save(Chunk chunk, World world, NbtCompound level, CallbackInfo ci) { FabricChunks.save(chunk, level); }

    @Inject(method = "getChunk(Lnet/minecraft/world/World;Lnet/minecraft/nbt/NbtCompound;)Lnet/minecraft/world/chunk/Chunk;", at = @At("RETURN"))
    private void fourwinds$load(World world, NbtCompound level, CallbackInfoReturnable<Chunk> ci) { FabricChunks.load(ci.getReturnValue(), level); }
}
