package dev.fourwinds.roads;

import dev.fourwinds.roads.mixin.NoiseFillInvoker;
import dev.fourwinds.roads.mixin.NoiseStateInvoker;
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
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.feature.ConfiguredStructureFeature;
import net.minecraft.world.level.levelgen.structure.StructureStart;

final class RoadVersion {
    static final String DEFAULT_SOIL = "loam";
    static final Block SHORT_GRASS = Blocks.GRASS;

    static String tfcMaterial(String path) {
        if (path.startsWith("wood/fence/")) return "wood/planks/" + path.substring(11) + "_fence";
        if (path.startsWith("wood/sign/")) return "wood/planks/" + path.substring(10) + "_sign";
        if (path.startsWith("coarse_dirt/")) return "rooted_dirt/" + path.substring(12);
        if (path.startsWith("rock/mossy_loose/")) return path.replace("rock/mossy_loose/", "rock/loose/");
        return path;
    }

    static boolean lit(ChunkAccess chunk) { return chunk.getStatus().isOrAfter(ChunkStatus.LIGHT); }
    static CompoundTag saveEntity(BlockEntity entity, WorldGenRegion level) { return entity.saveWithFullMetadata(); }

    /** The height of the generator's noise cells, or 0 when the generator is not noise based. */
    // A scratch fill on 1.18.2 always starts at the bottom of the world.
    static int noiseCellHeight(ServerLevel level) { return 0; }

    /** Fills a scratch chunk with the generator's noise terrain. False for a generator that is not noise based. */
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
        int bottom = Math.max(shape.minY(), height.getMinBuildHeight()), top = Math.min(shape.minY() + shape.height(), height.getMaxBuildHeight());
        int cell = shape.getCellHeight(), cells = Math.floorDiv(top - bottom, cell);
        if (cells > 0) fill.fourwinds$fill(Blender.empty(), noStructures, chunk, Math.floorDiv(bottom, cell), cells);
        return true;
    }

    // Vanilla's two getBaseHeight calls traverse the same column. At the first non-air block
    // we already know whether the ocean floor is lower. Keep custom generators on their own API.
    static int surfaceEstimate(ServerLevel level, int x, int z, int sea, boolean waterOnly) {
        var generator = level.getChunkSource().getGenerator();
        if (generator.getClass() != NoiseBasedChunkGenerator.class) return Integer.MIN_VALUE;
        var noise = (NoiseFillInvoker) (Object) generator;
        var shape = noise.fourwinds$settings().value().noiseSettings();
        int bottom = Math.max(shape.minY(), level.getMinBuildHeight());
        int top = Math.min(shape.minY() + shape.height(), level.getMaxBuildHeight());
        int cell = shape.getCellHeight(), count = Math.floorDiv(top - bottom, cell);
        if (count <= 0) return Integer.MIN_VALUE;
        var surface = Heightmap.Types.WORLD_SURFACE_WG.isOpaque();
        var floor = Heightmap.Types.OCEAN_FLOOR_WG.isOpaque();
        int width = shape.getCellWidth();
        if (x % width == 0 && z % width == 0) {
            // On a cell boundary the adjacent X slice has zero weight. Initialising the
            // first slice already puts the sampler at X. Keep the game's own aquifers.
            var settings = noise.fourwinds$settings().value();
            int first = Math.floorDiv(bottom, cell);
            var column = NoiseChunk.forColumn(x, z, first, count, noise.fourwinds$router(), settings, noise.fourwinds$fluids());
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
