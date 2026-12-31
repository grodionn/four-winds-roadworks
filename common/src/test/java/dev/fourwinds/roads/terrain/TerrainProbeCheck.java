package dev.fourwinds.roads.terrain;

import java.util.ArrayList;
import java.util.List;

/** Count terrain requests as well as checking their results. */
public final class TerrainProbeCheck {
    public static void check() {
        surfaceProbes();
        solidColumns();
    }

    private static void surfaceProbes() {
        // Two dry samples must not turn the lower step into a cached height.
        assert Column.surface(-64, 319, 63, true, y -> {
            assert y == 63;
            return true;
        }) == Column.DRY_ONLY;
        assert Column.surface(-64, 319, 63, false, y -> y == 63 || y == 319) == Column.pack(319, false);
        // An isolated overhang can be the only solid sample above a flooded cave.
        for (int ledge : new int[]{63, 127, 191, 255, 319}) {
            java.util.function.IntPredicate solid = y -> y == ledge || y <= -1;
            int wet = Column.surface(-64, 319, 63, true, solid);
            assert wet == (ledge == 319 ? Column.pack(319, false) : Column.DRY_ONLY) : ledge;
            assert Column.surface(-64, 319, 63, false, solid) == Column.pack(ledge, false);
        }
        // Jumping straight to sea level would mistake this thin ledge for dry ground.
        var seen = new boolean[384];
        int flooded = Column.surface(-64, 319, 63, true, y -> {
            assert !seen[y + 64] : "duplicate density probe " + y;
            seen[y + 64] = true;
            return y == 62 || y <= -1;
        });
        assert flooded == Column.pack(62, true);
    }

    private static void solidColumns() {
        // A solid half-space has a known exact answer, including the last partial 64-block interval.
        for (int sea : new int[]{-88, 0, 63, 320})
            for (int surface = -97; surface <= 319; surface++) {
                int level = surface;
                int[] probes = {0, 0};
                for (int pass = 0; pass < 2; pass++) {
                    int p = pass;
                    int value = Column.surface(-96, 319, sea, pass == 1, y -> {
                        assert y >= -96 && y <= 319 : y;
                        probes[p]++;
                        return y <= level;
                    });
                    if (surface < -96) {
                        assert value == Integer.MIN_VALUE;
                    } else if (value == Column.DRY_ONLY) {
                        assert pass == 1 && surface >= sea - 1;
                    } else {
                        assert value == (short) value && value != Short.MIN_VALUE;
                        int height = Column.top(value);
                        assert (Column.wet(value) || height < sea - 1) == (surface < sea - 1);
                        assert Math.max(height, sea - 1) == Math.max(surface, sea - 1);
                    }
                }
                assert probes[1] <= probes[0] && probes[0] <= 14 : surface;
            }
        for (int x : new int[]{Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE})
            for (int z : new int[]{Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE}) {
                long key = Column.key(x, z);
                assert (int) (key >> 32) == x && (int) key == z;
            }
    }

    // Independent reference for the old density probe, including non-monotone terrain.
    public static void checkWaterTests() {
        // Negative heights must round down when the water bit is removed.
        for (int top : new int[]{-64, -3, -1, 0, 62, 319}) {
            for (boolean water : List.of(false, true)) {
                int sample = Column.pack(top, water);
                assert Column.top(sample) == top;
                assert Column.wet(sample) == water;
                assert sample != Column.DRY_ONLY;
            }
        }
        assert Column.key(-1, 2) != Column.key(2, -1);
        assert Column.key(0, -1) != Column.key(-1, -1);
        // From y=319 the first 64-block sample above water is 63. An overhang higher up still counts.
        List<Integer> visits = new ArrayList<>();
        int overhang = Column.surface(-64, 319, 63, true, y -> {
            visits.add(y);
            return y == 191;
        });
        assert overhang == Column.DRY_ONLY;
        assert visits.equals(List.of(63, 127, 191)) : visits;

        var random = new java.util.Random(38473917);
        for (int trial = 0; trial < 4096; trial++) {
            int sea = trial % 2 == 0 ? 63 : random.nextInt(160) - 40;
            int top = 128 + random.nextInt(256), bottom = -64;
            var solid = new boolean[top - bottom + 1];
            for (int i = 0; i < solid.length; i++)
                solid[i] = random.nextInt(100) < (i < top / 2 ? 80 : 5);
            int hi = top;
            while (hi - 64 >= bottom && !solid[hi - 64 - bottom])
                hi -= 64;
            int lo = Math.max(bottom, hi - 64);
            int ref = Integer.MIN_VALUE;
            if (solid[top - bottom])
                ref = top;
            else if (solid[lo - bottom]) {
                while (hi - lo > 1) {
                    int mid = (hi + lo) >> 1;
                    if (solid[mid - bottom])
                        lo = mid;
                    else
                        hi = mid;
                }
                ref = lo;
            }
            for (boolean waterOnly : List.of(false, true)) {
                int actual = Column.surface(bottom, top, sea, waterOnly, y -> solid[y - bottom]);
                if (ref == Integer.MIN_VALUE)
                    assert actual == ref;
                else if (actual == Column.DRY_ONLY)
                    assert waterOnly && ref >= sea - 1;
                else {
                    assert (Column.wet(actual) || Column.top(actual) < sea - 1) == (ref < sea - 1);
                    assert Math.max(Column.top(actual), sea - 1) == Math.max(ref, sea - 1);
                }
            }
        }
        int[] probes = {0};
        assert Column.surface(-64, 319, 63, true, y -> {
            probes[0]++;
            return y <= 72;
        }) == Column.DRY_ONLY;
        assert probes[0] == 1 : probes[0]; // The first solid step proves dry land without probing the ceiling.
        assert Column.surface(-64, 319, 63, false, y -> y <= 72) == Column.pack(72, false);
        for (boolean waterOnly : List.of(false, true)) {
            var tested = new java.util.HashSet<Integer>();
            int wet = Column.surface(-64, 319, 63, waterOnly, y -> {
                assert tested.add(y);
                assert y <= 0 || y >= 62 : y;
                return y < 62;
            });
            assert wet == Column.pack(62, true);
            assert tested.contains(-64) && !tested.contains(-1);
            assert Column.surface(-64, 319, 63, waterOnly, y -> y == -1) == Column.pack(62, true);
            assert Column.surface(-64, 319, 63, waterOnly, y -> y == -64) == Column.pack(62, true);
            assert Column.surface(-64, 319, 63, waterOnly, y -> false) == Integer.MIN_VALUE;
            // A solid overhang at 62 is no proof that 31 is solid.
            assert Column.surface(-64, 319, 63, waterOnly, y -> y <= 62 && y != 31) == Column.pack(62, true);
            assert Column.surface(-64, 319, 63, waterOnly, y -> y <= 62) == Column.pack(62, false);
        }
        assert Column.surface(-64, 319, 63, false, y -> false) == Integer.MIN_VALUE;
        assert Column.surface(-64, 319, -20, false, y -> y <= -10) == Column.pack(-10, false);
    }
}
