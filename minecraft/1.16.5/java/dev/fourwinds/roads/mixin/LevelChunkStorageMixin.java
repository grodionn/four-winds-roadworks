package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.RoadChunkStorage;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.ProtoChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Transfer the road data when a protochunk becomes a live chunk. */
@Mixin(LevelChunk.class)
abstract class LevelChunkStorageMixin implements RoadChunkStorage {
    @Unique private final Map<String, Object> fourwinds$values = new ConcurrentHashMap<>(4);
    @Override public Map<String, Object> fourwinds$fields() { return fourwinds$values; }

    @Inject(method = "<init>(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/level/chunk/ProtoChunk;)V", at = @At("RETURN"))
    private void fourwinds$promote(Level level, ProtoChunk source, CallbackInfo ci) {
        fourwinds$values.putAll(RoadChunkStorage.fields(source));
    }
}
