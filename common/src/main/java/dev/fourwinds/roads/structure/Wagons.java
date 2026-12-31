package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.gen.RoadStyle;
import static dev.fourwinds.roads.structure.BuildParts.*;

/**
 * All wagons use an 11 × 7 plot. The shafts point towards increasing {@code u}. The three middle rows hold the
 * bed, with room on either side for wheels.
 */
final class Wagons {
    private record Timber(String bed, String frame, String wheel) {
        String board(String half, char side) {
            return frame + "_trapdoor[half=" + half + ",open=true,facing=@" + side + "]";
        }
    }

    private Wagons() {}

    static void any(BuildSketch s) {
        boolean dry = s.style() == RoadStyle.SAVANNA || s.style() == RoadStyle.BADLANDS;
        int pick = s.roll(100);
        if (pick < 30)
            covered(s);
        else if (pick < (dry ? 40 : 52))
            hay(s);
        else if (pick < 74)
            open(s);
        else if (pick < 88)
            pedlar(s);
        else
            wreck(s);
    }

    private static Timber timber(BuildSketch s) {
        return switch (s.wood()) {
            case "acacia" -> new Timber("acacia", "dark_oak", "oak");
            case "dark_oak" -> new Timber("dark_oak", "spruce", "oak");
            case "oak" -> new Timber("oak", "spruce", "oak");
            default -> s.chance(50) ? new Timber("spruce", "dark_oak", "oak") : new Timber("oak", "spruce", "oak");
        };
    }

    // Recess the frame so the wheels can sit flush against the bed.
    private static void bed(BuildSketch s, Timber t, int u0, int u1, int... axles) {
        for (int u = u0; u <= u1; u++) {
            s.put(u, 2, 1, t.frame() + "_stairs[half=top,facing=@k]");
            s.put(u, 3, 1, t.bed() + "_slab[type=top]");
            s.put(u, 4, 1, t.frame() + "_stairs[half=top,facing=@f]");
        }
        for (int u : axles) {
            s.put(u, 2, 1, "stripped_" + t.frame() + "_log[axis=@v]");
            s.put(u, 4, 1, "stripped_" + t.frame() + "_log[axis=@v]");
            s.put(u, 1, 1, t.wheel() + "_trapdoor[half=bottom,open=true,facing=@f]");
            s.put(u, 5, 1, t.wheel() + "_trapdoor[half=bottom,open=true,facing=@k]");
        }
    }

    private static void sides(BuildSketch s, Timber t, int u0, int u1, int h) {
        for (int u = u0; u <= u1; u++) {
            s.put(u, 1, h, t.board("bottom", 'f'));
            s.put(u, 5, h, t.board("bottom", 'k'));
        }
    }

    private static void end(BuildSketch s, Timber t, int u, int h, char side) {
        for (int v = 2; v <= 4; v++)
            s.put(u, v, h, t.board("bottom", side));
    }

    private static void seat(BuildSketch s, Timber t, int u) {
        for (int v = 2; v <= 4; v++) {
            s.put(u, v, 1, t.frame() + "_slab[type=top]");
            s.put(u, v, 2, t.bed() + "_stairs[facing=@l]");
        }
        s.put(u, 1, 2, t.board("bottom", 'f'));
        s.put(u, 5, 2, t.board("bottom", 'k'));
    }

    private static void shafts(BuildSketch s, Timber t, int u0, int u1) {
        for (int u = u0; u <= u1; u++)
            for (int v : new int[]{2, 4})
                s.put(u, v, 1, t.bed() + "_fence_gate[facing=@f,open=false,in_wall=true]");
    }

    private static void ground(BuildSketch s, int percent) {
        bushes(s, 0, 6, 10, 0);
        yard(s, 0, 10, 0, 6, percent);
        green(s, 11, 7, 42);
    }

    static void covered(BuildSketch s) {
        var t = timber(s);
        bed(s, t, 2, 7, 3, 6);
        sides(s, t, 2, 7, 2);
        end(s, t, 1, 2, 'l');
        for (int u = 2; u <= 8; u++) {
            boolean hoop = u == 3 || u == 6, hood = u == 8;
            String stairs = hoop ? t.frame() + "_stairs" : WHITE[0], full = hoop ? t.frame() + "_planks" : WHITE[2],
                    slab = hoop ? t.frame() + "_slab" : WHITE[1];
            for (int v : new int[]{2, 4}) {
                if (!hood) {
                    s.put(u, v, 2, t.bed() + "_planks");
                    s.put(u, v, 3, full);
                }
                s.put(u, v, 4, stairs + "[facing=" + (v == 2 ? "@k" : "@f") + "]");
            }
            s.put(u, 3, 4, hood ? slab + "[type=top]" : full);
            if (!hood && u > 2) s.put(u, 3, 5, slab);
        }
        s.put(2, 3, 2, "barrel[facing=@l]");
        s.put(2, 3, 3, WHITE[2]);
        s.put(3, 3, 2, "barrel[facing=up]");
        s.put(3, 3, 3, s.any("barrel[facing=@r]", "hay_block[axis=@u]"));
        s.put(4, 3, 2, s.any("hay_block[axis=@u]", "barrel[facing=@r]", "melon"));
        s.put(5, 3, 2, s.any("red", "orange", "cyan", "yellow") + "_carpet");
        light(s, 6, 3, 3, true);
        seat(s, t, 8);
        shafts(s, t, 9, 10);
        s.put(1, 0, 1, "barrel[facing=up]");
        s.put(1, 0, 2, s.any("potted_dandelion", "potted_fern", "potted_poppy"));
        s.put(2, 0, 1, s.any("hay_block[axis=@u]", "composter"));
        s.put(9, 6, 1, "hay_block[axis=@v]");
        ground(s, 58);
    }

    static void hay(BuildSketch s) {
        var t = timber(s);
        bed(s, t, 2, 7, 3, 6);
        sides(s, t, 2, 7, 2);
        end(s, t, 1, 2, 'l');
        end(s, t, 8, 2, 'r');
        String[] bales = {"hay_block[axis=@u]", "hay_block[axis=@u]", "hay_block[axis=@v]", "hay_block[axis=y]"};
        // Pile the hay highest at the centre.
        for (int u = 2; u <= 7; u++)
            for (int v = 2; v <= 4; v++) {
                s.put(u, v, 2, s.any(bales));
                boolean corner = (u == 3 || u == 7) && v != 3;
                if (u >= 3 && !(corner && s.chance(55))) s.put(u, v, 3, s.any(bales));
            }
        s.put(5, 3, 4, s.any(bales));
        s.put(s.chance(50) ? 4 : 6, 3, 4, s.any(bales));
        if (s.chance(50)) s.put(5, s.chance(50) ? 2 : 4, 4, s.any(bales));
        light(s, 2, 3, 3, false);
        shafts(s, t, 9, 10);
        s.put(1, 0, 1, "hay_block[axis=@u]");
        s.put(2, 0, 1, "hay_block[axis=@v]");
        if (s.chance(60)) s.put(1, 0, 2, "hay_block[axis=@u]");
        s.put(8, 6, 1, "composter");
        ground(s, 58);
    }

    static void open(BuildSketch s) {
        var t = timber(s);
        bed(s, t, 1, 7, 2, 6);
        sides(s, t, 1, 7, 2);
        int load = s.roll(4);
        if (load == 0) {
            // Logs overhang the bed at both ends.
            for (int v = 2; v <= 4; v++) {
                String log = s.any("%w_log", "%w_log", "stripped_%w_log");
                int out = v == 3 ? 0 : 1;
                for (int u = out; u <= 8 - (v == 4 ? 1 : 0); u++)
                    s.put(u, v, 2, log + "[axis=@u]");
            }
            String log = s.any("%w_log", "%d_log");
            for (int u = 1; u <= 7; u++)
                s.put(u, 3, 3, log + "[axis=@u]");
            for (int u = 2; u <= 6; u++)
                s.put(u, s.salt % 2 == 0 ? 2 : 4, 3, "%w_log[axis=@u]");
            light(s, 6, 3, 4, false);
        } else {
            end(s, t, 0, 2, 'l');
            end(s, t, 8, 2, 'r');
            String[][] loads = {{"barrel[facing=up]", "barrel[facing=@f]", "barrel[facing=@k]", "barrel[facing=up]"},
                    {"pumpkin", "melon", "hay_block[axis=@u]", "pumpkin", "composter"},
                    {"barrel[facing=up]", "white_wool", "brown_wool", "orange_wool", "hay_block[axis=y]"}};
            String[] goods = loads[load - 1];
            for (int u = 1; u <= 7; u++)
                for (int v = 2; v <= 4; v++)
                    if (u < 6 || s.chance(70))
                        s.put(u, v, 2, s.any(goods));
                    else
                        s.put(u, v, 2, t.bed() + "_slab");
            for (int u = 1; u <= 5; u++)
                for (int v = 2; v <= 4; v++)
                    if (s.chance(u < 4 ? 68 : 36)) s.put(u, v, 3, s.any(goods));
            if (load == 3) {
                String cloth = CLOTH[s.roll(4)][3] + "_carpet";
                for (int u = 1; u <= 5; u++)
                    for (int v = 2; v <= 4; v++)
                        s.put(u, v, s.has(u, v, 3) ? 4 : 3, cloth);
            } else if (s.chance(70)) s.put(2, 3, 3, s.any(goods));
            s.clear(6, 3, 2);
            s.put(6, 3, 2, "barrel[facing=up]");
            light(s, 6, 3, 3, false);
        }
        shafts(s, t, 9, 10);
        if (load != 0) s.clear(8, 3, 2);
        if (load != 0) s.put(8, 3, 2, t.board("bottom", 'r'));
        s.put(9, 0, 1, "barrel[facing=up]");
        s.put(10, 0, 1, s.any("composter", "hay_block[axis=@v]"));
        s.put(1, 6, 1, s.any("barrel[facing=@k]", "hay_block[axis=@u]"));
        ground(s, 58);
    }

    static void pedlar(BuildSketch s) {
        var t = timber(s);
        String[] cloth = CLOTH[s.roll(CLOTH.length)];
        String wall = t.bed() + "_planks", post = "stripped_" + t.frame() + "_log[axis=y]";
        bed(s, t, 2, 8, 3, 7);
        for (int h = 2; h <= 3; h++)
            for (int u = 2; u <= 8; u++)
                for (int v : new int[]{2, 4})
                    s.put(u, v, h, u == 2 || u == 8 ? post : wall);
        for (int u = 2; u <= 8; u++)
            for (int v : new int[]{2, 4})
                s.put(u, v, 4, "stripped_" + t.frame() + "_log[axis=@u]");
        // The counter, open under a raised shutter, and the shelves behind it.
        for (int u = 4; u <= 6; u++) {
            s.clear(u, 2, 3);
            s.put(u, 2, 2, "barrel[facing=@f]");
            s.put(u, 1, 2, t.frame() + "_trapdoor[half=top,open=false,facing=@f]");
            s.put(u, 1, 3, s.any("potted_red_tulip", "potted_dandelion", "potted_fern", "decorated_pot|flower_pot",
                    "potted_poppy"));
            s.put(u, 3, 2, s.any("barrel[facing=@f]", "composter", "barrel[facing=up]"));
        }
        s.put(4, 3, 3, s.any("melon", "pumpkin", "barrel[facing=@f]"));
        s.put(6, 3, 3, s.any("barrel[facing=@f]", cloth[2]));
        s.put(3, 2, 3, "glass_pane");
        s.put(7, 2, 3, "glass_pane");
        s.put(4, 4, 3, "glass_pane");
        s.put(6, 4, 3, "glass_pane");
        s.put(3, 1, 2, t.frame() + "_trapdoor[half=top,open=false,facing=@f]");
        s.put(7, 1, 2, t.frame() + "_trapdoor[half=top,open=false,facing=@f]");
        // Rear door and driver's seat.
        door2(s, 2, 3, 2, t.frame());
        s.put(2, 3, 4, "stripped_" + t.frame() + "_log[axis=@v]");
        s.put(1, 3, 1, t.bed() + "_stairs[facing=@r]");
        s.put(8, 3, 2, wall);
        s.put(8, 3, 3, "glass_pane");
        s.put(8, 3, 4, "stripped_" + t.frame() + "_log[axis=@v]");
        for (int u = 1; u <= 9; u++) {
            boolean trim = u == 1 || u == 5 || u == 9;
            String stairs = trim ? t.frame() + "_stairs" : cloth[0], slab = trim ? t.frame() + "_slab" : cloth[1],
                    full = trim ? t.frame() + "_planks" : cloth[2];
            s.put(u, 1, 4, stairs + "[facing=@k]");
            s.put(u, 5, 4, stairs + "[facing=@f]");
            s.put(u, 2, 5, slab);
            s.put(u, 4, 5, slab);
            s.put(u, 3, 5, trim ? full : slab + "[type=double]");
            if (u == 1 || u == 9)
                for (int v = 2; v <= 4; v++)
                    s.put(u, v, 4, t.frame() + "_slab[type=top]");
        }
        s.put(7, 3, 6, "brick_wall");
        s.put(7, 3, 7, "flower_pot");
        light(s, 5, 3, 4, true);
        light(s, 1, 1, 3, true);
        light(s, 9, 1, 3, true);
        for (int v = 2; v <= 4; v++) {
            s.put(9, v, 1, t.frame() + "_slab[type=top]");
            s.put(9, v, 2, t.bed() + "_stairs[facing=@l]");
        }
        shafts(s, t, 10, 10);
        s.put(1, 0, 1, "barrel[facing=up]");
        s.put(2, 0, 1, s.any("melon", "pumpkin", "hay_block[axis=@u]"));
        s.put(8, 0, 1, s.any("composter", "barrel[facing=@f]"));
        ground(s, 62);
    }

    private static void door2(BuildSketch s, int u, int v, int h, String wood) {
        s.put(u, v, h, wood + "_door[half=lower,facing=@r]");
        s.put(u, v, h + 1, wood + "_door[half=upper,facing=@r]");
    }

    /** Lower the rear axle and leave the canvas off the hoops. */
    static void wreck(BuildSketch s) {
        var t = timber(s);
        for (int v = 2; v <= 4; v++) {
            for (int u = 2; u <= 3; u++)
                s.put(u, v, 1, (v == 3 ? t.bed() : t.frame()) + "_slab");
            for (int u = 4; u <= 5; u++)
                s.put(u, v, 1, (v == 3 ? t.bed() : t.frame()) + "_slab[type=top]");
            for (int u = 6; u <= 7; u++)
                s.put(u, v, 2, (v == 3 ? t.bed() : t.frame()) + "_slab");
        }
        for (int v : new int[]{2, 4})
            s.put(6, v, 1, "stripped_" + t.frame() + "_log[axis=@v]");
        s.put(6, 1, 1, t.wheel() + "_trapdoor[half=bottom,open=true,facing=@f]");
        s.put(6, 5, 1, t.wheel() + "_trapdoor[half=bottom,open=true,facing=@k]");
        s.put(4, 1, 2, t.board("bottom", 'f'));
        s.put(5, 5, 2, t.board("bottom", 'k'));
        s.put(4, 5, 2, t.board("bottom", 'k'));
        // Two hoops, and a rag of canvas between them.
        for (int u : new int[]{4, 7}) {
            int h0 = u == 4 ? 2 : 3;
            for (int v : new int[]{2, 4})
                s.post(u, v, h0, 4, t.frame() + "_fence");
            for (int v = 2; v <= 4; v++)
                s.put(u, v, 5, t.frame() + "_slab");
        }
        s.put(5, 4, 5, WHITE[1]);
        s.put(6, 4, 5, WHITE[1]);
        s.put(5, 3, 5, WHITE[1]);
        s.put(5, 4, 4, "white_wool");
        s.put(6, 4, 4, "white_wool");
        s.put(6, 4, 3, "white_wool");
        s.grow(7, 3, 4, "cobweb");
        // Spilled cargo.
        s.put(1, 1, 1, t.wheel() + "_trapdoor[half=bottom,open=false]");
        s.put(3, 5, 1, t.wheel() + "_trapdoor[half=bottom,open=true,facing=@k]");
        s.put(3, 1, 1, "barrel[facing=@l]");
        s.put(2, 0, 1, s.any("pumpkin", "melon", "hay_block[axis=@u]"));
        s.put(1, 4, 1, "hay_block[axis=@v]");
        s.put(4, 0, 1, "white_carpet");
        s.put(5, 0, 1, "white_carpet");
        s.put(2, 3, 2, "barrel[facing=up]");
        s.put(5, 2, 2, "barrel[facing=@r]");
        s.put(9, 2, 1, "stripped_" + t.frame() + "_log[axis=@u]");
        s.put(8, 4, 1, t.bed() + "_slab[type=top]");
        s.put(9, 4, 1, t.bed() + "_slab");
        s.put(10, 2, 1, t.bed() + "_slab");
        s.grow(3, 3, 2, "moss_carpet");
        s.grow(6, 2, 3, "moss_carpet");
        bush(s, 8, 1);
        bush(s, 0, 5);
        bush(s, 7, 6);
        yard(s, 0, 10, 0, 6, 34);
        green(s, 11, 7, 62);
    }
}
