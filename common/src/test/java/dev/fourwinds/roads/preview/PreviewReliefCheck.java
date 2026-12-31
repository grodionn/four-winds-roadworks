package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;
import java.util.Arrays;
import java.util.HashMap;

/** Frame coalescing, stale neighbours, cancellation and the CPU fallback without a GL context. */
final class PreviewReliefCheck {
    static void check() {
        for (int stride : new int[]{1, 2, 4, 8})
            for (int x = -519; x <= 519; x++) {
                int z = -x - 1;
                int tx = Math.floorDiv(x, 256), tz = Math.floorDiv(z, 256);
                int sx = tx * 256 + Math.floorMod(x, 256) / 4 / stride * stride * 4;
                int sz = tz * 256 + Math.floorMod(z, 256) / 4 / stride * stride * 4;
                assert PreviewTerrain.sampleKey(x, z, 4 * stride) == Column.key(sx, sz);
            }
        var tiles = new HashMap<Long, int[]>();
        PreviewTerrain.Tiles lookup = (x, z) -> tiles.get(Column.key(x, z));
        for (int z = -1; z <= 1; z++)
            for (int x = -3; x <= 0; x++) {
                int[] cell = new int[4096];
                for (int i = 0; i < cell.length; i++)
                    cell[i] = Column.pack(z * 64 + i / 64, (x * 64 + i % 64) % 3 == 0);
                tiles.put(Column.key(x, z), cell);
            }
        tiles.remove(Column.key(-3, -1));
        long left = Column.key(-2, 0), right = Column.key(-1, 0);
        var batch = new PreviewRelief.Batch(59, 2);
        batch.add(left, true, lookup);
        batch.add(right, false, lookup);
        for (int i = 0; i < 2; i++)
            for (int z = 0; z < 80; z++)
                for (int x = 0; x < 80; x++) {
                    int a = (i - 2) * 64 + x - 8, b = z - 8;
                    int[] src = lookup.get(Math.floorDiv(a, 64), Math.floorDiv(b, 64));
                    int expected = src == null ? Integer.MIN_VALUE
                            : src[Math.floorMod(a, 64) + 64 * Math.floorMod(b, 64)];
                    assert batch.input[i * 6400 + z * 80 + x] == expected;
                }
        assert batch.rough(0) && !batch.rough(1);
        var gpu = new PreviewRelief();
        var old = new PreviewRelief.Batch(60, 1);
        assert gpu.offer(old) && !gpu.offer(batch);
        gpu.cancel();
        assert gpu.offer(batch);
        old.complete(new int[4096]);
        assert !gpu.retire(old) && gpu.current() == batch;
        assert !batch.ready();
        int[] pixels = new int[8192];
        Arrays.fill(pixels, 4096, 8192, 23);
        batch.complete(pixels);
        assert batch.ready() && gpu.retire(batch);
        assert gpu.check(batch, (packed, start, rough, sea) -> {
            assert sea == 59 && rough == (start == 0);
            int[] out = new int[4096];
            if (!rough) Arrays.fill(out, 23);
            return out;
        });
        assert gpu.take(batch, right, true, lookup) == null;
        assert gpu.take(batch, right, false, lookup)[4095] == 23;
        tiles.put(Column.key(-3, -1), new int[4096]);
        assert gpu.take(batch, left, true, lookup) == null;
        assert gpu.take(batch, right, false, lookup) != null;
        tiles.put(left, tiles.get(left).clone());
        assert gpu.take(batch, right, false, lookup) == null;
        var late = new PreviewRelief.Batch(63, 1);
        assert gpu.offer(late) && !gpu.retire(late);
        late.complete(new int[4096]);
        assert !gpu.retire(late);
        var bad = new PreviewRelief();
        assert !bad.check(batch, (packed, start, rough, sea) -> new int[4096]);
        assert !bad.enabled() && !bad.offer(late) && bad.current() == null;
    }
}
