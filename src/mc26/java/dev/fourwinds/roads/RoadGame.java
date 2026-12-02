package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

/** The game's API on Minecraft 26.x, under the names the shared code uses. */
public final class RoadGame {
    static final Block EARTH_SLAB = Blocks.MUD_BRICK_SLAB;
    static final Block EARTH_STAIRS = Blocks.MUD_BRICK_STAIRS;

    static Identifier id(String namespace, String path) { return Identifier.tryBuild(namespace, path); }
    /** The namespace of the mod that registered the chunk generator's type, or "" when unknown. */
    static String generatorNamespace(net.minecraft.world.level.chunk.ChunkGenerator generator) { return generator.getTypeNameForDataFixer().map(Identifier::getNamespace).orElse(""); }
    /** A registry key's id. */
    static Identifier keyId(ResourceKey<?> key) { return key.identifier(); }

    // A biome resolver keeps caches of its own, so every thread asks through its own.
    private record Resolver(RandomState state, BiomeResolver resolver) {}
    private static final ThreadLocal<Resolver> RESOLVERS = new ThreadLocal<>();

    static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        var known = RESOLVERS.get();
        if (known == null || known.state() != chunks.randomState()) {
            known = new Resolver(chunks.randomState(), chunks.getGenerator().getBiomeSource().createCachingResolver(chunks.randomState()));
            RESOLVERS.set(known);
        }
        return known.resolver().getNoiseBiome(x, y, z);
    }
    /** Where the world generator looks for the spawn point, worked out from the seed alone. */
    static BlockPos spawnTarget(ServerLevel level) {
        var chunks = level.getChunkSource();
        var origin = chunks.getGenerator().getOrigin(chunks.randomState());
        return new BlockPos(origin.getMiddleBlockX(), 0, origin.getMiddleBlockZ());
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
    static int chunkX(ChunkPos pos) { return pos.x(); }
    static int chunkZ(ChunkPos pos) { return pos.z(); }
    static long chunkKey(int x, int z) { return ChunkPos.pack(x, z); }
    static long chunkKey(ChunkPos pos) { return pos.pack(); }
    static ChunkPos chunkAt(BlockPos pos) { return ChunkPos.containing(pos); }
    /** The lowest block height, and one above the highest. */
    static int minY(LevelHeightAccessor level) { return level.getMinY(); }
    static int maxY(LevelHeightAccessor level) { return level.getMaxY() + 1; }
    static void setBlock(ChunkAccess chunk, BlockPos pos, BlockState state) { chunk.setBlockState(pos, state, Block.UPDATE_ALL); }
    static void markUnsaved(ChunkAccess chunk) { chunk.markUnsaved(); }
    static int intOf(CompoundTag tag, String key) { return tag.getIntOr(key, 0); }
    static long longOf(CompoundTag tag, String key) { return tag.getLongOr(key, 0L); }
    static boolean boolOf(CompoundTag tag, String key) { return tag.getBooleanOr(key, false); }
    static String stringOf(CompoundTag tag, String key) { return tag.getStringOr(key, ""); }
    static int[] intsOf(CompoundTag tag, String key) { return tag.getIntArray(key).orElseGet(() -> new int[0]); }
    static byte[] bytesOf(CompoundTag tag, String key) { return tag.getByteArray(key).orElseGet(() -> new byte[0]); }
    static CompoundTag compoundOf(CompoundTag tag, String key) { return tag.getCompoundOrEmpty(key); }
    static boolean hasList(CompoundTag tag, String key) { return tag.getList(key).isPresent(); }
    /** A list of compounds stored under the key, empty when there is none. */
    static ListTag compoundsOf(CompoundTag tag, String key) { return tag.getListOrEmpty(key); }
    static CompoundTag compoundAt(ListTag list, int index) { return list.getCompoundOrEmpty(index); }
}
