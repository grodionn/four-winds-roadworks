package dev.fourwinds.roads;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.KeyDispatchDataCodec;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.blending.Blender;

/** Since 1.19, get the world's seeded router from its random state. */
final class PreviewWorld {
    private PreviewWorld() {}

    interface Node extends DensityFunction {
        DensityFunction origin();

        @Override
        default KeyDispatchDataCodec<? extends DensityFunction> codec() { return origin().codec(); }
    }

    interface Relay extends DensityFunction.Visitor {
        DensityFunction.Visitor visitor();

        @Override
        default DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder noise) {
            return visitor().visitNoise(noise);
        }
    }

    static boolean overworld(NoiseBasedChunkGenerator generator) {
        return generator.generatorSettings().is(NoiseGeneratorSettings.OVERWORLD);
    }

    static NoiseGeneratorSettings settings(NoiseBasedChunkGenerator generator) {
        return generator.generatorSettings().value();
    }

    static NoiseRouter router(ServerLevel level) { return level.getChunkSource().randomState().router(); }

    static NoiseSettings clamp(NoiseSettings shape, LevelHeightAccessor height) {
        return shape.clampToHeightAccessor(height);
    }

    static NoiseChunk cells(ServerLevel level, NoiseGeneratorSettings settings, NoiseSettings shape, int west,
            int north) {
        return new NoiseChunk(1, level.getChunkSource().randomState(), west, north, shape,
                PreviewPort.emptyBeardifier(), settings, NoiseTerrain.fluids(settings), Blender.empty());
    }

    /** Keep the generator's aquifer inputs so the preview uses the same fluid levels. */
    static NoiseRouter terrain(NoiseRouter source, DensityFunction erosion, DensityFunction depth,
            DensityFunction surface, DensityFunction density) {
        var zero = DensityFunctions.zero();
        return new NoiseRouter(source.barrierNoise(), source.fluidLevelFloodednessNoise(),
                source.fluidLevelSpreadNoise(),
                source.lavaNoise(), zero, zero, zero, erosion, depth, zero, surface, density, zero, zero, zero);
    }
}
