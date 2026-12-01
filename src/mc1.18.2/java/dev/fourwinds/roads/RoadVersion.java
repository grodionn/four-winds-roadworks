package dev.fourwinds.roads;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

final class RoadVersion {
    static final ChunkStatus CARVERS = ChunkStatus.LIQUID_CARVERS;
    static final ChunkStatus STRUCTURE_STARTS = ChunkStatus.STRUCTURE_STARTS;
    static final String DEFAULT_SOIL = "loam";
    static final Block SHORT_GRASS = Blocks.GRASS;

    static String tfcMaterial(String path) {
        if (path.startsWith("wood/fence/")) return "wood/planks/" + path.substring(11) + "_fence";
        if (path.startsWith("wood/sign/")) return "wood/planks/" + path.substring(10) + "_sign";
        if (path.startsWith("coarse_dirt/")) return "rooted_dirt/" + path.substring(12);
        if (path.startsWith("rock/mossy_loose/")) return path.replace("rock/mossy_loose/", "rock/loose/");
        return path;
    }

    static boolean full(ChunkAccess chunk) { return chunk.getStatus() == ChunkStatus.FULL; }
    static boolean lit(ChunkAccess chunk) { return chunk.getStatus().isOrAfter(ChunkStatus.LIGHT); }
    static StructurePlaceSettings dry(StructurePlaceSettings settings) { return settings.setKeepLiquids(false); }
    static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(); }
    static CompoundTag saveStack(ItemStack stack, WorldGenRegion level) { return stack.save(new CompoundTag()); }

    /** The height of the generator's noise cells, or 0 when the generator is not noise based. */
    // A scratch fill on 1.18.2 always starts at the bottom of the world.
    static int noiseCellHeight(net.minecraft.server.level.ServerLevel level) { return 0; }

    /** Fills a scratch chunk with the generator's noise terrain. False for a generator that is not noise based. */
    static boolean fillNoise(net.minecraft.server.level.ServerLevel level, ChunkAccess chunk) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)) return false;
        noise.fillFromNoise(Runnable::run, net.minecraft.world.level.levelgen.blending.Blender.empty(), level.structureFeatureManager(), chunk).join();
        return true;
    }

    static int surfaceEstimate(net.minecraft.server.level.ServerLevel level, int x, int z) { return Integer.MIN_VALUE; }
}
