package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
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
    static final Block EARTH_SLAB = Blocks.MUD_BRICK_SLAB;
    static final Block EARTH_STAIRS = Blocks.MUD_BRICK_STAIRS;
    static ResourceLocation id(String namespace, String path) { return ResourceLocation.tryBuild(namespace, path); }
    static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        return chunks.getGenerator().getBiomeSource().getNoiseBiome(x, y, z, chunks.randomState().sampler());
    }
    /** Where the world generator looks for the spawn point, worked out from the seed alone. */
    static BlockPos spawnTarget(ServerLevel level) {
        return level.getChunkSource().randomState().sampler().findSpawnPosition();
    }
    static int baseHeight(ServerLevel level, int x, int z, Heightmap.Types type) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseHeight(x, z, type, level, chunks.randomState());
    }
    public static RandomSource random(long seed) { return RandomSource.create(seed); }
    public static MutableComponent translated(String key, Object... args) { return Component.translatable(key, args); }
    public static MutableComponent literal(String text) { return Component.literal(text); }
    public static String translationKey(Component text) {
        return text.getContents() instanceof TranslatableContents tr ? tr.getKey() : "";
    }
    // ---- names that differ between game versions ----------------------------------------------------
    /** The namespace of the mod that registered the chunk generator's type, or "" when unknown. */
    static String generatorNamespace(ChunkGenerator generator) { return generator.getTypeNameForDataFixer().map(k -> k.location().getNamespace()).orElse(""); }
    /** A registry key's id. */
    static ResourceLocation keyId(ResourceKey<?> key) { return key.location(); }
    static int chunkX(ChunkPos pos) { return pos.x; }
    static int chunkZ(ChunkPos pos) { return pos.z; }
    static long chunkKey(int x, int z) { return ChunkPos.asLong(x, z); }
    static long chunkKey(ChunkPos pos) { return pos.toLong(); }
    static ChunkPos chunkAt(BlockPos pos) { return new ChunkPos(pos); }
    /** The lowest block height, and one above the highest. */
    static int minY(LevelHeightAccessor level) { return level.getMinBuildHeight(); }
    static int maxY(LevelHeightAccessor level) { return level.getMaxBuildHeight(); }
    static void setBlock(ChunkAccess chunk, BlockPos pos, BlockState state) {
        chunk.setBlockState(pos, state, false);
    }
    static void markUnsaved(ChunkAccess chunk) { chunk.setUnsaved(true); }
    static int intOf(CompoundTag tag, String key) { return tag.getInt(key); }
    static boolean boolOf(CompoundTag tag, String key) { return tag.getBoolean(key); }
    static String stringOf(CompoundTag tag, String key) { return tag.getString(key); }
    static int[] intsOf(CompoundTag tag, String key) { return tag.getIntArray(key); }
    static byte[] bytesOf(CompoundTag tag, String key) { return tag.getByteArray(key); }
    static CompoundTag compoundOf(CompoundTag tag, String key) { return tag.getCompound(key); }
    /** A list of compounds stored under the key, empty when there is none. */
    static ListTag compoundsOf(CompoundTag tag, String key) { return tag.getList(key, Tag.TAG_COMPOUND); }
}
