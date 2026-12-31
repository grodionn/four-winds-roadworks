package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import java.util.Arrays;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.apache.logging.log4j.LogManager;

/** One field of the chunk's {@code fourwindsroadworks} compound. */
public final class ChunkField<T> {
    /** 1.16.5 saves through 0.6.1 stored rammer ground and generated road floors under this single key. */
    private static final String OLD_GROUND = FourWinds.ID + ":road_ground";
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

    public static void load(ChunkAccess chunk, CompoundTag root) {
        var values = RoadChunkStorage.fields(chunk);
        var data = RoadGame.compoundOf(root, FourWinds.ID);
        for (var field : RoadData.ALL) field.decode(values, data);
        if (root.contains(OLD_GROUND, 10)) loadOld(values, root.getCompound(OLD_GROUND));
    }

    // Split the old floor array into the sorted tread data. Prefer current fields if both formats are present.
    private static void loadOld(Map<String, Object> values, CompoundTag old) {
        var ground = RoadData.GROUND;
        if (!values.containsKey(ground.name)) ground.decode(values, wrap(ground.name, old));
        var tread = RoadData.TREAD;
        int[] floors = old.getIntArray("floor");
        if (floors.length == 0 || values.containsKey(tread.name)) return;
        floors = floors.clone();
        Arrays.sort(floors);
        var tag = new CompoundTag();
        tag.putIntArray("floors", floors);
        values.put(tread.name, tag);
    }

    private static CompoundTag wrap(String name, CompoundTag value) {
        var data = new CompoundTag();
        data.put(name, value);
        return data;
    }

    private void decode(Map<String, Object> values, CompoundTag data) {
        var tag = data.get(name);
        if (tag != null) codec.parse(NbtOps.INSTANCE, tag).resultOrPartial(LogManager.getLogger("Four Winds Roadworks")::warn)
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
