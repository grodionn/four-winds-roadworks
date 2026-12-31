package dev.fourwinds.roads.rammer;

import com.mojang.serialization.Codec;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadData;
import dev.fourwinds.roads.RoadGame;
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
 * Remember the original block under each rammed tile so breaking it can yield the right drops.
 * A per-chunk palette keeps modded ground types out of the road's block states.
 * A missing entry or a removed mod's block yields no drops.
 */
public final class RoadBases {
    public static final Codec<RoadBases> CODEC = CompoundTag.CODEC.xmap(RoadBases::read, RoadBases::write);
    // A break can request drops after the road block is gone. Keep the old entry until the end of this tick.
    private static final Map<GlobalPos, Block> REMOVED = new HashMap<>();

    private final Int2ObjectOpenHashMap<Block> grounds = new Int2ObjectOpenHashMap<>();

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

    // The low byte holds local Z and X. The remaining bits store the absolute, signed Y.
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
        var index = new HashMap<Block, Integer>();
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

    static boolean none(Block ground) { return ground == null || ground == Blocks.AIR; }
}
