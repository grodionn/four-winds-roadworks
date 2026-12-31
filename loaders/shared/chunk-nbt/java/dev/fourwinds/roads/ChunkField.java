package dev.fourwinds.roads;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.chunk.ChunkAccess;

public final class ChunkField<T> {
    private final String name;
    private final Supplier<T> factory;
    private final Codec<T> codec;

    ChunkField(String name, Supplier<T> factory, Codec<T> codec) {
        this.name = name;
        this.factory = factory;
        this.codec = codec;
    }

    @SuppressWarnings("unchecked")
    public T get(ChunkAccess chunk) { return (T)RoadChunkStorage.fields(chunk).computeIfAbsent(name, key -> factory.get()); }
    public boolean has(ChunkAccess chunk) { return RoadChunkStorage.fields(chunk).containsKey(name); }
    public void set(ChunkAccess chunk, T value) { RoadChunkStorage.fields(chunk).put(name, value); }
    public void remove(ChunkAccess chunk) { RoadChunkStorage.fields(chunk).remove(name); }

    // Read fields independently. A bad entry shouldn't prevent the other road data from loading.
    public static void load(ChunkAccess chunk, CompoundTag root) {
        var data = RoadGame.compoundOf(root, FourWinds.ID);
        if (data.isEmpty()) return;
        for (var field : RoadData.ALL) field.decode(RoadChunkStorage.fields(chunk), data);
    }

    private void decode(Map<String, Object> values, CompoundTag data) {
        var tag = data.get(name);
        if (tag != null) codec.parse(NbtOps.INSTANCE, tag).resultOrPartial(LogUtils.getLogger()::warn)
                .ifPresent(value -> values.put(name, value));
    }

    public static void save(ChunkAccess chunk, CompoundTag root) {
        if (RoadChunkStorage.fields(chunk).isEmpty()) return;
        var data = new CompoundTag();
        for (var field : RoadData.ALL) field.encode(chunk, data);
        if (!data.isEmpty()) root.put(FourWinds.ID, data);
    }

    private void encode(ChunkAccess chunk, CompoundTag data) {
        if (has(chunk)) data.put(name, codec.encodeStart(NbtOps.INSTANCE, get(chunk)).result().orElseThrow());
    }
}
