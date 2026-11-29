package dev.fourwinds.roads;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.HolderSet;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;

final class VillageAccess {
    static final TagKey<ConfiguredStructureFeature<?, ?>> DESTINATIONS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("destinations"));
    static final TagKey<ConfiguredStructureFeature<?, ?>> LANDMARKS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));

    static boolean enabled(ServerLevel level) { return level.structureFeatureManager().shouldGenerateFeatures(); }
    static ConfiguredStructureFeature<?, ?> type(StructureStart start) { return start.getFeature(); }
    static StructureStart start(ChunkAccess chunk, ConfiguredStructureFeature<?, ?> type) { return chunk.getStartForFeature(type); }
    static ChunkPos potential(RandomSpreadStructurePlacement spread, long seed, int x, int z) {
        return spread.getPotentialFeatureChunk(seed, x, z);
    }
    static List<StructureStart> inChunk(WorldGenRegion region, ChunkPos pos) {
        return region.getLevel().structureFeatureManager().forWorldGenRegion(region).startsForFeature(
                SectionPos.of(pos, region.getMinSection()), any -> true);
    }

    static Set<StructurePlacement> placements(WorldGenRegion region, HolderSet<ConfiguredStructureFeature<?, ?>> targets) { return placements(region.getLevel(), targets); }
    static Set<StructurePlacement> placements(ServerLevel level, HolderSet<ConfiguredStructureFeature<?, ?>> targets) {
        var result = new HashSet<StructurePlacement>();
        level.getChunkSource().getGenerator().possibleStructureSets().forEach(holder -> {
            var set = holder.value();
            if (set.structures().stream().anyMatch(entry -> targets.contains(entry.structure()))) result.add(set.placement());
        });
        return result;
    }
    static boolean isStart(WorldGenRegion region, StructurePlacement placement, ChunkPos pos) { return isStart(region.getLevel(), placement, pos); }
    static boolean isStart(ServerLevel level, StructurePlacement placement, ChunkPos pos) {
        var source = level.getChunkSource();
        return placement.isFeatureChunk(source.getGenerator(), level.getSeed(), pos.x, pos.z);
    }
    static void startPieces(WorldGenRegion region, ChunkAccess scratch) { startPieces(region.getLevel(), scratch); }
    static void startPieces(ServerLevel level, ChunkAccess scratch) {
        var source = level.getChunkSource();
        source.getGenerator().createStructures(level.registryAccess(), level.structureFeatureManager(), scratch, level.getStructureManager(), level.getSeed());
    }
    static Set<StructurePlacement> placementsOf(ServerLevel level, net.minecraft.core.Holder<ConfiguredStructureFeature<?, ?>> target) {
        return placements(level, HolderSet.direct(target));
    }
    // One structure's start at one candidate chunk, worked out without generating anything else there.
    static StructureStart predict(ServerLevel level, net.minecraft.core.Holder<ConfiguredStructureFeature<?, ?>> target, ChunkPos pos, int surfaceY) {
        var feature = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var biome = RoadGame.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!feature.biomes().contains(biome)) return null;
        var start = feature.generate(level.registryAccess(), generator, generator.getBiomeSource(), level.getStructureManager(),
                level.getSeed(), pos, 0, level, feature.biomes()::contains);
        return start.isValid() ? start : null;
    }

    // Older versions have no way to find a start without assembling it, so the whole structure is laid out.
    static net.minecraft.core.BlockPos locate(ServerLevel level, net.minecraft.core.Holder<?> holder, ChunkPos pos, int surfaceY) {
        var start = predictAny(level, holder, pos, surfaceY);
        if (start == null || start.getPieces().isEmpty()) return null;
        var c = start.getPieces().get(0).getBoundingBox().getCenter();
        return new net.minecraft.core.BlockPos(c.getX(), surfaceY, c.getZ());
    }
    @SuppressWarnings("unchecked")
    static StructureStart predictAny(ServerLevel level, net.minecraft.core.Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (net.minecraft.core.Holder<ConfiguredStructureFeature<?, ?>>) holder, pos, surfaceY);
    }
}
