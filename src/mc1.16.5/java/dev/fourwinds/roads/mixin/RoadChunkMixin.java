package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.RoadBases;
import dev.fourwinds.roads.RoadChunks;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The road data of a live chunk, carried over from the chunk it was generated as. */
@Mixin(LevelChunk.class)
abstract class RoadChunkMixin implements RoadChunks.Holder {
    @Unique private RoadBases<Block> fourwinds$roads;
    @Override public RoadBases<Block> fourwinds$roads() { return fourwinds$roads; }
    @Override public void fourwinds$setRoads(RoadBases<Block> roads) { fourwinds$roads = roads; }

    @Inject(method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/ProtoChunk;)V", at = @At("RETURN"))
    private void fourwinds$fromProto(Level level, ProtoChunk proto, CallbackInfo ci) {
        if (proto instanceof RoadChunks.Holder) fourwinds$roads = ((RoadChunks.Holder)proto).fourwinds$roads();
    }
}
