package dev.fourwinds.roads.structure;

import static dev.fourwinds.roads.structure.BuildParts.*;

/**
 * Jetty coordinates start at the bank. Positive {@code v} runs out over the water.
 * The water surface is {@code h=0} and the deck uses top slabs at {@code h=1}.
 */
final class Jetties {
    /**
     * The walkway spans {@code w0} to {@code w1}.
     * The last {@code head} rows widen to {@code h0} through {@code h1}.
     */
    record Form(String name, int size, int head, int w0, int w1, int h0, int h1) {
        int from(int v) { return v > size - head ? h0 : w0; }

        int to(int v) { return v > size - head ? h1 : w1; }

        boolean deck(int u, int v) { return v >= 1 && v <= size && u >= from(v) && u <= to(v); }

        int boatU() { return head == 0 ? w1 + 2 : w1 + 3; }

        int boatV() { return head == 0 ? size - 2 : size - head - 2; }
    }

    /** Try larger layouts first. The first one that fits wins. */
    static final Form[] FORMS = {
            new Form("shelter", 8, 4, -1, 1, -1, 3), new Form("long", 9, 3, -1, 1, -3, 3),
            new Form("long", 8, 3, -1, 1, -2, 2),
            new Form("narrow", 7, 0, 0, 1, 0, 1), new Form("narrow", 6, 0, 0, 1, 0, 1)};

    private static final int DEEP = -10;

    private Jetties() {}

    /** The last dry block is either at water level ({@code bank = 0}) or one block above it. */
    static void draw(BuildSketch s, Form f, int bank) {
        for (int v = 1; v <= f.size(); v++) {
            boolean worn = (v - 1) % 4 == 0 && v > 1;
            int skip = s.chance(50) ? f.from(v) + s.roll(f.to(v) - f.from(v) + 1) : 99;
            for (int u = f.from(v); u <= f.to(v); u++) {
                // From a low bank the first row is a half step up.
                boolean step = bank == 0 && v == 1;
                s.put(u, v, 1, (worn && u != skip ? "%d" : "%w") + "_slab[type=" + (step ? "bottom" : "top") + "]");
            }
        }
        edge(s, f, bank);
        switch (f.name()) {
            case "shelter" -> shelter(s, f);
            case "long" -> head(s, f);
            default -> narrow(s, f);
        }
        shore(s, f, bank);
    }

    private static void edge(BuildSketch s, Form f, int bank) {
        for (int v = bank == 0 ? 2 : 1; v <= f.size() + 1; v++)
            for (int u = f.h0() - 1; u <= f.h1() + 1; u++) {
                if (f.deck(u, v)) continue;
                char side = f.deck(u - 1, v) ? 'r'
                        : f.deck(u + 1, v) ? 'l' : f.deck(u, v - 1) ? 'k' : f.deck(u, v + 1) ? 'f' : 0;
                if (side != 0) s.put(u, v, 1, "%d_trapdoor[half=top,open=true,facing=@" + side + "]");
            }
    }

    private static void post(BuildSketch s, int u, int v, int top, String arms) {
        s.post(u, v, DEEP, 0, "%d_fence[waterlogged=true]");
        s.post(u, v, 1, top, "%d_fence");
        StringBuilder tied = new StringBuilder();
        for (char c : arms.toCharArray())
            tied.append(tied.length() == 0 ? "" : ",").append('@').append(c).append("=true");
        if (tied.length() > 0) s.put(u, v, 2, "%d_fence[" + tied + "]");
    }

    private static void rope(BuildSketch s, int u0, int u1, int v0, int v1) {
        for (int v = v0; v <= v1; v++)
            for (int u = u0; u <= u1; u++)
                s.put(u, v, 2, CHAIN + "[axis=" + (u0 == u1 ? "@v" : "@u") + "]");
    }

    private static void lamp(BuildSketch s, int u, int v, char side, String arms) {
        post(s, u, v, 4, arms);
        int du = side == 'l' ? -1 : side == 'r' ? 1 : 0, dv = side == 'k' ? 1 : side == 'f' ? -1 : 0;
        s.put(u + du, v + dv, 4, "%d_fence");
        light(s, u + du, v + dv, 3, true);
    }

    private static void head(BuildSketch s, Form f) {
        int n = f.size(), back = n - f.head(), l = f.h0() - 1, r = f.h1() + 1;
        // Keep the right side of the jetty clear for a boat.
        post(s, -2, 2, 2, "k");
        rope(s, -2, -2, 3, back - 1);
        post(s, -2, back, 2, "f");
        post(s, 2, back, 2, "");
        post(s, 2, 2, 2, "");
        lamp(s, l, n, 'l', "");
        post(s, r, n, 3, "");
        post(s, l, back + 1, 2, "");
        post(s, r, back + 1, 2, "");
        post(s, f.h0() + 1, n + 1, 2, "r");
        rope(s, f.h0() + 2, f.h1() - 2, n + 1, n + 1);
        post(s, f.h1() - 1, n + 1, 2, "l");
        s.put(f.h1(), n, 2, "barrel[facing=up]");
        s.put(f.h1(), n - 1, 2, "barrel[facing=@l]");
        s.put(f.h1(), n, 3, "%w_trapdoor[half=bottom]");
        s.put(f.h1() - 1, n, 2, s.any("dried_kelp_block", "hay_block[axis=@u]", "dried_kelp_block"));
        if (s.chance(60)) s.put(f.h0(), n - 1, 2, "potted_fern|potted_poppy");
    }

    private static void shelter(BuildSketch s, Form f) {
        int n = f.size(), back = n - f.head(), a = 1, b = f.h1();
        post(s, -2, 2, 2, "k");
        rope(s, -2, -2, 3, n - 2);
        post(s, 2, 2, 2, "");
        lamp(s, -2, n - 1, 'l', "f");
        for (int u : new int[]{a, b})
            for (int v : new int[]{back + 1, n}) {
                s.post(u, v, DEEP, 0, "stripped_%d_log[axis=y]");
                s.post(u, v, 2, 3, "%d_fence");
            }
        for (int v = back + 1; v <= n; v++)
            for (int u : new int[]{a, b})
                s.put(u, v, 4, "stripped_%d_log[axis=@v]");
        roof(s, true, a - 1, b + 1, back, n + 1, 4, "%d_stairs", "%d_slab", "%w_stairs", "%w_slab", null);
        for (int u = a; u <= b; u += b - a)
            for (int v = back + 1; v <= n; v++)
                s.put(u, v, 4, "stripped_%d_log[axis=@v]");
        hang(s, 2, back + 2, 6, 1);
        s.put(b, back + 2, 2, "barrel[facing=up]");
        s.put(b, back + 3, 2, "barrel[facing=@l]");
        s.put(b, back + 2, 3, "%w_trapdoor[half=bottom]");
        s.put(b - 1, back + 1, 2, s.any("dried_kelp_block", "composter", "hay_block[axis=@u]"));
    }

    private static void narrow(BuildSketch s, Form f) {
        int n = f.size();
        post(s, -1, 2, 2, "k");
        rope(s, -1, -1, 3, n - 2);
        post(s, -1, n - 1, 2, "f");
        post(s, 2, 2, 2, "");
        lamp(s, 2, n, 'r', "");
        s.put(0, n, 2, "barrel[facing=up]");
        s.put(0, n, 3, "potted_fern|potted_poppy");
    }

    // Only the start of the walkway is guaranteed dry. Check the ground under each decoration separately.
    private static void shore(BuildSketch s, Form f, int bank) {
        int h = bank + 1, l = f.w0() - 1, r = f.w1() + 1;
        s.put(l, 0, h, "%mw");
        light(s, l, 0, h + 1, false);
        s.put(r, 0, h, "%ms");
        for (int u = f.w0() - 3; u <= f.w1() + 3; u++)
            for (int v = -2; v <= 0; v++)
                if (u <= l || u >= r) {
                    boolean grows = s.chance(46);
                    String plant = s.chance(24) ? s.leaf() : s.plant();
                    if (grows && !s.has(u, v, h)) s.grow(u, v, h, plant);
                }
    }
}
