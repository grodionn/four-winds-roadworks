package dev.fourwinds.roads;

import java.lang.reflect.Field;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

final class NoiseTables {
    private NoiseTables() {}

    /** Keep the low, high and selector permutation tables in shader order. */
    static void copy(PerlinNoise[] banks, int[] permutations, double[] offsets) throws ReflectiveOperationException {
        // Find the unique byte table by type because field names differ between loaders.
        Field table = null;
        for (var field : ImprovedNoise.class.getDeclaredFields())
            if (field.getType() == byte[].class) table = field;
        if (table == null) throw new NoSuchFieldException("Noise permutations");
        table.setAccessible(true);
        for (int i = 0; i < 40; i++) {
            var noise = banks[i / 16].getOctaveNoise(i % 16);
            if (noise == null) throw new IllegalArgumentException("Unrecognised octaves");
            offsets[i * 3] = noise.xo;
            offsets[i * 3 + 1] = noise.yo;
            offsets[i * 3 + 2] = noise.zo;
            byte[] values = (byte[]) table.get(noise);
            for (int j = 0; j < 256; j++)
                permutations[i * 256 + j] = values[j] & 255;
        }
    }
}
