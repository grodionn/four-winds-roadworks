package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.ChunkField;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.PalettedContainerFactory;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.entity.ai.village.poi.PoiManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Forge 26.x hands mods the chunk's data only as a finished record, with no room for their own. The road's
 * fields are copied out when the record is made, written beside the chunk's own tags, and read back the same
 * way, under the same key as on earlier Forge builds.
 */
@Mixin(SerializableChunkData.class)
abstract class ChunkDataMixin {
    @org.spongepowered.asm.mixin.Unique
    private static final Map<SerializableChunkData, CompoundTag> FOURWINDS$PENDING = Collections.synchronizedMap(new IdentityHashMap<>());

    @Inject(method = "copyOf", at = @At("RETURN"))
    private static void fourwinds$copy(ServerLevel level, ChunkAccess chunk, CallbackInfoReturnable<SerializableChunkData> callback) {
        var root = new CompoundTag();
        ChunkField.save(chunk, root);
        if (!root.isEmpty()) FOURWINDS$PENDING.put(callback.getReturnValue(), root);
    }

    @Inject(method = "write", at = @At("RETURN"))
    private void fourwinds$write(CallbackInfoReturnable<CompoundTag> callback) {
        var root = FOURWINDS$PENDING.remove((Object)this);
        if (root != null) callback.getReturnValue().merge(root);
    }

    @Inject(method = "parse", at = @At("RETURN"))
    private static void fourwinds$parse(LevelHeightAccessor height, PalettedContainerFactory containers, CompoundTag tag,
            CallbackInfoReturnable<SerializableChunkData> callback) {
        if (callback.getReturnValue() != null && tag.contains(dev.fourwinds.roads.FourWinds.ID)) {
            var root = new CompoundTag();
            root.put(dev.fourwinds.roads.FourWinds.ID, tag.get(dev.fourwinds.roads.FourWinds.ID));
            FOURWINDS$PENDING.put(callback.getReturnValue(), root);
        }
    }

    @Inject(method = "read", at = @At("RETURN"))
    private void fourwinds$read(ServerLevel level, PoiManager poi, RegionStorageInfo region, ChunkPos pos, CallbackInfoReturnable<ProtoChunk> callback) {
        var root = FOURWINDS$PENDING.remove((Object)this);
        if (root != null) ChunkField.load(callback.getReturnValue(), root);
    }
}
