package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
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
import net.minecraftforge.event.terraingen.PopulateChunkEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/** Forge saves the original ground and generated road positions in one tag at the root of the chunk. */
final class ClassicChunks {
    static final String TAG = ClassicRoadMod.ID + ":road_ground";
    private static final Map<Chunk, RoadBases<IBlockState>> CHUNKS = Collections.synchronizedMap(new WeakHashMap<>());

    private static final Map<Chunk, Map<BlockPos, IBlockState>> BEFORE_POPULATION =
            Collections.synchronizedMap(new WeakHashMap<>());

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
        World world = (World) access;
        Chunk chunk = loadedChunk(world, pos.getX(), pos.getZ());
        RoadBases<IBlockState> roads = chunk == null ? null : of(chunk, false);
        IBlockState ground = roads == null ? null : roads.ground(pos.getX(), pos.getY(), pos.getZ());
        if (ground != null) return ground;
        return RoadBases.recentlyRemoved(String.valueOf(world.provider.getDimension()), pos.getX(), pos.getY(),
                pos.getZ());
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
        if (roads != null
                && roads.removed(String.valueOf(world.provider.getDimension()), pos.getX(), pos.getY(), pos.getZ()))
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

    // Population of one 1.12 chunk can carve a lake into a road already paved by its neighbour.
    // The saved floor tag outlives the block. Copy only pavement that still exists when the pass starts.
    @SubscribeEvent
    public static void beforePopulation(PopulateChunkEvent.Pre event) {
        World world = event.getWorld();
        if (world.isRemote || world.provider.getDimension() != 0 || !ClassicTools.generate(world)) return;
        int cx = event.getChunkX(), cz = event.getChunkZ();
        Chunk origin = world.getChunkProvider().getLoadedChunk(cx, cz);
        if (origin == null) return;
        BEFORE_POPULATION.remove(origin);
        Map<BlockPos, IBlockState> edge = new HashMap<>();
        // Lakes can reach into the four loaded chunks around the population origin.
        for (int x = cx; x <= cx + 1; x++) {
            for (int z = cz; z <= cz + 1; z++) {
                Chunk chunk = world.getChunkProvider().getLoadedChunk(x, z);
                if (chunk != null) rememberPaving(chunk, edge);
            }
        }
        if (!edge.isEmpty()) BEFORE_POPULATION.put(origin, edge);
    }

    private static void rememberPaving(Chunk chunk, Map<BlockPos, IBlockState> edge) {
        RoadBases<IBlockState> roads = of(chunk, false);
        if (roads == null) return;
        roads.forEachFloor(key -> {
            BlockPos at = new BlockPos(chunk.x * 16 + (key & 15), key >>> 8, chunk.z * 16 + (key >> 4 & 15));
            IBlockState state = chunk.getBlockState(at);
            Block block = state.getBlock();
            if (block == Blocks.STONEBRICK || block == Blocks.STONE || block == Blocks.COBBLESTONE
                    || block == Blocks.DIRT || block == Blocks.GRASS_PATH
                    || (block == Blocks.GRAVEL && !BlockFalling.canFallThrough(chunk.getBlockState(at.down())))) {
                edge.put(at, state);
            }
        });
    }

    @SubscribeEvent
    public static void afterPopulation(PopulateChunkEvent.Post event) {
        World world = event.getWorld();
        if (world.isRemote || world.provider.getDimension() != 0) return;
        Chunk origin = world.getChunkProvider().getLoadedChunk(event.getChunkX(), event.getChunkZ());
        Map<BlockPos, IBlockState> edge = BEFORE_POPULATION.remove(origin);
        if (edge == null) return;
        edge.forEach((at, before) -> {
            if (!world.isBlockLoaded(at)) return;
            IBlockState now = world.getBlockState(at);
            if (now != before && !lakeOrShore(now)) return;
            // A lake can take the support without touching the gravel itself.
            if (before.getBlock() == Blocks.GRAVEL && BlockFalling.canFallThrough(world.getBlockState(at.down()))) {
                world.setBlockState(at, Blocks.COBBLESTONE.getDefaultState(), 18);
            } else if (now != before) {
                world.setBlockState(at, before, 18);
            }
        });
    }

    private static boolean lakeOrShore(IBlockState state) {
        // WorldGenSand also replaces coarse dirt with loose gravel, even over open water.
        Block block = state.getBlock();
        return block == Blocks.AIR || block == Blocks.GRAVEL || block == Blocks.SAND
                || state.getMaterial() == Material.WATER || state.getMaterial() == Material.LAVA;
    }

    /** A ground as text: {@code mod:block:meta}. */
    static String id(IBlockState ground) {
        return ground.getBlock().getRegistryName() + ":" + ground.getBlock().getMetaFromState(ground);
    }

    @SuppressWarnings("deprecation")
    static IBlockState byId(String id) {
        int colon = id.lastIndexOf(':');
        if (colon <= 0) return null;
        Block block = ForgeRegistries.BLOCKS.getValue(new ResourceLocation(id.substring(0, colon)));
        if (block == null || !ForgeRegistries.BLOCKS.containsKey(new ResourceLocation(id.substring(0, colon))))
            return null;
        try {
            return block.getStateFromMeta(Integer.parseInt(id.substring(colon + 1)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @SubscribeEvent
    public static void save(ChunkDataEvent.Save event) {
        RoadBases<IBlockState> roads = of(event.getChunk(), false);
        if (roads == null || roads.isEmpty()) return;
        RoadBases.Saved saved = roads.save(ClassicChunks::id);
        NBTTagCompound tag = new NBTTagCompound();
        NBTTagList palette = new NBTTagList();
        for (String name : saved.palette)
            palette.appendTag(new NBTTagString(name));
        tag.setTag("palette", palette);
        tag.setTag("keys", new NBTTagIntArray(saved.keys));
        tag.setTag("grounds", new NBTTagIntArray(saved.grounds));
        tag.setTag("floor", new NBTTagIntArray(saved.floor));
        event.getData().setTag(TAG, tag);
    }

    @SubscribeEvent
    public static void load(ChunkDataEvent.Load event) {
        if (!event.getData().hasKey(TAG, Constants.NBT.TAG_COMPOUND)) return;
        NBTTagCompound tag = event.getData().getCompoundTag(TAG);
        NBTTagList list = tag.getTagList("palette", Constants.NBT.TAG_STRING);
        List<String> palette = new ArrayList<>();
        for (int i = 0; i < list.tagCount(); i++)
            palette.add(list.getStringTagAt(i));
        RoadBases.Saved saved = new RoadBases.Saved(palette, tag.getIntArray("keys"), tag.getIntArray("grounds"),
                tag.getIntArray("floor"));
        CHUNKS.put(event.getChunk(), RoadBases.load(saved, ClassicChunks::byId));
    }
}
