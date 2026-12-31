package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

/** For the height sign only. A bound never replaces a noise sample in a chunk. */
final class PreviewBand {
    static final int EXACT = 0, AIR = 1, CAVES = 2, DEEP = 3;
    private final BlendedNoise source;
    private final ImprovedNoise[] octaves;
    final DensityFunction base;

    PreviewBand(DensityFunction base, BlendedNoise noise) throws ReflectiveOperationException {
        this.base = base;
        this.source = noise;
        this.octaves = octaves(noise);
        // The limit banks have the same type. Guard against swapped private
        // fields or a generator that changes the meaning of these octaves.
        for (int k = -2; k <= 2; k++) {
            var at = new DensityFunction.SinglePointContext(k * 971, 63 + k * 13, k * 137);
            if (sample(at) != noise.compute(at)) throw new IllegalStateException("Unrecognised noise banks");
        }
    }

    static ImprovedNoise[] octaves(BlendedNoise noise) throws ReflectiveOperationException {
        var octaves = new ImprovedNoise[40];
        var parameters = PreviewNoise.fields(BlendedNoise.class, double.class, 8);
        double[] expected = {684.412 * 0.25, 684.412 * 0.125, 80, 160, 8, Double.NaN, 0.25, 0.125};
        for (int i = 0; i < expected.length; i++)
            if (i != 5 && parameters[i].getDouble(noise) != expected[i]) throw new IllegalStateException();
        var banks = PreviewNoise.fields(BlendedNoise.class, PerlinNoise.class, 3);
        for (int i = 0; i < 40; i++) {
            var n = ((PerlinNoise) banks[i / 16].get(noise)).getOctaveNoise(i % 16);
            if (n == null || n.getClass() != ImprovedNoise.class) throw new IllegalStateException();
            octaves[i] = n;
        }
        return octaves;
    }

    private double sample(DensityFunction.FunctionContext at) {
        double x = at.blockX() * (684.412 * 0.25), y = at.blockY() * (684.412 * 0.125),
                z = at.blockZ() * (684.412 * 0.25);
        double lo = 0, hi = 0, t = ratio(x / 80, y / 160, z / 80);
        for (int i = 0; i < 16; i++) {
            double scale = 1.0 / (1 << i);
            double u = PerlinNoise.wrap(x * scale), v = PerlinNoise.wrap(y * scale), w = PerlinNoise.wrap(z * scale);
            lo += octaves[i].noise(u, v, w, 684.412 * scale, y * scale) / scale;
            hi += octaves[i + 16].noise(u, v, w, 684.412 * scale, y * scale) / scale;
        }
        return (t == 0 ? lo : t == 1 ? hi : lo + t * (hi - lo)) / 65536;
    }

    // ImprovedNoise interpolates dot products with two signed components.
    // Each offset is within 1 of a corner (plus at most 684.412*1e-7 for
    // vanilla Y quantisation). Thus 2.001 bounds each octave. Octave i
    // contributes weight 2^i/65536. After adding it, all remaining weights
    // sum to strictly less than this weight, leaving >3e-5 for roundoff.
    // Outside a proved interval always call the original function in order.
    int test(DensityFunction.FunctionContext at, PreviewNoise samples) {
        double gradient = base.compute(at);
        if (!(gradient > -999997 && gradient < 1.5625)) return EXACT;
        if (gradient < -2.001) return AIR;
        if (samples != null) {
            double value = gradient + samples.available(source, at);
            if (Double.isFinite(value)) {
                if (value <= 0) return AIR;
                if (value >= 1.5625) return DEEP;
                return value > 1e-10 ? CAVES : EXACT;
            }
        }
        // A cache miss never waits for a GPU frame. Start with the largest
        // weights. Both limit banks can agree before the selector is needed.
        double x = at.blockX() * (684.412 * 0.25), y = at.blockY() * (684.412 * 0.125),
                z = at.blockZ() * (684.412 * 0.25);
        double lo = 0, hi = 0, t = -1;
        for (int i = 15; i >= 2; i--) {
            double scale = 1.0 / (1 << i);
            double u = PerlinNoise.wrap(x * scale), v = PerlinNoise.wrap(y * scale), w = PerlinNoise.wrap(z * scale);
            double weight = (1 << i) / 65536.0;
            if (t < 1) lo += octaves[i].noise(u, v, w, 684.412 * scale, y * scale) * weight;
            if (t != 0) hi += octaves[i + 16].noise(u, v, w, 684.412 * scale, y * scale) * weight;
            double bound = 2.001 * weight;
            if (t < 0) {
                if (Math.max(lo, hi) + gradient + bound < 0) return AIR;
                if (Math.min(lo, hi) + gradient - bound > 0 && Math.max(lo, hi) + gradient + bound < 1.5625)
                    return CAVES;
                if (i > 13) continue;
                t = ratio(x / 80, y / 160, z / 80);
            }
            double approx = gradient + lo + t * (hi - lo);
            if (approx + bound < 0) return AIR;
            if (approx - bound > 0 && approx + bound < 1.5625) return CAVES;
            if (approx - bound >= 1.5625) return DEEP;
        }
        return EXACT;
    }

    private double ratio(double x, double y, double z) {
        double value = 0;
        for (int i = 0; i < 8; i++) {
            double scale = 1.0 / (1 << i);
            value += octaves[32 + i].noise(PerlinNoise.wrap(x * scale), PerlinNoise.wrap(y * scale),
                    PerlinNoise.wrap(z * scale), 684.412 / 160 * scale, y * scale) / scale;
        }
        return Math.max(0, Math.min(1, (value / 10 + 1) / 2));
    }
}
