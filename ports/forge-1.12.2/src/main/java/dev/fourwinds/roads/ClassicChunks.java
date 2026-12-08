package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/**
 * What the rammers keep with a chunk on Forge 1.12.2 ({@link RoadBases}): the ground under every block of road a
 * rammer laid, and the floor of the generated roads. Saved in the chunk's data as
 * {@code fourwindsroadworks:road_ground}, through Forge's chunk data events.
 */
final class ClassicChunks {
    static final String TAG = ClassicRoadMod.ID + ":road_ground";
    private static final Map<Chunk,RoadBases<IBlockState>> CHUNKS = Collections.synchronizedMap(new WeakHashMap<>());

    private ClassicChunks() {}

    private static RoadBases<IBlockState> of(Chunk chunk, boolean make) {
        RoadBases<IBlockState> roads = CHUNKS.get(chunk);
        if (roads == null && make) CHUNKS.put(chunk, roads = new RoadBases<>());
        return roads;
    }

    private static Chunk loadedChunk(World world, int x, int z) {
        return world.isBlockLoaded(new BlockPos(x, 0, z)) ? world.getChunk(x >> 4, z >> 4) : null;
    }

    /** The ground kept under a road block; for a block just broken, what it had until the end of the tick. */
    static IBlockState ground(IBlockAccess access, BlockPos pos) {
        if (!(access instanceof World)) return null;
        World world = (World)access;
        Chunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        RoadBases<IBlockState> roads = chunk == null ? null : of(chunk, false);
        IBlockState ground = roads == null ? null : roads.ground(pos.getX(), pos.getY(), pos.getZ());
        if (ground != null) return ground;
        return RoadBases.recentlyRemoved(String.valueOf(world.provider.getDimension()), pos.getX(), pos.getY(), pos.getZ());
    }

    static void put(World world, int x, int y, int z, IBlockState ground) {
        Chunk chunk = loadedChunk(world, x, z);
        if (chunk == null) return;
        of(chunk, true).put(x, y, z, ground);
        chunk.markDirty();
    }

    static void removed(World world, BlockPos pos) {
        if (world.isRemote) return;
        Chunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        RoadBases<IBlockState> roads = chunk == null ? null : of(chunk, false);
        if (roads != null && roads.removed(String.valueOf(world.provider.getDimension()), pos.getX(), pos.getY(), pos.getZ()))
            chunk.markDirty();
    }

    /** A block of a road this mod generated: a rammer leaves it as it is. */
    static void floor(World world, int x, int y, int z) {
        Chunk chunk = loadedChunk(world, x, z);
        if (chunk != null) of(chunk, true).floor(x, y, z);
    }

    static boolean isFloor(World world, int x, int y, int z) {
        Chunk chunk = loadedChunk(world, x, z);
        RoadBases<IBlockState> roads = chunk == null ? null : of(chunk, false);
        return roads != null && roads.isFloor(x, y, z);
    }

    // ---- saving --------------------------------------------------------------------------------------------

    /** A ground as text: {@code mod:block:meta}. */
    static String id(IBlockState ground) {
        return ground.getBlock().getRegistryName() + ":" + ground.getBlock().getMetaFromState(ground);
    }

    @SuppressWarnings("deprecation")
    static IBlockState byId(String id) {
        int colon = id.lastIndexOf(':');
        if (colon <= 0) return null;
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id.substring(0, colon)));
        if (block == null || !ForgeRegistries.BLOCKS.containsKey(new ResourceLocation(id.substring(0, colon)))) return null;
        try {
            return block.getStateFromMeta(Integer.parseInt(id.substring(colon + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SubscribeEvent public static void save(ChunkDataEvent.Save event) {
        RoadBases<IBlockState> roads = of(event.getChunk(), false);
        if (roads == null || roads.isEmpty()) return;
        RoadBases.Saved saved = roads.save(ClassicChunks::id);
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagList palette = new NBTTagList();
        for (String name : saved.palette) palette.appendTag(new NBTTagString(name));
        tag.setTag("palette", palette);
        tag.setTag("keys", new NBTTagIntArray(saved.keys));
        tag.setTag("grounds", new NBTTagIntArray(saved.grounds));
        tag.setTag("floor", new NBTTagIntArray(saved.floor));
        event.getData().setTag(TAG, tag);
    }

    @SubscribeEvent public static void load(ChunkDataEvent.Load event) {
        if (!event.getData().hasKey(TAG, Constants.NBT.TAG_COMPOUND)) return;
        NBTTagCompound tag = event.getData().getCompoundTag(TAG);
        NBTTagList list = tag.getTagList("palette", Constants.NBT.TAG_STRING);
        List<String> palette = new ArrayList<>();
        for (int i = 0; i < list.tagCount(); i++) palette.add(list.getStringTagAt(i));
        RoadBases.Saved saved = new RoadBases.Saved(palette, tag.getIntArray("keys"), tag.getIntArray("grounds"), tag.getIntArray("floor"));
        CHUNKS.put(event.getChunk(), RoadBases.load(saved, ClassicChunks::byId));
    }
}
