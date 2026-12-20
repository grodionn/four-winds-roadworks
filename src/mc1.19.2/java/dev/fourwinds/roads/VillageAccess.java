package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.StreetTemplateAccess;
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
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.StructurePlacement;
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

    static final TagKey<Structure> DESTINATIONS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("destinations"));
    static final TagKey<Structure> LANDMARKS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("landmarks"));
    /** Ruins an old forgotten road leads to (road styles). */
    static final TagKey<Structure> RUINS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("ruins"));
    /** Places from other structure mods, left out when the modPlaces setting is off. */
    static final TagKey<Structure> MOD_DESTINATIONS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/destinations"));
    static final TagKey<Structure> MOD_LANDMARKS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/landmarks"));
    static final TagKey<Structure> MOD_RUINS =
            TagKey.create(RoadApi.STRUCTURE, FourWinds.id("mods/ruins"));
    /** The landmarks a signpost names with one word, such as a tavern ({@code sign.fourwindsroadworks.<name>}). */
    static TagKey<Structure> sign(String name) { return TagKey.create(RoadApi.STRUCTURE, FourWinds.id("sign/" + name)); }

    static boolean enabled(ServerLevel level) { return level.structureManager().shouldGenerateStructures(); }
    static Structure type(StructureStart start) { return start.getStructure(); }
    static ChunkPos potential(RandomSpreadStructurePlacement spread, long seed, int x, int z) {
        return spread.getPotentialStructureChunk(seed, x, z);
    }
    static List<StructureStart> inChunk(WorldGenRegion region, ChunkPos pos) {
        return region.getLevel().structureManager().forWorldGenRegion(region).startsForStructure(pos, any -> true);
    }

    static Set<StructurePlacement> placements(ServerLevel level, HolderSet<Structure> targets) {
        var result = new HashSet<StructurePlacement>();
        level.getChunkSource().getGenerator().possibleStructureSets().forEach(holder -> {
            var set = holder.value();
            if (set.structures().stream().anyMatch(entry -> targets.contains(entry.structure()))) result.add(set.placement());
        });
        return result;
    }
    static boolean isStart(ServerLevel level, StructurePlacement placement, ChunkPos pos) {
        var source = level.getChunkSource();
        return placement.isStructureChunk(source.getGenerator(), source.randomState(), level.getSeed(), pos.x, pos.z);
    }
    static Set<StructurePlacement> placementsOf(ServerLevel level, Holder<Structure> target) {
        return placements(level, HolderSet.direct(target));
    }
    // One structure's start at one candidate chunk, worked out without generating anything else there.
    static StructureStart predict(ServerLevel level, Holder<Structure> target, ChunkPos pos, int surfaceY) {
        var structure = target.value();
        var source = level.getChunkSource();
        var generator = source.getGenerator();
        var biome = HeightMemo.biome(source, pos.getMiddleBlockX() >> 2, surfaceY >> 2, pos.getMiddleBlockZ() >> 2);
        if (!structure.biomes().contains(biome)) return null;
        var start = structure.generate(level.registryAccess(), generator, generator.getBiomeSource(), source.randomState(),
                level.getStructureManager(), level.getSeed(), pos, 0, level, structure.biomes()::contains);
        return start.isValid() ? start : null;
    }

    // Older versions have no way to find a start without assembling it, so the whole structure is laid out.
    static BlockPos locate(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        var start = predictAny(level, holder, pos, surfaceY);
        if (start == null || start.getPieces().isEmpty()) return null;
        var c = start.getPieces().get(0).getBoundingBox().getCenter();
        HeightMemo.assembled(start);
        return new BlockPos(c.getX(), surfaceY, c.getZ());
    }
    @SuppressWarnings("unchecked")
    static StructureStart predictAny(ServerLevel level, Holder<?> holder, ChunkPos pos, int surfaceY) {
        return predict(level, (Holder<Structure>) holder, pos, surfaceY);
    }
}
