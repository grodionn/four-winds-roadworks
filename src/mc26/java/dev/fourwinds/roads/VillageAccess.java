package dev.fourwinds.roads;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.HolderSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

final class VillageAccess {
    static final TagKey<Structure> DESTINATIONS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("destinations"));
    static final TagKey<Structure> LANDMARKS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));

    static boolean enabled(ServerLevel level) { return level.structureManager().shouldGenerateStructures(); }
    static Structure type(StructureStart start) { return start.getStructure(); }
    static StructureStart start(ChunkAccess chunk, Structure type) { return chunk.getStartForStructure(type); }
    static ChunkPos potential(RandomSpreadStructurePlacement spread, long seed, int x, int z) {
        return spread.getPotentialStructureChunk(seed, x, z);
    }
    static List<StructureStart> inChunk(WorldGenRegion region, ChunkPos pos) {
        return region.getLevel().structureManager().forWorldGenRegion(region).startsForStructure(pos.x(), pos.z(), any -> true);
    }

    static Set<StructurePlacement> placements(WorldGenRegion region, HolderSet<Structure> targets) { return placements(region.getLevel(), targets); }
    static Set<StructurePlacement> placements(ServerLevel level, HolderSet<Structure> targets) {
        var result = new HashSet<StructurePlacement>();
        var state = level.getChunkSource().getGeneratorState();
        for (var target : targets) result.addAll(state.getPlacementsForStructure(target));
        return result;
    }
    static boolean isStart(WorldGenRegion region, StructurePlacement placement, ChunkPos pos) { return isStart(region.getLevel(), placement, pos); }
    static boolean isStart(ServerLevel level, StructurePlacement placement, ChunkPos pos) {
        var source = level.getChunkSource();
        return placement.isStructureChunk(source.getGeneratorState(), pos.x(), pos.z());
    }
    static void startPieces(WorldGenRegion region, ChunkAccess scratch) { startPieces(region.getLevel(), scratch); }
    static void startPieces(ServerLevel level, ChunkAccess scratch) {
        var source = level.getChunkSource();
        source.getGenerator().createStructures(level.registryAccess(), source.getGeneratorState(), level.structureManager(), scratch,
                level.getStructureTemplateManager(), level.dimension());
    }
    static Set<StructurePlacement> placementsOf(ServerLevel level, net.minecraft.core.Holder<Structure> target) {
        return placements(level, HolderSet.direct(target));
    }
    // The game builds a fresh climate sampler for each round of structure starts; so does each prediction here.
    private static net.minecraft.world.level.biome.Climate.Sampler climate(net.minecraft.server.level.ServerChunkCache source) {
        return source.randomState().createClimateSampler(
                net.minecraft.world.level.levelgen.densityfunction.SamplerContext.builder().enableCaches().build());
    }

    // One structure's start at one candidate chunk, worked out without generating anything else there.
    static StructureStart predict(ServerLevel level, net.minecraft.core.Holder<Structure> target, ChunkPos pos, int surfaceY) {
        var structure = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var biome = RoadGame.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!structure.biomes().contains(biome)) return null;
        var start = structure.generate(target, level.dimension(), level.registryAccess(), generator, generator.getBiomeSource(),
                climate(source), source.randomState(), level.getStructureTemplateManager(), level.getSeed(), pos, 0, level,
                structure.biomes()::contains);
        return start.isValid() ? start : null;
    }

    // Where a structure would start, worked out without assembling its pieces.
    @SuppressWarnings("unchecked")
    static net.minecraft.core.BlockPos locate(ServerLevel level, net.minecraft.core.Holder<?> holder, ChunkPos pos, int surfaceY) {
        var target = (net.minecraft.core.Holder<Structure>) holder;
        var structure = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var biome = RoadGame.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!structure.biomes().contains(biome)) return null;
        var context = new Structure.GenerationContext(level.registryAccess(), generator, generator.getBiomeSource(), climate(source),
                source.randomState(), level.getStructureTemplateManager(), level.getSeed(), pos, level, structure.biomes()::contains);
        return structure.findValidGenerationPoint(context).map(Structure.GenerationStub::position).orElse(null);
    }
    @SuppressWarnings("unchecked")
    static StructureStart predictAny(ServerLevel level, net.minecraft.core.Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (net.minecraft.core.Holder<Structure>) holder, pos, surfaceY);
    }
}
