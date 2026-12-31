package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;

/** Relief on the new-world map. Heights are in blocks, relative to the local sea level. */
final class PreviewTerrain {
    private PreviewTerrain() {}

    // The client still has to render and accept input. Count all tile and road workers together.
    static int workers(int processors) { return Math.max(1, Math.min(4, processors / 2)); }

    // A route for this tile is independent. Only a coarse or fine job owns its grid.
    static boolean freeToSample(java.util.Map<String, ?> running, long key) {
        return !running.containsKey("g" + key) && !running.containsKey("f" + key);
    }

    // Same lower-left sample as sampleGround, including west and north of zero.
    static long sampleKey(int x, int z, int spacing) {
        return Column.key(Math.floorDiv(x, spacing) * spacing, Math.floorDiv(z, spacing) * spacing);
    }

    static boolean inside(double x, double z, double radius, int tx, int tz, int size) {
        double dx = x - (double) tx * size, dz = z - (double) tz * size;
        return radius < Math.min(Math.min(dx, dz), Math.min(size - dx, size - dz)) + 0.5;
    }

    // An interactive 256-block tile starts with 8x8 aligned samples. Fine sampling
    // reuses every one of them. Unattended images and the shore margin keep their grid.
    static int initialStride(int target, boolean interactive) {
        return interactive || target != 1 ? 8 : 4;
    }

    /** First-pass shading only. Read the four surrounding samples, preserving every
     * real node and clamping to the last known row/column at the edge of the map. */
    static void interpolate(int[] y, boolean[] wet, boolean[] known, int w, int margin, int edge, int stride) {
        int area = stride * stride;
        for (int z = 0; z < edge; z += stride)
            for (int x = 0; x < edge; x += stride) {
                int a = (z + margin) * w + x + margin;
                int b = known[a + stride] ? a + stride : a;
                int c = known[a + stride * w] ? a + stride * w : a;
                int d = known[a + stride * w + stride] ? a + stride * w + stride : b != a ? b : c;
                for (int j = 0; j < stride; j++)
                    for (int i = 0; i < stride; i++) {
                        int aa = (stride - i) * (stride - j), bb = i * (stride - j), cc = (stride - i) * j, dd = i * j;
                        int at = a + i + j * w;
                        y[at] = Math.floorDiv(y[a] * aa + y[b] * bb + y[c] * cc + y[d] * dd + area / 2, area);
                        int water = (wet[a] ? aa : 0) + (wet[b] ? bb : 0) + (wet[c] ? cc : 0) + (wet[d] ? dd : 0);
                        wet[at] = water * 2 >= area;
                    }
            }
    }

    // The editor budgets logical processors, not a percentage of measured CPU time.
    static int editorWorkers(int processors, int mode) {
        int workers = switch (mode) {
            case 0 -> 1;
            case 1 -> processors / 4;
            case 3 -> processors * 3 / 4;
            case 4 -> processors - 1;
            default -> processors / 2;
        };
        return Math.max(1, workers);
    }

    // Leave at least one slot for the first visible terrain samples, even on a small CPU.
    static int earlyRoads(int workers, int mode) {
        if (workers < 2 || mode < 3) return 0;
        return mode == 4 ? workers * 2 / 3 : Math.max(1, workers / 3);
    }

    // High keeps one slot for terrain when needed. Turbo can use every idle slot for links.
    static int helpers(int mode, int free, int queued, boolean terrain) {
        if (mode < 3) return 0;
        int spare = mode == 3 && terrain ? 1 : 0;
        return Math.max(0, Math.min(queued, free - spare));
    }

    // On a steady initial view the plan thread can refine a tile while the pool is
    // busy with routes. Leave a processor for the game and never exceed four workers.
    static boolean canAssist(int processors, int workers, boolean limited) {
        return !limited && workers >= 2 && workers < 4 && processors >= workers + 2;
    }

    public interface Tiles { int[] get(int x, int z); }

    /** Fetch a tile once per visible tile row. At close zoom many rows use the very same terrain. */
    static void draw(int[] out, int width, int edge, double x0, double z0, double step, int unknown, Tiles tiles) {
        int[] column = new int[width], ends = new int[width], xs = new int[width];
        int spans = 0;
        for (int i = 0; i < width; i++) {
            int sx = (int) Math.floor(x0 + (i + 0.5) * step), tx = Math.floorDiv(sx, edge);
            if (i == 0 || tx != xs[spans - 1]) xs[spans++] = tx;
            ends[spans - 1] = i + 1;
            column[i] = sx - tx * edge;
        }
        int[][] sources = new int[spans][];
        int previous = 0, band = 0;
        for (int j = 0; j < out.length / width; j++) {
            int sz = (int) Math.floor(z0 + (j + 0.5) * step), offset = j * width;
            if (j > 0 && sz == previous) {
                System.arraycopy(out, offset - width, out, offset, width);
                continue;
            }
            int tz = Math.floorDiv(sz, edge);
            if (j == 0 || tz != band) {
                for (int k = 0; k < spans; k++)
                    sources[k] = tiles.get(xs[k], tz);
                band = tz;
            }
            int row = (sz - tz * edge) * edge, start = 0;
            for (int k = 0; k < spans; k++) {
                int[] tile = sources[k];
                int end = ends[k];
                if (tile == null)
                    java.util.Arrays.fill(out, offset + start, offset + end, unknown);
                else
                    for (int i = start; i < end; i++)
                        out[offset + i] = tile[row + column[i]];
                start = end;
            }
            previous = sz;
        }
    }

    static int water(float distance) {
        return mix(0x74C6C5, 0x32618C, distance * (2 - distance));
    }

    // First picture only. Light one real sample per coarse square, then
    // interpolate colours. The full pass uses adjacent tiles for coastlines
    // and never reads this image for picking, heights or route planning.
    static int[] overview(int[] cells, int edge, int stride, int spacing, int sea) {
        int size = edge / stride, w = size + 8;
        var wet = new boolean[w * w];
        var known = new boolean[w * w];
        var y = new float[w * w];
        for (int z = 0; z < size; z++)
            for (int x = 0; x < size; x++) {
                int at = (z + 4) * w + x + 4, c = cells[(z * edge + x) * stride];
                known[at] = true;
                y[at] = Column.top(c);
                wet[at] = Column.wet(c);
            }
        int[] out = new int[edge * edge];
        for (int z = 0; z < size; z++) {
            int row = z * stride * edge, previous = 0;
            for (int x = size - 1; x >= 0; x--) {
                int i = (z + 4) * w + x + 4;
                int colour = wet[i] ? water(0.5f) : land((int) y[i] - sea, i, w, spacing * stride, y, wet, known);
                if (x == size - 1) previous = colour;
                for (int dx = 0; dx < stride; dx++)
                    out[row + x * stride + dx] = mix(colour, previous, (double) dx / stride);
                previous = colour;
            }
        }
        for (int row = 0; row < out.length; row += edge * stride) {
            int next = Math.min(row + edge * stride, out.length - edge * stride);
            for (int dz = 1; dz < stride; dz++)
                for (int x = 0; x < edge; x++)
                    out[row + dz * edge + x] = mix(out[row + x], out[next + x], (double) dz / stride);
        }
        return out;
    }

    // Smooth only the heights used for lighting. A shoreline stays exactly where the picker finds it.
    static float[] smooth(int[] height, boolean[] wet, boolean[] known, int w) {
        var surface = new float[height.length];
        // The 3×3 kernel uses weights 1, 2, 1 along each axis.
        // Divide once at the end to avoid rounding each pass.
        int[] sum = new int[3 * w], weight = new int[3 * w];
        for (int z = 0; z < w; z++) {
            int row = z % 3 * w, above = (z + 2) % 3 * w, first = (z + 1) % 3 * w;
            int previous = 0, left = 0;
            for (int x = 0; x < w; x++) {
                int i = z * w + x;
                int next = known[i] && !wet[i] ? 1 : 0;
                if (x >= 2) {
                    int j = x - 1, k = row + j;
                    sum[k] = previous * height[i - 2] + 2 * left * height[i - 1] + next * height[i];
                    weight[k] = previous + 2 * left + next;
                    if (z >= 2 && known[i - w - 1] && !wet[i - w - 1])
                        surface[i - w - 1] = (float) (sum[first + j] + 2 * sum[above + j] + sum[k])
                                / (weight[first + j] + 2 * weight[above + j] + weight[k]);
                }
                previous = left;
                left = next;
            }
        }
        return surface;
    }

    // Look across whole pairs of samples: on the overview each reading fills a 2x2 square.
    // The longer baseline gives a ridge a lit side and a shadow even on broken ground.
    static int land(int h, int i, int w, int spacing, float[] surface, boolean[] wet, boolean[] known) {
        double dx = slope(i, 1, spacing, surface, wet, known), dz = slope(i, w, spacing, surface, wet, known);
        double steep = Math.sqrt(dx * dx + dz * dz);
        double light = (0.57 * dx + 0.78 * dz) / Math.sqrt(0.16 + steep * steep);
        int low = mix(0xE8D69B, 0x99BF70, (h - 0.5) / 2.5);
        int green = mix(low, 0x507F58, (h - 5) / 26.0);
        int stone = mix(0x998E79, 0xC2BDB0, (h - 30) / 42.0);
        int base = mix(green, stone, Math.max((h - 30) / 26.0, (steep - 0.33) * 1.9));
        base = mix(base, 0xF7FAF8, (h - 66 - 12 * steep) / 20.0);
        return light > 0 ? mix(base, 0xFFF5CC, light * 0.52) : mix(base, 0x203550, -light * 0.68);
    }

    private static double slope(int i, int step, int spacing, float[] surface, boolean[] wet, boolean[] known) {
        double rise = 0;
        for (int d = 2; d <= 4; d += 2) {
            int a = i - step * d, b = i + step * d;
            float lo = known[a] && !wet[a] ? surface[a] : surface[i];
            float hi = known[b] && !wet[b] ? surface[b] : surface[i];
            rise += (hi - lo) / d;
        }
        return rise / (4 * spacing);
    }

    static int mix(int a, int b, double t) {
        int f = (int) (Math.max(0, Math.min(1, t)) * 256), g = 256 - f;
        int rb = ((a & 0xff00ff) * g + (b & 0xff00ff) * f) >>> 8;
        int green = ((a & 0xff00) * g + (b & 0xff00) * f) >>> 8;
        return 0xff000000 | (rb & 0xff00ff) | (green & 0xff00);
    }
}
