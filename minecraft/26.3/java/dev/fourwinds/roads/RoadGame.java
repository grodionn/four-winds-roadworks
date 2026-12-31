package dev.fourwinds.roads;

import dev.fourwinds.roads.network.VillageAccess;
import dev.fourwinds.roads.rammer.ToolApi;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeResolver;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;

public final class RoadGame {
    public static final Block EARTH_SLAB = Blocks.MUD_BRICK_SLAB;
    public static final Block EARTH_STAIRS = Blocks.MUD_BRICK_STAIRS;

    public static Identifier id(String namespace, String path) { return Identifier.tryBuild(namespace, path); }
    public static String generatorNamespace(ChunkGenerator generator) { return generator.getTypeNameForDataFixer().map(Identifier::getNamespace).orElse(""); }
    public static Identifier keyId(ResourceKey<?> key) { return key.identifier(); }

    // Each biome resolver has mutable caches. Give each planning thread its own resolver.
    private record Resolver(RandomState state, BiomeResolver resolver) {}
    private static final ThreadLocal<Resolver> RESOLVERS = new ThreadLocal<>();

    public static Holder<Biome> biome(ServerChunkCache chunks, int x, int y, int z) {
        var known = RESOLVERS.get();
        if (known == null || known.state() != chunks.randomState()) {
            known = new Resolver(chunks.randomState(), chunks.getGenerator().getBiomeSource().createCachingResolver(chunks.randomState()));
            RESOLVERS.set(known);
        }
        return known.resolver().getNoiseBiome(x, y, z);
    }

    public static StructureStart generate(ServerLevel level, Holder<Structure> target, ChunkPos pos) {
        var structure = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var climate = VillageAccess.climate(source);
        var start = structure.generate(target, level.dimension(), level.registryAccess(), generator,
                generator.getBiomeSource(), climate, source.randomState(), level.getStructureTemplateManager(),
                level.getSeed(), pos, 0, level, structure.biomes()::contains);
        return start.isValid() ? start : null;
    }

    // The editor pauses at the start of prepareLevels. The server's effective spawn is still (0, 0) then.
    public static BlockPos savedSpawn(ServerLevel level) {
        return level.getServer().getWorldData().overworldData().getRespawnData().globalPos().pos();
    }

    public static void setSpawn(ServerLevel level, BlockPos pos) {
        level.setRespawnData(net.minecraft.world.level.storage.LevelData.RespawnData.of(level.dimension(), pos, 0.0F, 0.0F));
    }

    public static BlockPos spawnTarget(ServerLevel level) {
        var chunks = level.getChunkSource();
        var origin = chunks.getGenerator().getOrigin(chunks.randomState());
        return new BlockPos(origin.getMiddleBlockX(), 0, origin.getMiddleBlockZ());
    }
    public static int baseHeight(ServerLevel level, int x, int z, Heightmap.Types type) {
        var chunks = level.getChunkSource();
        return chunks.getGenerator().getBaseHeight(x, z, type, level, chunks.randomState());
    }
    public static RandomSource random(long seed) { return RandomSource.create(seed); }
    public static MutableComponent keybind(String key) { return Component.keybind(key); }
    public static MutableComponent translated(String key, Object... args) {
        return PlainServer.ON && PlainServer.foreign(key) ? ToolApi.withEnglish(key, args) : Component.translatable(key, args);
    }
    public static MutableComponent literal(String text) { return Component.literal(text); }
    public static Object[] translationArgs(Component text) {
        return text.getContents() instanceof TranslatableContents tr ? tr.getArgs() : new Object[0];
    }
    public static String translationKey(Component text) {
        return text.getContents() instanceof TranslatableContents tr ? tr.getKey() : "";
    }

    public static int chunkX(ChunkPos pos) { return pos.x(); }
    public static int chunkZ(ChunkPos pos) { return pos.z(); }
    public static long chunkKey(int x, int z) { return ChunkPos.pack(x, z); }
    public static long chunkKey(ChunkPos pos) { return pos.pack(); }
    public static ChunkPos chunkAt(BlockPos pos) { return ChunkPos.containing(pos); }
    // Throughout the generator, minY is inclusive and maxY is exclusive.
    public static int minY(LevelHeightAccessor level) { return level.getMinY(); }
    public static int maxY(LevelHeightAccessor level) { return level.getMaxY() + 1; }
    public static void setBlock(ChunkAccess chunk, BlockPos pos, BlockState state) { chunk.setBlockState(pos, state, Block.UPDATE_ALL); }
    public static void markUnsaved(ChunkAccess chunk) { chunk.markUnsaved(); }
    public static int intOf(CompoundTag tag, String key) { return tag.getIntOr(key, 0); }
    public static boolean boolOf(CompoundTag tag, String key) { return tag.getBooleanOr(key, false); }
    public static String stringOf(CompoundTag tag, String key) { return tag.getStringOr(key, ""); }
    public static int[] intsOf(CompoundTag tag, String key) { return tag.getIntArray(key).orElseGet(() -> new int[0]); }
    public static byte[] bytesOf(CompoundTag tag, String key) { return tag.getByteArray(key).orElseGet(() -> new byte[0]); }
    public static CompoundTag compoundOf(CompoundTag tag, String key) { return tag.getCompoundOrEmpty(key); }
    public static ListTag compoundsOf(CompoundTag tag, String key) { return tag.getListOrEmpty(key); }
}
