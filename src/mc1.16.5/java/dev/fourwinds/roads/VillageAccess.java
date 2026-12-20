package dev.fourwinds.roads;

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

final class VillageAccess {
    static StructureTemplate template(ServerLevel level,StreetTemplateAccess street) {
        return street.fourwinds$streetTemplate(level.getStructureManager());
    }

    static BlockPos position(StructureTemplate.StructureBlockInfo block) { return block.pos; }

    static String finalState(StructureTemplate.StructureBlockInfo block) {
        var tag=block.nbt;
        return tag==null?"":RoadGame.stringOf(tag,"final_state");
    }

    static final TagKey<StructureFeature<?>> DESTINATIONS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("destinations"));
    static final TagKey<StructureFeature<?>> LANDMARKS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));
    /** Ruins an old forgotten road leads to (road styles). */
    static final TagKey<StructureFeature<?>> RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("ruins"));
    /** Places from other structure mods, left out when the modPlaces setting is off. */
    static final TagKey<StructureFeature<?>> MOD_DESTINATIONS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/destinations"));
    static final TagKey<StructureFeature<?>> MOD_LANDMARKS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/landmarks"));
    static final TagKey<StructureFeature<?>> MOD_RUINS = TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/ruins"));
    /** The landmarks a signpost names with one word, such as a tavern ({@code sign.fourwindsroadworks.<name>}). */
    static TagKey<StructureFeature<?>> sign(String name) { return TagKey.create(RoadApi.STRUCTURE, FourWinds.id("sign/" + name)); }

    /** Where a structure type may start: the type with the world's spacing for it. */
    record Spread(StructureFeature<?> feature, StructureFeatureConfiguration config) {}

    static boolean enabled(ServerLevel level) { return level.getServer().getWorldData().worldGenSettings().generateFeatures(); }
    static StructureFeature<?> type(StructureStart<?> start) { return start.getFeature(); }
    static List<StructureStart<?>> inChunk(WorldGenRegion region, ChunkPos pos) {
        return region.getChunk(pos.x, pos.z).getAllStarts().values().stream().filter(StructureStart::isValid).collect(Collectors.toList());
    }

    static boolean isStart(ServerLevel level, Object placement, ChunkPos pos) {
        var potential = RoadCompat.potential(placement, level.getSeed(), pos.x, pos.z);
        return potential.x == pos.x && potential.z == pos.z;
    }
    static Set<Spread> placementsOf(ServerLevel level, Holder<StructureFeature<?>> target) {
        var config = level.getChunkSource().getGenerator().getSettings().getConfig(target.value());
        return config == null ? Set.of() : Set.of(new Spread(target.value(), config));
    }
    // One structure's start at one candidate chunk, worked out without generating anything else there.
    static StructureStart<?> predict(ServerLevel level, Holder<StructureFeature<?>> target, ChunkPos pos, int surfaceY) {
        var feature = target.value();
        var generator = level.getChunkSource().getGenerator();
        var config = generator.getSettings().getConfig(feature);
        if (config == null) return null;
        // The game asks the same biome when it decides what starts in a chunk.
        var biome = generator.getBiomeSource().getNoiseBiome((pos.x << 2) + 2, 0, (pos.z << 2) + 2);
        for (var supplier : biome.getGenerationSettings().structures()) {
            var configured = supplier.get();
            if (configured.feature != feature) continue;
            var start = configured.generate(level.registryAccess(), generator, generator.getBiomeSource(), level.getStructureManager(),
                    level.getSeed(), pos, biome, 0, config);
            return start.isValid() ? start : null;
        }
        return null;
    }

    // 1.16.5 has no way to find a start without assembling it, so the whole structure is laid out.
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
