package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadStyle;

final class BuildParts {
    static final String TURF = "short_grass|grass", CHAIN = "iron_chain|chain";
    static final String[][] CLOTH = {
            {"mangrove_stairs|red_nether_brick_stairs", "mangrove_slab|red_nether_brick_slab", "red_wool", "red"},
            {"warped_stairs", "warped_slab", "cyan_wool", "cyan"},
            {"bamboo_stairs|birch_stairs", "bamboo_slab|birch_slab", "yellow_wool", "yellow"},
            {"acacia_stairs", "acacia_slab", "orange_wool", "orange"},
            {"dark_prismarine_stairs", "dark_prismarine_slab", "green_wool", "green"}};
    static final String[] WHITE = {"smooth_quartz_stairs", "smooth_quartz_slab", "white_wool", "white"};

    private BuildParts() {}

    static void light(BuildSketch s, int u, int v, int h, boolean hanging) {
        if (RoadConfig.ROAD_LIGHTS.near(s.at(u, v).x(), s.at(u, v).z(), 8))
            s.put(u, v, h, hanging ? "lantern[hanging=true]" : "lantern");
    }

    /** A lantern on {@code n} links of chain under the block at {@code h}. */
    static void hang(BuildSketch s, int u, int v, int h, int n) {
        for (int i = 1; i <= n; i++)
            s.put(u, v, h - i, CHAIN + "[axis=y]");
        light(s, u, v, h - n - 1, true);
    }

    /** Fill gaps last so the yard doesn't overwrite the building's own floor. */
    static void yard(BuildSketch s, int u0, int u1, int v0, int v1, int percent) {
        double cu = (u0 + u1) / 2.0, cv = (v0 + v1) / 2.0, ru = (u1 - u0) / 2.0 + .8, rv = (v1 - v0) / 2.0 + .8;
        for (int v = v0; v <= v1; v++)
            for (int u = u0; u <= u1; u++) {
                double q = Math.pow(Math.abs((u - cu) / ru), 3) + Math.pow(Math.abs((v - cv) / rv), 3)
                        + (s.roll(40) - 20) / 100.0;
                boolean bare = q < .95 && s.chance(percent);
                String ground = s.ground(!s.has(u, v, 1));
                if (bare && !s.has(u, v, 0)) s.put(u, v, 0, ground);
            }
    }

    static void green(BuildSketch s, int w, int d, int percent) {
        for (int v = 0; v < d; v++)
            for (int u = 0; u < w; u++) {
                boolean grows = s.chance(percent);
                String plant = s.plant();
                if (grows && !s.has(u, v, 1) && !s.has(u, v, 0)) s.grow(u, v, 1, plant);
            }
    }

    static void bush(BuildSketch s, int u, int v) {
        boolean dry = s.style() == RoadStyle.DESERT || s.style() == RoadStyle.BADLANDS;
        if (dry && s.chance(70)) {
            s.grow(u, v, 1, "dead_bush");
            return;
        }
        s.grow(u, v, 1, s.leaf());
        if (s.chance(45)) s.grow(u, v, 2, s.leaf());
        for (int[] a : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}})
            if (s.chance(38)) s.grow(u + a[0], v + a[1], 1, s.leaf());
    }

    static void bushes(BuildSketch s, int... at) {
        for (int i = 0; i < at.length; i += 2)
            bush(s, at[i], at[i + 1]);
    }

    /** Creeper down a wall that stands at the {@code side} of the column. */
    static void creeper(BuildSketch s, int u, int v, int top, int n, char side) {
        for (int i = 0; i < n; i++)
            s.grow(u, v, top - i, "vine[@" + side + "=true]");
    }

    /**
     * The roof rises along a and the ridge runs along b. Set {@code across} to face the gable towards the road.
     * A non-null {@code gable} fills the wall one block inside each overhang.
     */
    static void roof(BuildSketch s, boolean across, int a0, int a1, int b0, int b1, int h, String stairs, String slab,
            String trim, String trimSlab, String gable) {
        String up = across ? "@r" : "@k", down = across ? "@l" : "@f";
        for (int i = 0; a0 + i <= a1 - i; i++)
            for (int b = b0; b <= b1; b++) {
                int lo = a0 + i, hi = a1 - i;
                boolean end = b == b0 || b == b1;
                String st = end ? trim : stairs;
                if (lo == hi) {
                    put(s, across, lo, b, h + i, end ? trimSlab : slab);
                    continue;
                }
                put(s, across, lo, b, h + i, st + "[facing=" + up + "]");
                put(s, across, hi, b, h + i, st + "[facing=" + down + "]");
                if (end && lo + 2 <= hi) {
                    if (lo + 2 == hi)
                        put(s, across, lo + 1, b, h + i, trimSlab + "[type=top]");
                    else {
                        put(s, across, lo + 1, b, h + i, st + "[half=top,facing=" + down + "]");
                        put(s, across, hi - 1, b, h + i, st + "[half=top,facing=" + up + "]");
                    }
                }
                if (gable != null && (b == b0 + 1 || b == b1 - 1))
                    for (int a = lo + 1; a < hi; a++)
                        put(s, across, a, b, h + i, gable);
            }
    }

    private static void put(BuildSketch s, boolean across, int a, int b, int h, String spec) {
        if (across)
            s.put(a, b, h, spec);
        else
            s.put(b, a, h, spec);
    }

    /** Raise each ring by two blocks from {@code steep} onward. Return the height of the peak. */
    static int hip(BuildSketch s, int u0, int u1, int v0, int v1, int h, int steep, String stairs, String slab,
            String fill) {
        int y = h;
        for (int i = 0;; i++) {
            int a0 = u0 + i, a1 = u1 - i, b0 = v0 + i, b1 = v1 - i;
            if (a0 > a1 || b0 > b1) return y - 1;
            if (a0 == a1 || b0 == b1) {
                for (int u = a0; u <= a1; u++)
                    for (int v = b0; v <= b1; v++)
                        s.put(u, v, y, slab);
                return y;
            }
            if (i >= steep) s.walls(a0, a1, b0, b1, y++, y - 1, fill);
            for (int u = a0; u <= a1; u++) {
                s.put(u, b0, y, stairs + "[facing=@k]");
                s.put(u, b1, y, stairs + "[facing=@f]");
            }
            for (int v = b0 + 1; v < b1; v++) {
                s.put(a0, v, y, stairs + "[facing=@r]");
                s.put(a1, v, y, stairs + "[facing=@l]");
            }
            y++;
        }
    }

    static void upturned(BuildSketch s, int u0, int u1, int v0, int v1, int h, String slab) {
        for (int u : new int[]{u0, u1})
            for (int v : new int[]{v0, v1})
                s.put(u, v, h + 1, slab);
    }

    /** The roof drops half a block per row from {@code vHigh} to {@code vLow}. */
    static void leanTo(BuildSketch s, int u0, int u1, int vHigh, int vLow, int hLow, String... slabs) {
        int way = vHigh < vLow ? -1 : 1;
        for (int v = vLow, k = 0; v != vHigh + way; v += way, k++)
            for (int u = u0; u <= u1; u++)
                s.put(u, v, hLow + k / 2,
                        slabs[(u - u0) % slabs.length] + ((k & 1) == 0 ? "[type=bottom]" : "[type=top]"));
    }

    /** A diagonal timber of {@code n} steps, along the road or away from it. */
    static void brace(BuildSketch s, boolean away, int a, int b, int h, int n, boolean rises, String stairs) {
        String up = away ? (rises ? "@k" : "@f") : (rises ? "@r" : "@l"),
                down = away ? (rises ? "@f" : "@k") : (rises ? "@l" : "@r");
        for (int i = 0; i < n; i++) {
            int at = rises ? a + i : a + n - 1 - i, next = rises ? at + 1 : at - 1;
            putAway(s, away, at, b, h + i, stairs + "[facing=" + up + "]");
            if (i < n - 1) putAway(s, away, next, b, h + i, stairs + "[half=top,facing=" + down + "]");
        }
    }

    private static void putAway(BuildSketch s, boolean away, int a, int b, int h, String spec) {
        if (away)
            s.put(b, a, h, spec);
        else
            s.put(a, b, h, spec);
    }

    static void frame(BuildSketch s, int u0, int u1, int v0, int v1, int h0, int h1, String post, String... fill) {
        s.walls(u0, u1, v0, v1, h0, h1, fill);
        for (int u : new int[]{u0, u1})
            for (int v : new int[]{v0, v1})
                s.post(u, v, h0, h1, post + "[axis=y]");
    }

    static void flap(BuildSketch s, int u, int v, int h, String wood, char side) {
        s.put(u, v, h, wood + "_trapdoor[half=bottom,open=true,facing=@" + side + "]");
    }

    static void window(BuildSketch s, int u, int v, int h, String shutter) {
        s.put(u, v, h, "glass_pane");
        flap(s, u - 1, v - 1, h, shutter, 'f');
        flap(s, u + 1, v - 1, h, shutter, 'f');
        s.put(u, v - 1, h - 1, shutter + "_trapdoor[half=top,open=false,facing=@f]");
        s.put(u, v - 1, h, s.any("potted_fern", "potted_poppy", "potted_dandelion", "potted_allium"));
    }

    static void door(BuildSketch s, int u, int v, int h, String wood) {
        s.put(u, v, h, wood + "_door[half=lower,facing=@k]");
        s.put(u, v, h + 1, wood + "_door[half=upper,facing=@k]");
    }

    static void ladder(BuildSketch s, int u, int v, int h0, int h1, char side) {
        for (int h = h0; h <= h1; h++)
            s.put(u, v, h, "ladder[facing=@" + side + "]");
    }

    static void barrel(BuildSketch s, int u, int v, int h) {
        s.put(u, v, h, s.chance(60) ? "barrel[facing=up]" : "barrel[facing=@f]");
    }

    static void crate(BuildSketch s, int u, int v) {
        switch (s.roll(5)) {
            case 0 -> {
                s.put(u, v, 1, "barrel[facing=up]");
                s.put(u, v, 2, "%w_trapdoor[half=bottom,open=false]");
            }
            case 1 -> {
                s.put(u, v, 1, "barrel[facing=@f]");
                s.put(u, v, 2, "barrel[facing=@r]");
            }
            case 2 -> s.put(u, v, 1, "composter");
            case 3 -> {
                s.put(u, v, 1, "barrel[facing=up]");
                s.put(u, v, 2, s.any("potted_fern", "potted_dandelion", "flower_pot"));
            }
            default -> {
                s.put(u, v, 1, "%d_planks");
                s.put(u, v, 2, "%w_slab");
                flap(s, u, v - 1, 1, "%w", 'f');
            }
        }
    }

    static void crates(BuildSketch s, int... at) {
        for (int i = 0; i < at.length; i += 2)
            crate(s, at[i], at[i + 1]);
    }

    static void fire(BuildSketch s, int u, int v, int h, boolean lit) {
        s.put(u, v, h, "campfire[lit=" + lit + ",facing=@f]");
    }

    static void stack(BuildSketch s, int u0, int u1, int v0, int v1, int rows, String... logs) {
        for (int r = 0; r < rows; r++)
            for (int u = u0 + (r + 1) / 2; u <= u1 - r / 2; u++) {
                String log = s.any(logs);
                for (int v = v0; v <= v1; v++)
                    s.put(u, v, 1 + r, log + "[axis=@v]");
            }
    }

    static void scarecrow(BuildSketch s, int u, int v) {
        s.put(u, v, 1, "%w_fence");
        s.put(u, v, 2, "hay_block[axis=y]");
        s.put(u, v, 3, "carved_pumpkin[facing=@f]");
        s.put(u, v, 4, "%w_pressure_plate");
        s.put(u - 1, v, 2, "%w_fence");
        s.put(u + 1, v, 2, "%w_fence");
    }

    static void bench(BuildSketch s, int u0, int u1, int v, int h, boolean toRoad) {
        for (int u = u0; u <= u1; u++)
            s.put(u, v, h, "%w_stairs[facing=" + (toRoad ? "@k" : "@f") + "]");
        flap(s, u0 - 1, v, h, "%d", 'l');
        flap(s, u1 + 1, v, h, "%d", 'r');
    }

    /** A post with an arm and a lantern hanging from it, toward {@code du,dv}. */
    static void lampPost(BuildSketch s, int u, int v, int high, int du, int dv) {
        s.put(u, v, 1, "%mw");
        s.post(u, v, 2, high, "%d_fence");
        s.put(u, v, high + 1, "%d_slab");
        s.put(u + du, v + dv, high, "%d_fence");
        light(s, u + du, v + dv, high - 1, true);
    }

    static void rock(BuildSketch s, int u, int v, double r, int high, String[] stone, String slab, String stairs,
            String carpet) {
        int n = (int) Math.ceil(r);
        for (int a = -n; a <= n; a++)
            for (int b = -n; b <= n; b++) {
                double q = Math.sqrt(a * a + b * b) / r + (s.roll(30) - 15) / 100.0;
                if (q > 1.12) {
                    if (carpet != null && q < 1.7 && s.chance(35)) s.grow(u + a, v + b, 1, carpet);
                    continue;
                }
                double top = high * Math.sqrt(Math.max(0, 1 - q * q * .8));
                int full = (int) Math.floor(top);
                for (int h = 0; h <= full; h++)
                    s.put(u + a, v + b, h, s.any(stone));
                if (top - full > .45)
                    s.put(u + a, v + b, full + 1, slab);
                else if (q > .62 && full >= 1 && stairs != null && s.chance(55))
                    s.put(u + a, v + b, full + 1, stairs + "[facing="
                            + (Math.abs(a) >= Math.abs(b) ? (a < 0 ? "@r" : "@l") : (b < 0 ? "@k" : "@f")) + "]");
                else if (carpet != null && s.chance(35)) s.grow(u + a, v + b, full + 1, carpet);
            }
    }

    static void palm(BuildSketch s, int u, int v, int high, String log, String leaves) {
        int lean = s.chance(50) ? 1 : -1;
        int bend = high * 2 / 3;
        for (int h = 1; h <= high; h++)
            s.put(h > bend ? u + lean : u, v, h, log + "[axis=y]");
        s.put(u + lean, v, bend, log + "[axis=y]");
        s.put(u - lean, v, 1, log.replace("_log", "_slab"));
        int c = u + lean;
        s.grow(c, v, high + 1, leaves);
        for (int[] a : new int[][]{{1, 0}, {-1, 0}, {0, 1}, {0, -1}}) {
            s.grow(c + a[0], v + a[1], high + 1, leaves);
            s.grow(c + 2 * a[0], v + 2 * a[1], high + 1, leaves);
            s.grow(c + 3 * a[0], v + 3 * a[1], high, leaves);
            if (s.chance(55)) s.grow(c + 3 * a[0], v + 3 * a[1], high - 1, leaves);
            int p = a[0] + a[1], q = a[1] - a[0];
            s.grow(c + p, v + q, high + 1, leaves);
            s.grow(c + 2 * p, v + 2 * q, high, leaves);
        }
    }

    /** Returns the height of the branch over {@code u + reach}. */
    static int bareTree(BuildSketch s, int u, int v, int reach, String log) {
        int high = 5 + s.roll(2), way = reach < 0 ? -1 : 1;
        for (int h = 1; h <= 2; h++)
            s.put(u, v, h, log + "[axis=y]");
        s.put(u - way, v, 1, log + "[axis=@u]");
        s.put(u, v + 1, 1, log + "[axis=@v]");
        if (s.chance(60)) s.put(u, v - 1, 1, log + "[axis=@v]");
        for (int h = 3; h <= high; h++)
            s.put(u - way, v, h, log + "[axis=y]");
        s.put(u - way, v, 2, log + "[axis=y]");
        for (int i = 0; i <= Math.abs(reach); i++)
            s.put(u + i * way, v, high, log + "[axis=@u]");
        s.put(u + reach, v, high + 1, log + "[axis=y]");
        s.put(u - 2 * way, v, high - 1, log + "[axis=@u]");
        s.put(u - 3 * way, v, high - 1, log + "[axis=@u]");
        s.put(u - 3 * way, v, high, log + "[axis=y]");
        s.put(u - way, v + 1, high, log + "[axis=@v]");
        s.put(u - way, v + 2, high, log + "[axis=@v]");
        s.put(u - way, v + 2, high + 1, log + "[axis=y]");
        s.put(u - way, v, high + 1, log + "[axis=y]");
        s.put(u - way, v, high + 2, log + "[axis=y]");
        s.put(u, v, high + 2, log + "[axis=@u]");
        return high;
    }
}
