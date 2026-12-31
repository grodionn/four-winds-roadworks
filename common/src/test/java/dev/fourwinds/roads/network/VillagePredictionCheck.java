package dev.fourwinds.roads.network;

/** One prediction may help the matching village exactly once. */
public final class VillagePredictionCheck {
    public static void check() {
        var biomes = new HeightMemo.Biomes<Integer>();
        int[] queries = {0};
        for (int i = 0; i < 5; i++) {
            int y = i == 4 ? -1 : 1;
            int biome = biomes.at(-12, y, 0, () -> {
                queries[0]++;
                return y;
            });
            assert biome == y;
        }
        assert queries[0] == 2;
        assert biomes.at(-12, 1, 1, () -> 4) == 4;
        assert biomes.at(12, 1, 0, () -> 5) == 5;

        var store = new VillagePrediction<String>();
        String hub = new String("village");
        var otherWorld = new VillagePrediction<String>();
        var warm = new HeightMemo();
        warm.during(null, () -> {
            HeightMemo.rememberSurface(-1L, -32);
            HeightMemo.rememberSurface(0L, 64);
            return null;
        });
        assert HeightMemo.knownSurface(-1L) == null;
        store.keep(hub, 63, warm);
        assert otherWorld.take(hub, 63) != warm;
        assert store.take(new String("village"), 63) != warm;
        var exact = store.take(hub, 63);
        assert exact == warm;
        assert store.take(hub, 63) != warm;
        exact.during(null, () -> {
            assert HeightMemo.knownSurface(-1L) == -32;
            assert HeightMemo.knownSurface(0L) == 64;
            try {
                HeightMemo.during(() -> {
                    assert HeightMemo.knownSurface(0L) == null;
                    HeightMemo.rememberSurface(0L, -90);
                    throw new IllegalArgumentException();
                });
                throw new AssertionError("prediction exception swallowed");
            } catch (IllegalArgumentException expected) {
                assert HeightMemo.knownSurface(0L) == 64;
            }
            return null;
        });
        assert HeightMemo.knownSurface(0L) == null;
        store.keep(hub, 63, warm);
        assert store.take(hub, 62) != warm;
        assert store.take(hub, 63) != warm;
        var empty = new HeightMemo();
        store.keep(hub, 63, empty);
        assert store.take(hub, 63) != empty;
        var large = new HeightMemo();
        large.during(null, () -> {
            for (int i = 0; i < 257; i++)
                HeightMemo.rememberSurface(i, 64);
            return null;
        });
        store.keep(hub, 63, large);
        assert store.take(hub, 63) != large;
    }
}
