package dev.fourwinds.roads.network;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.mixin.StreetTemplateAccess;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

public final class VillageAccess {
    static StructureTemplate template(ServerLevel level, StreetTemplateAccess street) {
        return street.fourwinds$streetTemplate(level.getStructureManager());
    }

    static BlockPos position(StructureTemplate.StructureBlockInfo block) { return block.pos; }

    static String finalState(StructureTemplate.StructureBlockInfo block) {
        var tag = block.nbt;
        return tag == null ? "" : RoadGame.stringOf(tag, "final_state");
    }

    public static final TagKey<ConfiguredStructureFeature<?, ?>> DESTINATIONS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("destinations"));
    public static final TagKey<ConfiguredStructureFeature<?, ?>> LANDMARKS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("landmarks"));
    public static final TagKey<ConfiguredStructureFeature<?, ?>> RUINS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("ruins"));
    /** Keep the modded destinations separate so modPlaces can exclude them. */
    public static final TagKey<ConfiguredStructureFeature<?, ?>> MOD_DESTINATIONS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/destinations"));
    public static final TagKey<ConfiguredStructureFeature<?, ?>> MOD_LANDMARKS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/landmarks"));
    public static final TagKey<ConfiguredStructureFeature<?, ?>> MOD_RUINS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/ruins"));
    /** Route around terrain-changing structures such as waterfalls. */
    static final TagKey<ConfiguredStructureFeature<?, ?>> MOD_LANDFORMS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/landforms"));

    /** Resolve a landmark tag to its short sign label, {@code sign.fourwindsroadworks.<name>}. */
    static TagKey<ConfiguredStructureFeature<?, ?>> sign(String name) {
        return TagKey.create(RoadApi.STRUCTURE, FourWinds.id("sign/" + name));
    }

    static boolean enabled(ServerLevel level) { return level.structureFeatureManager().shouldGenerateFeatures(); }

    public static ConfiguredStructureFeature<?, ?> type(StructureStart start) { return start.getFeature(); }

    public static ChunkPos potential(RandomSpreadStructurePlacement spread, long seed, int x, int z) {
        return spread.getPotentialFeatureChunk(seed, x, z);
    }

    /**
     * A neighbouring chunk can reference a start nine chunks away.
     * Skip references outside the current generation region.
     */
    public static List<StructureStart> inChunk(WorldGenRegion region, ChunkPos pos) {
        var manager = region.getLevel().structureFeatureManager().forWorldGenRegion(region);
        var result = new ArrayList<StructureStart>();
        region.getChunk(pos.x, pos.z).getAllReferences().forEach((type, starts) -> {
            var near = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
            for (long start : starts.toLongArray())
                if (region.hasChunk(ChunkPos.getX(start), ChunkPos.getZ(start))) near.add(start);
            manager.fillStartsForFeature(type, near, result::add);
        });
        return result;
    }

    static Set<StructurePlacement> placements(ServerLevel level, HolderSet<ConfiguredStructureFeature<?, ?>> targets) {
        var result = new HashSet<StructurePlacement>();
        level.getChunkSource().getGenerator().possibleStructureSets().forEach(holder -> {
            var set = holder.value();
            if (set.structures().stream().anyMatch(entry -> targets.contains(entry.structure())))
                result.add(set.placement());
        });
        return result;
    }

    static boolean isStart(ServerLevel level, StructurePlacement placement, ChunkPos pos) {
        var source = level.getChunkSource();
        return placement.isFeatureChunk(source.getGenerator(), level.getSeed(), pos.x, pos.z);
    }

    static Set<StructurePlacement> placementsOf(ServerLevel level, Holder<ConfiguredStructureFeature<?, ?>> target) {
        return placements(level, HolderSet.direct(target));
    }

    static StructureStart predict(ServerLevel level, Holder<ConfiguredStructureFeature<?, ?>> target, ChunkPos pos,
            int surfaceY) {
        var feature = target.value();
        var source = level.getChunkSource();
        var biome = HeightMemo.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!feature.biomes().contains(biome)) return null;
        var start = generate(level, target, pos);
        return start.isValid() ? start : null;
    }

    private static StructureStart generate(ServerLevel level, Holder<ConfiguredStructureFeature<?, ?>> target,
            ChunkPos pos) {
        var feature = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        return feature.generate(level.registryAccess(), generator, generator.getBiomeSource(),
                level.getStructureManager(),
                level.getSeed(), pos, 0, level, feature.biomes()::contains);
    }

    static List<StructureSet> landformSets(ServerLevel level) {
        var result = new ArrayList<StructureSet>();
        for (var holder : level.getChunkSource().getGenerator().possibleStructureSets().toList()) {
            var set = holder.value();
            if (set.structures().stream().anyMatch(entry -> entry.structure().is(MOD_LANDFORMS))) result.add(set);
        }
        return result;
    }

    static StructurePlacement placementOf(Object set) { return ((StructureSet) set).placement(); }

    // Check the biome first. Probing an unsuitable landform can otherwise cost hundreds of height samples.
    private static boolean suits(ServerLevel level, Holder<ConfiguredStructureFeature<?, ?>> target, ChunkPos pos,
            int surfaceY) {
        var biomes = target.value().biomes();
        int x = pos.getMiddleBlockX() >> 2, z = pos.getMiddleBlockZ() >> 2;
        for (int dx = -7; dx <= 7; dx++)
            for (int dz = -7; dz <= 7; dz++)
                if (biomes.contains(HeightMemo.biome(level.getChunkSource(), x + dx, surfaceY >> 2, z + dz)))
                    return true;
        return false;
    }

    /**
     * Follow vanilla's weighted selection order and retry failed starts.
     * A successful non-landform consumes the spot too.
     */
    static Landforms.Pick pick(ServerLevel level, Object from, ChunkPos pos, int surfaceY) {
        var set = (StructureSet) from;
        var left = new ArrayList<>(set.structures());
        var random = new WorldgenRandom(new LegacyRandomSource(0));
        random.setLargeFeatureSeed(level.getSeed(), pos.x, pos.z);
        int total = 0;
        for (var entry : left)
            total += entry.weight();
        while (!left.isEmpty()) {
            int i = 0;
            if (set.structures().size() > 1)
                for (int roll = random.nextInt(total) - left.get(0).weight(); roll >= 0; roll -= left.get(i).weight())
                    i++;
            var entry = left.remove(i);
            total -= entry.weight();
            if (!suits(level, entry.structure(), pos, surfaceY)) continue;
            var start = generate(level, entry.structure(), pos);
            if (start.isValid())
                return entry.structure().is(MOD_LANDFORMS) ? new Landforms.Pick(entry.structure(), start) : null;
        }
        return null;
    }

    /** This version has no integration for small waterfalls. */
    static boolean springs(ServerLevel level, ChunkPos pos) {
        return false;
    }

    // Finding the centre requires assembling the start. Pass the result to the later layout step.
    static BlockPos locate(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        var start = predictAny(level, holder, pos, surfaceY);
        if (start == null || start.getPieces().isEmpty()) return null;
        var c = start.getPieces().get(0).getBoundingBox().getCenter();
        HeightMemo.assembled(start);
        return new BlockPos(c.getX(), surfaceY, c.getZ());
    }

    @SuppressWarnings("unchecked")
    static StructureStart predictAny(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (Holder<ConfiguredStructureFeature<?, ?>>) holder, pos, surfaceY);
    }
}
