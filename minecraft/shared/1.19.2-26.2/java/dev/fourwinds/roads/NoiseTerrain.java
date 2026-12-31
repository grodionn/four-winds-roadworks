package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.NoiseFillInvoker;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.blending.Blender;

final class NoiseTerrain {
    /** Cell height for aligning partial survey fills, or zero for a generator without noise cells. */
    static int cellHeight(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator noise
                ? noise.generatorSettings().value().noiseSettings().getCellHeight()
                : 0;
    }

    static Aquifer.FluidPicker fluids(NoiseGeneratorSettings settings) {
        var lava = new Aquifer.FluidStatus(-54, Blocks.LAVA.defaultBlockState());
        var water = new Aquifer.FluidStatus(settings.seaLevel(), settings.defaultFluid());
        int seaLevel = settings.seaLevel();
        return (x, y, z) -> y < Math.min(-54, seaLevel) ? lava : water;
    }

    static boolean fill(ServerLevel level, ChunkAccess chunk) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)) return false;
        var settings = noise.generatorSettings().value();
        // Omit structure adjustments.
        // Requesting live chunks here could block a worker on the very road being planned.
        var fluids = fluids(settings);
        var blender = Blender.empty();
        var cache = PreviewNoise.current;
        java.util.function.Supplier<NoiseChunk> create = () -> NoiseChunk.forChunk(chunk, source.randomState(),
                PreviewPort.emptyBeardifier(),
                settings, fluids, blender);
        var shape = settings.noiseSettings().clampToHeightAccessor(chunk.getHeightAccessorForGeneration());
        int cell = shape.getCellHeight(), cells = Math.floorDiv(shape.height(), cell);
        if (cells <= 0) return true;
        int bottom = Math.floorDiv(shape.minY(), cell);
        var preview = WorldPreview.shown;
        boolean shortcut = preview != null && preview.level == level && !preview.decision.isDone()
                && noise.getClass() == NoiseBasedChunkGenerator.class
                && noise.generatorSettings().is(NoiseGeneratorSettings.OVERWORLD)
                && cell == 8 && shape.getCellWidth() == 4 && PreviewSurface.solid(settings)
                && !net.minecraft.SharedConstants.debugVoidTerrain(chunk.getPos());
        var column = cache != null && cache.belongsTo(level) ? PreviewCells.survey(create) : create.get();
        Heightmap surface = null, floor = null;
        if (shortcut && (Object) column instanceof PreviewSurface sampler) {
            var top = Heightmap.Types.WORLD_SURFACE_WG;
            var bed = Heightmap.Types.OCEAN_FLOOR_WG;
            surface = PreviewSurface.CHECK ? new Heightmap(chunk, top) : chunk.getOrCreateHeightmapUnprimed(top);
            floor = PreviewSurface.CHECK ? new Heightmap(chunk, bed) : chunk.getOrCreateHeightmapUnprimed(bed);
            PreviewSurface.fill(column, sampler, chunk.getPos(), settings.defaultBlock(), bottom, cells,
                    settings.seaLevel(), surface, floor);
            if (!PreviewSurface.CHECK) return true;
            // In comparison runs fill a fresh vanilla noise chunk at the same coordinates.
            column = create.get();
        }
        var original = column;
        chunk.getOrCreateNoiseChunk(c -> original);
        ((NoiseFillInvoker) (Object) noise).fourwinds$fill(blender, level.structureManager(), source.randomState(),
                chunk, bottom, cells);
        if (surface != null) PreviewSurface.verify(chunk, surface, floor);
        return true;
    }

    // Estimate the surface from final density alone. Use a full survey when aquifers matter.
    private static boolean solid(DensityFunction density, int x, int y, int z) {
        return density.compute(new DensityFunction.SinglePointContext(x, y, z)) > 0;
    }

    static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)) return Integer.MIN_VALUE;
        var settings = noise.generatorSettings().value().noiseSettings();
        var cache = PreviewNoise.current;
        if (cache != null && !cache.belongsTo(level)) cache = null;
        if (cache != null) cache.survey(x, z);
        var preview = WorldPreview.shown;
        boolean editor = preview != null && preview.level == level && !preview.decision.isDone();
        int bottom = settings.minY(), top = bottom + settings.height() - 1;
        // The first tile needs only 64 columns.
        // Sample directly until the screen installs the router for the rest of the session.
        var terrain = source.randomState().router().finalDensity();
        if (editor && cache == null && preview.version.get() == 0)
            return Column.surface(bottom, top, sea, waterOnly, y -> solid(terrain, x, y, z));
        var density = ColumnDensity.of(terrain, editor && cache == null ? PreviewSolid.CPU : cache);
        if (!editor) return Column.surface(bottom, top, sea, waterOnly, y -> solid(density, x, y, z));
        var test = PreviewSolid.of(density);
        PreviewNoise samples = cache;
        int result = Column.surface(bottom, top, sea, waterOnly, y -> test.at(x, y, z, samples));
        if (PreviewSurface.CHECK) {
            var original = source.randomState().router().finalDensity();
            int expected = Column.surface(bottom, top, sea, waterOnly, y -> solid(original, x, y, z));
            if (expected != result) throw new AssertionError("Terrain estimate mismatch at " + x + "," + z);
        }
        return result;
    }
}
