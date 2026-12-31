package dev.fourwinds.roads;

import dev.fourwinds.roads.network.HeightMemo;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalPiece;

/**
 * A ruined portal needs support at three of its four corners.
 * Interpolate just the blocks that the vanilla support test reads.
 */
public final class PreviewPortal {
    private PreviewPortal() {}

    public static Integer find(ChunkGenerator generator, RuinedPortalPiece.VerticalPlacement mode,
            LevelHeightAccessor level,
            RandomState state, int start, int floor, List<BlockPos> corners) {
        if (!HeightMemo.previewing() || corners.size() != 4 || floor != RoadGame.minY(level) + 15) return null;
        var cache = PreviewNoise.current;
        if (cache == null || !cache.belongsTo(level) || generator.getClass() != NoiseBasedChunkGenerator.class
                || PreviewNoise.router(state.router()) == state.router())
            return null;
        var settings = ((NoiseBasedChunkGenerator) generator).generatorSettings().value();
        var shape = settings.noiseSettings().clampToHeightAccessor(level);
        if (shape.height() <= 0 || ((shape.minY() | shape.height()) & 7) != 0) return null;
        var type = mode == RuinedPortalPiece.VerticalPlacement.ON_OCEAN_FLOOR
                ? Heightmap.Types.OCEAN_FLOOR_WG
                : Heightmap.Types.WORLD_SURFACE_WG;
        var columns = new Corner[4];
        try {
            for (int y = start; y > floor; y--) {
                if (y < shape.minY() || y >= shape.minY() + shape.height()) continue;
                int supports = 0;
                for (int i = 0; i < 4; i++) {
                    if (columns[i] == null) {
                        var pos = corners.get(i);
                        columns[i] = new Corner(pos.getX(), pos.getZ(), state, settings, shape, generator, level);
                    }
                    if (columns[i].opaque(y, type) && ++supports == 3) return y;
                }
            }
            return Math.min(start, floor);
        } finally {
            for (var column : columns)
                if (column != null) column.noise.stopInterpolation();
        }
    }

    private static final class Corner {
        private final int x, z, min;
        private final NoiseChunk noise;
        private final BlockState stone;
        private final NoiseColumn reference;
        private int selected = -1;

        Corner(int x, int z, RandomState state, NoiseGeneratorSettings settings, NoiseSettings shape,
                ChunkGenerator generator, LevelHeightAccessor level) {
            this.x = x;
            this.z = z;
            min = shape.minY();
            stone = settings.defaultBlock();
            reference = PreviewSurface.CHECK ? generator.getBaseColumn(x, z, level, state) : null;
            noise = HeightMemo.single(x, z, () -> new NoiseChunk(1, state, x & ~3, z & ~3, shape,
                    PreviewPort.emptyBeardifier(), settings, NoiseTerrain.fluids(settings), Blender.empty()));
            noise.initializeForFirstCellX();
            noise.advanceCellX(0);
        }

        boolean opaque(int y, Heightmap.Types type) {
            int index = (y - min) >> 3;
            if (index != selected) noise.selectCellYZ(selected = index, 0);
            noise.updateForY(y, (y & 7) * 0.125);
            noise.updateForX(x, (x & 3) * 0.25);
            noise.updateForZ(z, (z & 3) * 0.25);
            var block = ((PreviewSurface) (Object) noise).fourwinds$sample();
            boolean solid = type.isOpaque().test(block == null ? stone : block);
            if (reference != null && solid != type.isOpaque().test(reference.getBlock(y)))
                throw new AssertionError("Portal probe mismatch at " + x + "," + y + "," + z);
            return solid;
        }
    }
}
