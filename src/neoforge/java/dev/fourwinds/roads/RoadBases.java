package dev.fourwinds.roads;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.attachment.IAttachmentHolder;
import net.neoforged.neoforge.attachment.IAttachmentSerializer;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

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
 */
final class RoadBases {
    private static final DeferredRegister<AttachmentType<?>> TYPES =
            DeferredRegister.create(NeoForgeRegistries.Keys.ATTACHMENT_TYPES, FourWinds.ID);
    private static final Supplier<AttachmentType<RoadBases>> TYPE = TYPES.register("road_ground",
            () -> AttachmentType.builder(RoadBases::new).serialize(new Serializer()).build());
    /** Entries of road blocks removed in this tick, for drops asked for after the block is gone. */
    private static final Map<GlobalPos,Block> REMOVED = new HashMap<>();

    private final Int2ObjectOpenHashMap<Block> grounds = new Int2ObjectOpenHashMap<>();

    static void register(IEventBus bus) { TYPES.register(bus); }

    /** The block the road at this position was made from, or null. */
    static Block ground(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return null;
        LevelChunk chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null && chunk.hasData(TYPE.get())) {
            Block ground = chunk.getData(TYPE.get()).grounds.get(key(pos));
            if (ground != null) return ground;
        }
        return REMOVED.isEmpty() ? null : REMOVED.get(GlobalPos.of(level.dimension(), pos.immutable()));
    }

    static void put(Level level, BlockPos pos, Block ground) {
        LevelChunk chunk = level.getChunkAt(pos);
        chunk.getData(TYPE.get()).grounds.put(key(pos), ground);
        chunk.setUnsaved(true);
    }

    /** A road block was replaced by something else: its entry goes, kept to the end of the tick. */
    static void removed(Level level, BlockPos pos) {
        if (!(level instanceof ServerLevel server)) return;
        LevelChunk chunk = server.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk == null || !chunk.hasData(TYPE.get())) return;
        Block ground = chunk.getData(TYPE.get()).grounds.remove(key(pos));
        if (ground == null) return;
        chunk.setUnsaved(true);
        REMOVED.put(GlobalPos.of(level.dimension(), pos.immutable()), ground);
    }

    static void endOfTick() { if (!REMOVED.isEmpty()) REMOVED.clear(); }

    // Height, z and x in the chunk.
    private static int key(BlockPos p) { return p.getY() << 8 | (p.getZ() & 15) << 4 | p.getX() & 15; }

    private static final class Serializer implements IAttachmentSerializer<CompoundTag,RoadBases> {
        @Override public RoadBases read(IAttachmentHolder holder, CompoundTag tag, HolderLookup.Provider provider) {
            var out = new RoadBases();
            ListTag names = tag.getList("palette", Tag.TAG_STRING);
            var palette = new Block[names.size()];
            for (int i = 0; i < palette.length; i++) {
                var id = ResourceLocation.tryParse(names.getString(i));
                palette[i] = id == null ? Blocks.AIR : BuiltInRegistries.BLOCK.getOptional(id).orElse(Blocks.AIR);
            }
            int[] keys = tag.getIntArray("keys"), grounds = tag.getIntArray("grounds");
            for (int i = 0; i < Math.min(keys.length, grounds.length); i++) {
                if (grounds[i] >= 0 && grounds[i] < palette.length) out.grounds.put(keys[i], palette[grounds[i]]);
            }
            return out;
        }

        @Override public CompoundTag write(RoadBases bases, HolderLookup.Provider provider) {
            if (bases.grounds.isEmpty()) return null;
            var index = new HashMap<Block,Integer>();
            var names = new ListTag();
            int[] keys = new int[bases.grounds.size()], grounds = new int[keys.length];
            int i = 0;
            for (Int2ObjectMap.Entry<Block> e : bases.grounds.int2ObjectEntrySet()) {
                keys[i] = e.getIntKey();
                grounds[i++] = index.computeIfAbsent(e.getValue(), b -> {
                    names.add(StringTag.valueOf(BuiltInRegistries.BLOCK.getKey(b).toString()));
                    return names.size() - 1;
                });
            }
            var tag = new CompoundTag();
            tag.put("palette", names);
            tag.putIntArray("keys", keys);
            tag.putIntArray("grounds", grounds);
            return tag;
        }
    }
}
