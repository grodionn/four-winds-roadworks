package dev.fourwinds.roads;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.network.GroundSurvey;
import dev.fourwinds.roads.network.HeightMemo;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;

/** A temporary, undecorated preview chunk has just two readers, both heightmaps. */
public interface PreviewSurface {
    boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");

    BlockState fourwinds$sample();

    void fourwinds$density(double[] values);

    double[] fourwinds$density();

    int fourwinds$dryAbove(int sea);

    void fourwinds$surveyLimit(int limit);

    int fourwinds$surveyLimit();

    /** The shortcut relies on the default block counting as solid for the ocean-floor heightmap. */
    static boolean solid(NoiseGeneratorSettings settings) {
        return Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(settings.defaultBlock());
    }

    static BlockState column(NoiseChunk noise) {
        var sampler = (PreviewSurface) (Object) noise;
        double[] density = sampler.fourwinds$density();
        if (density == null) return sampler.fourwinds$sample();
        int column = HeightMemo.previewColumn();
        var preview = WorldPreview.shown;
        int y = noise.blockY();
        if (column < 0 || preview == null || !(density[column + (7 - (y & 7)) * 16] <= 0)
                || y < sampler.fourwinds$dryAbove(preview.level.getSeaLevel()))
            return sampler.fourwinds$sample();
        if (CHECK) {
            var block = sampler.fourwinds$sample();
            if (block == null || !block.isAir())
                throw new AssertionError("Unexpected sky block at " + noise.blockX() + "," + y + "," + noise.blockZ());
        }
        return net.minecraft.world.level.block.Blocks.AIR.defaultBlockState();
    }

    static void attach(WorldPreview.Session session) {
        var level = session.level;
        var generator = level.getChunkSource().getGenerator();
        if (generator.getClass() != NoiseBasedChunkGenerator.class) return;
        var overworld = (NoiseBasedChunkGenerator) generator;
        if (!PreviewWorld.overworld(overworld)) return;
        var settings = PreviewWorld.settings(overworld);
        if (settings.noiseSettings().getCellWidth() != 4 || settings.noiseSettings().getCellHeight() != 8) return;
        int bottom = RoadGame.minY(level);
        int window = Math.max(bottom, Math.floorDiv(level.getSeaLevel() - GroundSurvey.WINDOW_BELOW_SEA, 8) * 8);
        var height = LevelHeightAccessor.create(window, RoadGame.maxY(level) - window);
        var shape = PreviewWorld.clamp(settings.noiseSettings(), height);
        if (shape.minY() != window || shape.height() < 8 || !solid(settings)) return;
        Cache<Long, Integer> points = CacheBuilder.newBuilder().maximumSize(4096).build();
        session.setEndpointSampler((x, z) -> Caches.once(points, Column.key(x, z), () -> {
            if (net.minecraft.SharedConstants.debugVoidTerrain(new ChunkPos(x >> 4, z >> 4))) return Integer.MIN_VALUE;
            int value = point(level, settings, x, z, window, bottom);
            if (CHECK && value != Integer.MIN_VALUE && value != GroundSurvey.of(level).tiled(x, z))
                throw new AssertionError("Preview endpoint mismatch at " + x + "," + z);
            return value;
        }));

        // Most bridge and junction tests follow a line across a chunk.
        // Keep just the intersected 4x4 cells, never a live NoiseChunk.
        Cache<Long, int[]> squares = CacheBuilder.newBuilder().maximumSize(4096).build();
        Cache<Long, Integer> ceilings = CacheBuilder.newBuilder().maximumSize(512).build();
        session.setSurveySampler((x, z) -> {
            var cache = PreviewNoise.current;
            if (cache == null || !cache.belongsTo(level)) return Integer.MIN_VALUE;
            var values = Caches.once(squares, Column.key(x >> 2, z >> 2), () -> {
                int west = x & ~3, north = z & ~3;
                var chunk = new ChunkPos(x >> 4, z >> 4);
                var out = new int[16];
                java.util.Arrays.fill(out, Integer.MIN_VALUE);
                if (net.minecraft.SharedConstants.debugVoidTerrain(chunk)) return out;
                var noise = PreviewCells.survey(() -> PreviewWorld.cells(level, settings, shape, west, north));
                if (!((Object) noise instanceof PreviewSurface sampler)) return out;
                noise.initializeForFirstCellX();
                noise.advanceCellX(0);
                try {
                    int limit = Caches.once(ceilings, Column.key(west >> 4, north >> 4),
                            () -> dryAbove(noise, chunk, settings.seaLevel()));
                    sampler.fourwinds$surveyLimit(limit);
                    int[] top = new int[16];
                    java.util.Arrays.fill(top, window - 1);
                    scan(noise, sampler, settings.defaultBlock(), west, north, 0, window / 8, shape.height() / 8, limit,
                            (i, y, j, state) -> {
                                int k = i + 4 * j;
                                if (top[k] < window) top[k] = y;
                                if (!Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(state)) return false;
                                if (y > window || window == bottom) out[k] = Column.pack(top[k], y < top[k]);
                                return true;
                            });
                } finally {
                    noise.stopInterpolation();
                }
                // An unknown or window-edge floor is retried with the full survey.
                if (CHECK)
                    for (int i = 0; i < 16; i++) {
                        int px = west + (i & 3), pz = north + (i >> 2);
                        if (out[i] != Integer.MIN_VALUE && out[i] != GroundSurvey.of(level).tiled(px, pz))
                            throw new AssertionError("Preview bridge cell mismatch at " + px + "," + pz);
                    }
                return out;
            });
            return values[(x & 3) + 4 * (z & 3)];
        });
    }

    // Use the same four corners, vertical window and aquifer as the scratch chunk.
    // A low bed requires the normal whole-chunk retry with the lower window.
    private static int point(ServerLevel level, NoiseGeneratorSettings settings, int x, int z, int from, int bottom) {
        var height = LevelHeightAccessor.create(from, RoadGame.maxY(level) - from);
        var shape = PreviewWorld.clamp(settings.noiseSettings(), height);
        int min = Math.floorDiv(shape.minY(), 8);
        var noise = PreviewCells.survey(
                () -> HeightMemo.single(x, z, () -> PreviewWorld.cells(level, settings, shape, x & ~3, z & ~3)));
        if (!((Object) noise instanceof PreviewSurface sampler)) return Integer.MIN_VALUE;
        noise.initializeForFirstCellX();
        noise.advanceCellX(0);
        int top = from - 1;
        try {
            for (int cy = shape.height() / 8 - 1; cy >= 0; cy--) {
                noise.selectCellYZ(cy, 0);
                for (int dy = 7; dy >= 0; dy--) {
                    int y = (min + cy) * 8 + dy;
                    noise.updateForY(y, dy * 0.125);
                    noise.updateForX(x, (x & 3) * 0.25);
                    noise.updateForZ(z, (z & 3) * 0.25);
                    var state = sampler.fourwinds$sample();
                    if (state == null) state = settings.defaultBlock();
                    if (state.isAir()) continue;
                    if (top < from) top = y;
                    if (Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(state))
                        return y <= from && from > bottom ? Integer.MIN_VALUE : Column.pack(top, y < top);
                }
            }
            return Integer.MIN_VALUE;
        } finally {
            noise.stopInterpolation();
        }
    }

    // A single height probe can encounter only two aquifer grid lines on
    // each axis. The chunk loop below covers three because it crosses both
    // boundaries. Surface probes are shared throughout this jigsaw assembly.
    static int dryAbove(NoiseChunk noise, int firstX, int firstZ, int extent, int sea) {
        int high = Math.max(0, sea);
        for (int dx = 0; dx <= extent; dx += 4) {
            if ((dx & 15) == 12) continue;
            for (int dz = 0; dz <= extent; dz += 4) {
                if ((dz & 15) == 12) continue;
                int y = noise.preliminarySurfaceLevel(firstX + dx, firstZ + dz);
                if (y == Integer.MAX_VALUE) return y;
                high = Math.max(high, y + 43);
            }
        }
        return high;
    }

    /**
     * Sample a column at a noise-cell corner. Pack the highest non-air Y with a bit indicating whether the
     * ocean floor is lower. Return {@link Integer#MIN_VALUE} for an empty column.
     */
    static int first(java.util.function.Supplier<NoiseChunk> create, int x, int z, int bottom, int count,
            NoiseGeneratorSettings settings) {
        var noise = PreviewCells.survey(() -> HeightMemo.single(x, z, create));
        var sampler = (PreviewSurface) (Object) noise;
        int column = (x & 3) * 4 + (z & 3), limit = sampler.fourwinds$dryAbove(settings.seaLevel());
        noise.initializeForFirstCellX();
        // The far side of the cell has no weight here. Only the comparison of whole cells reads it.
        if (CHECK) noise.advanceCellX(0);
        try {
            for (int i = count - 1; i >= 0; i--) {
                sampler.fourwinds$density(null);
                noise.selectCellYZ(i, 0);
                double[] density = sampler.fourwinds$density();
                for (int dy = 7; dy >= 0; dy--) {
                    int y = (bottom + i) * 8 + dy;
                    if (y >= limit && density != null && density[column + (7 - dy) * 16] <= 0) continue;
                    noise.updateForY(y, dy * 0.125);
                    noise.updateForX(x, 0);
                    noise.updateForZ(z, 0);
                    var state = sampler.fourwinds$sample();
                    if (state == null) state = settings.defaultBlock();
                    if (Heightmap.Types.WORLD_SURFACE_WG.isOpaque().test(state))
                        return Column.pack(y, !Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(state));
                }
            }
            return Integer.MIN_VALUE;
        } finally {
            noise.stopInterpolation();
        }
    }

    // An aquifer centre lies at most 22 blocks below a sample, and within
    // [0,9] of one of the surrounding 16-block grid lines. Its first fluid test
    // returns the global fluid when the centre is >20 above the rough surface.
    // Above this bound all three sources are identical, so pressure is zero.
    private static int dryAbove(NoiseChunk noise, ChunkPos pos, int sea) {
        return dryAbove(noise, pos.getMinBlockX() - 16, pos.getMinBlockZ() - 16, 40, sea);
    }

    private static boolean empty(double[] values) {
        if (values == null) return false;
        for (double value : values)
            if (!(value <= 0)) return false;
        return true;
    }

    // Keep the generator's order and interpolation, including aquifer pressure and suspended
    // pools. Once the floor has been recorded nothing below it can affect either height.
    static void fill(NoiseChunk noise, PreviewSurface sampler, ChunkPos pos, BlockState stone,
            int bottom, int cells, int sea, Heightmap top, Heightmap bed) {
        noise.initializeForFirstCellX();
        int limit = dryAbove(noise, pos, sea);
        sampler.fourwinds$surveyLimit(limit);
        for (int cx = 0; cx < 4; cx++) {
            noise.advanceCellX(cx);
            for (int cz = 0; cz < 4; cz++) {
                int x0 = cx * 4, z0 = cz * 4;
                scan(noise, sampler, stone, pos.getMinBlockX() + x0, pos.getMinBlockZ() + z0, cz, bottom, cells, limit,
                        (dx, y, dz, state) -> {
                            top.update(x0 + dx, y, z0 + dz, state);
                            return bed.update(x0 + dx, y, z0 + dz, state);
                        });
            }
            noise.swapSlices();
        }
        noise.stopInterpolation();
    }

    interface ColumnReader { boolean found(int dx, int y, int dz, BlockState state); }

    private static void scan(NoiseChunk noise, PreviewSurface sampler, BlockState stone, int west, int north,
            int cz, int bottom, int cells, int limit, ColumnReader reader) {
        int open = 0xffff;
        for (int cy = cells - 1; cy >= 0 && open != 0; cy--) {
            sampler.fourwinds$density(null);
            noise.selectCellYZ(cy, cz);
            if ((bottom + cy) * 8 >= limit && empty(sampler.fourwinds$density())) continue;
            for (int dy = 7; dy >= 0 && open != 0; dy--) {
                int y = (bottom + cy) * 8 + dy;
                noise.updateForY(y, dy * 0.125);
                for (int dx = 0; dx < 4; dx++) {
                    int row = (open >> (dx * 4)) & 15;
                    if (row == 0) continue;
                    noise.updateForX(west + dx, dx * 0.25);
                    while (row != 0) {
                        int dz = Integer.numberOfTrailingZeros(row);
                        row &= row - 1;
                        noise.updateForZ(north + dz, dz * 0.25);
                        var state = sampler.fourwinds$sample();
                        if (state == null) state = stone;
                        if (!state.isAir() && reader.found(dx, y, dz, state)) open &= ~(1 << (dx * 4 + dz));
                    }
                }
            }
        }
    }

    static void verify(ChunkAccess chunk, Heightmap top, Heightmap bed) {
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++)
                if (chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z) != top.getHighestTaken(x, z)
                        || chunk.getHeight(Heightmap.Types.OCEAN_FLOOR_WG, x, z) != bed.getHighestTaken(x, z))
                    throw new AssertionError("Preview survey mismatch at " + chunk.getPos() + " column " + x + "," + z);
    }
}
