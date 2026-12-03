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
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.templatesystem.LiquidSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;

final class RoadVersion {
    static final ChunkStatus CARVERS = ChunkStatus.CARVERS;
    static final ChunkStatus STRUCTURE_STARTS = ChunkStatus.STRUCTURE_STARTS;
    static final String DEFAULT_SOIL = "entisol";
    static final Block SHORT_GRASS = Blocks.SHORT_GRASS;

    static String tfcMaterial(String path) {
        return path;
    }

    static boolean full(ChunkAccess chunk) { return chunk.getPersistedStatus() == ChunkStatus.FULL; }
    static boolean lit(ChunkAccess chunk) { return chunk.getPersistedStatus().isOrAfter(ChunkStatus.LIGHT); }
    static StructurePlaceSettings dry(StructurePlaceSettings settings) { return settings.setLiquidSettings(LiquidSettings.IGNORE_WATERLOGGING); }
    static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(level.registryAccess()); }
    static CompoundTag saveStack(ItemStack stack, WorldGenRegion level) { return (CompoundTag)stack.save(level.registryAccess()); }

    static Tag signText(WorldGenRegion level, java.util.List<net.minecraft.network.chat.Component> lines) {
        var text = new SignText();
        for (int i = 0; i < lines.size(); i++) text = text.setMessage(i, lines.get(i));
        return SignText.DIRECT_CODEC.encodeStart(level.registryAccess().createSerializationContext(NbtOps.INSTANCE), text).getOrThrow();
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
        var settings = noise.generatorSettings().value();
        // Lay the bare noise terrain, with no structure adapting it: that would read live chunks from a worker thread.
        var lava = new net.minecraft.world.level.levelgen.Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        var water = new net.minecraft.world.level.levelgen.Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
        int seaLevel = settings.seaLevel();
        net.minecraft.world.level.levelgen.Aquifer.FluidPicker fluids = (x, y, z) -> y < Math.min(-54, seaLevel) ? lava : water;
        var blender = net.minecraft.world.level.levelgen.blending.Blender.empty();
        chunk.getOrCreateNoiseChunk(c -> net.minecraft.world.level.levelgen.NoiseChunk.forChunk(c, source.randomState(),
                new net.minecraft.world.level.levelgen.Beardifier(
                        it.unimi.dsi.fastutil.objects.ObjectLists.<net.minecraft.world.level.levelgen.Beardifier.Rigid>emptyList().iterator(),
                        it.unimi.dsi.fastutil.objects.ObjectLists.<net.minecraft.world.level.levelgen.structure.pools.JigsawJunction>emptyList().iterator()),
                settings, fluids, blender));
        var shape = settings.noiseSettings().clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
        int cell = shape.getCellHeight(), cells = Math.floorDiv(shape.height(), cell);
        if (cells > 0) ((dev.fourwinds.roads.mixin.NoiseFillInvoker) (Object) noise).fourwinds$fill(blender, level.structureManager(), source.randomState(), chunk, Math.floorDiv(shape.minY(), cell), cells);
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
