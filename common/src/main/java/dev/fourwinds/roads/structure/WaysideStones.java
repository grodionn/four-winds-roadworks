package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.gen.RoadStyle;
import static dev.fourwinds.roads.structure.BuildParts.*;

final class WaysideStones {
    private WaysideStones() {}

    // Scatter rubble without replacing the structure.
    private static void rubble(BuildSketch s, int w, int d, int n) {
        for (int i = 0; i < n; i++) {
            int u = s.roll(w), v = s.roll(d);
            String piece = s.any("%ms", "%ms", "%m", "%bs", "%mt[facing=@k]", "%bt[facing=@l]",
                    "%mt[facing=@r,half=top]");
            if (!s.has(u, v, 1) && !s.has(u, v, 0)) s.put(u, v, 1, piece);
        }
    }

    // Only put moss and leaves on exposed tops.
    private static void overgrow(BuildSketch s, int w, int d, int high, int percent) {
        for (int u = 0; u < w; u++)
            for (int v = 0; v < d; v++)
                if (s.chance(percent))
                    for (int h = high; h >= 1; h--)
                        if (s.has(u, v, h)) {
                            s.grow(u, v, h + 1, s.chance(62) ? "moss_carpet" : s.leaf());
                            break;
                        }
    }

    static void stoneCircle(BuildSketch s) {
        String[] rock = {"%m", "%m", "%a", "%c", "stone"};
        // The rear gate still stands. The front lintel lies on the ground.
        for (int u : new int[]{3, 4, 7, 8})
            for (int h = 0; h <= 4; h++)
                s.put(u, 10, h, s.any(rock));
        for (int u = 2; u <= 9; u++) {
            s.put(u, 10, 5, s.any("%a", "%b", "%c"));
            if (u > 2 && u < 9) s.put(u, 10, 6, u % 3 == 0 ? "%ms" : "%bs");
        }
        s.put(5, 10, 4, "%mt[half=top,facing=@l]");
        s.put(6, 10, 4, "%mt[half=top,facing=@r]");
        int[][] tall = {{1, 4, 0, 1}, {10, 4, 0, 1}, {1, 7, 0, 1}, {10, 7, 0, 1}, {2, 2, 1, 0}, {8, 2, 1, 0}};
        for (int[] t : tall) {
            int high = 3 + s.roll(3);
            for (int k = 0; k < 2; k++) {
                int top = k == 0 ? high : high - s.roll(2) - (s.chance(30) ? 1 : 0);
                int u = t[0] + k * t[2], v = t[1] + k * t[3];
                for (int h = 0; h <= top; h++)
                    s.put(u, v, h, s.any(rock));
                s.put(u, v, top + 1, s.any("%ms", "%mt[facing=@l]", "%ms", "%mt[facing=@k]"));
            }
        }
        for (int u = 4; u <= 7; u++)
            s.put(u, 1, 1, u == 4 ? "%mt[facing=@r]" : s.any("%a", "%c"));
        s.put(5, 1, 2, "%ms");
        s.put(5, 0, 0, "coarse_dirt");
        s.put(6, 0, 1, "%ms");
        for (int u = 5; u <= 6; u++)
            for (int v = 5; v <= 6; v++)
                s.put(u, v, 1, s.any("%c", "%b"));
        for (int u = 5; u <= 6; u++) {
            s.put(u, 4, 1, "%bt[facing=@k]");
            s.put(u, 7, 1, "%bt[facing=@f]");
        }
        for (int v = 5; v <= 6; v++) {
            s.put(4, v, 1, "%bt[facing=@r]");
            s.put(7, v, 1, "%bt[facing=@l]");
        }
        s.put(5, 5, 2, "candle[candles=3,lit=true]|lantern");
        s.put(6, 6, 2, "candle[candles=2,lit=true]|%ms");
        s.put(6, 5, 2, "potted_poppy");
        s.grow(5, 6, 2, "moss_carpet");
        for (int u = 2; u <= 9; u++)
            for (int v = 2; v <= 9; v++) {
                double r = Math.sqrt((u - 5.5) * (u - 5.5) + (v - 5.5) * (v - 5.5));
                if (r > 2 && r < 3.3 && s.chance(74) && !s.has(u, v, 0) && !s.has(u, v, 1))
                    s.put(u, v, 0, s.any("%m", "gravel", "%a", "moss_block|%m"));
            }
        rubble(s, 12, 12, 7);
        overgrow(s, 12, 12, 7, 14);
        bushes(s, 0, 10, 11, 9, 0, 2, 11, 1);
        green(s, 12, 12, 44);
    }

    static void oldArch(BuildSketch s) {
        String[] wall = {"%b", "%b", "%c", "%b", "%m", "%a"};
        int[] tops = {2, 5, 8, 9, 9, 10, 8, 7, 6, 3, 1}, open = {0, 0, 0, 5, 6, 7, 6, 5, 0, 0, 0};
        for (int u = 0; u <= 10; u++) {
            int top = tops[u] - (u != 5 && s.chance(35) ? 1 : 0);
            for (int h = 0; h <= top; h++)
                if (h == 0 || h >= open[u]) s.put(u, 2, h, h < 2 ? s.any("%m", "%m", "%c") : s.any(wall));
            s.put(u, 2, top + 1, u == 5 ? "%bs" : s.any("%bs", "%bt[facing=" + (u < 5 ? "@r" : "@l") + "]", "%bw"));
        }
        s.put(3, 2, 4, "%bt[half=top,facing=@l]");
        s.put(4, 2, 5, "%bt[half=top,facing=@l]");
        s.put(5, 2, 6, "%bs[type=top]");
        s.put(6, 2, 5, "%bt[half=top,facing=@r]");
        s.put(7, 2, 4, "%bt[half=top,facing=@r]");
        // Window tracery and sill.
        for (int u : new int[]{2, 8})
            for (int v : new int[]{1, 3}) {
                char f = v == 1 ? 'k' : 'f';
                int top = u == 2 ? 6 : 4;
                s.put(u, v, 0, "%m");
                s.put(u, v, 1, "%c");
                for (int h = 2; h < top; h++)
                    s.put(u, v, h, "%bw");
                s.put(u, v, top, "%c");
                s.put(u, v, top + 1, "%bt[facing=@" + f + "]");
                s.put(u == 2 ? 1 : 9, v, 1, "%bt[facing=@" + f + "]");
                s.put(u, v == 1 ? 0 : 4, 1, "%bt[facing=@" + f + "]");
                s.put(u, v == 1 ? 0 : 4, 0, "%m");
            }
        for (int u = 3; u <= 7; u++)
            if (u != 5) s.put(u, 2, 1, u == 6 ? "%ms" : "%bs");
        s.put(3, 2, 2, "%bw");
        s.put(3, 2, 3, "%bw");
        if (s.chance(60)) {
            s.put(7, 2, 2, "%bw");
        }
        for (int u = 3; u <= 7; u++)
            for (int v = 0; v <= 4; v++)
                if (s.chance(68)) s.put(u, v, 0, s.any("%m", "%c", "moss_block|%m", "coarse_dirt"));
        s.put(6, 0, 1, "%c");
        s.put(7, 0, 1, "%bt[facing=@l]");
        s.put(5, 4, 1, "%bs");
        s.put(6, 4, 1, "%b");
        s.put(6, 4, 2, "%ms");
        s.put(10, 1, 1, "%c");
        s.put(10, 3, 1, "%ms");
        creeper(s, 1, 1, 5, 3, 'k');
        creeper(s, 4, 1, 8, 2, 'k');
        creeper(s, 6, 1, 8, 3, 'k');
        creeper(s, 3, 3, 8, 4, 'f');
        creeper(s, 7, 3, 7, 3, 'f');
        overgrow(s, 11, 5, 10, 24);
        bushes(s, 0, 0, 9, 0, 0, 4, 9, 4);
        green(s, 11, 5, 60);
    }

    static void obelisk(BuildSketch s) {
        s.box(0, 6, 0, 6, 0, 0, "%m", "%b", "%a");
        s.box(1, 5, 1, 5, 1, 1, "%m", "%b");
        for (int k = 1; k <= 5; k++) {
            s.put(k, 1, 1, "%mt[facing=@k]");
            s.put(k, 5, 1, "%mt[facing=@f]");
            s.put(1, k, 1, k == 1 ? "%mt[facing=@k]" : k == 5 ? "%mt[facing=@f]" : "%mt[facing=@r]");
            s.put(5, k, 1, k == 1 ? "%mt[facing=@k]" : k == 5 ? "%mt[facing=@f]" : "%mt[facing=@l]");
        }
        s.box(2, 4, 2, 4, 2, 2, "%a");
        for (int k = 2; k <= 4; k++) {
            s.put(k, 2, 3, "%mt[facing=@k]");
            s.put(k, 4, 3, "%mt[facing=@f]");
        }
        s.put(2, 3, 3, "%mt[facing=@r]");
        s.put(4, 3, 3, "%mt[facing=@l]");
        int high = 8 + s.roll(3);
        for (int h = 3; h <= high; h++)
            s.put(3, 3, h, h == 4 || h == high - 1 ? "%c" : h % 3 == 0 ? "%a" : "%b");
        s.put(3, 3, high + 1, "%mw");
        s.put(3, 3, high + 2, "lightning_rod|%mw");
        s.put(3, 1, 2, "chiseled_copper|%c");
        s.clear(3, 1, 2);
        for (int u : new int[]{0, 6}) {
            s.put(u, 0, 1, "%a");
            s.put(u, 0, 2, "%mw");
            light(s, u, 0, 3, false);
        }
        // One of the two watchers has lost its head.
        for (int u : new int[]{0, 6}) {
            s.put(u, 6, 1, "%b");
            s.put(u, 6, 2, "%mt[facing=@k]");
            s.put(u, 5, 1, "%ms");
            if (u == 0) s.put(u, 6, 3, "%mw");
        }
        s.put(5, 6, 1, "%mw");
        for (int[] a : new int[][]{{1, 3}, {4, 1}, {2, 5}, {5, 4}})
            if (s.chance(60)) s.put(a[0], a[1], 2, s.any("%ms", "sandstone_slab|%ms"));
        s.put(0, 3, 1, "%ms");
        s.put(6, 2, 1, "%mt[facing=@l]");
        s.grow(4, 0, 1, "dead_bush");
        s.grow(0, 4, 1, "dead_bush");
        s.grow(6, 4, 1, "dead_bush");
    }

    static void buriedHall(BuildSketch s) {
        for (int v = 2; v <= 8; v++)
            for (int u = 1; u <= 9; u++)
                if (s.chance(66)) s.put(u, v, 0, s.any("%b", "%a", "%m", "%b"));
        for (int u = 2; u <= 8; u++)
            s.put(u, 1, 0, "%a");
        for (int u = 3; u <= 7; u++)
            if (s.chance(80)) s.put(u, 0, 1, "%ms");
        for (int u = 2; u <= 8; u++)
            if (s.chance(76) && !s.has(u, 1, 1)) s.put(u, 1, 1, "%mt[facing=@k]");
        for (int side = 0; side < 2; side++)
            for (int i = 0; i < 3; i++) {
                int u = side == 0 ? 1 : 9, v = 2 + i * 3, high = side == 0 ? 5 : new int[]{2, 5, 5}[i];
                if (side == 0 && i == 0) high = 3;
                s.put(u, v, 1, "%a");
                for (int h = 2; h < high; h++)
                    s.put(u, v, h, h == 3 ? "%c" : "%b");
                s.put(u, v, high, "%c");
                int in = side == 0 ? 1 : -1;
                if (high == 5) {
                    s.put(u, v, 6, "%a");
                    s.put(u + in, v, 5, "%mt[half=top,facing=" + (in > 0 ? "@l" : "@r") + "]");
                    if (v < 8) {
                        s.put(u, v + 1, 6, "%m");
                        s.put(u, v + 2, 6, "%m");
                        s.put(u, v + 1, 5, "%mt[half=top,facing=@f]");
                        s.put(u, v + 2, 5, "%mt[half=top,facing=@k]");
                        s.put(u, v + 1, 7, "%ms");
                    }
                    s.put(u, v, 7, "%ms");
                } else
                    s.put(u, v, high + 1, "%ms");
                s.put(u, v == 2 ? 1 : v - 1, 1, "%mt[facing=@k]");
            }
        for (int u = 1; u <= 9; u++) {
            boolean gate = u >= 4 && u <= 6;
            int high = gate ? 6 : u < 4 ? 5 - s.roll(2) : 4 - s.roll(3);
            for (int h = 1; h <= high; h++) {
                if (gate && h <= 3 && u == 5) {
                    s.put(u, 10, h, "%b");
                    continue;
                }
                s.put(u, 10, h, h == 4 ? "%a" : s.any("%m", "%m", "%b"));
            }
            s.put(u, 10, high + 1, s.any("%ms", "%ms", "%mt[facing=@l]", "%mw"));
        }
        for (int u : new int[]{4, 6}) {
            for (int h = 1; h <= 3; h++)
                s.put(u, 9, h, h == 3 ? "%c" : "%a");
            s.put(u, 9, 4, "%mt[facing=@k]");
        }
        s.put(5, 9, 4, "%ms[type=top]");
        s.put(5, 9, 5, "%c");
        s.put(5, 9, 1, "%ms");
        s.put(5, 9, 3, "%mt[half=top,facing=@k]");
        // Fallen column sections in the sand.
        s.put(7, 3, 1, "%b");
        s.put(6, 3, 1, "%c");
        s.put(5, 4, 1, "%ms");
        s.put(3, 5, 1, "%mt[facing=@l]");
        s.put(8, 1, 1, "%ms");
        s.put(7, 6, 1, "decorated_pot|flower_pot");
        String sand = s.style() == RoadStyle.BADLANDS ? "red_sand" : "sand",
                sandstone = s.style() == RoadStyle.BADLANDS ? "red_sandstone" : "sandstone";
        for (int[] c : new int[][]{{2, 9, 2}, {3, 9, 1}, {2, 8, 1}, {2, 7, 1}, {8, 9, 2}, {8, 8, 1}, {7, 9, 1},
                {10, 5, 1}, {0, 6, 1}})
            if (!s.has(c[0], c[1], 1)) {
                for (int h = 1; h < c[2]; h++)
                    s.put(c[0], c[1], h, sandstone);
                s.put(c[0], c[1], c[2], sand);
            }
        green(s, 11, 11, 9);
    }

    static void altar(BuildSketch s) {
        int[] in = {0, 1, 2, 3};
        for (int i = 0; i < 4; i++) {
            int a = in[i], b = 10 - in[i];
            s.box(a, b, a, b, i, i, "%m", "%m", "%c", "%b");
            if (i > 0)
                for (int k = a; k <= b; k++)
                    for (int[] c : new int[][]{{k, a, 0}, {k, b, 1}, {a, k, 2}, {b, k, 3}})
                        if (s.chance(64) && !(k == a || k == b))
                            s.put(c[0], c[1], i, "%mt[facing=" + new String[]{"@k", "@f", "@r", "@l"}[c[2]] + "]");
        }
        for (int i = 0; i < 3; i++)
            for (int u = 4; u <= 6; u++) {
                s.put(u, i + 1, 1 + i, "%bt[facing=@k]");
                if (i > 0) s.put(u, i + 1, i, "%b");
            }
        s.box(4, 6, 0, 0, 0, 0, "%c");
        for (int i = 1; i <= 3; i++)
            for (int u : new int[]{3, 7}) {
                s.put(u, i, i, "%c");
                s.put(u, i, i + 1, i == 1 ? "%bs" : "%bw");
            }
        // The cella: four pillars, a broken roof, the table.
        for (int u : new int[]{3, 7})
            for (int v : new int[]{4, 7}) {
                boolean gone = u == 7 && v == 7;
                int top = gone ? 5 : 7;
                s.post(u, v, 4, top, "%b");
                s.put(u, v, 4, "%c");
                if (!gone)
                    s.put(u, v, 8, "%c");
                else
                    s.put(u, v, 6, "%bs");
            }
        for (int u = 3; u <= 7; u++) {
            s.put(u, 4, 8, u == 5 ? "%c" : "%b");
            if (u < 6) s.put(u, 7, 8, "%b");
        }
        for (int v = 5; v <= 6; v++)
            s.put(3, v, 8, "%b");
        s.put(4, 4, 7, "%bt[half=top,facing=@l]");
        s.put(6, 4, 7, "%bt[half=top,facing=@r]");
        for (int u = 2; u <= 8; u++)
            if (s.chance(80)) s.put(u, 3, 8, "%bt[facing=@k]");
        for (int u = 3; u <= 6; u++)
            s.put(u, 5, 9, "%bs");
        s.put(4, 4, 9, "%bs");
        s.put(5, 4, 9, "%c");
        s.put(6, 4, 9, "%bs");
        s.put(5, 4, 10, "%bs");
        s.put(5, 6, 4, "%c");
        s.put(5, 6, 5, "%bs");
        s.put(4, 6, 4, "%bt[facing=@r]");
        s.put(6, 6, 4, "%bt[facing=@l]");
        s.put(5, 5, 4, "%ms");
        for (int u : new int[]{1, 9}) {
            s.put(u, 1, 2, "%c");
            s.put(u, 1, 3, "%bw");
            light(s, u, 1, 4, false);
        }
        creeper(s, 4, 3, 7, 3, 'k');
        creeper(s, 2, 5, 8, 3, 'r');
        s.grow(2, 4, 7, "vine[@r=true]");
        creeper(s, 8, 4, 7, 3, 'l');
        overgrow(s, 11, 11, 10, 24);
        bushes(s, 0, 0, 10, 0, 10, 10);
        s.post(9, 9, 2, 5, "jungle_log[axis=y]");
        s.crown(9, 9, 6, 2.3, 1.6, "jungle_leaves");
    }

    static void totem(BuildSketch s) {
        String[] paint = {"red_terracotta", "yellow_terracotta", "cyan_terracotta", "orange_terracotta"};
        int first = s.roll(4);
        s.put(3, 3, 0, "%m");
        s.put(3, 3, 1, "%m");
        for (int[] c : new int[][]{{2, 3, 'r'}, {4, 3, 'l'}, {3, 4, 'f'}, {3, 2, 'k'}}) {
            s.put(c[0], c[1], 1, "%mt[facing=@" + (char) c[2] + "]");
            s.put(c[0], c[1], 0, "%m");
        }
        face(s, 3, 3, 2, paint[first]);
        face(s, 3, 3, 4, paint[(first + 1) % 4]);
        face(s, 3, 3, 6, paint[(first + 2) % 4]);
        s.put(3, 3, 8, "%d_stairs[facing=@k]");
        for (int side = -1; side <= 1; side += 2) {
            String in = side < 0 ? "@r" : "@l";
            s.put(3 + side, 3, 5, "%w_stairs[half=top,facing=" + in + "]");
            s.put(3 + side, 3, 6, "%w_planks");
            s.put(3 + 2 * side, 3, 6, "%w_stairs[half=top,facing=" + in + "]");
            s.put(3 + side, 3, 7, "%w_slab");
            s.put(3 + 2 * side, 3, 7, "%w_planks");
            s.put(3 + 3 * side, 3, 7, "%w_slab[type=top]");
            s.put(3 + 3 * side, 3, 8, "%w_slab");
        }
        for (int u : new int[]{1, 5}) {
            s.put(u, 2, 0, "%m");
            s.put(u, 2, 1, "stripped_%w_log[axis=y]");
            face(s, u, 2, 2, paint[(first + u) % 4]);
            s.put(u, 2, 4, "%d_slab");
        }
        s.put(3, 0, 1, "%ms");
        s.put(2, 0, 1, "candle[candles=3,lit=true]|torch");
        s.put(4, 0, 1, "candle[candles=2,lit=true]|torch");
        s.put(0, 4, 1, "decorated_pot|flower_pot");
        s.put(6, 4, 1, "decorated_pot|flower_pot");
        bushes(s, 0, 5, 6, 5, 4, 5);
        yard(s, 0, 6, 0, 4, 72);
        green(s, 7, 6, 50);
    }

    // Brow, eyes and beak.
    private static void face(BuildSketch s, int u, int v, int h, String paint) {
        s.put(u, v, h, paint);
        s.put(u, v - 1, h, "%d_stairs[half=top,facing=@k]");
        s.put(u, v, h + 1, "%d_log[axis=y]");
        s.put(u, v - 1, h + 1, "%w_button[face=wall,facing=@f]");
    }

    static void iceStones(BuildSketch s) {
        int[][] spires = {{3, 4, 8}, {5, 5, 6}, {5, 2, 4}, {2, 6, 4}, {1, 3, 3}, {6, 3, 2}};
        for (int[] p : spires) {
            int high = p[2] + s.roll(2), lean = s.chance(50) ? 1 : -1;
            boolean along = s.chance(50);
            for (int h = 0; h <= high; h++) {
                boolean bent = h > high * 3 / 5;
                int u = p[0] + (bent && along ? lean : 0), v = p[1] + (bent && !along ? lean : 0);
                s.put(u, v, h, h > high / 2 ? s.any("blue_ice", "packed_ice")
                        : s.any("packed_ice", "packed_ice", "ice|packed_ice"));
                if (h == high * 3 / 5) s.put(p[0] + (along ? lean : 0), p[1] + (along ? 0 : lean), h, "packed_ice");
                if (h <= high * 2 / 5) {
                    s.put(p[0] + 1, p[1], h, "packed_ice");
                    s.put(p[0], p[1] - 1, h, s.any("packed_ice", "blue_ice"));
                }
                if (h <= high / 4) {
                    s.put(p[0] - 1, p[1], h, "snow_block");
                    s.put(p[0], p[1] + 1, h, "snow_block");
                    s.put(p[0] + 1, p[1] - 1, h, "packed_ice");
                }
            }
        }
        for (int u = 0; u < 8; u++)
            for (int v = 0; v < 8; v++) {
                double r = Math.sqrt((u - 3.5) * (u - 3.5) + (v - 4) * (v - 4));
                int layers = (int) Math.round(7 - r * 1.6) + s.roll(2);
                if (layers > 1 && !s.has(u, v, 1)) s.put(u, v, 1, "snow[layers=" + Math.min(7, layers) + "]");
            }
    }

    static void rockGarden(BuildSketch s) {
        String[] stone = {"%m", "%m", "%a", "stone", "%a"};
        rock(s, 3, 5, 2.5, 4, stone, "%ms", "%mt", "moss_carpet");
        rock(s, 7, 6, 1.5, 2, stone, "%ms", "%mt", "moss_carpet");
        rock(s, 1, 2, 1.0, 1, stone, "%ms", null, "moss_carpet");
        for (int u = 5; u <= 7; u++)
            for (int v = 2; v <= 4; v++) {
                if (u == 7 && v == 2) continue;
                s.clear(u, v, 1);
                s.put(u, v, 0, "water");
                s.put(u, v, -1, "%m");
            }
        s.grow(7, 3, 1, "lily_pad");
        for (int[] c : new int[][]{{4, 2}, {4, 3}, {5, 1}, {6, 1}, {8, 3}, {8, 4}, {7, 2}, {7, 1}}) {
            s.clear(c[0], c[1], 1);
            s.put(c[0], c[1], 1, s.any("%ms", "%ms", "%mt[facing=@k]", "%m"));
        }
        s.post(8, 7, 1, 3, "%w_log[axis=y]");
        s.put(7, 7, 3, "%w_log[axis=@u]");
        s.crown(8, 7, 4, 1.9, 1.0, "%w_leaves", "azalea_leaves|%w_leaves");
        s.crown(6, 7, 4, 1.4, .8, "%w_leaves");
        s.put(2, 1, 1, "%a");
        s.put(2, 1, 2, "%bw");
        light(s, 2, 1, 3, false);
        s.tall(0, 4, 1, "large_fern");
        for (int u = 2; u <= 8; u++)
            if (!s.has(u, 0, 1) && s.chance(75)) s.put(u, 0, 0, s.any("gravel", "%m", "dirt_path|grass_path"));
        bushes(s, 0, 7, 9, 1);
        green(s, 10, 9, 56);
    }

    static void logLamp(BuildSketch s) {
        s.put(2, 2, 0, "%m");
        s.put(2, 2, 1, "%m");
        s.put(2, 1, 1, "%mt[facing=@k]");
        s.put(2, 3, 1, "%mt[facing=@f]");
        s.put(1, 2, 1, "%mt[facing=@r]");
        s.put(3, 2, 1, "%mt[facing=@l]");
        s.put(2, 2, 2, "%mw");
        switch (s.roll(3)) {
            case 0 -> { // a crescent holding the light
                s.post(2, 2, 3, 5, "%d_fence");
                s.put(1, 2, 6, "%d_stairs[half=top,facing=@r]");
                s.put(2, 2, 6, "%d_planks");
                s.put(3, 2, 6, "%d_stairs[half=top,facing=@l]");
                s.put(0, 2, 7, "%d_stairs[facing=@r]");
                s.put(1, 2, 7, "%d_slab");
                s.put(3, 2, 7, "%d_slab");
                s.put(4, 2, 7, "%d_planks");
                s.put(4, 2, 8, "%d_planks");
                s.put(3, 2, 9, "%d_planks");
                s.put(4, 2, 9, "%d_stairs[facing=@l]");
                s.put(2, 2, 9, "%d_planks");
                s.put(1, 2, 9, "%d_stairs[facing=@r]");
                hang(s, 2, 2, 9, 0);
            }
            case 1 -> { // Single arm facing the road.
                s.post(2, 2, 3, 6, "stripped_%w_log[axis=y]");
                s.put(2, 1, 6, "%d_stairs[half=top,facing=@k]");
                s.put(2, 2, 7, "%d_log[axis=@v]");
                s.put(2, 1, 7, "%d_log[axis=@v]");
                s.put(2, 0, 7, "%d_stairs[half=top,facing=@k]");
                for (int v = 0; v <= 3; v++)
                    s.put(2, v, 8, v == 3 ? "%w_stairs[facing=@f]" : "%w_slab");
                s.put(2, 3, 7, "%d_stairs[half=top,facing=@f]");
                s.clear(2, 0, 7);
                s.put(2, 0, 7, "%d_log[axis=@v]");
                hang(s, 2, 0, 7, 1);
                flap(s, 1, 2, 5, "%d", 'l');
                flap(s, 3, 2, 5, "%d", 'r');
            }
            default -> { // Two arms parallel to the road.
                s.post(2, 2, 3, 6, "%w_log[axis=y]");
                for (int u = 0; u <= 4; u++) {
                    s.put(u, 2, 7, u == 2 ? "%w_log[axis=y]" : "%d_slab[type=top]");
                    if (u > 0 && u < 4) s.put(u, 2, 8, "%d_slab");
                }
                s.clear(2, 2, 8);
                s.put(2, 2, 8, "%d_planks");
                s.put(2, 2, 9, "%d_slab");
                s.put(1, 2, 6, "%d_stairs[half=top,facing=@r]");
                s.put(3, 2, 6, "%d_stairs[half=top,facing=@l]");
                hang(s, 0, 2, 7, 0);
                hang(s, 4, 2, 7, 1);
            }
        }
        s.put(1, 1, 1, "potted_fern");
        s.put(3, 3, 1, "%ms");
        bushes(s, 1, 3, 3, 1);
        yard(s, 0, 4, 0, 4, 58);
        green(s, 5, 5, 56);
    }

    static void beacon(BuildSketch s) {
        // Round steps, a basket of fire on a pillar, wood laid ready.
        for (int u = 0; u <= 6; u++)
            for (int v = 0; v <= 6; v++) {
                int a = Math.abs(u - 3), b = Math.abs(v - 3);
                if (a + b > 4) continue;
                s.put(u, v, 0, s.any("%m", "%a", "%m"));
                if (a <= 1 && b <= 1) {
                    s.put(u, v, 1, s.any("%b", "%m"));
                    continue;
                }
                if (a == 2 && b <= 1)
                    s.put(u, v, 1, "%bt[facing=" + (u < 3 ? "@r" : "@l") + "]");
                else if (b == 2 && a <= 1) s.put(u, v, 1, "%bt[facing=" + (v < 3 ? "@k" : "@f") + "]");
            }
        for (int k : new int[]{2, 4}) {
            s.put(3, k, 2, "%bt[facing=" + (k < 3 ? "@k" : "@f") + "]");
            s.put(k, 3, 2, "%bt[facing=" + (k < 3 ? "@r" : "@l") + "]");
        }
        s.put(3, 3, 2, "%b");
        s.put(3, 3, 3, "%bw");
        s.put(3, 3, 4, "%b");
        s.put(2, 3, 4, "%bt[half=top,facing=@r]");
        s.put(4, 3, 4, "%bt[half=top,facing=@l]");
        s.put(3, 2, 4, "%bt[half=top,facing=@k]");
        s.put(3, 4, 4, "%bt[half=top,facing=@f]");
        fire(s, 3, 3, 5, true);
        s.put(2, 3, 5, "iron_trapdoor[half=bottom,open=true,facing=@l]");
        s.put(4, 3, 5, "iron_trapdoor[half=bottom,open=true,facing=@r]");
        s.put(3, 2, 5, "iron_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(3, 4, 5, "iron_trapdoor[half=bottom,open=true,facing=@k]");
        for (int u : new int[]{1, 5}) {
            s.put(u, 1, 1, "%bw");
            s.put(u, 5, 1, "%bw");
            s.put(u, 1, 2, "%bs");
            s.put(u, 5, 2, "%bs");
        }
        stack(s, 5, 6, 5, 6, 1, "%w_log");
        s.put(6, 4, 1, "barrel[facing=up]");
        s.put(0, 5, 1, "%w_stairs[facing=@l]");
        s.put(0, 6, 1, "%w_stairs[facing=@l]");
        s.put(5, 6, 2, "%w_log[axis=@v]");
        bushes(s, 0, 0, 6, 0);
        green(s, 7, 7, 44);
    }

    static void springHouse(BuildSketch s) {
        for (int u = 2; u <= 6; u++)
            for (int v = 2; v <= 6; v++) {
                boolean rim = u == 2 || u == 6 || v == 2 || v == 6;
                s.put(u, v, -1, "%m");
                s.put(u, v, 0, rim ? s.any("%m", "%b") : "water");
                if (rim) s.put(u, v, 1, s.any("%b", "%m", "%c"));
            }
        for (int k = 3; k <= 5; k++) {
            s.put(k, 2, 1, k == 4 ? "%bs" : "%mt[half=top,facing=@k]");
            s.put(k, 6, 1, "%m");
            s.put(k, 1, 1, k == 4 ? "%ms" : "%mt[facing=@k]");
            s.put(1, k, 1, "%mt[facing=@r]");
            s.put(7, k, 1, "%mt[facing=@l]");
            s.put(2, k, 1, "%bw");
            s.put(6, k, 1, "%bw");
        }
        s.put(3, 2, 1, "%bw");
        s.put(5, 2, 1, "%bw");
        for (int u : new int[]{2, 6})
            for (int v : new int[]{2, 6}) {
                s.post(u, v, 2, 4, "%w_log[axis=y]");
                s.put(u, v, 1, "%b");
            }
        for (int k = 3; k <= 5; k++) {
            s.put(k, 2, 4,
                    k == 4 ? "stripped_%w_log[axis=@u]" : "%d_stairs[half=top,facing=" + (k == 3 ? "@l" : "@r") + "]");
            s.put(k, 6, 4, "stripped_%w_log[axis=@u]");
            s.put(2, k, 4, "stripped_%w_log[axis=@v]");
            s.put(6, k, 4, "stripped_%w_log[axis=@v]");
        }
        for (int k = 3; k <= 5; k++) {
            s.put(k, 6, 2, s.any("%m", "%b", "%c"));
            s.put(k, 6, 3, k == 4 ? "%d_trapdoor[half=bottom,open=true,facing=@f]" : s.any("%b", "%m"));
        }
        s.put(4, 5, 3, "%d_trapdoor[half=top,open=false]");
        s.clear(4, 5, 3);
        // The roof spans the basin. Fill the two rows above the posts and leave the middle clear for the chain.
        roof(s, false, 1, 7, 0, 8, 5, "%d_stairs", "%d_slab", "%w_stairs", "%w_slab", "%w_planks");
        for (int u = 1; u <= 7; u++) {
            s.put(u, 2, 5, "%w_planks");
            s.put(u, 6, 5, "%w_planks");
        }
        for (int u = 0; u <= 8; u++) {
            s.put(u, 4, 7, "stripped_%w_log[axis=@u]");
            s.put(u, 4, 8, u == 0 || u == 8 ? "%w_slab" : "%d_slab");
        }
        s.put(4, 4, 6, CHAIN);
        s.put(4, 4, 5, CHAIN);
        s.put(4, 4, 4, CHAIN);
        s.put(4, 4, 3, "cauldron");
        hang(s, 1, 1, 5, 0);
        hang(s, 7, 1, 5, 0);
        s.clear(1, 1, 4);
        s.clear(7, 1, 4);
        s.put(0, 3, 1, "barrel[facing=up]");
        s.put(0, 4, 1, "cauldron");
        s.put(8, 5, 1, "%w_stairs[facing=@r]");
        s.put(8, 4, 1, "%w_stairs[facing=@r]");
        s.grow(4, 4, 1, "lily_pad");
        bushes(s, 0, 7, 8, 7, 1, 8, 8, 1);
        yard(s, 0, 8, 0, 7, 66);
        green(s, 9, 9, 44);
    }

    static void memorial(BuildSketch s) {
        s.box(0, 6, 0, 6, 0, 0, "%b", "%m", "%b", "%c");
        for (int k = 1; k <= 5; k++) {
            s.put(k, 1, 1, "%bt[facing=@k]");
            s.put(k, 5, 1, "%bt[facing=@f]");
            if (k > 1 && k < 5) {
                s.put(1, k, 1, "%bt[facing=@r]");
                s.put(5, k, 1, "%bt[facing=@l]");
            }
        }
        s.box(2, 4, 2, 4, 1, 1, "%b");
        s.put(3, 3, 2, "%c");
        s.put(2, 3, 2, "%bt[facing=@r]");
        s.put(4, 3, 2, "%bt[facing=@l]");
        s.put(3, 4, 2, "%bt[facing=@f]");
        s.put(3, 2, 2, "%bt[facing=@k]");
        s.put(3, 3, 3, "chiseled_stone_bricks");
        switch (s.roll(3)) {
            case 0 -> {
                s.post(3, 3, 4, 6, "%bw");
                s.put(3, 3, 7, "%b");
                s.put(2, 3, 7, "%bt[half=top,facing=@r]");
                s.put(4, 3, 7, "%bt[half=top,facing=@l]");
                s.put(3, 3, 8, "%bs");
            }
            case 1 -> {
                s.post(3, 3, 4, 7, "%bw");
                s.put(2, 3, 6, "%bw");
                s.put(4, 3, 6, "%bw");
            }
            default -> {
                s.put(3, 3, 4, "%b");
                s.put(3, 3, 5, "%b");
                s.put(3, 3, 6, "%bt[facing=@l]");
                s.put(5, 4, 1, "%b");
                s.put(5, 5, 1, "%bs");
            }
        }
        for (int u : new int[]{0, 6}) {
            s.put(u, 0, 1, "%bw");
            s.put(u, 6, 1, "%bw");
            light(s, u, 0, 2, false);
            s.put(u, 6, 2, "%bs");
            for (int v = 1; v <= 5; v++)
                if (v == 3)
                    s.put(u, v, 1, "%bw");
                else
                    s.put(u, v, 1, CHAIN + "[axis=@v]");
        }
        s.put(2, 2, 2, "potted_poppy");
        s.put(4, 2, 2, "candle[candles=3,lit=true]|potted_cornflower");
        s.put(1, 1, 2, "potted_cornflower");
        s.clear(1, 1, 2);
        s.put(2, 0, 1, "potted_oxeye_daisy");
        s.put(4, 0, 1, "candle[candles=2,lit=true]|potted_dandelion");
        s.grow(2, 4, 2, "moss_carpet");
        s.grow(3, 6, 1, s.leaf());
        s.grow(2, 6, 1, s.leaf());
        s.grow(4, 6, 1, s.leaf());
        s.grow(4, 6, 2, s.leaf());
    }

    static void terrace(BuildSketch s) {
        for (int u = 1; u <= 9; u++)
            for (int v = 3; v <= 9; v++) {
                boolean edge = u == 1 || u == 9 || v == 3 || v == 9;
                for (int h = 0; h <= 1; h++)
                    s.put(u, v, h, edge ? s.any("%m", "%b", "%m", "%a") : "dirt");
                s.put(u, v, 2,
                        edge ? s.any("%b", "%m", "%b")
                                : (u + v) % 2 == 0 ? s.any("%m", "gravel")
                                        : s.any("dirt_path|grass_path", "%b", "coarse_dirt"));
            }
        for (int u = 4; u <= 6; u++) {
            s.put(u, 2, 1, "%bt[facing=@k]");
            s.put(u, 3, 2, "%bt[facing=@k]");
            s.put(u, 3, 1, "%b");
            s.put(u, 1, 0, s.any("%m", "gravel"));
            s.put(u, 0, 0, s.any("%m", "dirt_path|grass_path"));
        }
        for (int u : new int[]{3, 7}) {
            s.put(u, 2, 1, "%m");
            s.put(u, 2, 2, "%bt[facing=@k]");
            s.put(u, 3, 3, "%b");
            s.put(u, 3, 4, "%bw");
            light(s, u, 3, 5, false);
        }
        for (int u : new int[]{1, 2, 8, 9})
            s.put(u, 3, 3, u == 1 || u == 9 ? "%b" : "%bw");
        for (int v = 4; v <= 9; v++)
            for (int u : new int[]{1, 9})
                s.put(u, v, 3, v % 3 == 0 ? "%b" : "%bw");
        for (int u = 2; u <= 8; u++)
            s.put(u, 9, 3, u % 3 == 2 ? "%b" : "%bw");
        for (int u : new int[]{1, 9})
            s.put(u, 3, 4, "%bs");
        bench(s, 4, 6, 8, 3, true);
        s.put(8, 8, 3, "%m");
        s.clear(8, 8, 3);
        s.put(8, 8, 2, "grass_block");
        s.post(8, 8, 3, 6, "%w_log[axis=y]");
        s.put(7, 8, 6, "%w_log[axis=@u]");
        s.crown(8, 7, 7, 2.7, 1.7, "%w_leaves", "%w_leaves", "flowering_azalea_leaves|%w_leaves");
        s.put(7, 8, 3, "%ms");
        s.put(2, 8, 3, "%d_trapdoor[half=top,open=false]");
        s.put(2, 8, 4, "potted_fern");
        s.put(2, 5, 3, "barrel[facing=up]");
        s.put(2, 5, 4, "potted_oxeye_daisy");
        for (int v = 3; v <= 8; v++) {
            s.grow(0, v, 1, s.leaf());
            if (s.chance(50)) s.grow(0, v, 2, s.leaf());
            if (s.chance(60)) s.grow(10, v, 1, s.leaf());
        }
        creeper(s, 2, 2, 2, 2, 'k');
        creeper(s, 8, 2, 3, 3, 'k');
        bushes(s, 1, 2, 9, 2, 2, 1);
        green(s, 11, 10, 54);
    }

    static void swingTree(BuildSketch s) {
        String log = "%w_log";
        for (int u = 4; u <= 5; u++)
            for (int v = 5; v <= 6; v++)
                for (int h = 0; h <= 4; h++)
                    s.put(u, v, h, log + "[axis=y]");
        for (int h = 5; h <= 7; h++) {
            s.put(5, 5, h, log + "[axis=y]");
            if (h < 7) s.put(4, 6, h, log + "[axis=y]");
        }
        for (int[] c : new int[][]{{3, 5, 1}, {6, 6, 1}, {6, 5, 1}, {2, 5, 1}})
            s.put(c[0], c[1], 1, log + "[axis=@u]");
        s.put(4, 4, 1, log + "[axis=@v]");
        s.put(5, 7, 1, log + "[axis=@v]");
        s.put(4, 7, 1, log + "[axis=@v]");
        s.put(3, 6, 2, log + "[axis=@u]");
        s.put(3, 6, 1, log + "[axis=y]");
        s.put(5, 4, 2, log + "[axis=@v]");
        s.put(5, 4, 1, log + "[axis=y]");
        for (int u = 6; u <= 9; u++)
            s.put(u, 5, 6, log + "[axis=@u]");
        s.put(6, 5, 5, log + "[axis=@u]");
        s.put(9, 5, 7, log + "[axis=y]");
        for (int u = 1; u <= 3; u++)
            s.put(u, 6, u == 1 ? 7 : 6, log + "[axis=@u]");
        s.put(2, 6, 7, log + "[axis=@u]");
        for (int v = 7; v <= 8; v++)
            s.put(4, v, 7, log + "[axis=@v]");
        s.put(5, 4, 7, log + "[axis=@v]");
        s.put(5, 3, 8, log + "[axis=@v]");
        s.crown(4, 5, 9, 3.5, 2.0, "%w_leaves", "%w_leaves", "oak_leaves");
        s.crown(8, 5, 8, 2.4, 1.5, "%w_leaves");
        s.crown(2, 6, 8, 2.3, 1.6, "%w_leaves");
        s.crown(4, 8, 8, 2.4, 1.5, "%w_leaves");
        s.crown(5, 3, 9, 2.4, 1.4, "%w_leaves", "oak_leaves");
        for (int u : new int[]{7, 9}) {
            for (int h = 2; h <= 5; h++)
                s.put(u, 5, h, CHAIN);
            s.put(u, 5, 1, "%d_slab[type=top]");
        }
        s.put(8, 5, 1, "%d_slab[type=top]");
        bench(s, 1, 2, 3, 1, true);
        s.put(7, 2, 1, "%w_log[axis=y]");
        s.put(7, 2, 2, "potted_poppy");
        s.put(2, 6, 6, log + "[axis=@u]");
        hang(s, 2, 6, 6, 1);
        hang(s, 5, 3, 8, 2);
        s.grow(3, 4, 1, "moss_carpet");
        s.grow(2, 5, 2, "moss_carpet");
        for (int u = 7; u <= 9; u++)
            for (int v = 4; v <= 6; v++)
                if (s.chance(70)) s.put(u, v, 0, s.any("dirt_path|grass_path", "coarse_dirt"));
        s.put(9, 8, 1, "barrel[facing=up]");
        bushes(s, 0, 8, 9, 9, 10, 2);
        green(s, 11, 11, 42);
    }

    static void lanternTree(BuildSketch s) {
        String log = s.any("%d_log", "stripped_%d_log", "%w_log");
        for (int h = 0; h <= 3; h++) {
            s.put(4, 5, h, log + "[axis=y]");
            if (h < 3) s.put(5, 5, h, log + "[axis=y]");
            if (h < 2) s.put(4, 6, h, log + "[axis=y]");
        }
        int[][] roots = {{3, 5, 1}, {2, 5, 1}, {6, 5, 1}, {4, 4, 2}, {5, 6, 2}, {4, 7, 2}};
        for (int[] c : roots)
            s.put(c[0], c[1], 1, log + "[axis=" + (c[2] == 1 ? "@u" : "@v") + "]");
        s.put(1, 5, 0, log + "[axis=@u]");
        s.put(3, 4, 1, log + "[axis=@v]");
        s.put(3, 3, 0, log + "[axis=@v]");
        s.put(3, 5, 4, log + "[axis=y]");
        s.put(4, 5, 4, log + "[axis=@u]");
        s.put(3, 5, 5, log + "[axis=y]");
        s.put(2, 5, 6, log + "[axis=@u]");
        s.put(3, 5, 6, log + "[axis=y]");
        s.put(1, 5, 6, log + "[axis=@u]");
        s.put(1, 5, 7, log + "[axis=y]");
        s.put(3, 4, 7, log + "[axis=@v]");
        s.put(3, 5, 7, log + "[axis=y]");
        s.put(3, 3, 7, log + "[axis=@v]");
        s.put(3, 3, 8, log + "[axis=y]");
        s.put(3, 5, 8, log + "[axis=y]");
        s.put(5, 5, 4, log + "[axis=y]");
        s.put(5, 5, 3, log + "[axis=y]");
        s.put(6, 5, 5, log + "[axis=@u]");
        s.put(5, 5, 5, log + "[axis=y]");
        s.put(7, 5, 5, log + "[axis=@u]");
        s.put(8, 5, 6, log + "[axis=y]");
        s.put(8, 5, 5, log + "[axis=@u]");
        s.put(5, 6, 6, log + "[axis=@v]");
        s.put(5, 5, 6, log + "[axis=y]");
        s.put(5, 7, 6, log + "[axis=@v]");
        s.put(5, 7, 7, log + "[axis=y]");
        s.put(6, 4, 5, log + "[axis=@v]");
        s.put(6, 3, 6, log + "[axis=@v]");
        s.put(6, 4, 6, log + "[axis=y]");
        hang(s, 1, 5, 6, 1);
        hang(s, 7, 5, 5, 2);
        hang(s, 3, 3, 7, 3);
        hang(s, 6, 3, 6, 1);
        hang(s, 5, 7, 6, 2);
        String leaf = s.any("%w_leaves", "%d_leaves");
        s.crown(2, 5, 8, 1.6, .9, leaf);
        s.crown(8, 5, 7, 1.5, .9, leaf);
        s.crown(5, 7, 8, 1.5, .9, leaf);
        for (int[] c : new int[][]{{8, 4, 5}, {2, 4, 6}, {4, 3, 7}, {7, 3, 6}}) {
            s.grow(c[0], c[1], c[2], "vine[up=true,@k=true]");
            s.grow(c[0], c[1], c[2] - 1, "vine[@k=true]");
        }
        s.put(4, 4, 2, "shroomlight|brown_mushroom_block");
        s.clear(4, 4, 2);
        s.put(3, 6, 2, "%d_button[face=wall,facing=@l]");
        s.clear(3, 6, 2);
        s.put(6, 7, 1, "%m");
        s.put(7, 7, 1, "%ms");
        s.put(1, 2, 1, "%w_log[axis=@u]");
        s.put(2, 2, 1, "%w_log[axis=@u]");
        s.grow(1, 2, 2, "red_mushroom");
        s.grow(2, 2, 2, "moss_carpet");
        for (int[] c : roots)
            if (s.chance(60)) s.grow(c[0], c[1], 2, s.any("moss_carpet", "brown_mushroom"));
        for (int u = 0; u < 9; u++)
            for (int v = 0; v < 9; v++)
                if (s.chance(28) && !s.has(u, v, 0))
                    s.put(u, v, 0, s.any("podzol", "moss_block|podzol", "mud|coarse_dirt"));
        bushes(s, 0, 7, 8, 1, 8, 8);
        for (int i = 0; i < 14; i++)
            s.grow(s.roll(9), s.roll(9), 1, s.any("brown_mushroom", "fern", "moss_carpet", "firefly_bush|fern"));
    }

    static void cherryGate(BuildSketch s) {
        for (int u : new int[]{2, 7}) {
            s.put(u, 2, 0, "%a");
            s.put(u, 2, 1, "polished_blackstone_bricks|%a");
            s.post(u, 2, 2, 6, "stripped_%w_log[axis=y]");
            for (int v : new int[]{1, 3}) {
                s.put(u, v, 0, "%a");
                s.put(u, v, 1, "polished_blackstone_brick_stairs[facing=" + (v == 1 ? "@k" : "@f") + "]|%mt[facing="
                        + (v == 1 ? "@k" : "@f") + "]");
                s.put(u, v, 2, "%w_fence");
                s.put(u, v, 3, "%w_fence");
                s.put(u, v, 4, "%w_slab");
            }
            s.put(u < 5 ? u - 1 : u + 1, 2, 1, "polished_blackstone_brick_slab|%ms");
        }
        for (int u = 1; u <= 8; u++)
            s.put(u, 2, 5, "stripped_%w_log[axis=@u]");
        s.put(3, 2, 4, "%w_stairs[half=top,facing=@l]");
        s.put(6, 2, 4, "%w_stairs[half=top,facing=@r]");
        s.put(4, 2, 6, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(5, 2, 6, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(3, 2, 6, "%w_fence");
        s.put(6, 2, 6, "%w_fence");
        for (int u = 1; u <= 8; u++) {
            s.put(u, 2, 7, "%w_planks");
            s.put(u, 1, 7, "%d_stairs[facing=@k]");
            s.put(u, 3, 7, "%d_stairs[facing=@f]");
            s.put(u, 2, 8, "%d_slab");
        }
        for (int u : new int[]{0, 9}) {
            s.put(u, 2, 7, "%w_stairs[half=top,facing=" + (u == 0 ? "@r" : "@l") + "]");
            for (int v = 1; v <= 3; v++)
                s.put(u, v, 8, "%d_slab");
        }
        // The rope with its tassels, stone lamps at the feet, petals.
        for (int u = 3; u <= 6; u++)
            s.put(u, 1, 4, CHAIN + "[axis=@u]");
        s.clear(3, 1, 4);
        s.clear(6, 1, 4);
        s.clear(4, 1, 4);
        s.clear(5, 1, 4);
        hang(s, 1, 2, 5, 0);
        hang(s, 8, 2, 5, 0);
        for (int u : new int[]{0, 9}) {
            s.put(u, 1, 1, "%a");
            s.put(u, 1, 2, "%bw");
            light(s, u, 1, 3, false);
        }
        for (int v = 0; v <= 4; v++)
            for (int u = 3; u <= 6; u++)
                s.put(u, v, 0, u == 3 || u == 6 ? s.any("gravel", "%m") : s.any("%a", "polished_andesite", "%b"));
        s.grow(0, 4, 1, "cherry_leaves|birch_leaves");
        s.grow(1, 4, 1, "cherry_leaves|birch_leaves");
        s.grow(0, 4, 2, "cherry_leaves|birch_leaves");
        s.grow(9, 4, 1, "cherry_leaves|birch_leaves");
        s.grow(8, 4, 1, "azalea_leaves|birch_leaves");
        s.grow(1, 0, 1, "pink_petals[flower_amount=4]|poppy");
        green(s, 10, 5, 72);
    }

    static void stoneLanterns(BuildSketch s) {
        for (int[] c : new int[][]{{1, 2}, {6, 1}, {5, 6}}) {
            int u = c[0], v = c[1];
            boolean tall = c[0] != 6;
            s.put(u, v, 0, "%a");
            s.put(u, v, 1, "polished_andesite|%a");
            int h = 2;
            if (tall) s.put(u, v, h++, "%bw");
            s.put(u, v, h, "%bs[type=top]");
            light(s, u, v, h + 1, false);
            for (int[] a : new int[][]{{0, 0}, {1, 0}, {-1, 0}, {0, 1}, {0, -1}})
                s.put(u + a[0], v + a[1], h + 2, "%bs");
            if (tall) {
                flap(s, u - 1, v, h + 1, "%d", 'l');
                flap(s, u + 1, v, h + 1, "%d", 'r');
                flap(s, u, v - 1, h + 1, "%d", 'f');
                flap(s, u, v + 1, h + 1, "%d", 'k');
            }
            s.clear(u, v, h + 2);
            s.put(u, v, h + 2, "polished_andesite|%a");
            s.put(u, v, h + 3, "%bs");
        }
        for (int u = 2; u <= 5; u++)
            for (int v = 2; v <= 5; v++)
                if (!s.has(u, v, 1)) s.put(u, v, 0, (u + v) % 3 == 0 ? "%a" : "gravel");
        rock(s, 3, 3, 1.0, 1, new String[]{"%a", "stone"}, "%ms", null, "moss_carpet");
        s.put(6, 4, 1, "%m");
        s.put(6, 4, 2, "cauldron");
        s.clear(6, 4, 2);
        s.put(7, 4, 1, "cauldron");
        s.put(7, 5, 1, "%ms");
        s.post(1, 6, 1, 2, "%w_log[axis=y]");
        s.crown(1, 6, 3, 1.9, .9, "cherry_leaves|birch_leaves", "azalea_leaves|birch_leaves");
        bushes(s, 7, 7, 0, 4);
        green(s, 8, 8, 66);
    }
}
