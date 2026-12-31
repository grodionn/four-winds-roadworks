package dev.fourwinds.roads.preview;

import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

public final class PreviewMapCheck {
    public static void checkPreviewTiles() {
        assert PreviewTerrain.workers(1) == 1 && PreviewTerrain.workers(4) == 2;
        assert PreviewTerrain.workers(8) == 4 && PreviewTerrain.workers(12) == 4 && PreviewTerrain.workers(128) == 4;
        for (double step : new double[]{0.125, 0.7, 1, 3.75, 12}) {
            int w = 117, h = 73, edge = 8;
            double x0 = -13.5, z0 = -18.75;
            int[] pixels = new int[w * h];
            int[] calls = {0};
            PreviewTerrain.draw(pixels, w, edge, x0, z0, step, -1, (tx, tz) -> {
                calls[0]++;
                if (tx == 0) return null;
                int[] tile = new int[edge * edge];
                for (int i = 0; i < tile.length; i++)
                    tile[i] = 10000 * (tz * edge + i / edge) + tx * edge + i % edge;
                return tile;
            });
            for (int j = 0; j < h; j++)
                for (int i = 0; i < w; i++) {
                    int x = (int) Math.floor(x0 + (i + 0.5) * step), z = (int) Math.floor(z0 + (j + 0.5) * step);
                    assert pixels[j * w + i] == (x >= 0 && x < edge ? -1 : 10000 * z + x);
                }
            if (step <= 1) assert calls[0] <= 17 * 11 : calls[0];
        }
    }

    public static void checkPreviewRoads() {
        int w = 64, grass = 0xff809860;
        int[] once = new int[w * 32], twice = new int[once.length], panned = new int[once.length];
        for (int[] map : List.of(once, twice, panned)) {
            java.util.Arrays.fill(map, grass);
            var roads = new PreviewRoads(map, w, map == panned ? -7 : -8, -4, 4, 2);
            float[] path = {-15, 0, 0, 0, 4, 2, 15, 2};
            roads.line(path, 3, PreviewRoads.Style.LANE);
            if (map == twice) roads.line(path, 3, PreviewRoads.Style.LANE);
            roads.line(new float[]{-100, -100, -90, -90}, 5, PreviewRoads.Style.TRUNK);
            roads.paint();
        }
        assert once[16 * w + 15] != grass && once[15] == grass && once[24 * w + 59] != grass;
        assert java.util.Arrays.equals(once, twice);
        for (int z = 0; z < 32; z++)
            for (int x = 0; x < w - 4; x++)
                assert panned[z * w + x] == once[z * w + x + 4];

        int[] selected = new int[once.length];
        java.util.Arrays.fill(selected, grass);
        var roads = new PreviewRoads(selected, w, -8, -4, 4, 2);
        roads.line(new float[]{0, -4, 0, 4}, 3, PreviewRoads.Style.SELECTED);
        roads.line(new float[]{-8, 0, 8, 0}, 5, PreviewRoads.Style.TRUNK);
        roads.paint();
        int cross = selected[16 * w + 32];
        assert (cross & 255) > (cross >> 16 & 255);
        byte[] reused = new byte[once.length];
        java.util.Arrays.fill(reused, (byte) 255);
        int[] fresh = new int[once.length];
        new PreviewRoads(fresh, w, 0, 0, 1, 1, reused).paint();
        assert java.util.Arrays.equals(fresh, new int[once.length]);
    }

    public static void checkLighting() {
        var random = new java.util.Random(45321);
        for (int w : new int[]{3, 4, 9, 80})
            for (int n = 0; n < 24; n++) {
                int[] y = new int[w * w];
                boolean[] known = new boolean[y.length], wet = new boolean[y.length];
                for (int i = 0; i < y.length; i++) {
                    y[i] = random.nextInt(384) - 64;
                    known[i] = random.nextInt(10) != 0;
                    wet[i] = random.nextBoolean();
                }
                var smooth = PreviewTerrain.smooth(y, wet, known, w);
                for (int z = 1; z < w - 1; z++)
                    for (int x = 1; x < w - 1; x++) {
                        int i = z * w + x;
                        if (!known[i] || wet[i]) {
                            assert smooth[i] == 0;
                            continue;
                        }
                        int sum = 0, weight = 0;
                        for (int dz = -1; dz <= 1; dz++)
                            for (int dx = -1; dx <= 1; dx++) {
                                int k = i + dz * w + dx;
                                if (!known[k] || wet[k]) continue;
                                int scale = (2 - Math.abs(dx)) * (2 - Math.abs(dz));
                                sum += scale * y[k];
                                weight += scale;
                            }
                        assert smooth[i] == (float) sum / weight;
                    }
            }
    }

    // Rough samples repeat in 2x2 squares. A steady slope must be lit evenly across every pair.
    public static void checkRelief() {
        int w = 32;
        var height = new int[w * w];
        var known = new boolean[w * w];
        var wet = new boolean[w * w];
        for (int i = 0; i < height.length; i++) {
            known[i] = true;
            height[i] = 64 + 4 * (i / w / 2);
        }
        var surface = PreviewTerrain.smooth(height, wet, known, w);
        int i = 12 * w + 12;
        int lit = PreviewTerrain.land(20, i, w, 4, surface, wet, known);
        assert lit == PreviewTerrain.land(20, i + w, w, 4, surface, wet, known);
        assert lit != PreviewTerrain.land(100, i, w, 4, surface, wet, known);
    }
}
