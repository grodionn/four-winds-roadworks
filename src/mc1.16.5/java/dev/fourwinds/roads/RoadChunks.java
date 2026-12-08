package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * {@link RoadBases} kept with the chunks of 1.16.5: a field the mixins add to {@code ProtoChunk} and
 * {@code LevelChunk}, carried from one to the other when a generated chunk is finished, and saved in the chunk's
 * data as {@code fourwindsroadworks:road_ground}.
 */
public final class RoadChunks {
    /** A chunk that keeps road data; the mixins add it to {@code ProtoChunk} and {@code LevelChunk}. */
    public interface Holder {
        RoadBases<Block> fourwinds$roads();
        void fourwinds$setRoads(RoadBases<Block> roads);
    }

    static final String TAG = FourWinds.ID + ":road_ground";

    private RoadChunks() {}

    private static RoadBases<Block> of(ServerLevel level, int x, int z, boolean create) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (!(chunk instanceof Holder)) return null;
        Holder holder = (Holder)chunk;
        RoadBases<Block> roads = holder.fourwinds$roads();
        if (roads == null && create) holder.fourwinds$setRoads(roads = new RoadBases<>());
        return roads;
    }

    /** The block the road at this position was made from, or null. */
    static Block ground(Level level, int x, int y, int z) {
        if (!(level instanceof ServerLevel)) return null;
        RoadBases<Block> roads = of((ServerLevel)level, x, z, false);
        Block ground = roads == null ? null : roads.ground(x, y, z);
        return ground != null ? ground : RoadBases.recentlyRemoved(level.dimension().location().toString(), x, y, z);
    }

    static void put(ServerLevel level, int x, int y, int z, Block ground) {
        RoadBases<Block> roads = of(level, x, z, true);
        if (roads == null) return;
        roads.put(x, y, z, ground);
        level.getChunkSource().getChunkNow(x >> 4, z >> 4).setUnsaved(true);
    }

    /** A road block was replaced by something else: its entry goes, kept to the end of the tick. */
    static void removed(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel)) return;
        RoadBases<Block> roads = of((ServerLevel)level, pos.getX(), pos.getZ(), false);
        if (roads != null && roads.removed(level.dimension().location().toString(), pos.getX(), pos.getY(), pos.getZ()))
            level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4).setUnsaved(true);
    }

    /** The floor of a road this mod generated. */
    static boolean isFloor(ServerLevel level, int x, int y, int z) {
        RoadBases<Block> roads = of(level, x, z, false);
        return roads != null && roads.isFloor(x, y, z);
    }

    /** While a chunk is generated: this block is the floor of the road built in it. */
    static void floor(ChunkAccess chunk, int x, int y, int z) {
        if (!(chunk instanceof Holder)) return;
        Holder holder = (Holder)chunk;
        RoadBases<Block> roads = holder.fourwinds$roads();
        if (roads == null) holder.fourwinds$setRoads(roads = new RoadBases<>());
        roads.floor(x, y, z);
    }

    public static void save(ChunkAccess chunk, CompoundTag root) {
        if (!(chunk instanceof Holder)) return;
        RoadBases<Block> roads = ((Holder)chunk).fourwinds$roads();
        if (roads == null || roads.isEmpty()) return;
        RoadBases.Saved saved = roads.save(b -> Registry.BLOCK.getKey(b).toString());
        CompoundTag tag = new CompoundTag();
        ListTag palette = new ListTag();
        for (String name : saved.palette) palette.add(StringTag.valueOf(name));
        tag.put("palette", palette);
        tag.putIntArray("keys", saved.keys);
        tag.putIntArray("grounds", saved.grounds);
        tag.putIntArray("floor", saved.floor);
        root.put(TAG, tag);
    }

    public static void load(ChunkAccess chunk, CompoundTag root) {
        if (!(chunk instanceof Holder) || !root.contains(TAG, 10)) return;
        CompoundTag tag = root.getCompound(TAG);
        ListTag names = tag.getList("palette", 8);
        List<String> palette = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) palette.add(names.getString(i));
        RoadBases.Saved saved = new RoadBases.Saved(palette, tag.getIntArray("keys"), tag.getIntArray("grounds"), tag.getIntArray("floor"));
        ((Holder)chunk).fourwinds$setRoads(RoadBases.load(saved, name -> {
            ResourceLocation id = ResourceLocation.tryParse(name);
            Block block = id == null ? Blocks.AIR : Registry.BLOCK.get(id);
            return block == Blocks.AIR ? null : block;
        }));
    }
}
