package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;
import java.util.Arrays;
import java.util.HashSet;
import static dev.fourwinds.roads.preview.PreviewRoads.Style;

/** Reuse the actual pixels and coverage from a previous view, including a change of selection. */
public final class PreviewBuffersCheck {
    public static void check() {
        assert PreviewTerrain.inside(127, 128, 16, 0, 0, 256);
        assert PreviewTerrain.inside(-254.5, 255.5, 0.99, -1, 0, 256);
        assert !PreviewTerrain.inside(-254.5, 255.5, 1, -1, 0, 256);
        assert !PreviewTerrain.inside(0, -256, 0.5, 0, -1, 256);
        assert !PreviewTerrain.inside(255.9, 100, 0.7, 0, 0, 256);
        checkStraightRuns();
        checkSparseStreets();
        checkFirstPicture();
        var mixed = java.util.Map.of("r-3", 1, "link0", 2, "g2", 3, "f-1", 4);
        assert PreviewTerrain.freeToSample(mixed, -3);
        assert PreviewTerrain.freeToSample(mixed, 0);
        assert !PreviewTerrain.freeToSample(mixed, -1);
        assert !PreviewTerrain.freeToSample(mixed, 2);
        PreviewReliefCheck.check();
        PreviewPathCheck.check();
        PreviewGraphCheck.check();
        int[] budget = {1, 3, 6, 9, 11};
        for (int mode = 0; mode < budget.length; mode++) {
            assert PreviewTerrain.editorWorkers(12, mode) == budget[mode];
            assert PreviewTerrain.editorWorkers(1, mode) == 1;
            assert PreviewTerrain.editorWorkers(2, mode) == 1;
        }
        assert PreviewTerrain.earlyRoads(1, 4) == 0;
        assert PreviewTerrain.earlyRoads(2, 4) == 1;
        assert PreviewTerrain.earlyRoads(6, 2) == 0;
        assert PreviewTerrain.earlyRoads(9, 3) == 3;
        assert PreviewTerrain.earlyRoads(11, 4) == 7;
        assert !PreviewTerrain.canAssist(3, 2, false);
        assert PreviewTerrain.canAssist(4, 2, false);
        assert !PreviewTerrain.canAssist(4, 2, true);
        assert !PreviewTerrain.canAssist(8, 4, false);
        int width = 71, height = 47, edge = 8, unknown = 0xff00ffff;
        int[] pixels = new int[width * height];
        byte[] mask = new byte[pixels.length];
        Arrays.fill(mask, (byte) 255);
        for (double scale : new double[]{0.125, 1, 3.75, 12, 0.125})
            for (boolean selected : new boolean[]{true, false}) {
                double left = -width * scale / 2, top = -height * scale / 2;
                var reads = new HashSet<Long>();
                PreviewTerrain.draw(pixels, width, edge, left, top, scale, unknown, (tx, tz) -> {
                    assert reads.add(Column.key(tx, tz)) : "tile was fetched twice";
                    if (tx == 0 || tz == -1) return null;
                    int[] tile = new int[edge * edge];
                    for (int i = 0; i < tile.length; i++)
                        tile[i] = colour(tx * edge + i % edge, tz * edge + i / edge);
                    return tile;
                });
                int[] fresh = new int[pixels.length];
                for (int i = 0; i < fresh.length; i++) {
                    int x = (int) Math.floor(left + (i % width + 0.5) * scale),
                            z = (int) Math.floor(top + (i / width + 0.5) * scale);
                    fresh[i] = (x >= 0 && x < edge || z >= -edge && z < 0) ? unknown : colour(x, z);
                }
                assert Arrays.equals(pixels, fresh) : "stale pixels after zoom";
                overlay(new PreviewRoads(pixels, width, left, top, 1 / scale, 2, mask), selected);
                overlay(new PreviewRoads(fresh, width, left, top, 1 / scale, 2), selected);
                assert Arrays.equals(pixels, fresh) : "previous view leaked into the road mask";
                assert pixels[pixels.length / 2] != unknown;
            }

        // Unknown heights and deep water must not bias lighting along a shore.
        int[] heightmap = new int[25];
        boolean[] wet = new boolean[25], known = new boolean[25];
        Arrays.fill(heightmap, 17);
        Arrays.fill(known, true);
        wet[7] = true;
        known[13] = false;
        heightmap[7] = -1000;
        heightmap[13] = 1000;
        var cells = new int[64 * 64];
        java.util.Arrays.fill(cells, Column.pack(62, true));
        int[] colours = PreviewTerrain.overview(cells, 64, 8, 4, 63);
        for (int pixel : colours)
            if (pixel != PreviewTerrain.water(0.5f)) throw new AssertionError("water overview");
        cells[56 * 64 + 56] = Column.pack(92, false);
        colours = PreviewTerrain.overview(cells, 64, 8, 4, 63);
        if (colours[0] != PreviewTerrain.water(0.5f) || colours[4095] == colours[0]
                || colours[4095] != colours[56 * 64 + 56])
            throw new AssertionError("overview edges");
        float[] surface = PreviewTerrain.smooth(heightmap, wet, known, 5);
        assert surface[7] == 0 && surface[13] == 0 && surface[12] == 17;
    }

    private static void checkFirstPicture() {
        assert PreviewTerrain.initialStride(1, true) == 8;
        assert PreviewTerrain.initialStride(1, false) == 4;
        assert PreviewTerrain.initialStride(2, false) == 8;
        int stride = 8, edge = 16, w = edge + 2 * stride;
        var heights = new int[w * w];
        var water = new boolean[w * w];
        var known = new boolean[w * w];
        for (int y = 0; y <= edge; y += stride)
            for (int x = 0; x <= edge; x += stride) {
                int at = (y + stride) * w + x + stride;
                heights[at] = 2 * x - y - 10;
                water[at] = x >= stride;
                known[at] = true;
            }
        PreviewTerrain.interpolate(heights, water, known, w, stride, edge, stride);
        for (int y = 0; y < edge; y++)
            for (int x = 0; x < edge; x++) {
                int at = (y + stride) * w + x + stride;
                assert heights[at] == 2 * x - y - 10;
                assert water[at] == (x >= stride / 2);
            }
        // Missing neighbouring tiles must not turn an isolated dry sample into a cliff.
        Arrays.fill(known, false);
        int at = stride * w + stride;
        known[at] = true;
        heights[at] = 90;
        PreviewTerrain.interpolate(heights, water, known, w, stride, stride, stride);
        assert heights[at + (stride - 1) * (1 + w)] == 90;
        assert !water[at + (stride - 1) * (1 + w)];
    }

    // Sparse intervals cross row and word boundaries. The final interval
    // is partial. Reusing the mask for an empty view must leave no marks.
    private static void checkSparseStreets() {
        int width = 67, height = 73;
        int[] out = new int[width * height];
        byte[] mask = new byte[out.length];
        Arrays.fill(mask, (byte) -1);
        var streets = new PreviewRoads(out, width, 0, 0, 1, 1, mask);
        for (int i : new int[]{0, 31, 32, 65, 66, 67, 2047, 2048, out.length - 1}) {
            int x = i % width;
            streets.street(i / width, x, x + 1, true);
            streets.street(i / width, x, x + 1, false);
        }
        streets.paint();
        for (int i = 0; i < out.length; i++) {
            boolean touched = i == 0 || i == 31 || i == 32 || i == 65 || i == 66 || i == 67
                    || i == 2047 || i == 2048 || i == out.length - 1;
            assert (mask[i] != 0) == touched && (out[i] != 0) == touched;
        }
        Arrays.fill(out, 0);
        new PreviewRoads(out, width, 0, 0, 1, 1, mask).paint();
        for (int i = 0; i < out.length; i++)
            assert mask[i] == 0 && out[i] == 0;
    }

    // Fingerprint of the original segment-by-segment rasterizer. Include reversals,
    // a repeated point, offscreen ends, dash phase and a selected road crossing.
    private static void checkStraightRuns() {
        long hash = 1;
        for (double zoom : new double[]{0.15625, 0.625, 1, 2.5, 8}) {
            int[] out = new int[117 * 77];
            byte[] mask = new byte[out.length];
            var ink = new PreviewRoads(out, 117, -10.75, -6.25, zoom, 2, mask);
            ink.line(new float[]{-80, 1, -4, 1, -2, 1, 1, 1, 5, 1, 2, 1, 2, 9, 2, 11, 2, 25, 1, 24, 1, 24}, 4,
                    PreviewRoads.Style.LANE);
            ink.line(new float[]{7, -80, 7, -5, 7, 5, 7, 22, 7, 80, 7, 100, 9, 18}, 5, PreviewRoads.Style.TRUNK);
            ink.line(new float[]{-30, 14, -4, 14, -2, 14, 1, 14, 9, 14, 21, 14, 28, 12, 31, 9, 120, 1}, 3,
                    PreviewRoads.Style.TRACK);
            ink.line(new float[]{-30, -10, 0, 0, 16, 16, 16, 21, 16, 41}, 5, PreviewRoads.Style.SELECTED);
            ink.paint();
            hash = 31 * hash + Arrays.hashCode(mask);
            hash = 31 * hash + Arrays.hashCode(out);
        }
        assert hash == -1818377837337417925L : "coverage changed at a straight run, cap or dash";
    }

    private static int colour(int x, int z) { return 0xff000000 | ((x * 1024 + z) & 0xffffff); }

    private static void overlay(PreviewRoads roads, boolean selected) {
        roads.line(new float[]{-32, 0, 0, 0, 0, 0, 16, 16}, 3, selected ? Style.SELECTED : Style.LANE);
        roads.line(new float[]{0, -32, 0, 32}, 5, Style.TRUNK);
        roads.paint();
    }
}
