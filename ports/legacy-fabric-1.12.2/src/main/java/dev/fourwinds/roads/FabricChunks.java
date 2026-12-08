package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtIntArray;
import net.minecraft.nbt.NbtList;
import net.minecraft.nbt.NbtString;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.BlockView;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;

/**
 * What the rammers keep with a chunk on Legacy Fabric 1.12.2 ({@link RoadBases}): the ground under every block of
 * road a rammer laid, and the floor of the generated roads. Saved in the chunk's {@code Level} data as
 * {@code fourwindsroadworks:road_ground}, by a mixin into the chunk storage.
 */
public final class FabricChunks {
    static final String TAG = FabricTools.ID + ":road_ground";
    private static final Map<Chunk,RoadBases<BlockState>> CHUNKS = Collections.synchronizedMap(new WeakHashMap<>());

    private FabricChunks() {}

    private static RoadBases<BlockState> of(Chunk chunk, boolean make) {
        RoadBases<BlockState> roads = CHUNKS.get(chunk);
        if (roads == null && make) CHUNKS.put(chunk, roads = new RoadBases<>());
        return roads;
    }

    private static Chunk loadedChunk(World world, int x, int z) {
        return world.blockExists(new BlockPos(x, 0, z)) ? world.getChunk(x >> 4, z >> 4) : null;
    }

    static String dimension(World world) { return String.valueOf(world.dimension.getDimensionType().getId()); }

    /** The ground kept under a road block; for a block just broken, what it had until the end of the tick. */
    static BlockState ground(BlockView view, BlockPos pos) {
        if (!(view instanceof World)) return null;
        World world = (World)view;
        Chunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        RoadBases<BlockState> roads = chunk == null ? null : of(chunk, false);
        BlockState ground = roads == null ? null : roads.ground(pos.getX(), pos.getY(), pos.getZ());
        if (ground != null) return ground;
        return RoadBases.recentlyRemoved(dimension(world), pos.getX(), pos.getY(), pos.getZ());
    }

    static void put(World world, int x, int y, int z, BlockState ground) {
        Chunk chunk = loadedChunk(world, x, z);
        if (chunk == null) return;
        of(chunk, true).put(x, y, z, ground);
        chunk.setModified();
    }

    static void removed(World world, BlockPos pos) {
        if (world.isClient) return;
        Chunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        RoadBases<BlockState> roads = chunk == null ? null : of(chunk, false);
        if (roads != null && roads.removed(dimension(world), pos.getX(), pos.getY(), pos.getZ())) chunk.setModified();
    }

    /** A block of a road this mod generated: a rammer leaves it as it is. */
    public static void floor(World world, int x, int y, int z) {
        Chunk chunk = loadedChunk(world, x, z);
        if (chunk != null) of(chunk, true).floor(x, y, z);
    }

    static boolean isFloor(World world, int x, int y, int z) {
        Chunk chunk = loadedChunk(world, x, z);
        RoadBases<BlockState> roads = chunk == null ? null : of(chunk, false);
        return roads != null && roads.isFloor(x, y, z);
    }

    // ---- saving --------------------------------------------------------------------------------------------

    /** A ground as text: {@code mod:block:meta}. */
    static String id(BlockState ground) {
        return Block.REGISTRY.getIdentifier(ground.getBlock()) + ":" + ground.getBlock().getData(ground);
    }

    static BlockState byId(String id) {
        int colon = id.lastIndexOf(':');
        if (colon <= 0) return null;
        Identifier name = new Identifier(id.substring(0, colon));
        if (!Block.REGISTRY.containsKey(name)) return null;
        try {
            // Block.get by name: the registry's own get has no shared name on the dedicated server.
            return Block.get(name.toString()).stateFromData(Integer.parseInt(id.substring(colon + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Into the chunk's {@code Level} data, as it is saved. */
    public static void save(Chunk chunk, NbtCompound level) {
        RoadBases<BlockState> roads = of(chunk, false);
        if (roads == null || roads.isEmpty()) return;
        RoadBases.Saved saved = roads.save(FabricChunks::id);
        NbtCompound tag = new NbtCompound();
        NbtList palette = new NbtList();
        for (String name : saved.palette) palette.add(new NbtString(name));
        tag.put("palette", palette);
        tag.put("keys", new NbtIntArray(saved.keys));
        tag.put("grounds", new NbtIntArray(saved.grounds));
        tag.put("floor", new NbtIntArray(saved.floor));
        level.put(TAG, tag);
    }

    /** From the chunk's {@code Level} data, as it is read. */
    public static void load(Chunk chunk, NbtCompound level) {
        if (chunk == null || !level.contains(TAG, 10)) return;
        NbtCompound tag = level.getCompound(TAG);
        NbtList list = tag.getList("palette", 8);
        List<String> palette = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) palette.add(list.getString(i));
        RoadBases.Saved saved = new RoadBases.Saved(palette, tag.getIntArray("keys"), tag.getIntArray("grounds"), tag.getIntArray("floor"));
        CHUNKS.put(chunk, RoadBases.load(saved, FabricChunks::byId));
    }
}
