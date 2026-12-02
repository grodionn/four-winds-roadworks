package dev.fourwinds.roads;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignText;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

final class RoadVersion {
    static final ChunkStatus CARVERS = ChunkStatus.CARVERS;
    static final ChunkStatus STRUCTURE_STARTS = ChunkStatus.STRUCTURE_STARTS;
    static final String DEFAULT_SOIL = "loam";
    static final Block SHORT_GRASS = Blocks.GRASS;

    static String tfcMaterial(String path) {
        if (path.startsWith("wood/fence/")) return "wood/planks/" + path.substring(11) + "_fence";
        if (path.startsWith("wood/sign/")) return "wood/planks/" + path.substring(10) + "_sign";
        if (path.startsWith("coarse_dirt/")) return "rooted_dirt/" + path.substring(12);
        return path;
    }

    static boolean full(ChunkAccess chunk) { return chunk.getStatus() == ChunkStatus.FULL; }
    static boolean lit(ChunkAccess chunk) { return chunk.getStatus().isOrAfter(ChunkStatus.LIGHT); }
    static StructurePlaceSettings dry(StructurePlaceSettings settings) { return settings.setKeepLiquids(false); }
    static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(); }
    static CompoundTag saveStack(ItemStack stack, WorldGenRegion level) { return stack.save(new CompoundTag()); }

    static Tag signText(WorldGenRegion level, java.util.List<net.minecraft.network.chat.Component> lines) {
        var text = new SignText();
        for (int i = 0; i < lines.size(); i++) text = text.setMessage(i, lines.get(i));
        return SignText.DIRECT_CODEC.encodeStart(NbtOps.INSTANCE, text).result().orElseThrow();
    }

    /** The height of the generator's noise cells, or 0 when the generator is not noise based. */
    static int noiseCellHeight(net.minecraft.server.level.ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise
                ? noise.generatorSettings().value().noiseSettings().getCellHeight() : 0;
    }

    /** Fills a scratch chunk with the generator's noise terrain. False for a generator that is not noise based. */
    static boolean fillNoise(net.minecraft.server.level.ServerLevel level, ChunkAccess chunk) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)) return false;
        // Lay the bare noise terrain, with no structure adapting it: that would read live chunks, and the server
        // waits for this fill before it can hand those chunks over.
        var noStructures = new net.minecraft.world.level.StructureManager(level, null, null) {
            @Override
            public java.util.List<net.minecraft.world.level.levelgen.structure.StructureStart> startsForStructure(net.minecraft.world.level.ChunkPos pos,
                    java.util.function.Predicate<net.minecraft.world.level.levelgen.structure.Structure> wanted) {
                return java.util.List.of();
            }
        };
        var shape = noise.generatorSettings().value().noiseSettings().clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
        int cell = shape.getCellHeight(), cells = Math.floorDiv(shape.height(), cell);
        if (cells > 0) ((dev.fourwinds.roads.mixin.NoiseFillInvoker) (Object) noise).fourwinds$fill(net.minecraft.world.level.levelgen.blending.Blender.empty(), noStructures, source.randomState(), chunk, Math.floorDiv(shape.minY(), cell), cells);
        return true;
    }

    // The top of the terrain from the generator's final density alone: no aquifers, no decoration, and no chunk
    // to fill.
    private static boolean solid(net.minecraft.world.level.levelgen.DensityFunction density, int x, int y, int z) {
        return density.compute(new net.minecraft.world.level.levelgen.DensityFunction.SinglePointContext(x, y, z)) > 0;
    }

    static int surfaceEstimate(net.minecraft.server.level.ServerLevel level, int x, int z) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator noise)) return Integer.MIN_VALUE;
        var settings = noise.generatorSettings().value().noiseSettings();
        var density = ColumnDensity.of(source.randomState().router().finalDensity());
        int bottom = settings.minY(), top = bottom + settings.height() - 1;
        // Drop through the open air above the land 64 blocks at a time, then halve the gap to the surface.
        int hi = top;
        if (solid(density, x, hi, z)) return hi;
        while (hi - 64 >= bottom && !solid(density, x, hi - 64, z)) hi -= 64;
        int lo = Math.max(bottom, hi - 64);
        if (!solid(density, x, lo, z)) return Integer.MIN_VALUE;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (solid(density, x, mid, z)) lo = mid; else hi = mid;
        }
        return lo;
    }
}
