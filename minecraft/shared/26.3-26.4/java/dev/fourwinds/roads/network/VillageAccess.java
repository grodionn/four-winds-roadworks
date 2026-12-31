package dev.fourwinds.roads.network;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.mixin.StreetTemplateAccess;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.AbstractSpreadingStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;

public final class VillageAccess {
    static StructureTemplate template(ServerLevel level, StreetTemplateAccess street) {
        return street.fourwinds$streetTemplate(level.getStructureTemplateManager());
    }

    static BlockPos position(StructureTemplate.StructureBlockInfo block) { return block.pos(); }

    static String finalState(StructureTemplate.StructureBlockInfo block) {
        var tag = block.nbt();
        return tag == null ? "" : RoadGame.stringOf(tag, "final_state");
    }

    public static final TagKey<Structure> DESTINATIONS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("destinations"));
    public static final TagKey<Structure> LANDMARKS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));
    public static final TagKey<Structure> RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("ruins"));
    /** Keep the modded destinations separate so modPlaces can exclude them. */
    public static final TagKey<Structure> MOD_DESTINATIONS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/destinations"));
    public static final TagKey<Structure> MOD_LANDMARKS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/landmarks"));
    public static final TagKey<Structure> MOD_RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/ruins"));
    /** Route around terrain-changing structures such as waterfalls. */
    static final TagKey<Structure> MOD_LANDFORMS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/landforms"));

    /** Resolve a landmark tag to its short sign label, {@code sign.fourwindsroadworks.<name>}. */
    static TagKey<Structure> sign(String name) {
        return TagKey.create(RoadApi.STRUCTURE, FourWinds.id("sign/" + name));
    }

    static boolean enabled(ServerLevel level) { return level.structureManager().shouldGenerateStructures(); }

    public static Structure type(StructureStart start) { return start.getStructure(); }

    public static ChunkPos potential(RandomSpreadStructurePlacement spread, long seed, int x, int z) {
        return spread.getPotentialStructureChunk(seed, x, z);
    }

    /**
     * A neighbouring chunk can reference a start nine chunks away.
     * Skip references outside the current generation region.
     */
    public static List<StructureStart> inChunk(WorldGenRegion region, ChunkPos pos) {
        var manager = region.getLevel().structureManager().forWorldGenRegion(region);
        var result = new ArrayList<StructureStart>();
        region.getChunk(pos.x(), pos.z(), net.minecraft.world.level.chunk.status.ChunkStatus.STRUCTURE_REFERENCES)
                .getAllReferences().forEach((type, starts) -> {
                    var near = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
                    for (long start : starts.toLongArray())
                        if (region.hasChunk(ChunkPos.getX(start), ChunkPos.getZ(start))) near.add(start);
                    manager.fillStartsForStructure(type, near, result::add);
                });
        return result;
    }

    static Set<StructurePlacement> placements(ServerLevel level, HolderSet<Structure> targets) {
        var result = new HashSet<StructurePlacement>();
        var state = level.getChunkSource().getGeneratorState();
        for (var target : targets)
            result.addAll(state.getPlacementsForStructure(target));
        return result;
    }

    static boolean isStart(ServerLevel level, StructurePlacement placement, ChunkPos pos) {
        var source = level.getChunkSource();
        return placement.isStructureChunk(source.getGeneratorState(), pos.x(), pos.z());
    }

    static Set<StructurePlacement> placementsOf(ServerLevel level, Holder<Structure> target) {
        return placements(level, HolderSet.direct(target));
    }

    // Use a fresh climate sampler for each prediction, as vanilla does for structure starts.
    public static Climate.Sampler climate(ServerChunkCache source) {
        return source.randomState().createClimateSampler(
                SamplerContext.builder().enableCaches().build());
    }

    static StructureStart predict(ServerLevel level, Holder<Structure> target, ChunkPos pos, int surfaceY) {
        var structure = target.value();
        var source = level.getChunkSource();
        var biome = HeightMemo.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!structure.biomes().contains(biome)) return null;
        return RoadGame.generate(level, target, pos);
    }

    static List<StructureSet> landformSets(ServerLevel level) {
        var result = new ArrayList<StructureSet>();
        for (var holder : level.getChunkSource().getGeneratorState().possibleStructureSets()) {
            var set = holder.value();
            if (set.structures().stream().anyMatch(entry -> entry.structure().is(MOD_LANDFORMS))) result.add(set);
        }
        return result;
    }

    static StructurePlacement placementOf(Object set) { return ((StructureSet) set).placement(); }

    // Check the biome first. Probing an unsuitable landform can otherwise cost hundreds of height samples.
    private static boolean suits(ServerLevel level, Holder<Structure> target, ChunkPos pos, int surfaceY) {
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
        random.setLargeFeatureSeed(level.getSeed(), pos.x(), pos.z());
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
            var start = RoadGame.generate(level, entry.structure(), pos);
            if (start != null)
                return entry.structure().is(MOD_LANDFORMS) ? new Landforms.Pick(entry.structure(), start) : null;
        }
        return null;
    }

    // Where Water Falls places small waterfalls as features. Reproduce its WaterfallSpacing grid because
    // structure data won't list them.
    private static final RandomSpreadStructurePlacement SPRINGS = new RandomSpreadStructurePlacement(Vec3i.ZERO,
            AbstractSpreadingStructurePlacement.FrequencyReductionMethod.DEFAULT, 0.5F, 1761421409, Optional.empty(), 6,
            4, RandomSpreadType.LINEAR);

    static boolean springs(ServerLevel level, ChunkPos pos) { return isStart(level, SPRINGS, pos); }

    // Check the start position without assembling all the pieces.
    @SuppressWarnings("unchecked")
    static BlockPos locate(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        var target = (Holder<Structure>) holder;
        var structure = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var biome = HeightMemo.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!structure.biomes().contains(biome)) return null;
        var context = new Structure.GenerationContext(level.registryAccess(), generator, generator.getBiomeSource(),
                climate(source),
                source.randomState(), level.getStructureTemplateManager(), level.getSeed(), pos, level,
                structure.biomes()::contains);
        return structure.findValidGenerationPoint(context).map(Structure.GenerationStub::position).orElse(null);
    }

    @SuppressWarnings("unchecked")
    static StructureStart predictAny(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (Holder<Structure>) holder, pos, surfaceY);
    }
}
