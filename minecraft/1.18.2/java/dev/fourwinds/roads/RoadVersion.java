package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.NoiseFillInvoker;
import dev.fourwinds.roads.mixin.NoiseStateInvoker;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.terrain.NoiseLattice;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.level.StructureFeatureManager;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.structure.StructureStart;

public final class RoadVersion {
    public static final String DEFAULT_SOIL = "loam";
    public static final Block SHORT_GRASS = Blocks.GRASS;

    public static String tfcMaterial(String path) {
        if (path.startsWith("wood/fence/")) return "wood/planks/" + path.substring(11) + "_fence";
        if (path.startsWith("wood/sign/")) return "wood/planks/" + path.substring(10) + "_sign";
        if (path.startsWith("coarse_dirt/")) return "rooted_dirt/" + path.substring(12);
        if (path.startsWith("rock/mossy_loose/")) return path.replace("rock/mossy_loose/", "rock/loose/");
        return path;
    }

    public static boolean lit(ChunkAccess chunk) { return chunk.getStatus().isOrAfter(ChunkStatus.LIGHT); }

    public static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(); }

    // 1.18.2 fills the scratch chunk from the bottom of the world.
    public static int noiseCellHeight(ServerLevel level) { return 0; }

    static boolean fillNoise(ServerLevel level, ChunkAccess chunk) {
        var source = level.getChunkSource();
        if (!(source.getGenerator() instanceof NoiseBasedChunkGenerator noise)) return false;
        // Lay the bare noise terrain, with no structure adapting it: that would read live chunks, and the server
        // waits for this fill before it can hand those chunks over.
        var noStructures = new StructureFeatureManager(level, null, null) {
            @Override
            public List<StructureStart> startsForFeature(SectionPos pos,
                    Predicate<ConfiguredStructureFeature<?, ?>> wanted) {
                return List.of();
            }
        };
        var fill = (NoiseFillInvoker) (Object) noise;
        var shape = fill.fourwinds$settings().value().noiseSettings();
        var height = chunk.getHeightAccessorForGeneration();
        int bottom = Math.max(shape.minY(), height.getMinBuildHeight()),
                top = Math.min(shape.minY() + shape.height(), height.getMaxBuildHeight());
        int cell = shape.getCellHeight(), cells = Math.floorDiv(top - bottom, cell);
        if (cells <= 0) return true;
        int first = Math.floorDiv(bottom, cell);
        // The editor only needs two heightmaps. Share the sampled terrain across surveys.
        var cache = PreviewNoise.current;
        Heightmap surface = null, floor = null;
        if (cache != null && cache.belongsTo(level) && noise.getClass() == NoiseBasedChunkGenerator.class
                && PreviewWorld.overworld(noise)
                && cell == 8 && shape.getCellWidth() == 4 && PreviewSurface.solid(fill.fourwinds$settings().value())
                && !net.minecraft.SharedConstants.debugVoidTerrain(chunk.getPos())) {
            var settings = fill.fourwinds$settings().value();
            var column = PreviewCells.survey(() -> NoiseChunk.forChunk(chunk, fill.fourwinds$router(),
                    () -> PreviewWorld.BARE, settings, fill.fourwinds$fluids(), Blender.empty()));
            if ((Object) column instanceof PreviewSurface sampler) {
                var ground = Heightmap.Types.WORLD_SURFACE_WG;
                var bed = Heightmap.Types.OCEAN_FLOOR_WG;
                surface = PreviewSurface.CHECK ? new Heightmap(chunk, ground)
                        : chunk.getOrCreateHeightmapUnprimed(ground);
                floor = PreviewSurface.CHECK ? new Heightmap(chunk, bed) : chunk.getOrCreateHeightmapUnprimed(bed);
                PreviewSurface.fill(column, sampler, chunk.getPos(), settings.defaultBlock(), first, cells,
                        settings.seaLevel(), surface, floor);
                if (!PreviewSurface.CHECK) return true;
            }
        }
        fill.fourwinds$fill(Blender.empty(), noStructures, chunk, first, cells);
        if (surface != null) PreviewSurface.verify(chunk, surface, floor);
        return true;
    }

    // Vanilla's two getBaseHeight calls traverse the same column. At the first non-air block
    // we already know whether the ocean floor is lower. Keep custom generators on their own API.
    public static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) {
        var generator = level.getChunkSource().getGenerator();
        if (generator.getClass() != NoiseBasedChunkGenerator.class) return Integer.MIN_VALUE;
        NoiseLattice.survey(level, x, z);
        var noise = (NoiseFillInvoker) (Object) generator;
        var shape = noise.fourwinds$settings().value().noiseSettings();
        int bottom = Math.max(shape.minY(), level.getMinBuildHeight());
        int top = Math.min(shape.minY() + shape.height(), level.getMaxBuildHeight());
        int cell = shape.getCellHeight(), count = Math.floorDiv(top - bottom, cell);
        if (count <= 0) return Integer.MIN_VALUE;
        int width = shape.getCellWidth();
        var cache = PreviewNoise.current;
        if (cache != null && cache.belongsTo(level) && cell == 8 && width == 4 && x % 4 == 0 && z % 4 == 0
                && noise.fourwinds$settings().is(NoiseGeneratorSettings.OVERWORLD)) {
            var settings = noise.fourwinds$settings().value();
            int first = Math.floorDiv(bottom, cell);
            int found = PreviewSurface.first(
                    () -> NoiseChunk.forColumn(x, z, first, count, noise.fourwinds$router(), settings,
                            noise.fourwinds$fluids()),
                    x, z, first, count, settings);
            if (found == Integer.MIN_VALUE) found = Column.pack(level.getMinBuildHeight() - 1, false);
            if (PreviewSurface.CHECK && found != estimate(level, noise, x, z, bottom, count))
                throw new AssertionError("Terrain estimate mismatch at " + x + "," + z);
            return found;
        }
        return estimate(level, noise, x, z, bottom, count);
    }

    private static int estimate(ServerLevel level, NoiseFillInvoker noise, int x, int z, int bottom, int count) {
        var surface = Heightmap.Types.WORLD_SURFACE_WG.isOpaque();
        var floor = Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
        var shape = noise.fourwinds$settings().value().noiseSettings();
        int cell = shape.getCellHeight(), width = shape.getCellWidth();
        if (x % width == 0 && z % width == 0) {
            // On a cell boundary the adjacent X slice has zero weight. Initialising the
            // first slice already puts the sampler at X. Keep the game's own aquifers.
            var settings = noise.fourwinds$settings().value();
            int first = Math.floorDiv(bottom, cell);
            var column = NoiseChunk.forColumn(x, z, first, count, noise.fourwinds$router(), settings,
                    noise.fourwinds$fluids());
            column.initializeForFirstCellX();
            try {
                for (int i = count - 1; i >= 0; --i) {
                    column.selectCellYZ(i, 0);
                    for (int dy = cell - 1; dy >= 0; --dy) {
                        int y = (first + i) * cell + dy;
                        column.updateForY(y, (double) dy / cell);
                        column.updateForX(x, 0);
                        column.updateForZ(z, 0);
                        var state = ((NoiseStateInvoker) (Object) column).fourwinds$state();
                        if (state == null) state = settings.defaultBlock();
                        if (surface.test(state)) return Column.pack(y, !floor.test(state));
                    }
                }
                return Column.pack(level.getMinBuildHeight() - 1, false);
            } finally {
                column.stopInterpolation();
            }
        }
        boolean[] wet = {false};
        var height = noise.fourwinds$column(x, z, null, state -> {
            if (!surface.test(state)) return false;
            wet[0] = !floor.test(state);
            return true;
        }, Math.floorDiv(bottom, cell), count);
        return Column.pack(height.orElse(level.getMinBuildHeight()) - 1, wet[0]);
    }
}
