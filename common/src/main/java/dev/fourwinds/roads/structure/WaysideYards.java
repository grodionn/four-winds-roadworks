package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.gen.RoadStyle;
import static dev.fourwinds.roads.structure.BuildParts.*;

final class WaysideYards {
    private WaysideYards() {}

    static void woodyard(BuildSketch s) {
        for (int u : new int[]{1, 5, 9}) {
            s.put(u, 6, 0, "%m");
            s.put(u, 3, 0, "%m");
            s.post(u, 6, 1, 2, "%d_log[axis=y]");
            s.post(u, 3, 1, 3, "%d_log[axis=y]");
            s.put(u, 3, 4, "stripped_%d_log[axis=@v]");
            s.put(u, 4, 3, "%d_stairs[half=top,facing=@f]");
        }
        for (int u = 1; u <= 9; u++)
            if (!s.has(u, 3, 4)) s.put(u, 3, 4, "stripped_%d_log[axis=@u]");
        for (int u : new int[]{2, 6})
            s.put(u, 3, 3, "%d_stairs[half=top,facing=@l]");
        for (int u : new int[]{4, 8})
            s.put(u, 3, 3, "%d_stairs[half=top,facing=@r]");
        leanTo(s, 0, 10, 2, 7, 3, "%d_slab");
        for (int u : new int[]{0, 10})
            leanTo(s, u, u, 2, 7, 3, "%w_slab");
        for (int u = 2; u <= 8; u++)
            if (u != 5) {
                int high = 2 + s.roll(2);
                for (int h = 1; h <= high; h++) {
                    s.put(u, 5, h, s.any("%w_log", "%w_log", "stripped_%w_log", "%d_log") + "[axis=@v]");
                    if (h <= high - 1) s.put(u, 4, h, s.any("%w_log", "%w_log", "stripped_%w_log") + "[axis=@v]");
                }
            }
        s.put(3, 1, 1, "stripped_%w_log[axis=y]");
        s.put(3, 1, 2, "%w_button[face=floor,facing=@l]");
        s.put(4, 1, 1, "%w_slab");
        s.put(2, 2, 1, "%w_trapdoor[half=bottom,open=false]");
        s.put(2, 0, 1, "%w_button[face=floor,facing=@f]");
        // A trestle with a trunk on it, planks in a pile.
        s.put(7, 1, 1, "%d_fence");
        s.put(9, 1, 1, "%d_fence");
        for (int u = 6; u <= 10; u++)
            s.put(u, 1, 2, u == 6 ? "stripped_%w_log[axis=@u]" : "%w_log[axis=@u]");
        for (int u = 0; u <= 1; u++)
            for (int v = 3; v <= 5; v++)
                if (u == 0) {
                    s.put(u, v, 1, "%w_slab[type=double]");
                    s.put(u, v, 2, v == 4 ? "%d_slab" : "%w_slab");
                }
        hang(s, 5, 2, 5, 0);
        crate(s, 10, 4);
        bushes(s, 0, 7, 10, 7, 0, 1);
        yard(s, 1, 10, 0, 3, 90);
        yard(s, 2, 8, 4, 6, 100);
        green(s, 11, 8, 34);
    }

    static void charcoal(BuildSketch s) {
        for (int a = -4; a <= 4; a++)
            for (int b = -3; b <= 3; b++) {
                double q = Math.sqrt(a * a + b * b * 1.1) / 3.4;
                if (q > 1.02) continue;
                int top = (int) Math.round(4.1 * Math.sqrt(1 - Math.min(1, q * q * .93)));
                for (int h = 0; h <= top; h++)
                    s.put(4 + a, 5 + b, h,
                            q > .72 && h == 1 && (a + b & 1) == 0
                                    ? (Math.abs(a) > Math.abs(b) ? "%w_log[axis=@u]" : "%w_log[axis=@v]")
                                    : s.any("coarse_dirt", "coarse_dirt", "podzol", "rooted_dirt|podzol",
                                            "packed_mud|coarse_dirt"));
                if (q > .45 && q < .9 && s.chance(16)) s.grow(4 + a, 5 + b, top + 1, "brown_mushroom");
            }
        s.put(4, 5, 5, "campfire[lit=true,facing=@f]");
        s.put(3, 5, 5, "%d_trapdoor[open=true,half=bottom,facing=@l]");
        s.put(5, 5, 5, "%d_trapdoor[open=true,half=bottom,facing=@r]");
        ladder(s, 4, 1, 1, 2, 'f');
        s.put(4, 2, 1, "%w_log[axis=y]");
        s.put(4, 2, 2, "coarse_dirt");
        stack(s, 0, 2, 0, 1, 2, "%w_log", "%w_log", "%d_log");
        s.put(7, 1, 1, "coal_block");
        s.put(8, 1, 1, "%w_stairs[facing=@l]");
        s.put(8, 2, 1, "blackstone|coal_block");
        s.put(7, 2, 1, "blackstone_slab|%ms");
        s.put(6, 0, 1, "cauldron");
        s.put(8, 3, 1, "barrel[facing=up]");
        lampPost(s, 8, 0, 3, -1, 0);
        bushes(s, 0, 8, 8, 8, 0, 4);
        yard(s, 0, 8, 0, 4, 92);
        green(s, 9, 9, 30);
    }

    static void woodShelter(BuildSketch s) {
        for (int u : new int[]{0, 9}) {
            s.post(u, 2, 1, 3, "%d_log[axis=y]");
            s.post(u, 6, 1, 1, "%d_log[axis=y]");
            for (int v = 3; v <= 5; v++) {
                s.put(u, v, 1, "%w_log[axis=@v]");
                if (v < 5) s.put(u, v, 2, "%w_log[axis=@v]");
            }
        }
        for (int u = 1; u <= 8; u++) {
            s.put(u, 6, 1, "%w_log[axis=@u]");
            s.put(u, 2, 4, "stripped_%d_log[axis=@u]");
        }
        s.put(0, 2, 4, "stripped_%d_log[axis=@u]");
        s.put(9, 2, 4, "stripped_%d_log[axis=@u]");
        s.put(1, 2, 3, "%d_stairs[half=top,facing=@l]");
        s.put(8, 2, 3, "%d_stairs[half=top,facing=@r]");
        for (int u = 0; u <= 9; u++) {
            String st = u == 0 || u == 9 ? "%w_stairs" : "%d_stairs";
            for (int i = 0; i < 4; i++)
                s.put(u, 7 - i, 2 + i, st + "[facing=@f]");
            s.put(u, 3, 5, st + "[facing=@f]");
            s.put(u, 2, 5, u == 0 || u == 9 ? "%w_slab[type=top]" : "%d_slab[type=top]");
            s.put(u, 1, 5, u == 0 || u == 9 ? "%w_slab" : "%d_slab");
        }
        for (int u : new int[]{0, 9}) {
            s.put(u, 5, 3, "%w_planks");
            s.put(u, 4, 3, "%w_planks");
            s.put(u, 3, 3, "%w_planks");
            s.put(u, 3, 4, "%w_planks");
            s.put(u, 4, 4, "%w_planks");
        }
        for (int u = 1; u <= 8; u++)
            for (int v = 3; v <= 5; v++)
                s.put(u, v, 0, "%w_planks");
        stack(s, 6, 8, 4, 5, 2, "%w_log", "stripped_%w_log");
        bench(s, 2, 4, 5, 1, true);
        s.put(1, 4, 1, "barrel[facing=up]");
        s.put(2, 4, 1, "brown_carpet");
        s.put(3, 4, 1, "white_carpet");
        hang(s, 4, 2, 4, 0);
        fire(s, 4, 0, 1, true);
        s.put(3, 0, 1, "%ms");
        s.put(5, 0, 1, "%ms");
        s.put(1, 1, 1, "%w_log[axis=@v]");
        s.put(1, 0, 1, "%w_log[axis=@v]");
        s.put(7, 0, 1, "%w_log[axis=y]");
        s.put(8, 0, 1, "%w_stairs[facing=@l]");
        bushes(s, 9, 1, 0, 7, 9, 7);
        if (s.style() == RoadStyle.SNOWY) {
            for (int u = 0; u <= 9; u++)
                if (s.chance(60))
                    s.put(u, 1, 6, "snow[layers=" + (1 + s.roll(3)) + "]");
        }
        yard(s, 1, 8, 0, 2, 90);
        green(s, 10, 8, 30);
    }

    static void stall(BuildSketch s) {
        String[] a = CLOTH[s.roll(CLOTH.length)], b = WHITE;
        for (int u : new int[]{0, 7}) {
            s.post(u, 1, 1, 3, "stripped_%w_log[axis=y]");
            s.post(u, 5, 1, 3, "%w_log[axis=y]");
            for (int v = 2; v <= 4; v++)
                s.put(u, v, 1, v == 3 ? "%d_fence" : "%w_planks");
            s.put(u, 3, 2, "%d_fence");
        }
        for (int u = 0; u <= 7; u++) {
            s.put(u, 1, 4, "%d_log[axis=@u]");
            s.put(u, 5, 4, "%d_log[axis=@u]");
        }
        s.put(1, 1, 3, "%d_stairs[half=top,facing=@l]");
        s.put(6, 1, 3, "%d_stairs[half=top,facing=@r]");
        // The striped cloth, a gable along the road.
        for (int u = 0; u <= 7; u++) {
            String[] c = (u & 1) == 0 ? a : b;
            s.put(u, 0, 4, c[0] + "[facing=@k]");
            s.put(u, 1, 5, c[0] + "[facing=@k]");
            s.put(u, 2, 5, c[1] + "[type=top]");
            s.put(u, 2, 6, c[1] + "[type=bottom]");
            s.put(u, 3, 6, c[2]);
            s.put(u, 4, 6, c[1] + "[type=bottom]");
            s.put(u, 4, 5, c[1] + "[type=top]");
            s.put(u, 5, 5, c[0] + "[facing=@f]");
            s.put(u, 6, 4, c[0] + "[facing=@f]");
        }
        // Counter and shelves.
        String[] goods = {"melon", "pumpkin", "cake", "hay_block[axis=@v]", "potted_dandelion", "potted_red_tulip",
                "decorated_pot|flower_pot", "honeycomb_block|hay_block", "brown_mushroom_block|pumpkin"};
        for (int u = 1; u <= 5; u++) {
            s.put(u, 2, 1, (u & 1) == 1 ? "barrel[facing=up]" : "%w_planks");
            if ((u & 1) == 0) flap(s, u, 1, 1, "%d", 'f');
            if (s.chance(72)) s.put(u, 2, 2, s.any(goods));
        }
        for (int u = 1; u <= 6; u++) {
            s.put(u, 5, 1, "%d_planks");
            s.put(u, 5, 2, "%d_planks");
            s.put(u, 5, 3, "%d_trapdoor[half=top,open=true,facing=@f]");
            if (u != 3 && u != 4) {
                s.put(u, 4, 1, s.any("barrel[facing=@f]", "barrel[facing=up]", "composter"));
                s.put(u, 4, 2, s.any("%d_slab", "barrel[facing=@f]", "potted_fern", "melon"));
            }
        }
        for (int v = 2; v <= 4; v++)
            for (int u = 1; u <= 6; u++)
                s.put(u, v, 0, s.any("%w_planks", "%w_planks", "%d_planks"));
        hang(s, 2, 3, 6, 1);
        hang(s, 5, 3, 6, 1);
        s.put(6, 0, 1, "barrel[facing=up]");
        s.put(6, 0, 2, s.any("melon", "pumpkin", "potted_poppy"));
        s.put(7, 0, 1, "composter");
        s.put(0, 0, 1, "hay_block[axis=@u]");
        bushes(s, 0, 6, 7, 6);
        yard(s, 0, 7, 0, 2, 94);
        green(s, 8, 7, 34);
    }

    static void awning(BuildSketch s) {
        String[] a = CLOTH[s.roll(4)];
        for (int u = 1; u <= 8; u++) {
            int high = u == 1 || u == 8 ? 3 : 1 + s.roll(2);
            for (int h = 0; h <= high; h++)
                s.put(u, 6, h, s.any("%m", "%m", "%b", "%a"));
            s.put(u, 6, high + 1, s.any("%ms", "%mw", "%ms"));
        }
        for (int u : new int[]{1, 8}) {
            s.put(u, 5, 1, "%m");
            s.put(u, 5, 2, "%mt[facing=@k]");
            s.post(u, 1, 1, 3, "stripped_%w_log[axis=y]");
            s.put(u, 1, 0, "%m");
            s.put(u, 0, 1, "%mt[facing=@k]");
        }
        for (int u = 1; u <= 8; u++)
            s.put(u, 1, 4, "stripped_%w_log[axis=@u]");
        s.put(0, 1, 4, "stripped_%w_log[axis=@u]");
        s.put(9, 1, 4, "stripped_%w_log[axis=@u]");
        s.put(2, 1, 3, "%d_stairs[half=top,facing=@l]");
        s.put(7, 1, 3, "%d_stairs[half=top,facing=@r]");
        // The cloth sags in the middle and hangs over the front.
        for (int u = 0; u <= 9; u++) {
            String c = (u / 2 & 1) == 0 ? a[1] : WHITE[1];
            s.put(u, 0, 4, c + "[type=top]");
            s.put(u, 1, 5, c);
            s.put(u, 2, 4, c + "[type=top]");
            s.put(u, 3, 4, c);
            s.put(u, 4, 4, c);
            s.put(u, 5, 4, c + "[type=top]");
            s.put(u, 6, 5, c);
        }
        for (int u = 2; u <= 7; u++)
            for (int v = 2; v <= 5; v++) {
                s.put(u, v, 0, s.any("%b", "%a", "%b"));
                s.put(u, v, 1, (u == 2 || u == 7 || v == 2 || v == 5) ? a[3] + "_carpet"
                        : s.any("orange_carpet", "white_carpet", a[3] + "_carpet"));
            }
        s.put(4, 4, 1, "%d_trapdoor[half=top,open=false]");
        s.put(5, 4, 1, "%d_trapdoor[half=top,open=false]");
        s.put(4, 4, 2, "potted_cactus");
        s.put(3, 5, 1, a[2]);
        s.put(6, 5, 1, "white_wool");
        s.put(2, 4, 1, "orange_wool");
        s.put(2, 5, 2, "decorated_pot|flower_pot");
        s.put(2, 5, 1, "barrel[facing=up]");
        s.put(7, 5, 1, "decorated_pot|barrel[facing=up]");
        hang(s, 4, 3, 4, 0);
        fire(s, 3, 0, 1, true);
        s.put(5, 0, 1, "cauldron");
        s.put(9, 3, 1, "hay_block[axis=@v]");
        s.put(9, 4, 1, "hay_block[axis=@v]");
        s.put(9, 5, 1, "decorated_pot|barrel[facing=up]");
        bushes(s, 0, 3, 9, 7, 0, 6);
        yard(s, 0, 9, 0, 7, 60);
        green(s, 10, 8, 12);
    }

    static void cart(BuildSketch s) { Wagons.any(s); }

    static void pottery(BuildSketch s) {
        String mud = s.any("terracotta", "packed_mud|terracotta", "mud_bricks|brown_terracotta"),
                pot = "decorated_pot|flower_pot";
        for (int u = 0; u <= 2; u++)
            for (int v = 3; v <= 5; v++)
                for (int h = 0; h <= 3; h++) {
                    boolean corner = u != 1 && v != 4;
                    if (h == 3 && (corner || u != 1 && v != 4)) continue;
                    s.put(u, v, h, h == 0 ? "%m" : mud);
                }
        s.put(1, 3, 1, "campfire[lit=true,facing=@f]");
        s.put(1, 3, 2, "%mt[half=top,facing=@k]");
        s.put(1, 4, 4, "%mw");
        s.put(0, 3, 3, "%ms");
        s.put(2, 3, 3, "%ms");
        s.put(1, 3, 3, "%mt[facing=@k]");
        s.put(1, 5, 3, "%mt[facing=@f]");
        s.put(0, 4, 3, "%mt[facing=@r]");
        s.put(2, 4, 3, "%mt[facing=@l]");
        for (int u : new int[]{4, 8}) {
            s.post(u, 5, 1, 2, "%w_log[axis=y]");
            s.post(u, 2, 1, 3, "%d_fence");
        }
        for (int u = 5; u <= 7; u++) {
            s.put(u, 5, 1, "%w_planks");
            s.put(u, 5, 2, "%w_slab");
            s.put(u, 4, 1, s.any("barrel[facing=up]", pot, pot));
            s.put(u, 4, 2, s.chance(70) ? s.any(pot, "potted_cactus", "flower_pot") : "%w_slab");
            s.put(u, 5, 3, pot);
        }
        leanTo(s, 4, 8, 1, 6, 3, CLOTH[3][1], WHITE[1]);
        for (int u = 4; u <= 8; u++) {
            s.clear(u, 5, 3);
            s.put(u, 5, 3, (u & 1) == 0 ? CLOTH[3][1] + "[type=top]" : WHITE[1] + "[type=top]");
        }
        s.put(5, 2, 1, "stripped_%w_log[axis=y]");
        s.put(5, 2, 2, "%w_pressure_plate");
        s.put(6, 2, 1, "%w_stairs[facing=@r]");
        s.put(3, 1, 1, pot);
        s.put(3, 2, 1, "clay");
        s.put(0, 1, 1, mud);
        s.put(0, 2, 1, "%ms");
        s.put(1, 0, 1, pot);
        s.put(8, 0, 1, pot);
        s.put(7, 0, 1, "cauldron");
        hang(s, 6, 1, 5, 0);
        bushes(s, 0, 6, 8, 6);
        yard(s, 0, 8, 0, 6, 72);
        green(s, 9, 7, 20);
    }

    static void clayOven(BuildSketch s) {
        String mud = s.any("packed_mud|terracotta", "terracotta", "mud_bricks|terracotta");
        s.box(1, 5, 2, 6, 0, 0, "%m", "%b");
        s.box(1, 5, 2, 6, 1, 1, "%b", "%m");
        for (int k = 1; k <= 5; k++)
            s.put(k, 1, 1, k == 3 ? "%bs[type=top]" : "%bt[half=top,facing=@k]");
        for (int a = -2; a <= 2; a++)
            for (int b = -2; b <= 2; b++)
                for (int h = 0; h <= 3; h++) {
                    double q = Math.sqrt(a * a + b * b + h * h * .95);
                    if (q <= 2.85 && q > 1.3) s.put(3 + a, 4 + b, 2 + h, mud);
                }
        s.clear(3, 2, 2);
        s.clear(3, 2, 3);
        fire(s, 3, 3, 2, true);
        for (int u : new int[]{2, 4}) {
            s.clear(u, 2, 2);
            s.put(u, 2, 2, "%b");
            s.clear(u, 2, 3);
            s.put(u, 2, 3, "%bt[facing=" + (u < 3 ? "@r" : "@l") + "]");
        }
        s.put(3, 2, 3, "%b");
        s.put(3, 2, 4, "%bs");
        s.clear(3, 2, 3);
        s.put(3, 2, 3, "%b");
        s.clear(3, 3, 3);
        s.clear(3, 5, 5);
        s.put(3, 5, 5, "%b");
        s.put(3, 5, 6, "%bw");
        s.put(3, 5, 7, "%bw");
        s.put(3, 5, 8, "%bs");
        String[] c = CLOTH[s.roll(CLOTH.length)];
        for (int v = 1; v <= 5; v++)
            for (int u = 6; u <= 8; u++)
                s.put(u, v, 4, ((v & 1) == 0 ? c : WHITE)[1]);
        for (int v : new int[]{1, 5}) {
            s.post(8, v, 1, 3, "%d_fence");
            s.post(6, v, 2, 3, "%d_fence");
        }
        for (int v = 1; v <= 5; v++)
            s.put(8, v, 3, s.has(8, v, 3) ? "%d_fence" : ((v & 1) == 0 ? c : WHITE)[1] + "[type=top]");
        for (int v = 2; v <= 4; v++) {
            s.put(7, v, 1, "%w_planks");
            flap(s, 8, v, 1, "%d", 'r');
        }
        s.put(7, 2, 2, "cake");
        s.put(7, 3, 2, "decorated_pot|flower_pot");
        s.put(7, 4, 2, "%w_pressure_plate");
        s.put(6, 5, 1, "barrel[facing=up]");
        s.put(6, 1, 1, "barrel[facing=up]");
        hang(s, 7, 3, 4, 0);
        s.put(0, 3, 1, "composter");
        s.put(0, 4, 1, "decorated_pot|barrel[facing=up]");
        stack(s, 1, 4, 7, 7, 1, "%w_log", "stripped_%w_log");
        bushes(s, 0, 0, 7, 7);
        yard(s, 0, 8, 0, 7, 62);
        green(s, 9, 8, 30);
    }

    static void tent(BuildSketch s) {
        String[] band = CLOTH[s.roll(CLOTH.length)];
        roof(s, true, 0, 6, 3, 9, 1, WHITE[0], WHITE[1], band[0], band[1], null);
        for (int i = 0; i < 3; i++) {
            s.clear(i, 6, 1 + i);
            s.clear(6 - i, 6, 1 + i);
            s.put(i, 6, 1 + i, band[0] + "[facing=@r]");
            s.put(6 - i, 6, 1 + i, band[0] + "[facing=@l]");
        }
        s.clear(3, 6, 4);
        s.put(3, 6, 4, band[1]);
        for (int i = 0; i < 3; i++)
            for (int u = 1 + i; u <= 5 - i; u++)
                s.put(u, 8, 1 + i, WHITE[2]);
        s.clear(3, 3, 3);
        s.clear(3, 4, 3);
        hang(s, 3, 4, 4, 0);
        for (int u = 2; u <= 4; u++)
            for (int v = 2; v <= 7; v++)
                s.put(u, v, 1, u == 3 ? band[3] + "_carpet" : "white_carpet");
        s.clear(2, 7, 1);
        s.clear(2, 6, 1);
        s.put(2, 7, 1, "red_bed[facing=@f,part=foot]");
        s.put(2, 6, 1, "red_bed[facing=@f,part=head]");
        s.clear(4, 7, 1);
        s.put(4, 7, 1, "barrel[facing=@f]");
        s.clear(4, 6, 1);
        s.put(4, 6, 1, "decorated_pot|flower_pot");
        for (int u : new int[]{0, 6}) {
            s.post(u, 2, 1, 2, "%d_fence");
            s.put(u, 2, 3, band[3] + "_carpet");
        }
        fire(s, 8, 3, 1, true);
        for (int u : new int[]{7, 9}) {
            s.post(u, 3, 1, 3, "%w_fence");
        }
        for (int u = 7; u <= 9; u++)
            s.put(u, 3, 4, "%w_slab");
        s.put(8, 3, 3, "cauldron");
        for (int[] c : new int[][]{{8, 4}, {8, 2}})
            s.put(c[0], c[1], 0, "%m");
        s.put(7, 6, 1, "stripped_%w_log[axis=@u]");
        s.put(8, 6, 1, "stripped_%w_log[axis=@u]");
        s.put(10, 4, 1, "%w_stairs[facing=@r]");
        s.put(10, 5, 1, "%w_stairs[facing=@r]");
        s.put(9, 0, 1, "barrel[facing=up]");
        s.put(10, 0, 1, "hay_block[axis=@u]");
        s.put(10, 1, 1, "hay_block[axis=@v]");
        s.put(10, 0, 2, "%w_slab");
        s.put(9, 8, 1, "decorated_pot|barrel[facing=up]");
        s.put(8, 8, 1, "barrel[facing=@f]");
        s.put(8, 8, 2, "%w_slab");
        bushes(s, 10, 8, 7, 0);
        yard(s, 0, 10, 0, 7, 74);
        green(s, 11, 10, 30);
    }

    static void sled(BuildSketch s) {
        for (int v : new int[]{1, 4}) {
            for (int u = 0; u <= 6; u++)
                s.put(u, v, 1, "%d_slab");
            s.put(7, v, 1, "%d_stairs[facing=@r]");
            s.put(8, v, 2, "%d_stairs[facing=@l,half=bottom]");
            s.put(8, v, 1, "%d_stairs[half=top,facing=@l]");
        }
        for (int u = 0; u <= 6; u++)
            for (int v = 2; v <= 3; v++)
                s.put(u, v, 1, "%w_slab[type=top]");
        for (int u = 1; u <= 6; u++) {
            s.put(u, 1, 2, "%w_trapdoor[half=bottom,open=true,facing=@k]");
            s.put(u, 4, 2, "%w_trapdoor[half=bottom,open=true,facing=@f]");
        }
        for (int v = 2; v <= 3; v++) {
            s.put(0, v, 2, "%w_stairs[facing=@l]");
            s.put(1, v, 2, "red_wool");
            s.put(1, v, 3, "white_carpet");
            s.put(7, v, 2, "%d_trapdoor[half=bottom,open=true,facing=@r]");
            s.put(8, v, 2, "%d_fence");
        }
        if (s.chance(50)) {
            s.put(2, 2, 2, "barrel[facing=up]");
            s.put(2, 3, 2, "hay_block[axis=@v]");
            s.put(3, 3, 2, "%w_log[axis=@u]");
            s.put(4, 3, 2, "%w_log[axis=@u]");
            for (int u = 4; u <= 6; u++) {
                s.put(u, 2, 2, "spruce_leaves");
                s.put(u, 3, u < 6 ? 3 : 2, "spruce_leaves");
                if (u < 6) s.put(u, 2, 3, "spruce_leaves");
            }
            s.put(3, 2, 2, "%w_log[axis=@u]");
            s.put(4, 2, 4, "snow[layers=2]");
        } else {
            for (int u = 2; u <= 5; u++)
                for (int v = 2; v <= 3; v++) {
                    s.put(u, v, 2, u == 3 ? "red_wool"
                            : s.any("barrel[facing=up]", "brown_wool", "%w_planks", "barrel[facing=@f]"));
                    if (u < 5 && s.chance(70))
                        s.put(u, v, 3, s.any("barrel[facing=up]", "hay_block[axis=@u]", "brown_wool"));
                }
            s.put(6, 2, 2, "barrel[facing=@r]");
        }
        light(s, 6, 3, 2 + (s.has(6, 3, 2) ? 1 : 0), false);
        lampPost(s, 0, 0, 3, 1, 0);
        s.put(0, 5, 1, "%w_log[axis=@u]");
        s.put(1, 5, 1, "%w_log[axis=@u]");
        s.put(1, 5, 2, "snow[layers=2]");
        s.put(7, 5, 1, "spruce_leaves");
        s.put(7, 5, 2, "snow[layers=2]");
        s.put(8, 5, 1, "snow[layers=4]");
        s.put(6, 5, 1, "snow[layers=3]");
        for (int i = 0; i < 16; i++) {
            int u = s.roll(9), v = s.roll(6);
            if (!s.has(u, v, 1) && !s.has(u, v, 0)) s.put(u, v, 1, "snow[layers=" + (1 + s.roll(2)) + "]");
        }
    }

    /** Switch between wall, hedge and fence every two or three blocks. */
    private static void edging(BuildSketch s, int u0, int v0, int u1, int v1) {
        int n = Math.max(u1 - u0, v1 - v0), kind = s.roll(3), left = 2 + s.roll(2);
        for (int i = 0; i <= n; i++) {
            int u = u1 > u0 ? u0 + i : u0, v = v1 > v0 ? v0 + i : v0;
            if (left-- <= 0) {
                kind = (kind + 1 + s.roll(2)) % 3;
                left = 1 + s.roll(3);
            }
            if (s.has(u, v, 1)) continue;
            if (kind == 0) {
                s.put(u, v, 1, s.any("%mw", "%mw", "%m"));
                if (s.chance(25)) s.grow(u, v, 2, "moss_carpet");
            } else if (kind == 1) {
                s.grow(u, v, 1, s.leaf());
                if (s.chance(35)) s.grow(u, v, 2, s.leaf());
            } else
                s.put(u, v, 1, "%w_fence");
        }
    }

    static void field(BuildSketch s) {
        String[] crops = {"wheat[age=7]", "carrots[age=7]", "wheat[age=6]", "potatoes[age=7]", "beetroots[age=3]"};
        int first = s.roll(5);
        for (int u = 1; u <= 10; u++)
            for (int v = 1; v <= 9; v++) {
                if (u == 5 || u == 6) {
                    s.put(u, v, 0,
                            s.any("dirt_path|grass_path", "dirt_path|grass_path", "coarse_dirt", "%m", "gravel"));
                    continue;
                }
                if (v == 5) {
                    boolean open = u == 2 || u == 3 || u == 8 || u == 9;
                    s.put(u, v, 0, open ? "water" : "stripped_%w_log[axis=@u]");
                    s.put(u, v, -1, "dirt");
                    if (open && s.chance(30)) s.grow(u, v, 1, "lily_pad");
                    continue;
                }
                s.put(u, v, 0, "farmland[moisture=7]");
                if (!s.chance(6)) s.grow(u, v, 1, crops[(first + (u > 6 ? 2 : 0) + (v > 5 ? 1 : 0)) % 5]);
            }
        for (int[] c : new int[][]{{0, 0}, {11, 0}, {0, 10}, {11, 10}}) {
            s.post(c[0], c[1], 1, 2, "%w_log[axis=y]");
            s.put(c[0], c[1], 3, "%d_slab");
        }
        // A gate with a beam and a lamp.
        for (int u : new int[]{4, 7}) {
            s.post(u, 0, 1, 3, "%w_log[axis=y]");
            s.put(u, 0, 0, "%m");
        }
        for (int u = 3; u <= 8; u++) {
            s.put(u, 0, 4, "stripped_%w_log[axis=@u]");
            s.put(u, 0, 5, "%d_slab");
        }
        s.put(5, 0, 3, "%d_stairs[half=top,facing=@l]");
        s.put(6, 0, 3, "%d_stairs[half=top,facing=@r]");
        s.put(5, 0, 0, "dirt_path|grass_path");
        s.put(6, 0, 0, "coarse_dirt");
        hang(s, 3, 0, 4, 0);
        hang(s, 8, 0, 4, 0);
        edging(s, 1, 0, 3, 0);
        edging(s, 8, 0, 10, 0);
        edging(s, 1, 10, 10, 10);
        edging(s, 0, 1, 0, 9);
        edging(s, 11, 1, 11, 9);
        s.clear(3, 3, 1);
        scarecrow(s, 3, 3);
        s.put(6, 9, 1, "composter");
        s.put(5, 9, 1, "barrel[facing=up]");
        s.put(5, 8, 1, "hay_block[axis=@u]");
        s.put(5, 9, 2, "potted_dandelion");
    }

    private static void beds(BuildSketch s, int u0, int u1, int[] rows, String stem, String fruit, int share) {
        for (int v : rows) {
            for (int u = u0; u <= u1; u++) {
                s.put(u, v, 0, "farmland[moisture=7]");
                s.grow(u, v, 1, stem + "[age=" + (4 + s.roll(4)) + "]");
                s.put(u, v + 1, 0, s.any("coarse_dirt", "dirt", "podzol"));
                if (s.chance(share))
                    s.put(u, v + 1, 1, fruit);
                else if (s.chance(40)) s.grow(u, v + 1, 1, s.leaf());
            }
            for (int k : new int[]{u0 - 1, u1 + 1}) {
                s.put(k, v, 0, "stripped_%w_log[axis=@v]");
                s.put(k, v + 1, 0, "stripped_%w_log[axis=@v]");
            }
        }
        int m = (u0 + u1) / 2;
        s.clear(m, rows[0], 1);
        s.put(m, rows[0], 0, "water");
        s.put(m, rows[0], -1, "dirt");
        s.clear(m, rows[1], 1);
        s.put(m, rows[1], 0, "water");
        s.put(m, rows[1], -1, "dirt");
    }

    static void pumpkins(BuildSketch s) {
        beds(s, 2, 8, new int[]{2, 5}, "pumpkin_stem", "pumpkin", 46);
        for (int u = 2; u <= 8; u++)
            s.put(u, 4, 0, s.any("dirt_path|grass_path", "coarse_dirt"));
        s.clear(8, 4, 1);
        scarecrow(s, 7, 4);
        // Roadside pumpkin display.
        s.put(1, 0, 1, "pumpkin");
        s.put(2, 0, 1, "pumpkin");
        s.put(1, 1, 1, "hay_block[axis=@u]");
        s.put(1, 1, 2, "pumpkin");
        s.put(1, 0, 2, "carved_pumpkin[facing=@f]");
        s.put(3, 0, 1, "hay_block[axis=@v]");
        light(s, 3, 0, 2, false);
        s.put(9, 1, 1, "composter");
        s.put(9, 0, 1, "barrel[facing=up]");
        s.put(9, 0, 2, "pumpkin");
        edging(s, 0, 2, 0, 7);
        edging(s, 10, 1, 10, 7);
        edging(s, 0, 8, 10, 8);
        s.post(0, 8, 1, 2, "%w_log[axis=y]");
        s.post(10, 8, 1, 2, "%w_log[axis=y]");
        yard(s, 1, 9, 0, 1, 88);
        green(s, 11, 9, 30);
    }

    static void melons(BuildSketch s) {
        beds(s, 2, 7, new int[]{2, 5}, "melon_stem", "melon", 44);
        // Trellis along the back.
        for (int u : new int[]{0, 3, 6, 9}) {
            s.post(u, 8, 1, 3, "%d_fence");
        }
        for (int u = 0; u <= 9; u++) {
            s.put(u, 8, 3, "%d_fence");
            s.put(u, 8, 1, "%d_fence");
            if (s.chance(70)) s.grow(u, 8, 2, "jungle_leaves");
            if (s.chance(60)) s.grow(u, 8, 4, "jungle_leaves");
            if (s.chance(50)) s.grow(u, 7, 3, "vine[@k=true]");
        }
        s.put(3, 8, 2, "melon");
        s.put(7, 8, 2, "melon");
        s.put(0, 1, 1, "melon");
        s.put(0, 0, 1, "barrel[facing=up]");
        s.put(0, 0, 2, "melon");
        s.put(1, 0, 1, "composter");
        s.put(9, 1, 1, "decorated_pot|barrel[facing=up]");
        lampPost(s, 8, 0, 3, -1, 0);
        for (int u = 2; u <= 7; u++)
            s.put(u, 4, 0, s.any("podzol", "coarse_dirt", "%m"));
        bushes(s, 9, 4, 0, 4, 9, 6);
        yard(s, 1, 8, 0, 1, 86);
        green(s, 10, 9, 44);
    }

    static void orchard(BuildSketch s) {
        int[][] trees = {{2, 3}, {8, 2}, {3, 8}, {9, 8}};
        for (int[] t : trees) {
            int high = (t[0] + t[1]) % 2 == 0 ? 4 : 3;
            s.post(t[0], t[1], 1, high + 1, "%w_log[axis=y]");
            s.put(t[0] + 1, t[1], 1, "%w_slab");
            s.put(t[0] + 1, t[1], high, "%w_log[axis=@u]");
            s.put(t[0], t[1], 0, "coarse_dirt");
            s.crown(t[0], t[1], high + 2, 2.0, 1.8, "%w_leaves", "%w_leaves", "%w_leaves",
                    "flowering_azalea_leaves|%w_leaves", "azalea_leaves|%w_leaves");
        }
        // Picking time: a ladder in a tree, full baskets, a barrow.
        ladder(s, 8, 1, 1, 3, 'f');
        for (int[] c : new int[][]{{5, 2}, {6, 2}, {5, 5}}) {
            s.put(c[0], c[1], 1, "composter[level=7]");
        }
        s.put(6, 2, 2, "%w_pressure_plate");
        s.put(6, 5, 1, "barrel[facing=up]");
        s.put(6, 6, 1, "barrel[facing=@l]");
        s.put(5, 6, 1, "hay_block[axis=@u]");
        for (int v = 0; v <= 9; v++)
            for (int u = 5; u <= 6; u++)
                if (!s.has(u, v, 1))
                    s.put(u, v, 0, s.any("dirt_path|grass_path", "dirt_path|grass_path", "coarse_dirt", "%m"));
        for (int u : new int[]{4, 7}) {
            s.post(u, 0, 1, 2, "%w_log[axis=y]");
            light(s, u, 0, 3, false);
        }
        edging(s, 0, 0, 3, 0);
        edging(s, 8, 0, 11, 0);
        edging(s, 0, 10, 11, 10);
        edging(s, 0, 1, 0, 9);
        edging(s, 11, 1, 11, 9);
        s.put(1, 6, 1, "bee_nest[facing=@r]");
        green(s, 12, 11, 30);
    }

    static void beehives(BuildSketch s) {
        for (int u : new int[]{1, 8}) {
            s.put(u, 5, 0, "%m");
            s.post(u, 5, 1, 3, "%w_log[axis=y]");
            s.post(u, 3, 1, 2, "%d_fence");
            s.put(u, 4, 3, "%d_stairs[half=top,facing=@k]");
        }
        for (int u = 2; u <= 7; u++) {
            s.put(u, 5, 1, "%d_planks");
            s.put(u, 4, 1, "%w_slab[type=top]");
            s.put(u, 5, 2, (u & 1) == 0 ? s.any("beehive[facing=@f]", "beehive[facing=@f]", "bee_nest[facing=@f]")
                    : "%w_planks");
            s.put(u, 5, 3, "stripped_%w_log[axis=@u]");
            if ((u & 1) == 1) s.put(u, 4, 2, s.any("potted_dandelion", "potted_allium", "potted_cornflower"));
        }
        roof(s, false, 3, 6, 0, 9, 3, "%d_stairs", "%d_slab", "%w_stairs", "%w_slab", null);
        for (int u = 1; u <= 8; u++) {
            if (!s.has(u, 4, 3)) s.put(u, 4, 3, "%d_slab[type=top]");
        }
        for (int side = 0; side < 2; side++) {
            int a = side == 0 ? 1 : 6;
            for (int u = a; u <= a + 2; u++) {
                for (int v = 1; v <= 2; v++) {
                    s.put(u, v, 0, "grass_block");
                    s.grow(u, v, 1, s.any("cornflower", "allium", "oxeye_daisy", "poppy", "orange_tulip", "dandelion"));
                }
                s.put(u, 0, 1, "%w_trapdoor[half=bottom,open=true,facing=@f]");
            }
            for (int v = 1; v <= 2; v++) {
                s.put(a - 1, v, 1, "%w_trapdoor[half=bottom,open=true,facing=@l]");
                s.put(a + 3, v, 1, "%w_trapdoor[half=bottom,open=true,facing=@r]");
            }
        }
        for (int v = 0; v <= 3; v++)
            s.put(5, v, 0, s.any("dirt_path|grass_path", "%m"));
        s.put(4, 3, 0, "%m");
        s.put(9, 4, 1, "barrel[facing=up]");
        s.put(9, 5, 1, "honeycomb_block|hay_block");
        s.put(0, 5, 1, "%w_log[axis=y]");
        s.put(0, 5, 2, "bee_nest[facing=@f]");
        light(s, 0, 5, 3, false);
        bushes(s, 0, 6, 9, 6, 5, 6);
        green(s, 10, 7, 52);
    }

    static void pergola(BuildSketch s) {
        for (int u : new int[]{1, 8})
            for (int v : new int[]{1, 5}) {
                s.put(u, v, 1, "%b");
                s.put(u, v, 0, "%m");
                s.post(u, v, 2, 3, "stripped_%w_log[axis=y]");
            }
        for (int u = 0; u <= 9; u++)
            for (int v : new int[]{1, 5})
                s.put(u, v, 4, "%w_log[axis=@u]");
        for (int v : new int[]{1, 5}) {
            s.put(2, v, 3, "%d_stairs[half=top,facing=@l]");
            s.put(7, v, 3, "%d_stairs[half=top,facing=@r]");
        }
        for (int u = 0; u <= 9; u++)
            for (int v = 0; v <= 6; v++) {
                if (u % 3 == 0)
                    s.put(u, v, 5, "%d_slab");
                else if (v > 0 && v < 6 && s.chance(74))
                    s.grow(u, v, 5, s.any("flowering_azalea_leaves|%w_leaves", "%w_leaves", "azalea_leaves|%w_leaves"));
            }
        for (int u = 0; u <= 9; u++)
            for (int v : new int[]{0, 6}) {
                if (s.chance(46)) s.grow(u, v, 4, s.any("%w_leaves", "flowering_azalea_leaves|%w_leaves"));
                if (s.chance(30)) {
                    s.grow(u, v, 4, "%w_leaves");
                    s.grow(u, v, 3, v == 0 ? "vine[@k=true]" : "vine[@f=true]");
                }
            }
        for (int u = 1; u <= 8; u++)
            for (int v = 2; v <= 4; v++)
                s.put(u, v, 0, (u + v) % 2 == 0 ? s.any("%b", "%m") : s.any("gravel", "%a", "dirt_path|grass_path"));
        for (int v = 0; v <= 1; v++)
            for (int u = 4; u <= 5; u++)
                s.put(u, v, 0, s.any("%m", "gravel"));
        bench(s, 3, 6, 4, 1, true);
        s.put(4, 3, 1, "%d_trapdoor[half=top,open=false]");
        s.put(4, 3, 2, "potted_allium");
        s.put(8, 3, 1, "barrel[facing=up]");
        s.put(8, 3, 2, "potted_fern");
        hang(s, 2, 3, 6, 1);
        hang(s, 7, 3, 6, 1);
        s.put(2, 3, 5, "%w_planks");
        s.put(7, 3, 5, "%w_planks");
        s.clear(2, 3, 4);
        s.clear(7, 3, 4);
        hang(s, 2, 3, 5, 0);
        hang(s, 7, 3, 5, 0);
        for (int u : new int[]{2, 3, 6, 7})
            s.grow(u, 1, 1, s.any("rose_bush|poppy", "allium", "oxeye_daisy", "orange_tulip"));
        bushes(s, 0, 3, 9, 2, 0, 6, 9, 6);
        green(s, 10, 7, 48);
    }

    static void kraal(BuildSketch s) {
        for (int u = 0; u <= 11; u++)
            for (int v = 0; v <= 10; v++) {
                double q = Math.pow(Math.abs(u - 5.5) / 5.6, 4) + Math.pow(Math.abs(v - 5) / 5.1, 4);
                if (q > 1.04) continue;
                boolean rim = Math.pow(Math.abs(u - 5.5) / 4.7, 4) + Math.pow(Math.abs(v - 5) / 4.2, 4) > 1;
                if (!rim) {
                    if (s.chance(42)) s.put(u, v, 0, s.any("coarse_dirt", "coarse_dirt", "packed_mud|coarse_dirt"));
                    continue;
                }
                int pick = s.roll(10);
                if (pick < 5)
                    s.put(u, v, 1, "%w_fence");
                else if (pick < 7) {
                    s.put(u, v, 1, "%w_log[axis=y]");
                    if (s.chance(50)) s.put(u, v, 2, "%w_slab");
                } else {
                    s.put(u, v, 1, "%w_fence");
                    s.grow(u, v, 2, s.leaf());
                }
            }
        for (int u : new int[]{4, 7}) {
            s.post(u, 0, 1, 3, "%w_log[axis=y]");
            s.put(u, 0, 0, "%m");
        }
        for (int u = 5; u <= 6; u++) {
            s.clear(u, 0, 2);
            s.put(u, 0, 1, "%w_fence_gate[facing=@f]");
            s.put(u, 0, 0, "coarse_dirt");
        }
        for (int u = 3; u <= 8; u++)
            s.put(u, 0, 4, "stripped_%w_log[axis=@u]");
        hang(s, 5, 0, 4, 0);
        for (int u = 4; u <= 7; u++)
            s.put(u, 0, 5, "%d_slab");
        s.put(3, 0, 5, "%d_stairs[facing=@l]");
        s.put(8, 0, 5, "%d_stairs[facing=@r]");
        for (int u : new int[]{2, 7}) {
            s.post(u, 6, 1, 3, "%d_log[axis=y]");
            s.post(u, 8, 1, 2, "%d_log[axis=y]");
        }
        for (int u = 2; u <= 7; u++) {
            s.put(u, 6, 4, "stripped_%d_log[axis=@u]");
            s.put(u, 8, 1, "%w_planks");
        }
        leanTo(s, 1, 8, 5, 9, 3, "bamboo_mosaic_slab|%w_slab");
        for (int u = 2; u <= 7; u++)
            if (s.chance(45)) s.put(u, 5, 6, "hay_block[axis=@u]");
        for (int u = 2; u <= 7; u++)
            if (s.has(u, 5, 6)) {
                s.clear(u, 5, 6);
                s.put(u, 6, 5, "hay_block[axis=@u]");
            }
        s.put(3, 7, 1, "cauldron");
        s.put(4, 7, 1, "cauldron");
        s.put(5, 7, 1, "hay_block[axis=@v]");
        s.put(6, 7, 1, "hay_block[axis=@u]");
        s.put(6, 7, 2, "hay_block[axis=@v]");
        s.put(9, 3, 1, "hay_block[axis=@v]");
        s.put(9, 4, 1, "composter");
        s.put(2, 3, 1, "%w_log[axis=@u]");
        s.put(3, 3, 1, "%w_log[axis=@u]");
        green(s, 12, 11, 18);
    }

    static void oasis(BuildSketch s) {
        for (int u = 0; u <= 12; u++)
            for (int v = 0; v <= 11; v++) {
                double q = Math.sqrt((u - 6) * (u - 6) / 13.0 + (v - 5.5) * (v - 5.5) / 8.5)
                        + Math.sin(u * 1.7 + v * .9) * .07 + (s.roll(16) - 8) / 100.0;
                if (q < 1) {
                    s.put(u, v, 0, "water");
                    s.put(u, v, -1, q < .6 ? "clay" : s.any("sand", "sandstone"));
                    if (q > .6 && s.chance(16)) s.grow(u, v, 1, "lily_pad");
                } else if (q < 1.42) {
                    s.put(u, v, 0, s.any("grass_block", "grass_block", "grass_block", "coarse_dirt",
                            "moss_block|grass_block"));
                    s.grow(u, v, 1, s.any(TURF, "fern", TURF, "blue_orchid", "moss_carpet", TURF));
                } else if (q < 1.7 && s.chance(60)) {
                    s.put(u, v, 0, s.any("coarse_dirt", "sandstone", "packed_mud|sandstone", "grass_block"));
                    s.grow(u, v, 1, s.any("dead_bush", "short_dry_grass|dead_bush"));
                }
            }
        for (int[] c : new int[][]{{3, 3}, {10, 8}, {9, 2}}) {
            s.put(c[0], c[1], 0, "grass_block");
            s.put(c[0], c[1], -1, "dirt");
            s.clear(c[0], c[1], 1);
        }
        palm(s, 3, 3, 6 + s.roll(2), "jungle_log", "jungle_leaves");
        palm(s, 9, 8, 5 + s.roll(2), "jungle_log", "jungle_leaves");
        palm(s, 9, 2, 4, "jungle_log", "jungle_leaves");
        for (int[] c : new int[][]{{1, 6}, {2, 8}, {11, 5}, {6, 10}, {11, 7}})
            bush2(s, c[0], c[1]);
        rock(s, 2, 9, 1.2, 1, new String[]{"%m", "%a"}, "%ms", null, null);
        // Landing.
        for (int v = 0; v <= 3; v++)
            for (int u = 5; u <= 6; u++) {
                s.clear(u, v, 1);
                if (v > 0) s.put(u, v, 1, "%w_slab");
            }
        s.put(4, 3, 1, "%w_fence");
        light(s, 4, 3, 2, false);
        s.put(7, 0, 1, "decorated_pot|barrel[facing=up]");
        s.put(5, 0, 0, "%a");
        s.put(6, 0, 0, "%b");
    }

    private static void bush2(BuildSketch s, int u, int v) {
        s.clear(u, v, 1);
        s.grow(u, v, 1, s.any("azalea_leaves|jungle_leaves", "flowering_azalea_leaves|jungle_leaves", "jungle_leaves"));
        if (s.chance(50)) s.grow(u + 1, v, 1, "jungle_leaves");
        if (s.chance(40)) s.grow(u, v, 2, "jungle_leaves");
    }

    static void reedBed(BuildSketch s) {
        for (int u = 0; u <= 9; u++)
            for (int v = 0; v <= 8; v++) {
                double q = Math.sqrt((u - 4.8) * (u - 4.8) / 19.0 + (v - 5) * (v - 5) / 13.0)
                        + Math.sin(u * 1.3 + v) * .06;
                if (q < 1) {
                    s.put(u, v, 0, "water");
                    s.put(u, v, -1, "mud|clay");
                    if (s.chance(18)) s.grow(u, v, 1, "lily_pad");
                } else if (q < 1.35) {
                    s.put(u, v, 0, s.any("mud|coarse_dirt", "grass_block", "podzol", "moss_block|podzol"));
                    if (s.chance(58))
                        s.tall(u, v, 1, s.any("tall_grass", "large_fern"));
                    else if (s.chance(50)) s.grow(u, v, 1, s.any("fern", "blue_orchid", "firefly_bush|fern"));
                }
            }
        for (int v = 0; v <= 7; v++)
            for (int u = 2; u <= 3; u++) {
                for (int h = 1; h <= 3; h++)
                    s.clear(u, v, h);
                s.put(u, v, 1, v % 3 == 2 ? "%d_slab" : "%w_slab");
            }
        for (int v = 4; v <= 7; v++)
            for (int u = 1; u <= 4; u++) {
                for (int h = 1; h <= 3; h++)
                    s.clear(u, v, h);
                s.put(u, v, 1, u == 1 || u == 4 ? "%d_slab" : "%w_slab");
            }
        for (int u : new int[]{1, 4})
            for (int v : new int[]{4, 7}) {
                s.clear(u, v, 1);
                s.clear(u, v, 0);
                s.post(u, v, -1, 3, "%d_log[axis=y]");
            }
        for (int u : new int[]{1, 4}) {
            s.put(u, 5, 2, "%d_fence");
            s.put(u, 6, 2, "%d_fence");
            s.clear(u, 5, 1);
            s.clear(u, 6, 1);
            s.put(u, 5, 1, "%d_planks");
            s.put(u, 6, 1, "%d_planks");
        }
        roof(s, false, 3, 8, 0, 5, 4, "%w_stairs", "%w_slab", "%d_stairs", "%d_slab", null);
        s.put(2, 7, 2, "barrel[facing=up]");
        s.put(3, 7, 2, "%w_stairs[facing=@k]");
        hang(s, 2, 4, 4, 0);
        s.put(2, 4, 4, "stripped_%d_log[axis=@u]");
        s.put(3, 4, 4, "stripped_%d_log[axis=@u]");
        s.put(1, 4, 4, "stripped_%d_log[axis=@u]");
        s.put(4, 4, 4, "stripped_%d_log[axis=@u]");
        s.put(2, 7, 4, "stripped_%d_log[axis=@u]");
        s.put(3, 7, 4, "stripped_%d_log[axis=@u]");
        for (int u = 1; u <= 4; u++)
            if (s.chance(45)) s.grow(u, 4, 6, "moss_carpet");
        s.clear(1, 1, 1);
        s.put(1, 1, 0, "%d_log[axis=y]");
        s.put(1, 1, 1, "%d_fence");
        s.put(1, 1, 2, "%d_fence");
        light(s, 1, 1, 3, false);
        for (int v = 2; v <= 5; v++)
            for (int u = 6; u <= 8; u++)
                for (int h = 1; h <= 2; h++)
                    s.clear(u, v, h);
        for (int v = 3; v <= 5; v++) {
            s.put(7, v, 1, v == 4 ? "%w_stairs[facing=@k]" : "%w_slab");
            s.put(6, v, 1, "%d_trapdoor[half=bottom,open=true,facing=@l]");
            s.put(8, v, 1, "%d_trapdoor[half=bottom,open=true,facing=@r]");
        }
        s.put(7, 2, 1, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(7, 6, 1, "%d_trapdoor[half=bottom,open=true,facing=@k]");
        s.put(5, 0, 1, "hay_block[axis=@u]");
        s.put(6, 0, 1, "hay_block[axis=@u]");
        s.put(5, 0, 2, "hay_block[axis=@v]");
        s.put(8, 8, 1, "%d_log[axis=@u]");
        s.put(9, 8, 1, "%d_log[axis=@u]");
        s.grow(8, 8, 2, "brown_mushroom");
        green(s, 10, 9, 40);
    }

    static void peat(BuildSketch s) {
        for (int u = 1; u <= 8; u++) {
            for (int v = 5; v <= 7; v++) {
                boolean wet = v == 6 && u > 1 && u < 8;
                s.put(u, v, 0, wet ? "water" : s.any("mud|coarse_dirt", "podzol", "coarse_dirt"));
                s.put(u, v, -1, "mud|dirt");
            }
            if (s.chance(80)) {
                s.put(u, 7, 1, s.any("podzol", "coarse_dirt", "mud|coarse_dirt"));
                if (s.chance(45)) s.put(u, 7, 2, "grass_block");
            }
        }
        for (int stack = 0; stack < 2; stack++)
            for (int h = 1; h <= 3; h++)
                for (int i = 0; i < 3; i++)
                    for (int j = 0; j < 2; j++)
                        if ((i + j + h) % 2 == 0 || h == 1) {
                            int u = 1 + stack * 5 + i;
                            s.put(u, 2 + j, h, h == 3 ? "%ms" : s.any("podzol", "coarse_dirt", "brown_terracotta"));
                        }
        for (int k = 0; k < 2; k++) {
            int a = k * 5;
            s.post(a, 3, 1, 3, "%d_fence");
            s.post(a + 4, 3, 1, 3, "%d_fence");
            for (int u = a; u <= a + 4; u++) {
                s.put(u, 2, 4, "%d_slab");
                s.put(u, 3, 4, "%d_slab[type=top]");
                s.put(u, 4, 4, "%d_slab");
            }
        }
        s.put(4, 1, 1, "%w_fence");
        s.put(4, 1, 2, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(9, 1, 1, "barrel[facing=up]");
        s.put(8, 1, 1, "composter[level=5]");
        s.put(0, 1, 1, "%w_log[axis=@u]");
        hang(s, 2, 2, 4, 0);
        for (int u = 4; u <= 5; u++)
            s.put(u, 5, 1, "%w_slab");
        bushes(s, 0, 6, 9, 7, 0, 8, 9, 5);
        yard(s, 0, 9, 0, 4, 82);
        green(s, 10, 9, 40);
    }

    static void mine(BuildSketch s) {
        String[] earth = {"terracotta", "orange_terracotta", "red_sandstone", "terracotta", "brown_terracotta"};
        for (int u = 0; u <= 10; u++)
            for (int v = 2; v <= 9; v++) {
                double q = Math.sqrt((u - 5) * (u - 5) / 27.0 + (v - 7) * (v - 7) / 27.0)
                        + Math.sin(u * 2.1 + v * 1.3) * .07 + (s.roll(14) - 7) / 100.0;
                int top = (int) Math.round(7.2 * (1.13 - q));
                for (int h = 0; h <= top; h++)
                    s.put(u, v, h, h == 4 ? "white_terracotta" : h == 5 ? "yellow_terracotta" : s.any(earth));
                if (top >= 1 && top < 7 && s.chance(20))
                    s.put(u, v, top + 1,
                            s.any("red_sandstone_slab", "red_sandstone_stairs[facing=" + (u < 5 ? "@r" : "@l") + "]"));
                else if (top >= 1 && s.chance(16)) s.grow(u, v, top + 1, s.leaf());
            }
        // The gallery, propped, with rails, and a heavy portal.
        for (int v = 1; v <= 8; v++)
            for (int u = 4; u <= 6; u++) {
                for (int h = 1; h <= 3; h++)
                    s.clear(u, v, h);
                s.put(u, v, 0, u == 5 ? "gravel" : s.any("coarse_dirt", "gravel", "%w_planks"));
                if (v > 2 && !s.has(u, v, 4)) s.put(u, v, 4, "terracotta");
                if (v == 8)
                    for (int h = 1; h <= 3; h++)
                        s.put(u, v, h, s.any("terracotta", "cobblestone", "copper_ore|terracotta", "gravel"));
            }
        for (int v = 3; v <= 7; v++)
            for (int u : new int[]{3, 7})
                for (int h = 1; h <= 3; h++)
                    if (!s.has(u, v, h)) s.put(u, v, h, "terracotta");
        for (int v : new int[]{4, 7}) {
            for (int u : new int[]{4, 6})
                s.post(u, v, 1, 2, "%w_fence");
            for (int u = 4; u <= 6; u++)
                s.put(u, v, 3, "%d_planks");
        }
        for (int u : new int[]{3, 7}) {
            s.put(u, 1, 0, "%m");
            s.post(u, 1, 1, 4, "%d_log[axis=y]");
            s.post(u, 2, 1, 4, "stripped_%d_log[axis=y]");
            s.put(u == 3 ? 2 : 8, 1, 1, "%mt[facing=" + (u == 3 ? "@r" : "@l") + "]");
            s.put(u, 0, 1, "%m");
            s.put(u, 0, 2, "%mt[facing=@k]");
        }
        for (int u = 2; u <= 8; u++) {
            s.put(u, 1, 5, "%d_log[axis=@u]");
            s.put(u, 2, 5, "%d_planks");
            s.put(u, 0, 6, "%w_slab");
            s.put(u, 1, 6, "%w_slab[type=top]");
            s.put(u, 2, 6, "%w_planks");
        }
        s.put(4, 1, 4, "%d_stairs[half=top,facing=@l]");
        s.put(6, 1, 4, "%d_stairs[half=top,facing=@r]");
        for (int u = 3; u <= 7; u += 2)
            s.put(u, 0, 5, "%d_log[axis=@v]");
        hang(s, 3, 0, 5, 0);
        hang(s, 7, 0, 5, 0);
        hang(s, 5, 4, 3, 0);
        s.clear(5, 4, 2);
        light(s, 5, 5, 3, true);
        for (int v = 0; v <= 7; v++)
            s.put(5, v, 1, "rail[shape=@t]");
        s.put(9, 1, 1, "barrel[facing=up]");
        s.put(9, 0, 1, "barrel[facing=@f]");
        s.put(9, 1, 2, "%w_trapdoor[half=bottom,open=false]");
        s.put(1, 1, 1, "cauldron");
        s.put(0, 1, 1, "gravel");
        s.put(0, 0, 1, "%ms");
        s.put(1, 0, 1, "%m");
        s.put(10, 1, 1, "%w_log[axis=@v]");
        s.put(10, 0, 1, "%w_log[axis=@v]");
        yard(s, 0, 10, 0, 2, 82);
        green(s, 11, 10, 14);
    }

    static void oreTrack(BuildSketch s) {
        for (int u = 0; u <= 10; u++) {
            for (int v = 1; v <= 3; v++)
                s.put(u, v, 0, v == 2 ? "gravel" : s.any("gravel", "coarse_dirt", "coarse_dirt"));
            if (u % 2 == 0)
                for (int v = 1; v <= 3; v++)
                    s.put(u, v, 0, "stripped_%d_log[axis=@v]");
            if (u > 0 && u < 10) s.put(u, 2, 1, "rail[shape=@s]");
        }
        // End of the track and loading chute.
        for (int v = 1; v <= 3; v++)
            s.put(10, v, 1, v == 2 ? "%d_log[axis=@v]" : "%m");
        s.put(10, 1, 2, "%d_fence");
        s.put(10, 3, 2, "%d_fence");
        s.put(10, 2, 2, "%d_log[axis=@v]");
        for (int u : new int[]{2, 6}) {
            s.post(u, 5, 1, 4, "%d_log[axis=y]");
            s.post(u, 3, 1, 3, "%d_log[axis=y]");
            s.put(u, 4, 4, "stripped_%w_log[axis=@v]");
            s.put(u, 3, 4, "stripped_%w_log[axis=@v]");
        }
        brace(s, false, 3, 5, 1, 3, true, "%w_stairs");
        // The bin flares out over its floor, heaped with broken rock.
        for (int u = 2; u <= 6; u++)
            for (int v = 3; v <= 5; v++) {
                s.put(u, v, 4, "%w_planks");
                boolean a = u == 2 || u == 6, b = v == 3 || v == 5;
                if (a)
                    s.put(u, v, 5, "%d_stairs[half=top,facing=" + (u == 2 ? "@r" : "@l") + "]");
                else if (b)
                    s.put(u, v, 5, "%d_stairs[half=top,facing=" + (v == 3 ? "@k" : "@f") + "]");
                else
                    s.put(u, v, 5, s.any("raw_iron_block|cobblestone", "cobblestone", "gravel"));
            }
        for (int u = 3; u <= 5; u++)
            if (s.chance(70)) s.put(u, 4, 6, s.any("%ms", "cobblestone", "cobblestone_slab"));
        for (int v = 3; v <= 5; v++) {
            flap(s, 1, v, 5, "%w", 'l');
            flap(s, 7, v, 5, "%w", 'r');
        }
        s.put(4, 2, 4, "%d_stairs[half=top,facing=@k]");
        s.put(4, 2, 3, "%d_trapdoor[half=top,open=true,facing=@f]");
        ladder(s, 6, 2, 1, 4, 'f');
        s.put(4, 4, 3, "%d_fence");
        hang(s, 3, 4, 4, 0);
        s.clear(8, 2, 1);
        s.put(8, 2, 1, "cauldron");
        s.put(8, 2, 2, "%ms");
        s.put(8, 1, 1, "%d_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(8, 3, 1, "%d_trapdoor[half=bottom,open=true,facing=@k]");
        rock(s, 8, 5, 1.4, 2, new String[]{"%m", "cobblestone", "terracotta"}, "%ms", null, null);
        s.put(0, 4, 1, "%w_log[axis=@u]");
        s.put(1, 4, 1, "%w_log[axis=@u]");
        s.put(0, 5, 1, "%w_log[axis=@u]");
        s.put(1, 0, 1, "barrel[facing=up]");
        s.put(2, 0, 1, "barrel[facing=@f]");
        lampPost(s, 9, 0, 3, -1, 0);
        yard(s, 0, 10, 0, 5, 60);
        green(s, 11, 6, 12);
    }

    static void windlass(BuildSketch s) {
        s.box(2, 5, 2, 5, 0, 0, "%m", "cobblestone");
        s.walls(2, 5, 2, 5, 1, 1, "%m", "cobblestone", "%a");
        s.box(3, 4, 3, 4, 1, 1, "%d_trapdoor[half=top,open=false]");
        s.clear(4, 3, 1);
        s.put(4, 3, 0, "%d_trapdoor[half=bottom,open=false]");
        s.put(4, 3, -1, "%m");
        for (int k = 2; k <= 5; k++) {
            s.put(k, 1, 1, k == 4 ? "%w_slab" : "%mt[facing=@k]");
            s.put(k, 6, 1, "%mt[facing=@f]");
            s.put(1, k, 1, "%mt[facing=@r]");
            s.put(6, k, 1, "%mt[facing=@l]");
        }
        for (int u : new int[]{2, 5})
            for (int v : new int[]{2, 5})
                s.post(u, v, 2, 4, "%d_log[axis=y]");
        for (int v = 3; v <= 4; v++) {
            s.put(2, v, 4, "stripped_%d_log[axis=@v]");
            s.put(5, v, 4, "stripped_%d_log[axis=@v]");
        }
        for (int u = 3; u <= 4; u++) {
            s.put(u, 2, 4, "stripped_%d_log[axis=@u]");
            s.put(u, 5, 4, "stripped_%d_log[axis=@u]");
        }
        for (int u = 1; u <= 6; u++)
            s.put(u, 3, 3, u == 1 || u == 6 ? "%w_fence" : "stripped_%w_log[axis=@u]");
        s.put(6, 3, 4, "%w_fence");
        s.put(4, 3, 2, CHAIN);
        roof(s, false, 1, 6, 0, 7, 5, "%d_stairs", "%d_slab", "%w_stairs", "%w_slab", "%w_planks");
        hang(s, 3, 4, 6, 0);
        s.put(3, 4, 6, "%d_planks");
        s.put(0, 2, 1, "barrel[facing=up]");
        s.put(0, 3, 1, "cauldron");
        s.put(7, 5, 1, "gravel");
        s.put(7, 4, 1, "%ms");
        s.put(7, 6, 1, "%m");
        s.put(0, 6, 1, "%w_log[axis=@v]");
        bushes(s, 0, 7, 7, 1);
        yard(s, 0, 7, 0, 7, 72);
        green(s, 8, 8, 16);
    }
}
