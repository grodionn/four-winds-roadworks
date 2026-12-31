package dev.fourwinds.roads.network;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.Holder;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.TagKey;
import dev.fourwinds.roads.mixin.StreetTemplateAccess;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.feature.StructureFeature;
import net.minecraft.world.level.levelgen.feature.configurations.StructureFeatureConfiguration;
import net.minecraft.world.level.levelgen.structure.StructureStart;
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

    public static final TagKey<StructureFeature<?>> DESTINATIONS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("destinations"));
    public static final TagKey<StructureFeature<?>> LANDMARKS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));
    public static final TagKey<StructureFeature<?>> RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("ruins"));
    /** Keep the modded destinations separate so modPlaces can exclude them. */
    public static final TagKey<StructureFeature<?>> MOD_DESTINATIONS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/destinations"));
    public static final TagKey<StructureFeature<?>> MOD_LANDMARKS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/landmarks"));
    public static final TagKey<StructureFeature<?>> MOD_RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/ruins"));
    /** Route around terrain-changing structures such as waterfalls. */
    static final TagKey<StructureFeature<?>> MOD_LANDFORMS = TagKey.create(RoadApi.STRUCTURE,
            FourWinds.id("mods/landforms"));

    /** Resolve a landmark tag to its short sign label, {@code sign.fourwindsroadworks.<name>}. */
    static TagKey<StructureFeature<?>> sign(String name) {
        return TagKey.create(RoadApi.STRUCTURE, FourWinds.id("sign/" + name));
    }

    public record Spread(StructureFeature<?> feature, StructureFeatureConfiguration config) {}

    static boolean enabled(ServerLevel level) {
        return level.getServer().getWorldData().worldGenSettings().generateFeatures();
    }

    public static StructureFeature<?> type(StructureStart<?> start) { return start.getFeature(); }

    public static List<StructureStart<?>> inChunk(WorldGenRegion region, ChunkPos pos) {
        return region.getChunk(pos.x, pos.z).getAllStarts().values().stream().filter(StructureStart::isValid)
                .collect(Collectors.toList());
    }

    static boolean isStart(ServerLevel level, Object placement, ChunkPos pos) {
        var potential = RoadCompat.potential(placement, level.getSeed(), pos.x, pos.z);
        return potential.x == pos.x && potential.z == pos.z;
    }

    static Set<Spread> placementsOf(ServerLevel level, Holder<StructureFeature<?>> target) {
        var config = level.getChunkSource().getGenerator().getSettings().getConfig(target.value());
        return config == null ? Set.of() : Set.of(new Spread(target.value(), config));
    }

    // 1.16.5 predates structure sets. Each structure has its own spacing configuration.
    record Landform(Holder<StructureFeature<?>> structure, Object placement) {}

    static List<Landform> landformSets(ServerLevel level) {
        var result = new java.util.ArrayList<Landform>();
        for (var target : Places.members(RoadApi.registry(level.registryAccess(), RoadApi.STRUCTURE), MOD_LANDFORMS))
            for (var placement : placementsOf(level, target))
                result.add(new Landform(target, placement));
        return result;
    }

    static Object placementOf(Object set) { return ((Landform) set).placement(); }

    static Landforms.Pick pick(ServerLevel level, Object set, ChunkPos pos, int surfaceY) {
        var target = ((Landform) set).structure();
        var start = predict(level, target, pos, surfaceY);
        return start == null ? null : new Landforms.Pick(target, start);
    }

    static boolean springs(ServerLevel level, ChunkPos pos) { return false; }

    static StructureStart<?> predict(ServerLevel level, Holder<StructureFeature<?>> target, ChunkPos pos,
            int surfaceY) {
        var feature = target.value();
        var generator = level.getChunkSource().getGenerator();
        var config = generator.getSettings().getConfig(feature);
        if (config == null) return null;
        // Match vanilla's biome sample for the candidate chunk.
        var biome = generator.getBiomeSource().getNoiseBiome((pos.x << 2) + 2, 0, (pos.z << 2) + 2);
        for (var supplier : biome.getGenerationSettings().structures()) {
            var configured = supplier.get();
            if (configured.feature != feature) continue;
            var start = configured.generate(level.registryAccess(), generator, generator.getBiomeSource(),
                    level.getStructureManager(),
                    level.getSeed(), pos, biome, 0, config);
            return start.isValid() ? start : null;
        }
        return null;
    }

    // On 1.16.5 checking for a valid start requires assembling the structure.
    static BlockPos locate(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        var start = predictAny(level, holder, pos, surfaceY);
        if (start == null || start.getPieces().isEmpty()) return null;
        var c = start.getPieces().get(0).getBoundingBox().getCenter();
        HeightMemo.assembled(start);
        return new BlockPos(c.getX(), surfaceY, c.getZ());
    }

    @SuppressWarnings("unchecked")
    static StructureStart<?> predictAny(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (Holder<StructureFeature<?>>) holder, pos, surfaceY);
    }
}
