package dev.fourwinds.roads;

import dev.fourwinds.roads.config.CommandAccessCheck;
import net.minecraft.SharedConstants;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.FixedBiomeSource;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.densityfunction.DensityBufferPool;
import net.minecraft.world.level.levelgen.densityfunction.SamplerContext;

/** Compare the planner's density values with the seeded game sampler, including negative cell boundaries. */
public final class SurveyDensityCheck {
    public static void main(String[] args) throws java.io.IOException {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        CommandAccessCheck.run();
        var registries = VanillaRegistries.createWorldLookup();
        var noise = registries.lookupOrThrow(Registries.NOISE);
        var settings = registries.lookupOrThrow(Registries.NOISE_SETTINGS);
        var plains = registries.lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        for (var world : java.util.List.of(NoiseGeneratorSettings.OVERWORLD, NoiseGeneratorSettings.AMPLIFIED)) {
            var generator = settings.getOrThrow(world).value();
            var graph = generator.noiseRouter().finalDensity();
            var columns = SurveyDensity.columns(graph);
            assert graph != columns;
            for (long seed : new long[]{38473917, -1943}) {
                var state = RandomState.createForTesting(noise, seed, generator);
                var vanilla = new NoiseBasedChunkGenerator(new FixedBiomeSource(plains), settings.getOrThrow(world));
                heights(vanilla, state, -101, -90);
                heights(vanilla, state, 58, 1);
                var original = state.samplersWithContext(context()).get(graph);
                var survey = state.samplersWithContext(context()).get(columns);
                for (int x : new int[]{-1604, -16, -5, -4, -1, 0, 3, 4, 928}) {
                    for (int z : new int[]{-1428, -4, -3, 0, 4, 19}) {
                        for (int y : new int[]{319, 255, 191, 127, 128, 95, 79, 71, 67, 65, 64, 63, 62, 0, -1, -8, -61, -64}) {
                            float expected = original.sampleValue(x, y, z);
                            float actual = survey.sampleValue(x, y, z);
                            assert Float.floatToRawIntBits(expected) == Float.floatToRawIntBits(actual)
                                    : world + " seed " + seed + " at " + x + ", " + y + ", " + z + " expected "
                                            + expected + ", got " + actual;
                        }
                    }
                }
            }
        }
        System.out.println("Seeded road surveys match the vanilla density sampler.");
    }

    private static void heights(NoiseBasedChunkGenerator vanilla, RandomState state, int cx, int cz) {
        var settings = vanilla.generatorSettings().value();
        var shape = settings.noiseSettings();
        var level = LevelHeightAccessor.create(shape.minY(), shape.height());
        var top = new int[256];
        var bed = new int[256];
        ScratchChunk.sample(settings, state, cx, cz, shape.minY(), shape.minY() + shape.height(), top, bed);
        for (int x : new int[]{0, 3, 8, 15})
            for (int z : new int[]{0, 6, 12, 15}) {
                int bx = cx * 16 + x, bz = cz * 16 + z;
                var column = vanilla.getBaseColumn(bx, bz, level, state);
                int index = x + 16 * z;
                assert top[index] == column.topBlockY() : "surface at " + bx + ", " + bz;
                assert bed[index] == column.findTopSolidBlockY() : "floor at " + bx + ", " + bz;
            }
    }

    private static SamplerContext context() {
        return SamplerContext.builder().useBufferArena(new DensityBufferPool(1)).enableCaches().build();
    }
}
