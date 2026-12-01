package dev.fourwinds.roads;

import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

public final class RoadGame {
    static final Block EARTH_SLAB = Blocks.MUD_BRICK_SLAB;
    static final Block EARTH_STAIRS = Blocks.MUD_BRICK_STAIRS;
    static ResourceLocation id(String namespace, String path) { return ResourceLocation.tryBuild(namespace, path); }
    static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        return chunks.getGenerator().getBiomeSource().getNoiseBiome(x, y, z, chunks.randomState().sampler());
    }
    /** Where the world generator looks for the spawn point, worked out from the seed alone. */
    static net.minecraft.core.BlockPos spawnTarget(ServerLevel level) {
        return level.getChunkSource().randomState().sampler().findSpawnPosition();
    }
    static int baseHeight(ServerLevel level, int x, int z, Heightmap.Types type) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseHeight(x, z, type, level, chunks.randomState());
    }
    static net.minecraft.world.level.NoiseColumn baseColumn(ServerLevel level, int x, int z) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseColumn(x, z, level, chunks.randomState());
    }
    public static net.minecraft.util.RandomSource random(long seed) { return net.minecraft.util.RandomSource.create(seed); }
    public static MutableComponent translated(String key, Object... args) { return Component.translatable(key, args); }
    public static MutableComponent literal(String text) { return Component.literal(text); }
    public static String translationKey(Component text) {
        return text.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents tr ? tr.getKey() : "";
    }
    // ---- names that differ between game versions ----------------------------------------------------
    /** The namespace of the mod that registered the chunk generator's type, or "" when unknown. */
    static String generatorNamespace(net.minecraft.world.level.chunk.ChunkGenerator generator) { return generator.getTypeNameForDataFixer().map(k -> k.location().getNamespace()).orElse(""); }
    /** A registry key's id. */
    static net.minecraft.resources.ResourceLocation keyId(net.minecraft.resources.ResourceKey<?> key) { return key.location(); }
    static int chunkX(net.minecraft.world.level.ChunkPos pos) { return pos.x; }
    static int chunkZ(net.minecraft.world.level.ChunkPos pos) { return pos.z; }
    static long chunkKey(int x, int z) { return net.minecraft.world.level.ChunkPos.asLong(x, z); }
    static long chunkKey(net.minecraft.world.level.ChunkPos pos) { return pos.toLong(); }
    static net.minecraft.world.level.ChunkPos chunkAt(net.minecraft.core.BlockPos pos) { return new net.minecraft.world.level.ChunkPos(pos); }
    /** The lowest block height, and one above the highest. */
    static int minY(net.minecraft.world.level.LevelHeightAccessor level) { return level.getMinBuildHeight(); }
    static int maxY(net.minecraft.world.level.LevelHeightAccessor level) { return level.getMaxBuildHeight(); }
    static void setBlock(net.minecraft.world.level.chunk.ChunkAccess chunk, net.minecraft.core.BlockPos pos, net.minecraft.world.level.block.state.BlockState state) {
        chunk.setBlockState(pos, state, false);
    }
    static void markUnsaved(net.minecraft.world.level.chunk.ChunkAccess chunk) { chunk.setUnsaved(true); }
    static int intOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getInt(key); }
    static long longOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getLong(key); }
    static boolean boolOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getBoolean(key); }
    static String stringOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getString(key); }
    static int[] intsOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getIntArray(key); }
    static byte[] bytesOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getByteArray(key); }
    static net.minecraft.nbt.CompoundTag compoundOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getCompound(key); }
    static boolean hasList(net.minecraft.nbt.CompoundTag tag, String key) { return tag.contains(key, net.minecraft.nbt.Tag.TAG_LIST); }
    /** A list of compounds stored under the key, empty when there is none. */
    static net.minecraft.nbt.ListTag compoundsOf(net.minecraft.nbt.CompoundTag tag, String key) { return tag.getList(key, net.minecraft.nbt.Tag.TAG_COMPOUND); }
    static net.minecraft.nbt.CompoundTag compoundAt(net.minecraft.nbt.ListTag list, int index) { return list.getCompound(index); }
}
