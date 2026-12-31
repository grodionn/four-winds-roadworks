package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseRouter;

/** 1.18.2 keeps the horizontal fields on the CPU, where the indexed router remembers them. */
final class PreviewClimate {
    static final int START = 512, PARAMS = START + 16, OCTAVES = 128;
    final List<DensityFunction> fields = List.of();

    PreviewClimate(NoiseRouter router) {}

    void upload(int[] permutation, double[] params) throws ReflectiveOperationException {
        throw new UnsupportedOperationException();
    }

    boolean matches(int x, int z, double[] values, int offset) { return false; }
}
