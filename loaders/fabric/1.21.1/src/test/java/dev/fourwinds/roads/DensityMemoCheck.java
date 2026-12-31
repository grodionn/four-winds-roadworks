package dev.fourwinds.roads;

import dev.fourwinds.roads.terrain.Column;
import java.util.IdentityHashMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.SharedConstants;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.DensityFunctions;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;

/** Compare a repeated vanilla 3D noise leaf against the unmodified graph at exactly the same points. */
public final class DensityMemoCheck {
    public static void main(String[] args) {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        check();
    }

    static void check() {
        var a = new BlendedNoise(new XoroshiroRandomSource(123), 0.25, 0.125, 80, 160, 8);
        var b = new BlendedNoise(new XoroshiroRandomSource(456), 0.25, 0.125, 80, 160, 8);
        // As in the overworld, the selector and both branches use the same seeded noise.
        var graph = DensityFunctions.rangeChoice(a, -1000000, 0, DensityFunctions.min(a, b),
                DensityFunctions.add(a, b));
        var cached = ColumnDensity.of(graph);
        assert cached == ColumnDensity.of(graph) && cached != graph;

        // Five visits must resolve to just two private point caches, one per seeded noise.
        var visits = new IdentityHashMap<DensityFunction, Integer>();
        cached.mapAll(f -> {
            if (f.getClass().getEnclosingClass() == ColumnDensity.class) visits.merge(f, 1, Integer::sum);
            return f;
        });
        assert visits.size() == 2 && visits.containsValue(3) && visits.containsValue(2) : visits;

        var worker = CompletableFuture.supplyAsync(() -> compare(graph, 11));
        assert compare(graph, 0) == cached;
        assert worker.join() != cached;
        assert ColumnDensity.of(b) != cached;
        assert ColumnDensity.of(graph) != cached;
    }

    private static DensityFunction compare(DensityFunction graph, int offset) {
        var cached = ColumnDensity.of(graph);
        for (int x : new int[]{-257, -1, 0, 16, 257})
            for (int z : new int[]{-33, 0, 33}) {
                int worldX = x + offset;
                for (int y : new int[]{-64, -1, 0, 62, 63, 64, 127, 319, 63, 63}) {
                    var at = new DensityFunction.SinglePointContext(worldX, y, z);
                    assert Double.doubleToRawLongBits(graph.compute(at)) == Double
                            .doubleToRawLongBits(cached.compute(at)) : at;
                }
                for (int sea : new int[]{-16, 63, 87})
                    for (boolean waterOnly : new boolean[]{true, false}) {
                        int expected = surface(graph, worldX, z, sea, waterOnly);
                        assert surface(cached, worldX, z, sea, waterOnly) == expected
                                : worldX + "," + z + " sea=" + sea;
                    }
            }
        return cached;
    }

    private static int surface(DensityFunction graph, int x, int z, int sea, boolean waterOnly) {
        // A cave below a ledge invalidates any assumption of monotone density.
        return Column.surface(-64, 319, sea, waterOnly, y -> {
            double value = graph.compute(new DensityFunction.SinglePointContext(x, y, z));
            return (x & 1) != 0 && y == 127 || y < 76 && (y < 35 || y > 55) && (y < 0 || value > 0);
        });
    }
}
