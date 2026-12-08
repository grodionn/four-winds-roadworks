package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.RoadChunks;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ImposterProtoChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Saves and loads {@code fourwindsroadworks:road_ground} with the chunk, on Forge and Fabric alike. */
@Mixin(ChunkSerializer.class)
abstract class RoadChunkNbtMixin {
    @Inject(method = "read", at = @At("RETURN"))
    private static void fourwinds$loadRoads(ServerLevel level, StructureManager templates, PoiManager poi, ChunkPos pos,
                                            CompoundTag root, CallbackInfoReturnable<ProtoChunk> ci) {
        ProtoChunk chunk = ci.getReturnValue();
        RoadChunks.load(chunk instanceof ImposterProtoChunk ? ((ImposterProtoChunk)chunk).getWrapped() : chunk, root);
    }

    @Inject(method = "write", at = @At("RETURN"))
    private static void fourwinds$saveRoads(ServerLevel level, ChunkAccess chunk, CallbackInfoReturnable<CompoundTag> ci) {
        RoadChunks.save(chunk instanceof ImposterProtoChunk ? ((ImposterProtoChunk)chunk).getWrapped() : chunk, ci.getReturnValue());
    }
}
