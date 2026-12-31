package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.SearchGround;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.terrain.NoiseLattice;
import java.util.concurrent.CompletableFuture;

/** Repeated editor searches must see exactly the same samples as a fresh survey. */
public final class PreviewLatticeCheck {
    private static boolean wet(int x, int z) { return ((x * 17 + z * 11) >> 2 & 3) == 1 || ((x ^ z) & 16) != 0; }

    private static boolean sea(int x, int z) { return ((x + z) & 32) != 0; }

    private static int column(int x, int z) { return Column.pack(Math.floorMod(x * 7 + z, 377) - 64, wet(x, z)); }

    public static void check() {
        checkNoiseSamples();
        int[] reads = new int[3];
        var samples = new PreviewLattice((x, z) -> {
            reads[0]++;
            return column(x, z);
        },
                (x, z) -> {
                    reads[1]++;
                    return wet(x, z);
                }, (x, z) -> {
                    reads[2]++;
                    return sea(x, z);
                });
        // All sixteen waterline probes, including the last pair of bits, on both sides of zero.
        int[] grid = {-272, -256, -16, 0, 16, 240, 256};
        for (int pass = 0; pass < 3; pass++) {
            for (int x : grid)
                for (int z : grid) {
                    if ((x & 16) != 0) assert samples.sea(x, z) == sea(x, z);
                    if ((z & 16) != 0) assert samples.column(x, z) == column(x, z);
                    for (int i = x; i < x + 16; i += 4)
                        for (int j = z; j < z + 16; j += 4)
                            assert samples.wet(i, j) == wet(i, j);
                    assert samples.column(x, z) == column(x, z);
                    assert samples.sea(x, z) == sea(x, z);
                }
            int cells = grid.length * grid.length;
            assert reads[0] == cells && reads[1] == 15 * cells && reads[2] == cells;
        }

        // A second search reuses four-block probes, but the same land may be clear for
        // one approach and occupied for the next. Rounding must still be toward minus infinity.
        int probes = reads[1];
        for (int cost : new int[]{7, 19}) {
            var land = new RoutePlanner.Ground() {
                public int height(int x, int z) { return Column.top(samples.column(x, z)); }

                public boolean sea(int x, int z) { return samples.sea(x, z); }

                public boolean wet(int x, int z) { return samples.wet(x, z); }

                public boolean cachesWaterline() { return true; }

                public int occupied(int x, int z, int y) { return cost; }
            };
            var search = new SearchGround(new Point(-64, 0), new Point(64, 0), 256, land, 16, null);
            assert search.occupiedCell(0, 0) == cost;
            for (int x = -16; x < 16; x++)
                for (int z = -16; z < 16; z++)
                    assert search.water(x, z) == wet(Math.floorDiv(x, 4) * 4, Math.floorDiv(z, 4) * 4);
        }
        assert reads[1] == probes;

        // A dry-only shortcut at a midpoint must never stand in for the height. Do not snap
        // off-grid samples to a nearby cached answer, even at negative block coordinates.
        for (int x = -16; x <= 16; x++)
            for (int z = -16; z <= 16; z++) {
                assert samples.wet(x, z) == wet(x, z);
                assert samples.column(x, z) == column(x, z);
                assert samples.sea(x, z) == sea(x, z);
            }
        var custom = new PreviewLattice((x, z) -> 70000 + x, (x, z) -> false, (x, z) -> false);
        assert custom.column(0, 0) == 70000 && custom.column(0, 0) == 70000;
        assert samples.column(0, 0) == column(0, 0);
    }

    // Two chunks can share a cache slot. Each reader must get the sample at its own coordinates.
    public static void checkSharedPages() {
        var shared = new PreviewLattice(PreviewLatticeCheck::column, PreviewLatticeCheck::wet,
                PreviewLatticeCheck::sea);
        var workers = new CompletableFuture<?>[4];
        for (int i = 0; i < workers.length; i++) {
            int thread = i;
            workers[i] = CompletableFuture.runAsync(() -> {
                for (int n = 0; n < 512; n++) {
                    int x = (thread / 2) * 8192 - 16, z = (n & 3) * 16;
                    if ((thread & 1) == 0) assert shared.sea(x, z) == sea(x, z);
                    assert shared.column(x, z) == column(x, z);
                    assert shared.sea(x, z) == sea(x, z);
                    int at = x + (thread + 1) % 4 * 4;
                    assert shared.wet(at, z + 12) == wet(at, z + 12);
                }
            });
        }
        CompletableFuture.allOf(workers).join();
    }

    private static void checkNoiseSamples() {
        var source = new NoiseLattice.Source() {
            public Object owner() { return this; }
            public NoiseLattice.Shape shape() { return new NoiseLattice.Shape(1, 1, 1, 1, 1, 1, 0, -2, 3); }
            public void tables(int[] permutations, double[] offsets) {}
            public double combine(double lo, double hi, double weight) { return NoiseLattice.blend(lo, hi, weight, 1); }
            public double value(int x, int y, int z) { return x * 10000 + z * 100 + y; }
        };
        assert source.combine(2, 8, -11) == 2 : "low octave clamp";
        assert source.combine(2, 8, 0) == 5 : "midpoint between octaves";
        assert source.combine(2, 8, 11) == 8 : "high octave clamp";

        // Supply a finished square directly, bypassing the editor session and GPU.
        NoiseLattice lattice;
        try {
            lattice = new NoiseLattice(null, source);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
        try {
            double[] samples = new double[lattice.samples()];
            int i = 0;
            for (int z = 16; z < 32; z++)
                for (int x = -16; x < 0; x++)
                    for (int y = -2; y <= 0; y++)
                        samples[i++] = source.value(x, y, z);

            long square = Column.key(-1, 1);
            assert Double.isNaN(NoiseLattice.at(source, -1, -2, 16)) : "unpublished square";
            samples[0]++;
            try {
                lattice.publish(square, samples);
                throw new AssertionError("accepted a wrong noise sample");
            } catch (IllegalStateException expected) {
                assert lattice.errors() == 1 : "missed mismatch";
            }
            assert Double.isNaN(NoiseLattice.at(source, -16, -2, 16)) : "failed square left in cache";
            samples[0]--;
            lattice.publish(square, samples);
            assert NoiseLattice.at(source, -16, -2, 16) == samples[0] : "first cell";
            assert NoiseLattice.at(source, -1, 0, 31) == samples[i - 1] : "last cell";
            assert NoiseLattice.at(source, -6, -1, 19) == source.value(-6, -1, 19) : "swapped axes";
            assert Double.isNaN(NoiseLattice.at(source, -1, -3, 16)) : "below the first level";
            assert Double.isNaN(NoiseLattice.at(source, 0, -2, 16)) : "sample from the next square";
            assert Double.isNaN(NoiseLattice.at(new Object(), -1, -2, 16)) : "sample from another generator";
        } finally {
            lattice.close();
        }
        assert Double.isNaN(NoiseLattice.at(source, -1, -2, 16)) : "sample from a closed preview";
    }
}
