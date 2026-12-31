package dev.fourwinds.roads;

import dev.fourwinds.roads.rammer.ToolApi;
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
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

public final class RoadGame {
    public static final Block EARTH_SLAB = Blocks.MUD_BRICK_SLAB;
    public static final Block EARTH_STAIRS = Blocks.MUD_BRICK_STAIRS;

    public static ResourceLocation id(String namespace, String path) { return ResourceLocation.tryBuild(namespace, path); }

    public static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        return chunks.getGenerator().getBiomeSource().getNoiseBiome(x, y, z, chunks.randomState().sampler());
    }

    public static BlockPos savedSpawn(ServerLevel level) { return level.getSharedSpawnPos(); }
    public static void setSpawn(ServerLevel level, BlockPos pos) { level.setDefaultSpawnPos(pos, 0.0F); }

    public static BlockPos spawnTarget(ServerLevel level) {
        var chunks = level.getChunkSource();
        var climate = chunks.randomState().sampler();
        // In 1.19.2 through 1.21.1 SpawnFinder sets depth to zero
        // before scoring each point. Skip its terrain splines during
        // this search only. Keep the game's candidate order and ties.
        if (chunks.getGenerator().getClass() != NoiseBasedChunkGenerator.class
                || !((NoiseBasedChunkGenerator) chunks.getGenerator()).generatorSettings()
                        .is(NoiseGeneratorSettings.OVERWORLD))
            return climate.findSpawnPosition();
        BlockPos at;
        try {
            var flat = new Climate.Sampler(climate.temperature(), climate.humidity(), climate.continentalness(),
                    climate.erosion(), DensityFunctions.constant(0), climate.weirdness(), climate.spawnTarget());
            at = flat.findSpawnPosition();
        } catch (RuntimeException | LinkageError customSampler) {
            return climate.findSpawnPosition();
        }
        if (Boolean.getBoolean("fourwinds.preview.check") && !at.equals(climate.findSpawnPosition()))
            throw new AssertionError("Spawn search changed");
        return at;
    }

    public static int baseHeight(ServerLevel level, int x, int z, Heightmap.Types type) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseHeight(x, z, type, level, chunks.randomState());
    }

    public static RandomSource random(long seed) { return RandomSource.create(seed); }

    public static MutableComponent keybind(String key) { return Component.keybind(key); }

    public static MutableComponent translated(String key, Object... args) {
        return PlainServer.ON && PlainServer.foreign(key) ? ToolApi.withEnglish(key, args)
                : Component.translatable(key, args);
    }

    public static MutableComponent literal(String text) { return Component.literal(text); }

    public static Object[] translationArgs(Component text) {
        return text.getContents() instanceof TranslatableContents tr ? tr.getArgs() : new Object[0];
    }

    public static String translationKey(Component text) {
        return text.getContents() instanceof TranslatableContents tr ? tr.getKey() : "";
    }

    public static String generatorNamespace(ChunkGenerator generator) {
        return generator.getTypeNameForDataFixer().map(k -> k.location().getNamespace()).orElse("");
    }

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
