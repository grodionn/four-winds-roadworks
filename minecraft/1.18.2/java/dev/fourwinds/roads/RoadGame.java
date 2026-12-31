package dev.fourwinds.roads;

import dev.fourwinds.roads.rammer.ToolApi;
import java.util.Random;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;

public final class RoadGame {
    public static final Block EARTH_SLAB = Blocks.BRICK_SLAB;
    public static final Block EARTH_STAIRS = Blocks.BRICK_STAIRS;
    public static ResourceLocation id(String namespace, String path) { return new ResourceLocation(namespace, path); }
    public static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        return chunks.getGenerator().getNoiseBiome(x, y, z);
    }
    public static BlockPos savedSpawn(ServerLevel level) { return level.getSharedSpawnPos(); }
    public static void setSpawn(ServerLevel level, BlockPos pos) { level.setDefaultSpawnPos(pos, 0.0F); }

    public static BlockPos spawnTarget(ServerLevel level) {
        return level.getChunkSource().getGenerator().climateSampler().findSpawnPosition();
    }
    public static int baseHeight(ServerLevel level, int x, int z, Heightmap.Types type) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseHeight(x, z, type, level);
    }
    public static Random random(long seed) { return new Random(seed); }
    public static MutableComponent keybind(String key) { return new net.minecraft.network.chat.KeybindComponent(key); }
    public static MutableComponent translated(String key, Object... args) {
        return PlainServer.ON && PlainServer.foreign(key) ? ToolApi.withEnglish(key, args) : new TranslatableComponent(key, args);
    }
    public static MutableComponent literal(String text) { return new TextComponent(text); }
    public static Object[] translationArgs(Component text) {
        return text instanceof TranslatableComponent tr ? tr.getArgs() : new Object[0];
    }
    public static String translationKey(Component text) {
        return text instanceof TranslatableComponent tr ? tr.getKey() : "";
    }
    public static String generatorNamespace(ChunkGenerator generator) { return generator.getTypeNameForDataFixer().map(k -> k.location().getNamespace()).orElse(""); }
    public static ResourceLocation keyId(ResourceKey<?> key) { return key.location(); }
    public static int chunkX(ChunkPos pos) { return pos.x; }
    public static int chunkZ(ChunkPos pos) { return pos.z; }
    public static long chunkKey(int x, int z) { return ChunkPos.asLong(x, z); }
    public static long chunkKey(ChunkPos pos) { return pos.toLong(); }
    public static ChunkPos chunkAt(BlockPos pos) { return new ChunkPos(pos); }
    // Throughout the generator, minY is inclusive and maxY is exclusive.
    public static int minY(LevelHeightAccessor level) { return level.getMinBuildHeight(); }
    public static int maxY(LevelHeightAccessor level) { return level.getMaxBuildHeight(); }
    public static void setBlock(ChunkAccess chunk, BlockPos pos, BlockState state) {
        chunk.setBlockState(pos, state, false);
    }
    public static void markUnsaved(ChunkAccess chunk) { chunk.setUnsaved(true); }
    public static int intOf(CompoundTag tag, String key) { return tag.getInt(key); }
    public static boolean boolOf(CompoundTag tag, String key) { return tag.getBoolean(key); }
    public static String stringOf(CompoundTag tag, String key) { return tag.getString(key); }
    public static int[] intsOf(CompoundTag tag, String key) { return tag.getIntArray(key); }
    public static byte[] bytesOf(CompoundTag tag, String key) { return tag.getByteArray(key); }
    public static CompoundTag compoundOf(CompoundTag tag, String key) { return tag.getCompound(key); }
    public static ListTag compoundsOf(CompoundTag tag, String key) { return tag.getList(key, Tag.TAG_COMPOUND); }
}
