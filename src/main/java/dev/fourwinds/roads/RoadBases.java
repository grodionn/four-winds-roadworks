package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * The ground under every block of road a rammer laid, kept with the chunk: one entry for each road block, its position
 * in the chunk and the block it was made from. Breaking the road gives what that block would have given.
 *
 * <p>Kept with the chunk and not in the block state, so any block of any mod can be ground: a block state property
 * would need every possible ground known when the game starts, and each one would add states to every road block.
 * An entry goes when its road block is replaced by anything that is not road; it is held to the end of the tick, for
 * a player's break, which asks for the drops after the block is gone. Road blocks cannot be pushed by pistons, so a
 * block and its entry stay together. A road block with no entry (set by a command or copied by a schematic tool)
 * drops nothing. A ground whose mod was removed reads as air and drops nothing.
 *
 * <p>Saved as {@code fourwindsroadworks:road_ground} through the loader's own chunk data ({@link ChunkField}): a palette
 * of block ids, and for each road block its key in the chunk and its index in the palette.
 */
final class RoadBases {
    static final Codec<RoadBases> CODEC = CompoundTag.CODEC.xmap(RoadBases::read, RoadBases::write);
    /** Entries of road blocks removed in this tick, for drops asked for after the block is gone. */
    private static final Map<GlobalPos,Block> REMOVED = new HashMap<>();

    private final Int2ObjectOpenHashMap<Block> grounds = new Int2ObjectOpenHashMap<>();

    /** The block the road at this position was made from, or null. */
    static Block ground(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return null;
        LevelChunk chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null && RoadData.GROUND.has(chunk)) {
            Block ground = RoadData.GROUND.get(chunk).grounds.get(key(pos));
            if (ground != null) return ground;
        }
        return REMOVED.isEmpty() ? null : REMOVED.get(GlobalPos.of(level.dimension(), pos.immutable()));
    }

    static void put(Level level, BlockPos pos, Block ground) {
        LevelChunk chunk = level.getChunkAt(pos);
        RoadData.GROUND.get(chunk).grounds.put(key(pos), ground);
        RoadGame.markUnsaved(chunk);
    }

    /** A road block was replaced by something else: its entry goes, kept to the end of the tick. */
    static void removed(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return;
        LevelChunk chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !RoadData.GROUND.has(chunk)) return;
        Block ground = RoadData.GROUND.get(chunk).grounds.remove(key(pos));
        if (ground == null) return;
        RoadGame.markUnsaved(chunk);
        REMOVED.put(GlobalPos.of(level.dimension(), pos.immutable()), ground);
    }

    static void endOfTick() { if (!REMOVED.isEmpty()) REMOVED.clear(); }

    // Height, z and x in the chunk.
    private static int key(BlockPos p) { return p.getY() << 8 | (p.getZ() & 15) << 4 | p.getX() & 15; }

    private static RoadBases read(CompoundTag tag) {
        var out = new RoadBases();
        ListTag names = ToolApi.strings(tag, "palette");
        var palette = new Block[names.size()];
        for (int i = 0; i < palette.length; i++) palette[i] = ToolApi.blockById(ToolApi.string(names, i));
        int[] keys = RoadGame.intsOf(tag, "keys"), grounds = RoadGame.intsOf(tag, "grounds");
        for (int i = 0; i < Math.min(keys.length, grounds.length); i++) {
            if (grounds[i] >= 0 && grounds[i] < palette.length) out.grounds.put(keys[i], palette[grounds[i]]);
        }
        return out;
    }

    private static CompoundTag write(RoadBases bases) {
        var tag = new CompoundTag();
        if (bases.grounds.isEmpty()) return tag;
        var index = new HashMap<Block,Integer>();
        var names = new ListTag();
        int[] keys = new int[bases.grounds.size()], grounds = new int[keys.length];
        int i = 0;
        for (Int2ObjectMap.Entry<Block> e : bases.grounds.int2ObjectEntrySet()) {
            keys[i] = e.getIntKey();
            grounds[i++] = index.computeIfAbsent(e.getValue(), b -> {
                names.add(StringTag.valueOf(RoadApi.blockId(b).toString()));
                return names.size() - 1;
            });
        }
        tag.put("palette", names);
        tag.putIntArray("keys", keys);
        tag.putIntArray("grounds", grounds);
        return tag;
    }

    /** No ground recorded: what a road block with no entry drops. */
    static boolean none(Block ground) { return ground == null || ground == Blocks.AIR; }
}
