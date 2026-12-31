package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.NoiseRouter;
import net.minecraft.world.level.levelgen.Noises;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/** The three seeded, shifted horizontal fields shared by road searches and village terrain. */
final class PreviewClimate {
    // Each Perlin pair has one table entry, and each non-zero octave has six doubles.
    static final int START = 512, PARAMS = START + 16, OCTAVES = 128;
    private static final List<ResourceKey<NormalNoise.NoiseParameters>> KEYS = List.of(Noises.SHIFT,
            Noises.CONTINENTALNESS, Noises.EROSION, Noises.RIDGE);
    final List<DensityFunction> fields;
    private final NormalNoise[] sources = new NormalNoise[4];

    /** Accept the exact seeded expression only. A datapack may change it even in the Overworld. */
    PreviewClimate(NoiseRouter router) {
        fields = List.of(unwrap(router.continents()), unwrap(router.erosion()), unwrap(router.ridges()));
        var noises = new HashMap<ResourceKey<NormalNoise.NoiseParameters>, DensityFunction.NoiseHolder>();
        var collect = new DensityFunction.Visitor() {
            @Override
            public DensityFunction apply(DensityFunction f) { return unwrap(f); }

            @Override
            public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder n) {
                var key = n.noiseData().unwrapKey().orElseThrow();
                var old = noises.put(key, n);
                if (old != null && !old.equals(n)) throw new IllegalArgumentException("Different noise sources");
                return n;
            }
        };
        // A data-driven world can wrap any subexpression in an extra holder.
        // Remove only those references for the structural comparison. Keep the
        // original nodes as the keys installed in this world's caches.
        var actual = fields.stream().map(f -> f.mapAll(collect)).toList();
        for (int i = 0; i < KEYS.size(); i++) {
            var holder = noises.get(KEYS.get(i));
            if (holder == null || holder.noise() == null) throw new IllegalArgumentException("Unknown climate");
            sources[i] = holder.noise();
        }
        var shift = noises.get(Noises.SHIFT).noiseData();
        var x = offset(DensityFunctions.shiftA(shift));
        var z = offset(DensityFunctions.shiftB(shift));
        var seed = new DensityFunction.Visitor() {
            @Override
            public DensityFunction apply(DensityFunction f) { return unwrap(f); }

            @Override
            public DensityFunction.NoiseHolder visitNoise(DensityFunction.NoiseHolder n) {
                return noises.get(n.noiseData().unwrapKey().orElseThrow());
            }
        };
        for (int i = 0; i < 3; i++) {
            var data = noises.get(KEYS.get(i + 1)).noiseData();
            var expected = DensityFunctions.flatCache(DensityFunctions.shiftedNoise2d(x, z, 0.25, data)).mapAll(seed);
            if (!expected.equals(actual.get(i)))
                throw new IllegalArgumentException("Nonstandard horizontal noise " + i);
        }
    }

    private static DensityFunction offset(DensityFunction shift) {
        return new DensityFunctions.HolderHolder(
                Holder.direct(DensityFunctions.flatCache(DensityFunctions.cache2d(shift))));
    }

    private static DensityFunction unwrap(DensityFunction field) {
        while (field instanceof DensityFunctions.HolderHolder holder)
            field = holder.function().value();
        return field;
    }

    void upload(int[] permutation, double[] params) throws ReflectiveOperationException {
        var banks = PreviewNoise.fields(NormalNoise.class, PerlinNoise.class, 2);
        var table = PreviewNoise.fields(ImprovedNoise.class, byte[].class, 1)[0];
        // Some GLSL compilers round the decimal literal one ULP toward zero.
        // Transfer the generator's binary64 constant with the octave table.
        params[START - 1] = 1.0181268882175227;
        int next = 0;
        for (int k = 0; k < sources.length; k++) {
            var source = sources[k];
            var spec = source.parameters();
            var amplitudes = spec.amplitudes();
            int count = amplitudes.size();
            if (count < 1 || count > 32 || Math.abs((long) spec.firstOctave()) > 32)
                throw new IllegalArgumentException("Octave range");
            int first = -1, last = -1;
            int ptr = START + 4 * k;
            for (int bank = 0; bank < 2; bank++) {
                params[ptr + bank] = next;
                var perlin = (PerlinNoise) banks[bank].get(source);
                double frequency = Math.scalb(1.0, spec.firstOctave());
                double weight = Math.scalb(1.0, count - 1) / (Math.scalb(1.0, count) - 1);
                for (int i = 0; i < count; i++, frequency *= 2, weight *= 0.5) {
                    var noise = perlin.getOctaveNoise(count - 1 - i);
                    if (noise == null && amplitudes.getDouble(i) == 0) continue;
                    if (noise == null || next >= OCTAVES) throw new IllegalArgumentException("Octave layout");
                    if (first < 0) first = i;
                    last = i;
                    int pos = PARAMS + 6 * next;
                    params[pos] = noise.xo;
                    params[pos + 1] = noise.yo;
                    params[pos + 2] = noise.zo;
                    params[pos + 3] = amplitudes.getDouble(i);
                    params[pos + 4] = frequency;
                    params[pos + 5] = weight;
                    var bytes = (byte[]) table.get(noise);
                    for (int j = 0; j < 256; j++)
                        permutation[(40 + next) * 256 + j] = bytes[j] & 255;
                    next++;
                }
            }
            if (first < 0) throw new IllegalArgumentException("Empty noise");
            params[ptr + 2] = next;
            params[ptr + 3] = (1.0 / 6) / (0.1 * (1.0 + 1.0 / (last - first + 1)));
        }
    }

    boolean matches(int x, int z, double[] data, int start) {
        var at = new DensityFunction.SinglePointContext(x, 0, z);
        for (int k = 0; k < 3; k++)
            if (data[start + k] != fields.get(k).compute(at)) return false;
        return true;
    }
}
