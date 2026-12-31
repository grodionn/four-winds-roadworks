package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import dev.fourwinds.roads.mixin.NoiseFillInvoker;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseSettings;

/** On 1.18.2 the seeded router belongs to the generator. */
final class PreviewWorld {
    private PreviewWorld() {}

    interface Node extends DensityFunction {
        DensityFunction origin();

        DensityFunction mapChildren(Visitor visitor);

        @Override
        default Codec<? extends DensityFunction> codec() { return origin().codec(); }
    }

    interface Relay extends DensityFunction.Visitor {
        DensityFunction.Visitor visitor();
    }

    /** Omit structure adjustments when surveying bare terrain. */
    static final DensityFunctions.BeardifierOrMarker BARE = new DensityFunctions.BeardifierOrMarker() {
        @Override
        public double compute(FunctionContext at) { return 0; }

        @Override
        public double minValue() { return 0; }

        @Override
        public double maxValue() { return 0; }

        @Override
        public Codec<? extends DensityFunction> codec() { return DensityFunctions.zero().codec(); }
    };

    private static NoiseFillInvoker of(NoiseBasedChunkGenerator generator) {
        return (NoiseFillInvoker) (Object) generator;
    }

    static boolean overworld(NoiseBasedChunkGenerator generator) {
        return of(generator).fourwinds$settings().is(NoiseGeneratorSettings.OVERWORLD);
    }

    static NoiseGeneratorSettings settings(NoiseBasedChunkGenerator generator) {
        return of(generator).fourwinds$settings().value();
    }

    static NoiseRouter router(ServerLevel level) {
        return level.getChunkSource().getGenerator() instanceof NoiseBasedChunkGenerator generator
                ? of(generator).fourwinds$router()
                : null;
    }

    static NoiseSettings clamp(NoiseSettings shape, LevelHeightAccessor height) {
        int bottom = Math.max(shape.minY(), height.getMinBuildHeight());
        int top = Math.min(shape.minY() + shape.height(), height.getMaxBuildHeight());
        return new NoiseSettings(bottom, Math.max(0, top - bottom), shape.noiseSamplingSettings(),
                shape.topSlideSettings(),
                shape.bottomSlideSettings(), shape.noiseSizeHorizontal(), shape.noiseSizeVertical(),
                shape.terrainShaper());
    }

    static NoiseChunk cells(ServerLevel level, NoiseGeneratorSettings settings, NoiseSettings shape, int west,
            int north) {
        var generator = of((NoiseBasedChunkGenerator) level.getChunkSource().getGenerator());
        int cell = shape.getCellHeight();
        return NoiseChunk.forColumn(west, north, Math.floorDiv(shape.minY(), cell), Math.floorDiv(shape.height(), cell),
                generator.fourwinds$router(), settings, generator.fourwinds$fluids());
    }

    /** Keep the generator's aquifer inputs so the preview uses the same fluid levels. */
    static NoiseRouter terrain(NoiseRouter source, DensityFunction erosion, DensityFunction depth,
            DensityFunction surface, DensityFunction density) {
        var zero = DensityFunctions.zero();
        return new NoiseRouter(source.barrierNoise(), source.fluidLevelFloodednessNoise(),
                source.fluidLevelSpreadNoise(),
                source.lavaNoise(), source.aquiferPositionalRandomFactory(), source.oreVeinsPositionalRandomFactory(),
                zero, zero, zero, erosion, depth, zero, surface, density, zero, zero, zero, source.spawnTarget());
    }
}
