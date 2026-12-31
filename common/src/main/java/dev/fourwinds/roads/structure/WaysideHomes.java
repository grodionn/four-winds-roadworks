package dev.fourwinds.roads.structure;

import static dev.fourwinds.roads.structure.BuildParts.*;

final class WaysideHomes {
    private WaysideHomes() {}

    static void watchtower(BuildSketch s) {
        int top = 8 + s.roll(3);
        s.box(3, 7, 3, 7, 0, 0, "%m", "%a");
        // Use finer stone higher up and keep the corner blocks distinct.
        for (int h = 1; h <= top; h++)
            for (int u = 3; u <= 7; u++)
                for (int v = 3; v <= 7; v++) {
                    boolean a = u == 3 || u == 7, b = v == 3 || v == 7;
                    if (!a && !b) continue;
                    s.put(u, v, h, h <= 1 + s.roll(3) ? s.any("%m", "%m", "%a")
                            : a && b ? "%b" : s.any("%b", "%b", "%b", "%a", "%c"));
                }
        // Steps and corner buttresses at the base.
        for (int k = 3; k <= 7; k++) {
            if (k < 4 || k > 6) s.put(k, 2, 1, "%mt[facing=@k]");
            s.put(k, 8, 1, "%mt[facing=@f]");
            s.put(2, k, 1, "%mt[facing=@r]");
            s.put(8, k, 1, "%mt[facing=@l]");
        }
        for (int u : new int[]{3, 7}) {
            s.put(u, 2, 1, "%m");
            s.put(u, 2, 2, "%mt[facing=@k]");
            s.put(u, 8, 1, "%m");
            s.put(u, 8, 2, "%mt[facing=@f]");
        }
        // Door canopy and supports.
        s.box(4, 6, 2, 2, 0, 0, "%m", "%a");
        door(s, 5, 3, 1, "%d");
        for (int u = 4; u <= 6; u++)
            s.put(u, 2, 4, "%d_stairs[facing=@k]");
        s.put(4, 2, 3, "%w_stairs[half=top,facing=@k]");
        s.put(6, 2, 3, "%w_stairs[half=top,facing=@k]");
        light(s, 5, 2, 3, true);
        // Slits with sills.
        for (int[] a : new int[][]{{5, 3, 6}, {5, 7, 5}, {3, 5, 4}, {7, 5, 7}})
            s.put(a[0], a[1], a[2], "iron_bars");
        s.put(5, 2, 5, "%bt[half=top,facing=@k]");
        s.put(2, 5, 3, "%bt[half=top,facing=@r]");
        s.put(8, 5, 6, "%bt[half=top,facing=@l]");
        s.put(5, 2, top - 1, s.any("red", "blue", "yellow", "white") + "_wall_banner[facing=@f]");
        // A timber room on brackets, wider than the shaft.
        for (int k = 2; k <= 8; k++) {
            s.put(k, 2, top, "%w_stairs[half=top,facing=@k]");
            s.put(k, 8, top, "%w_stairs[half=top,facing=@f]");
            if (k > 2 && k < 8) {
                s.put(2, k, top, "%w_stairs[half=top,facing=@r]");
                s.put(8, k, top, "%w_stairs[half=top,facing=@l]");
            }
        }
        int deck = top + 1;
        s.box(2, 8, 2, 8, deck, deck, "%w_planks");
        for (int k = 2; k <= 8; k++) {
            s.put(k, 2, deck, "stripped_%d_log[axis=@u]");
            s.put(k, 8, deck, "stripped_%d_log[axis=@u]");
            if (k > 2 && k < 8) {
                s.put(2, k, deck, "stripped_%d_log[axis=@v]");
                s.put(8, k, deck, "stripped_%d_log[axis=@v]");
            }
        }
        for (int k = 3; k <= 7; k++) {
            s.put(k, 2, deck + 1, "%d_fence");
            s.put(k, 8, deck + 1, "%w_planks");
            s.put(2, k, deck + 1, "%w_planks");
            s.put(8, k, deck + 1, "%w_planks");
        }
        for (int k : new int[]{3, 5, 7}) {
            s.put(k, 8, deck + 2, "%w_trapdoor[half=bottom,open=true,facing=@f]");
        }
        for (int u : new int[]{2, 8})
            for (int v : new int[]{2, 8})
                s.post(u, v, deck + 1, deck + 3, "%d_log[axis=y]");
        for (int v : new int[]{2, 8}) {
            s.put(3, v, deck + 3, "%d_stairs[half=top,facing=@l]");
            s.put(7, v, deck + 3, "%d_stairs[half=top,facing=@r]");
        }
        for (int u : new int[]{2, 8}) {
            s.put(u, 3, deck + 3, "%d_stairs[half=top,facing=@f]");
            s.put(u, 7, deck + 3, "%d_stairs[half=top,facing=@k]");
        }
        s.walls(2, 8, 2, 8, deck + 4, deck + 4, "%w_planks");
        int peak = hip(s, 1, 9, 1, 9, deck + 4, 2, "%d_stairs", "%d_slab", "%d_planks");
        s.put(5, 5, peak, "%d_planks");
        s.put(5, 5, peak + 1, "%d_fence");
        s.put(5, 5, peak + 2, "lightning_rod|%d_fence");
        for (int u = 3; u <= 7; u++)
            s.put(u, 5, deck + 4, "stripped_%w_log[axis=@u]");
        hang(s, 5, 5, deck + 4, 1);
        ladder(s, 5, 6, 1, deck - 1, 'f');
        s.put(5, 6, deck, "%d_trapdoor[half=top,open=false,facing=@f]");
        s.put(7, 7, deck + 1, "barrel[facing=up]");
        s.put(3, 7, deck + 1, "hay_block[axis=y]");
        crates(s, 8, 2, 9, 3);
        s.put(2, 2, 1, "%w_log[axis=y]");
        s.put(2, 2, 2, "%w_pressure_plate");
        bushes(s, 1, 4, 1, 8, 9, 7, 4, 9, 7, 10);
        creeper(s, 2, 6, top - 1, 3, 'r');
        creeper(s, 6, 2, top - 1, 2, 'k');
        yard(s, 2, 8, 0, 3, 82);
        green(s, 11, 11, 30);
    }

    static void oldTower(BuildSketch s) {
        // Vary the height of the broken wall across the tower. Leave the centre open for the tree.
        int high = 9 + s.roll(3);
        for (int u = 1; u <= 8; u++)
            for (int v = 1; v <= 8; v++) {
                double a = u - 4.5, b = v - 4.5, r = Math.sqrt(a * a + b * b);
                if (r > 4.1) continue;
                if (r < 2.9) {
                    s.put(u, v, 0, s.any("%m", "%c", "coarse_dirt", "moss_block|%m"));
                    continue;
                }
                double slant = (a + b) / 8 + .5;
                int top = (int) Math
                        .round(1.6 + Math.pow(Math.max(0, slant), 1.4) * (high - 1) + (s.roll(18) - 6) / 10.0);
                boolean gate = v <= 2 && (u == 4 || u == 5);
                for (int h = 0; h <= top; h++) {
                    if (gate && h >= 1 && h <= 3) continue;
                    s.put(u, v, h, h <= 1 ? s.any("%m", "%m", "%a") : s.any("%b", "%b", "%c", "%c", "%m", "%a"));
                }
                if (gate && top < 4) continue;
                switch (s.roll(5)) {
                    case 0 -> s.put(u, v, top + 1, "%bs");
                    case 1 -> s.put(u, v, top + 1, "%bw");
                    case 2 -> s.put(u, v, top + 1, "%bt[facing=" + s.any("@l", "@r") + "]");
                    case 3 -> s.grow(u, v, top + 1, s.leaf());
                    default -> {
                    }
                }
            }
        // The broken gate arch, beams of a lost floor, the first steps of the stair.
        s.put(3, 1, 4, "%bt[facing=@l,half=top]");
        s.put(4, 1, 4, "%bt[facing=@l,half=top]");
        for (int v = 4; v <= 7; v++)
            s.put(6, v, 5, "%d_log[axis=@v]");
        s.put(5, 7, 5, "%d_planks");
        s.put(7, 5, 5, "%d_slab");
        s.put(5, 6, 5, "%d_slab");
        for (int i = 0; i < 4; i++) {
            s.put(6 - i, 7, 1 + i, "%bt[facing=@l]");
            for (int h = 1; h < 1 + i; h++)
                s.put(6 - i, 7, h, "%c");
        }
        String log = s.any("%w_log", "%d_log");
        s.post(4, 5, 1, 6, log + "[axis=y]");
        s.put(3, 5, 6, log + "[axis=@u]");
        s.put(4, 4, 1, log + "[axis=@v]");
        s.crown(3, 4, 8, 2.6, 1.9, "%w_leaves", "%w_leaves", "oak_leaves");
        // Rubble below the broken wall.
        for (int i = 0; i < 13; i++) {
            int u = s.roll(10), v = s.roll(10);
            String piece = s.any("%ms", "%m", "%c", "%mt[facing=@k]", "%bt[facing=@l]", "%bs");
            if (!s.has(u, v, 1) && !s.has(u, v, 0)) {
                s.put(u, v, 1, piece);
                s.grow(u, v, 2, "moss_carpet");
            }
        }
        creeper(s, 2, 0, 3, 2, 'k');
        creeper(s, 6, 0, 5, 4, 'k');
        creeper(s, 7, 1, 6, 4, 'k');
        creeper(s, 0, 6, 5, 3, 'r');
        creeper(s, 0, 5, 3, 2, 'r');
        bushes(s, 0, 2, 2, 0, 9, 2, 1, 8, 8, 9);
        yard(s, 1, 8, 0, 3, 55);
        green(s, 10, 10, 46);
    }

    static void sandTower(BuildSketch s) {
        int high = 8 + s.roll(3);
        for (int h = 0; h <= high; h++) {
            int i = h <= 1 ? 1 : 2;
            for (int u = i; u <= 8 - i; u++)
                for (int v = i; v <= 8 - i; v++) {
                    boolean a = u == i || u == 8 - i, b = v == i || v == 8 - i;
                    if (h == 0) {
                        s.put(u, v, 0, "%b");
                        continue;
                    }
                    if (!a && !b) continue;
                    s.put(u, v, h,
                            h == high - 2 && !(a && b) ? "%c" : a && b ? "%a" : s.any("%m", "%m", "%b", "%b", "%a"));
                }
        }
        for (int k = 1; k <= 7; k++) {
            if (k != 4) s.put(k, 1, 2, "%mt[facing=@k]");
            s.put(k, 7, 2, "%mt[facing=@f]");
            if (k > 1 && k < 7) {
                s.put(1, k, 2, "%mt[facing=@r]");
                s.put(7, k, 2, "%mt[facing=@l]");
            }
        }
        for (int v = 1; v <= 2; v++)
            for (int h = 1; h <= 2; h++)
                s.clear(4, v, h);
        s.put(4, 2, 3, "%a");
        for (int h = 1; h <= 3; h++) {
            s.put(3, 1, h, h == 3 ? "%mt[facing=@k]" : "%a");
            s.put(5, 1, h, h == 3 ? "%mt[facing=@k]" : "%a");
        }
        s.put(4, 1, 3, "%bs[type=top]");
        s.put(4, 1, 4, "%ms");
        s.box(3, 5, 0, 0, 0, 0, "%a", "%b");
        s.put(4, 0, 1, "%ms");
        // Beams through the wall, windows with board shades.
        for (int k : new int[]{3, 5}) {
            s.put(k, 1, high - 3, "stripped_%w_log[axis=@v]");
            s.put(1, k, high - 3, "stripped_%w_log[axis=@u]");
            s.put(7, k, high - 3, "stripped_%w_log[axis=@u]");
        }
        s.put(4, 2, 6, "iron_bars");
        s.put(4, 1, 7, "%d_trapdoor[half=bottom,open=false,facing=@f]");
        s.put(4, 1, 5, "%mt[half=top,facing=@k]");
        s.put(4, 1, 6, "potted_cactus");
        s.put(2, 4, 5, "iron_bars");
        s.put(6, 4, 6, "iron_bars");
        s.put(7, 4, 5, "%mt[half=top,facing=@l]");
        s.put(1, 4, 4, "%mt[half=top,facing=@r]");
        // The parapet on corbels.
        for (int k = 1; k <= 7; k++) {
            s.put(k, 1, high, "%mt[half=top,facing=@k]");
            s.put(k, 7, high, "%mt[half=top,facing=@f]");
            if (k > 1 && k < 7) {
                s.put(1, k, high, "%mt[half=top,facing=@r]");
                s.put(7, k, high, "%mt[half=top,facing=@l]");
            }
        }
        s.box(1, 7, 1, 7, high + 1, high + 1, "%w_planks");
        s.walls(1, 7, 1, 7, high + 1, high + 1, "%b", "%m", "%a");
        for (int k = 1; k <= 7; k++)
            for (int[] c : new int[][]{{k, 1}, {k, 7}, {1, k}, {7, k}})
                s.put(c[0], c[1], high + 2, (c[0] + c[1]) % 2 == 0 ? "%m" : "%ms");
        for (int u : new int[]{1, 7})
            for (int v : new int[]{1, 7}) {
                s.put(u, v, high + 2, "%a");
                s.put(u, v, high + 3, "%ms");
            }
        String[] a = CLOTH[s.roll(4)];
        // Let the awning hang over the parapet.
        for (int u : new int[]{2, 6})
            for (int v : new int[]{2, 6})
                s.post(u, v, high + 2, high + 4, "%w_fence");
        for (int u = 1; u <= 7; u++)
            for (int v = 1; v <= 7; v++) {
                String c = ((u & 1) == 0 ? a : WHITE)[1];
                if (v == 1 || v == 7) {
                    s.put(u, v, high + 4, c + "[type=top]");
                } else
                    s.put(u, v, high + 5, c);
            }
        hang(s, 4, 4, high + 5, 0);
        ladder(s, 4, 5, 1, high, 'f');
        for (int h = 1; h <= high; h++)
            if (!s.has(4, 6, h)) s.put(4, 6, h, "%m");
        s.put(4, 5, high + 1, "%w_trapdoor[half=top,open=false,facing=@f]");
        crates(s, 6, 0, 7, 0);
        s.put(1, 0, 1, "decorated_pot|flower_pot");
        s.put(0, 1, 1, "decorated_pot|barrel[facing=up]");
        light(s, 2, 0, 1, false);
        bushes(s, 0, 4, 8, 3, 8, 6, 3, 8);
        yard(s, 0, 8, 0, 8, 60);
    }

    static void lookout(BuildSketch s, boolean small) {
        int w = small ? 8 : 9, r = w - 2, deck = small ? 4 : 8 + s.roll(2), span = r - 2;
        for (int u : new int[]{1, r})
            for (int v : new int[]{1, r}) {
                s.post(u, v, 0, deck + 3, "%d_log[axis=y]");
                s.put(u, v, 1, "%m");
                s.put(u, v, 0, "%m");
            }
        for (int u : new int[]{0, w - 1})
            for (int v : new int[]{1, r})
                s.put(u, v, 1, "%mt[facing=" + (u == 0 ? "@r" : "@l") + "]");
        int tall = span;
        for (int h = 1, k = 0; h + tall <= deck; h += tall, k++) {
            brace(s, false, 2, 1, h, span, k % 2 == 0, "%w_stairs");
            brace(s, false, 2, r, h, span, k % 2 == 1, "%w_stairs");
            brace(s, true, 2, 1, h, span, k % 2 == 1, "%w_stairs");
            brace(s, true, 2, r, h, span, k % 2 == 0, "%w_stairs");
        }
        // Floor beams extend past the four posts.
        s.box(0, w - 1, 0, w - 1, deck, deck, "%w_slab[type=top]");
        s.box(1, r, 1, r, deck, deck, "%w_planks");
        for (int k : new int[]{1, r})
            for (int i = 0; i < w; i++)
                s.put(i, k, deck, "stripped_%w_log[axis=@u]");
        for (int i = 0; i < w; i++)
            for (int[] c : new int[][]{{i, 0}, {i, w - 1}, {0, i}, {w - 1, i}})
                s.put(c[0], c[1], deck + 1, "%d_fence");
        int eave = deck + 4;
        if (small) {
            // Half-height cover for the smaller lookout.
            for (int k = 2; k < r; k++) {
                s.put(1, k, deck + 1, "%w_planks");
                s.put(r, k, deck + 1, "%w_planks");
                s.put(k, r, deck + 1, "%w_planks");
                flap(s, k, 1, deck + 1, "%w", 'f');
            }
            for (int i = 0; i < w; i++) {
                if (s.chance(45)) s.grow(i, 0, deck, s.leaf());
                if (s.chance(45)) s.grow(0, i, deck + 2, s.leaf());
                if (s.chance(45)) s.grow(w - 1, i, deck + 2, s.leaf());
            }
        } else
            for (int k = 2; k < r; k++) {
                s.put(1, k, deck + 3, "%w_trapdoor[half=top,open=false]");
                s.put(r, k, deck + 3, "%w_trapdoor[half=top,open=false]");
            }
        for (int v : new int[]{1, r}) {
            s.put(2, v, deck + 3, "%d_stairs[half=top,facing=@l]");
            s.put(r - 1, v, deck + 3, "%d_stairs[half=top,facing=@r]");
        }
        s.walls(1, r, 1, r, eave, eave, "%w_planks");
        if (small) {
            roof(s, true, 0, w - 1, 0, w - 1, eave, "%d_stairs", "%d_slab", "%w_stairs", "%w_slab", null);
            s.box(2, r - 1, 2, 2, eave + 1, eave + 1, "%w_planks");
        } else {
            int peak = hip(s, 0, w - 1, 0, w - 1, eave, 3, "%d_stairs", "%d_slab", "%d_planks");
            s.put(4, 4, peak, "%d_planks");
            s.put(4, 4, peak + 1, "%d_fence");
        }
        for (int u = 2; u < r; u++)
            s.put(u, 3, eave, "stripped_%w_log[axis=@u]");
        hang(s, 3, 3, eave, 0);
        for (int h = 1; h <= deck; h++) {
            s.put(3, r - 1, h, "ladder[facing=@f]");
            if (!s.has(3, r, h)) s.put(3, r, h, "stripped_%w_log[axis=y]");
        }
        s.put(3, r - 1, deck, "%w_trapdoor[half=top,open=false,facing=@f]");
        s.put(r - 1, r - 1, deck + 1, "barrel[facing=up]");
        s.put(r - 1, r - 2, deck + 1, "hay_block[axis=y]");
        crates(s, r - 1, 2, r - 2, 3);
        stack(s, 2, 4, 3, 4, 2, "%w_log");
        bushes(s, 0, 0, w - 1, 2, 0, w - 2, w - 2, w - 1);
        if (!small) lampPost(s, 2, 0, 3, 1, 0);
        yard(s, 1, w - 2, 0, w - 2, 64);
        green(s, w, w, 34);
    }

    static void aFrame(BuildSketch s) {
        // A steep roof from the ground to the ridge, its ends trimmed in the lighter wood.
        s.box(2, 8, 3, 9, 0, 0, "%m", "%a");
        s.box(3, 7, 3, 9, 0, 0, "%w_planks");
        for (int v = 2; v <= 10; v++)
            for (int i = 0; i <= 4; i++) {
                int h = 1 + 2 * i;
                boolean end = v == 2 || v == 10;
                String wood = end ? "stripped_%w_log[axis=y]" : "%d_planks", st = end ? "%w_stairs" : "%d_stairs";
                if (i == 4) {
                    s.put(5, v, h - 1, end ? "stripped_%w_log[axis=@v]" : "%d_planks");
                    s.put(5, v, h, end ? "%w_planks" : "%d_slab");
                    if (end) s.put(5, v, h + 1, "%w_slab");
                    break;
                }
                for (int k : new int[]{1 + i, 9 - i}) {
                    s.put(k, v, h, i == 0 ? s.any("%m", "%m", "%a") : wood);
                    s.put(k, v, h + 1, st + "[facing=" + (k < 5 ? "@r" : "@l") + "]");
                    int in = k < 5 ? k + 1 : k - 1;
                    if (end && i < 3) s.put(in, v, h + 1, "%w_stairs[half=top,facing=" + (k < 5 ? "@l" : "@r") + "]");
                }
            }
        for (int v : new int[]{3, 9})
            for (int i = 0; i < 4; i++)
                for (int u = i + 2; u <= 8 - i; u++)
                    for (int h = 1 + 2 * i; h <= 2 + 2 * i; h++)
                        if (!s.has(u, v, h)) s.put(u, v, h, h == 1 && u != 5 ? "%m" : "%w_planks");
        door(s, 5, 3, 1, "%d");
        for (int u = 3; u <= 7; u++)
            if (!s.has(u, 3, 3)) s.put(u, 3, 3, "stripped_%d_log[axis=@u]");
        s.put(4, 3, 3, "stripped_%d_log[axis=@u]");
        s.put(5, 3, 3, "stripped_%d_log[axis=@u]");
        s.put(6, 3, 3, "stripped_%d_log[axis=@u]");
        for (int h = 4; h <= 5; h++)
            for (int u = 4; u <= 6; u++)
                s.put(u, 3, h, "glass_pane");
        s.put(5, 3, 6, "glass_pane");
        s.put(5, 3, 7, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(5, 9, 4, "glass_pane");
        s.put(5, 9, 5, "glass_pane");
        // Porch lighting.
        for (int u = 2; u <= 8; u++)
            for (int v = 0; v <= 2; v++)
                if (!s.has(u, v, 1)) s.put(u, v, 0, v == 0 ? "%d_planks" : "%w_planks");
        s.put(4, 0, 0, "%m");
        s.put(5, 0, 0, "%m");
        s.put(6, 0, 0, "%m");
        for (int u : new int[]{2, 8}) {
            s.put(u, 0, 1, "%d_fence");
            s.put(u, 1, 1, "%d_fence");
            s.put(u, 0, 2, "%d_fence");
            light(s, u, 0, 3, false);
        }
        s.put(3, 0, 1, "%d_fence");
        s.put(7, 0, 1, "%d_fence");
        s.put(3, 2, 1, "%w_stairs[facing=@l]");
        s.put(7, 2, 1, "barrel[facing=up]");
        s.put(7, 2, 2, "potted_fern");
        light(s, 5, 2, 6, true);
        s.put(5, 2, 7, "stripped_%w_log[axis=@v]");
        for (int h = 0; h <= 10; h++) {
            s.put(8, 7, h, h < 3 ? "%m" : s.any("%m", "%b", "%a"));
            if (h < 5) s.put(9, 7, h, s.any("%m", "%m", "%a"));
        }
        s.put(9, 7, 5, "%mt[facing=@l]");
        s.put(8, 6, 3, "%m");
        s.put(8, 8, 3, "%m");
        s.put(8, 7, 11, "%mw");
        fire(s, 7, 7, 1, true);
        s.put(8, 7, 10, "%b");
        stack(s, 0, 0, 4, 8, 2, "%w_log");
        s.put(0, 6, 3, "%w_log[axis=@v]");
        s.put(3, 8, 1, "red_bed[facing=@f,part=foot]");
        s.put(3, 7, 1, "red_bed[facing=@f,part=head]");
        s.put(5, 8, 1, "crafting_table");
        s.put(6, 8, 1, "barrel[facing=up]");
        s.put(5, 5, 1, "brown_carpet");
        s.put(5, 6, 1, "brown_carpet");
        light(s, 6, 8, 2, false);
        bushes(s, 1, 1, 9, 1, 10, 4, 10, 9, 1, 9);
        green(s, 11, 11, 30);
    }

    static void barn(BuildSketch s) {
        String wall = s.chance(45) ? "mangrove_planks|%w_planks" : "%w_planks";
        for (int u : new int[]{1, 9})
            for (int v = 2; v <= 9; v++) {
                boolean post = v == 2 || v == 9 || v == 5;
                s.put(u, v, 0, "%m");
                s.put(u, v, 1, post ? "%d_log[axis=y]" : s.any("%m", "%m", "%a"));
                for (int h = 2; h <= 4; h++)
                    s.put(u, v, h, post ? "%d_log[axis=y]" : wall);
            }
        for (int u = 2; u <= 8; u++)
            for (int v : new int[]{2, 9}) {
                boolean post = u == 3 || u == 7;
                s.put(u, v, 0, "%m");
                s.put(u, v, 1, post ? "%d_log[axis=y]" : s.any("%m", "%m", "%a"));
                for (int h = 2; h <= 4; h++)
                    s.put(u, v, h, post ? "%d_log[axis=y]" : wall);
            }
        for (int u = 1; u <= 9; u++)
            for (int v : new int[]{2, 9})
                s.put(u, v, 5, "stripped_%d_log[axis=@u]");
        // Change the pitch above the loft.
        int[][] steps = {{0, 4}, {1, 5}, {1, 6}, {2, 7}, {3, 8}};
        for (int v = 1; v <= 10; v++) {
            boolean end = v == 1 || v == 10;
            String st = end ? "%w_stairs" : "%d_stairs", full = end ? "stripped_%w_log[axis=y]" : "%d_planks";
            for (int k = 0; k < steps.length; k++)
                for (int m = 0; m < 2; m++) {
                    int u = m == 0 ? steps[k][0] : 10 - steps[k][0], h = steps[k][1];
                    s.put(u, v, h, k == 1 ? full : st + "[facing=" + (m == 0 ? "@r" : "@l") + "]");
                    if (end && k >= 2)
                        s.put(m == 0 ? u + 1 : u - 1, v, h, st + "[half=top,facing=" + (m == 0 ? "@l" : "@r") + "]");
                }
            for (int u = 4; u <= 6; u++)
                s.put(u, v, 9, (end ? "%w" : "%d") + "_slab" + (u == 5 ? "[type=top]" : "[type=bottom]"));
        }
        for (int v : new int[]{2, 9}) {
            for (int u = 2; u <= 8; u++)
                s.put(u, v, 6, wall);
            for (int u = 3; u <= 7; u++)
                s.put(u, v, 7, wall);
            for (int u = 4; u <= 6; u++)
                s.put(u, v, 8, wall);
        }
        // Wide doors standing open, a loft hatch with hay, and the beam that lifts it.
        for (int u = 4; u <= 6; u++)
            for (int h = 1; h <= 3; h++)
                s.clear(u, 2, h);
        s.put(4, 2, 4, "stripped_%d_log[axis=@u]");
        s.put(5, 2, 4, "stripped_%d_log[axis=@u]");
        s.put(6, 2, 4, "stripped_%d_log[axis=@u]");
        for (int h = 1; h <= 3; h++) {
            flap(s, 3, 1, h, "%d", 'f');
            flap(s, 7, 1, h, "%d", 'f');
            flap(s, 2, 1, h, "%d", 'f');
            flap(s, 8, 1, h, "%d", 'f');
        }
        s.put(5, 2, 7, "hay_block[axis=@v]");
        flap(s, 4, 1, 7, "%w", 'f');
        flap(s, 6, 1, 7, "%w", 'f');
        s.put(5, 1, 8, "stripped_%w_log[axis=@v]");
        s.put(5, 0, 8, "stripped_%w_log[axis=@v]");
        s.put(5, 0, 7, CHAIN);
        s.put(5, 0, 6, CHAIN);
        s.put(5, 0, 5, "hay_block[axis=@u]");
        for (int u = 2; u <= 8; u++)
            for (int v = 3; v <= 8; v++) {
                s.put(u, v, 0, s.any("coarse_dirt", "coarse_dirt", "%w_planks"));
                int n = v == 8 ? 2 + s.roll(2) : v == 7 ? s.roll(3) : 0;
                for (int h = 1; h <= n; h++)
                    s.put(u, v, h, "hay_block[axis=" + s.any("@u", "@v") + "]");
            }
        for (int u = 2; u <= 8; u++)
            s.put(u, 4, 5, "stripped_%w_log[axis=@u]");
        hang(s, 5, 4, 5, 0);
        s.put(0, 7, 1, "cauldron");
        s.put(0, 5, 1, "%w_stairs[facing=@r]");
        s.put(10, 4, 1, "hay_block[axis=@v]");
        s.put(10, 5, 1, "hay_block[axis=@v]");
        s.put(10, 5, 2, "hay_block[axis=@u]");
        crate(s, 10, 7);
        bushes(s, 0, 3, 0, 9, 10, 9);
        yard(s, 1, 9, 0, 3, 86);
        green(s, 11, 11, 34);
    }

    static void granary(BuildSketch s) {
        String mud = s.any("packed_mud|terracotta", "mud_bricks|brown_terracotta", "white_terracotta");
        for (int u : new int[]{2, 6})
            for (int v : new int[]{2, 6}) {
                s.put(u, v, 0, "%m");
                s.put(u, v, 1, "%d_log[axis=y]");
                s.put(u, v, 2, "%ms[type=top]");
            }
        for (int u = 0; u <= 8; u++)
            for (int v = 0; v <= 8; v++) {
                double r = Math.sqrt((u - 4) * (u - 4) + (v - 4) * (v - 4));
                if (r <= 3.7) s.put(u, v, 3, r > 2.9 ? "%w_slab[type=top]" : "%w_planks");
                if (r > 2.2 && r <= 3.2)
                    for (int h = 4; h <= 6; h++)
                        s.put(u, v, h, h == 5 && (u + v) % 3 == 0 ? "%w_planks" : mud);
                // The thatch: a cone with a deep eave.
                if (r <= 4.5 && r > 3.2) s.put(u, v, 6, "bamboo_mosaic_slab|birch_slab");
                if (r <= 4.3 && r > 2.2)
                    s.put(u, v, 7, r > 3.7 ? "bamboo_mosaic_slab|birch_slab" : "hay_block[axis=y]");
                if (r <= 2.9 && r > 1.3) s.put(u, v, 8, "hay_block[axis=y]");
                if (r <= 1.5) s.put(u, v, 9, "hay_block[axis=y]");
            }
        s.put(4, 4, 10, "hay_block[axis=y]");
        s.put(4, 4, 11, "%w_fence");
        s.put(4, 4, 12, "%w_fence");
        for (int h = 4; h <= 5; h++) {
            s.clear(4, 1, h);
            flap(s, 4, 1, h, "%d", 'f');
        }
        for (int[] a : new int[][]{{1, 4}, {7, 4}})
            s.put(a[0] == 1 ? 0 : 8, a[1], 5, "stripped_%w_log[axis=@u]");
        ladder(s, 4, 0, 1, 3, 'f');
        for (int h = 1; h <= 2; h++)
            s.put(4, 1, h, "stripped_%w_log[axis=y]");
        s.put(0, 3, 1, "composter");
        s.put(0, 2, 1, "decorated_pot|barrel[facing=up]");
        s.put(8, 3, 1, "hay_block[axis=@u]");
        s.put(8, 4, 1, "hay_block[axis=@v]");
        s.put(8, 3, 2, "hay_block[axis=@v]");
        s.put(6, 0, 1, "barrel[facing=up]");
        s.put(7, 0, 1, "decorated_pot|barrel[facing=up]");
        hang(s, 2, 1, 6, 0);
        bushes(s, 0, 7, 8, 8, 1, 0);
        yard(s, 0, 8, 0, 8, 66);
        green(s, 9, 9, 40);
    }

    static void stiltHut(BuildSketch s, boolean palm) {
        int deck = palm ? 2 : 3, top = deck + 3;
        String wall = palm ? "bamboo_planks|%w_planks" : "%w_planks",
                cover = palm ? "bamboo_mosaic_stairs|%w_stairs" : "%d_stairs",
                cap = palm ? "bamboo_mosaic_slab|%w_slab" : "%d_slab", trim = palm ? "%d" : "%w";
        for (int u : new int[]{1, 5, 9})
            for (int v : new int[]{1, 5, 9}) {
                s.post(u, v, 0, deck, "%d_log[axis=y]");
                if (s.chance(60)) s.put(u, v, 1, "%m");
            }
        for (int v : new int[]{1, 9}) {
            s.put(2, v, deck - 1, "%w_stairs[half=top,facing=@l]");
            s.put(8, v, deck - 1, "%w_stairs[half=top,facing=@r]");
            s.put(4, v, deck - 1, "%w_stairs[half=top,facing=@r]");
            s.put(6, v, deck - 1, "%w_stairs[half=top,facing=@l]");
        }
        s.box(1, 9, 1, 9, deck, deck, "%w_planks", "%w_planks", "%d_planks");
        for (int k = 0; k <= 10; k++) {
            s.put(k, 1, deck, "stripped_%d_log[axis=@u]");
            s.put(k, 9, deck, "stripped_%d_log[axis=@u]");
        }
        // Keep the front of the platform open for the porch.
        frame(s, 2, 8, 4, 9, deck + 1, top, "%d_log", wall);
        for (int u = 3; u <= 7; u++) {
            s.put(u, 4, top, "stripped_%d_log[axis=@u]");
            s.put(u, 9, top, "stripped_%d_log[axis=@u]");
        }
        door(s, 5, 4, deck + 1, "%d");
        s.put(3, 4, deck + 2, "glass_pane");
        s.put(7, 4, deck + 2, "glass_pane");
        for (int u : new int[]{3, 7}) {
            flap(s, u, 3, deck + 2, "%d", 'f');
            s.put(u, 3, deck + 1, s.any("barrel[facing=up]", "composter", "%w_stairs[facing=@k]"));
        }
        for (int v : new int[]{6, 7}) {
            s.put(2, v, deck + 2, "glass_pane");
            s.put(8, v, deck + 2, "glass_pane");
        }
        s.put(1, 6, deck + 1, "%d_trapdoor[half=top,open=false]");
        s.put(1, 7, deck + 1, "%d_trapdoor[half=top,open=false]");
        s.put(1, 6, deck + 2, "potted_fern");
        s.put(9, 7, deck + 1, "%d_trapdoor[half=top,open=false]");
        s.put(9, 7, deck + 2, "potted_blue_orchid");
        for (int u = 1; u <= 9; u++)
            if (u < 4 || u > 6) s.put(u, 1, deck + 1, "%d_fence");
        for (int u : new int[]{1, 9}) {
            s.put(u, 2, deck + 1, "%d_fence");
            s.put(u, 3, deck + 1, "%d_fence");
            s.post(u, 1, deck + 1, top, "%d_fence");
        }
        for (int u : new int[]{4, 6})
            s.post(u, 1, deck + 1, top, "stripped_%w_log[axis=y]");
        s.put(3, 1, top, "%w_stairs[half=top,facing=@r]");
        s.put(7, 1, top, "%w_stairs[half=top,facing=@l]");
        s.put(5, 1, top, "%w_trapdoor[half=top,open=false]");
        // The hut and porch share one roof. Its ridge runs parallel to the road.
        for (int u = 1; u <= 9; u++)
            s.put(u, 1, top + 1, "stripped_%d_log[axis=@u]");
        roof(s, false, 0, 10, 0, 10, top + 1, cover, cap, trim + "_stairs", trim + "_slab", null);
        for (int i = 0; i < 4; i++)
            for (int v = 4 + Math.max(0, i - 3); v <= 9 - i; v++)
                for (int u : new int[]{2, 8})
                    if (v > i && v < 10 - i) s.put(u, v, top + 1 + i, wall);
        for (int i = 1; i < 4; i++)
            for (int u : new int[]{2, 8})
                for (int v = 1 + i; v <= 4; v++)
                    s.put(u, v, top + 1 + i, wall);
        for (int u : new int[]{0, 10}) {
            s.put(u, 5, top + 6, trim + "_planks");
            s.put(u, 5, top + 7, trim + "_slab");
            s.put(u, 0, top + 2, trim + "_slab");
            s.put(u, 10, top + 2, trim + "_slab");
        }
        s.put(2, 5, top + 3, "%d_trapdoor[open=true,facing=@l]");
        s.put(8, 5, top + 3, "%d_trapdoor[open=true,facing=@r]");
        if (!palm)
            for (int i = 0; i <= 4; i++)
                for (int u = 1; u <= 9; u++) {
                    if (s.chance(20)) s.grow(u, i, top + 2 + i, "moss_carpet");
                }
        for (int h = 7; h <= top + 7; h++)
            if (h > top + 1) s.put(7, 7, h, h == top + 7 ? "%mw" : "%m");
        // Steps up to the porch.
        for (int i = 0; i < deck; i++) {
            int v = 0;
            if (i == deck - 1) s.put(5, 1, deck, "%w_planks");
            s.put(5, v, i + 1, "ladder[facing=@f]");
            if (i + 1 < deck) s.put(5, 1, i + 1, "%d_log[axis=y]");
        }
        hang(s, 2, 2, top + 2, 1);
        hang(s, 8, 2, top + 2, 1);
        s.put(6, 8, deck + 1, "crafting_table");
        s.put(7, 8, deck + 1, "barrel[facing=@f]");
        s.put(3, 8, deck + 1, "%w_stairs[facing=@k]");
        light(s, 7, 8, deck + 2, false);
        s.put(8, 3, 1, "barrel[facing=up]");
        s.put(7, 3, 1, "barrel[facing=@f]");
        s.put(3, 6, 1, "%w_log[axis=@u]");
        s.put(2, 6, 1, "%w_log[axis=@u]");
        creeper(s, 0, 4, deck, 2, 'r');
        creeper(s, 10, 3, top + 1, 2, 'l');
        bushes(s, 0, 1, 10, 2, 1, 10, 9, 10, 0, 7);
        yard(s, 1, 9, 0, 6, 50);
        green(s, 11, 11, 42);
    }

    static void snowHut(BuildSketch s) {
        for (int a = -4; a <= 4; a++)
            for (int b = -4; b <= 4; b++)
                for (int h = 0; h <= 5; h++) {
                    double q = Math.sqrt(a * a + b * b + h * h * .95);
                    if (h == 0) {
                        if (a * a + b * b <= 17) s.put(5 + a, 6 + b, 0, q < 3.3 ? "%w_planks" : "snow_block");
                    } else if (q <= 4.35 && q > 3.35) s.put(5 + a, 6 + b, h,
                            (h + (a + b & 1)) % 4 == 0 ? s.any("packed_ice", "snow_block") : "snow_block");
                }
        for (int v = 0; v <= 3; v++) {
            for (int h = 1; h <= 2; h++) {
                s.clear(5, v, h);
                if (v > 0) {
                    s.put(4, v, h, "snow_block");
                    s.put(6, v, h, "snow_block");
                }
            }
            if (v > 0) {
                s.put(5, v, 3, "snow_block");
                s.put(4, v, 3, "snow[layers=4]");
                s.put(6, v, 3, "snow[layers=4]");
            }
            s.put(5, v, 0, "%w_planks");
        }
        for (int h = 1; h <= 2; h++) {
            s.put(4, 1, h, "stripped_%w_log[axis=y]");
            s.put(6, 1, h, "stripped_%w_log[axis=y]");
        }
        for (int u = 4; u <= 6; u++)
            s.put(u, 1, 3, "stripped_%w_log[axis=@u]");
        s.put(5, 1, 4, "snow[layers=3]");
        flap(s, 4, 0, 2, "%d", 'f');
        flap(s, 6, 0, 2, "%d", 'f');
        s.put(1, 6, 2, "ice");
        s.put(9, 6, 2, "ice");
        s.put(5, 6, 5, "%w_trapdoor[half=top,open=true,facing=@f]");
        fire(s, 5, 6, 1, true);
        s.put(3, 6, 1, "white_carpet");
        s.put(3, 7, 1, "white_carpet");
        s.put(7, 6, 1, "brown_carpet");
        s.put(7, 7, 1, "light_gray_carpet");
        s.put(5, 8, 1, "barrel[facing=@f]");
        light(s, 6, 8, 1, false);
        // Fish rack and sled.
        s.post(0, 1, 1, 3, "%w_fence");
        s.post(2, 1, 1, 3, "%w_fence");
        s.put(1, 1, 3, "%w_fence");
        s.put(1, 1, 2, CHAIN);
        s.put(0, 2, 1, "barrel[facing=up]");
        s.put(0, 2, 2, "snow[layers=2]");
        s.put(8, 1, 1, "%d_stairs[facing=@l]");
        s.put(9, 1, 1, "%d_slab");
        s.put(10, 1, 1, "%d_slab");
        s.put(9, 1, 2, "white_carpet");
        lampPost(s, 8, 0, 3, -1, 0);
        for (int i = 0; i < 16; i++) {
            int u = s.roll(11), v = s.roll(11);
            String snow = "snow[layers=" + (1 + s.roll(3)) + "]";
            if (!s.has(u, v, 1) && !s.has(u, v, 0)) s.put(u, v, 1, snow);
        }
    }

    static void teaHouse(BuildSketch s) {
        String plaster = s.any("white_terracotta", "smooth_quartz", "birch_planks");
        for (int u : new int[]{1, 5, 9})
            for (int v : new int[]{1, 5, 9})
                s.put(u, v, 1, "%a");
        s.box(1, 9, 1, 9, 0, 0, "gravel", "%a", "gravel");
        s.box(1, 9, 1, 9, 2, 2, "%w_planks");
        for (int k = 1; k <= 9; k++)
            for (int[] c : new int[][]{{k, 1}, {k, 9}, {1, k}, {9, k}})
                s.put(c[0], c[1], 2, "%d_slab[type=top]");
        for (int u : new int[]{2, 8})
            for (int v : new int[]{2, 8})
                s.post(u, v, 2, 5, "stripped_%w_log[axis=y]");
        for (int u : new int[]{4, 6})
            s.post(u, 2, 3, 5, "stripped_%w_log[axis=y]");
        for (int h = 3; h <= 5; h++)
            for (int k = 3; k <= 7; k++) {
                s.put(k, 8, h, h == 5 ? "%d_planks" : plaster);
                s.put(2, k, h, h == 5 ? "%d_planks" : plaster);
                s.put(8, k, h, h == 5 ? "%d_planks" : plaster);
            }
        for (int k : new int[]{4, 6})
            for (int u : new int[]{2, 8}) {
                s.put(u, k, 4, "%d_trapdoor[half=bottom,open=true,facing=" + (u == 2 ? "@l" : "@r") + "]");
            }
        for (int k : new int[]{4, 6})
            flap(s, k, 8, 4, "%d", 'k');
        s.put(5, 8, 4, "%d_trapdoor[half=bottom,open=true,facing=@k]");
        for (int u = 2; u <= 8; u++)
            s.put(u, 2, 5, "stripped_%d_log[axis=@u]");
        s.put(3, 2, 4, "%d_trapdoor[half=top,open=false]");
        s.put(7, 2, 4, "%d_trapdoor[half=top,open=false]");
        s.put(3, 2, 3, "%d_fence");
        s.put(7, 2, 3, "%d_fence");
        for (int u : new int[]{1, 9})
            for (int v = 1; v <= 9; v += 2)
                s.put(u, v, 3, "%d_fence");
        for (int u : new int[]{2, 3, 7, 8})
            s.put(u, 1, 3, "%d_fence");
        for (int v = 2; v <= 8; v += 2)
            for (int u : new int[]{1, 9})
                s.put(u, v, 3, "%d_fence");
        // Two roofs, one on the other, with raised corners.
        s.walls(2, 8, 2, 8, 6, 6, "%d_planks");
        for (int i = 0; i < 3; i++)
            ring(s, i, 10 - i, 6 + i);
        upturned(s, 0, 10, 0, 10, 6, "%d_slab");
        s.walls(3, 7, 3, 7, 8, 9, plaster);
        for (int u : new int[]{3, 7})
            for (int v : new int[]{3, 7})
                s.post(u, v, 8, 9, "stripped_%w_log[axis=y]");
        for (int k : new int[]{5}) {
            s.put(k, 3, 9, "%d_trapdoor[half=top,open=true,facing=@f]");
            s.put(3, k, 9, "%d_trapdoor[half=top,open=true,facing=@l]");
            s.put(7, k, 9, "%d_trapdoor[half=top,open=true,facing=@r]");
        }
        int peak = hip(s, 2, 8, 2, 8, 10, 9, "%d_stairs", "%d_slab", "%d_planks");
        upturned(s, 2, 8, 2, 8, 10, "%d_slab");
        s.put(5, 5, peak, "%d_planks");
        s.put(5, 5, peak + 1, "%bw");
        s.put(4, 0, 1, "%bs");
        for (int u = 4; u <= 6; u++) {
            s.put(u, 0, 1, "%bs");
            s.put(u, 1, 1, "%bt[facing=@k]");
            s.clear(u, 1, 2);
            s.put(u, 1, 2, "%d_slab[type=top]");
        }
        for (int u = 3; u <= 7; u++)
            s.put(u, 5, 6, "stripped_%w_log[axis=@u]");
        hang(s, 5, 5, 6, 0);
        s.put(5, 5, 3, "%d_trapdoor[half=top,open=false]");
        s.put(5, 5, 4, "potted_bamboo");
        for (int[] c : new int[][]{{4, 5}, {6, 5}, {5, 4}, {5, 6}})
            s.put(c[0], c[1], 3, s.any("red_carpet", "pink_carpet"));
        s.put(3, 7, 3, "bookshelf");
        s.put(7, 7, 3, "potted_pink_tulip");
        hang(s, 4, 1, 6, 0);
        hang(s, 6, 1, 6, 0);
        bushes(s, 0, 3, 10, 3, 0, 8, 10, 8, 2, 10, 8, 10);
        s.put(2, 0, 1, "%a");
        s.put(2, 0, 2, "%bw");
        light(s, 2, 0, 3, false);
        s.put(8, 0, 1, "%a");
        s.put(8, 0, 2, "%bw");
        light(s, 8, 0, 3, false);
        yard(s, 2, 8, 0, 1, 85);
        green(s, 11, 11, 58);
    }

    private static void ring(BuildSketch s, int a, int b, int h) {
        for (int k = a; k <= b; k++) {
            s.put(k, a, h, "%d_stairs[facing=@k]");
            s.put(k, b, h, "%d_stairs[facing=@f]");
            if (k > a && k < b) {
                s.put(a, k, h, "%d_stairs[facing=@r]");
                s.put(b, k, h, "%d_stairs[facing=@l]");
            }
        }
    }
}
