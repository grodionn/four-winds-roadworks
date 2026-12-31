package dev.fourwinds.roads.route;

import dev.fourwinds.roads.bridge.BridgeAlignment;
import dev.fourwinds.roads.gen.RoadCell;
import java.util.Arrays;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

final class RoadContourCheck {
    private RoadContourCheck() {}

    private record Country(boolean obstacles) implements RoutePlanner.Ground {
        public boolean careful() { return true; }

        public boolean softBends() { return true; }

        public int height(int x, int z) { return obstacles && x > 80 && x < 145 && z < -20 ? 88 : 70; }

        public boolean wet(int x, int z) { return obstacles && Math.abs(x + 24) <= 8; }

        public boolean sea(int x, int z) { return false; }

        public int occupied(int x, int z, int y) { return obstacles && x >= -150 && x <= -110 && z > -16 ? 100 : 0; }
    }

    private static void overlappingRoads() {
        // A deck keeps the crossing even when a wider imperial road comes up to its edge.
        assert RoadCell.takesTile(2, 0, 0, 0, 1, 2);
        assert !RoadCell.takesTile(0, 1, 2, 2, 0, 0);
        assert RoadCell.takesTile(0, 1, 0, 0, 0, 2);
        assert RoadCell.takesTile(0, 0, 2, 0, 0, 1);
        assert !RoadCell.takesTile(0, 0, 2, 0, 0, 2);
        assert RoadCell.stepDirection(69, 70, 70) == 1;
        assert RoadCell.stepDirection(70, 70, 69) == -1;
        assert RoadCell.stepDirection(69, 70, 69) == 0;
        assert RoadCell.stepDirection(70, 70, 70) == 0;
    }

    static void check() {
        overlappingRoads();
        bends();
        narrowWater();
        steps();
        junction();
        for (int rise : new int[]{1, -1})
            diagonal(rise);
        turned();
    }

    private static int[] line(int start, int[] centers, boolean eastWest, boolean reversed, RoutePlanner.Ground land) {
        int count = (centers.length - 2) / RoutePlanner.STEP + 2;
        int[] at = new int[count], y = new int[count];
        for (int i = 0; i < count; i++) {
            int t = at[i] = start + Math.min(i * RoutePlanner.STEP, centers.length - 1), c = centers[t - start];
            y[i] = land.height(eastWest ? t : c, eastWest ? c : t);
        }
        var leg = new PlannedLeg(eastWest, start, centers, at, y, reversed);
        var area = new SearchGround(leg.near(), leg.far(), 900, land, RouteSearch.LATTICE, null);
        return RouteSway.sway(List.of(leg), area, land).get(0).centers();
    }

    private static void bends() {
        var flat = new Country(false);
        for (int k = 0; k < 24; k++) {
            int[] guide = new int[513];
            Arrays.fill(guide, -1500 + k * 137);
            int[] out = line(-257, guide, k % 2 == 0, false, flat);
            assert Arrays.equals(out, line(-257, guide, k % 2 == 0, true, flat)) : "bend depends on travel direction";
            // The same axis with the ends cut back to different rows on the world grid.
            int skip = 31 + k;
            int[] shared = line(-257 + skip, Arrays.copyOfRange(guide, skip, guide.length - skip), k % 2 == 0, false,
                    flat);
            for (int i = 28; i < shared.length - 28; i++)
                assert shared[i] == out[skip + i] : "a shared road split";
            int run = 0, largest = 0, last = -10, sign = 0;
            for (int i = 0; i < out.length; i++) {
                assert Math.abs(out[i] - guide[i]) <= RouteSway.MOST;
                if (i <= 4 || i >= out.length - 5) assert out[i] == guide[i] : "a street end moved";
                if (i == 0) continue;
                int d = out[i] - out[i - 1];
                assert Math.abs(d) <= 1 : "broken line";
                if (d == 0)
                    largest = Math.max(largest, ++run);
                else {
                    assert d * sign >= 0 || i - last > 5 : "a short tooth on an open bend";
                    sign = d;
                    last = i;
                    run = 0;
                }
            }
            assert largest < 48 : "ruler-straight run of " + largest;
        }
        var bank = new Country(true);
        int[] guide = new int[513];
        Arrays.fill(guide, -18);
        int[] out = line(-257, guide, true, false, bank);
        for (int i = 0; i < out.length; i++) {
            int x = i - 257;
            if (Math.abs(x + 24) <= 12) assert out[i] == guide[i] : "a bridge approach moved";
            assert bank.occupied(x, out[i], 70) == 0 && bank.height(x, out[i]) == 70
                    : "a bend ran into a building or a ledge";
        }
    }

    private record Slope(int brook, int pool, int poolZ, int wall, int wallZ) implements RoutePlanner.Ground {
        public boolean careful() { return true; }

        public boolean softBends() { return true; }

        public int height(int x, int z) { return 70 + Math.floorDiv(x + 259, 4); }

        public boolean wet(int x, int z) { return x == brook || x == pool && z == poolZ; }

        public boolean sea(int x, int z) { return false; }

        public int occupied(int x, int z, int y) { return x == wall && z == wallZ && y == height(x, z) ? 100 : 0; }
    }

    // Put a one-block stream, a single wet column and a wall on three separate bends.
    // All lie between waterline samples and between height stations on a steady ascent.
    private static void narrowWater() {
        int[] guide = new int[513];
        Arrays.fill(guide, -18);
        int[] dry = line(-257, guide, true, false, new Slope(400, 400, 0, 400, 0));
        int a = shifted(dry, 64), b = shifted(dry, 200), c = shifted(dry, 352);
        var land = new Slope(a - 257, b - 257, dry[b], c - 257, dry[c]);
        int[] out = line(-257, guide, true, true, land);
        assert out[a] == guide[a] : "a bridge across a brook moved";
        assert !land.wet(b - 257, out[b]) : "a bend ran through one wet block";
        assert out[c] != dry[c] : "a bend ran into a wall at the planned grade";
        int moved = 0;
        for (int i = 1; i < out.length; i++) {
            assert Math.abs(out[i] - out[i - 1]) <= 1 : "a held row broke the line";
            if (out[i] != guide[i]) moved++;
        }
        assert moved > 100 : "a single hazard straightened the whole road";
    }

    private static int shifted(int[] line, int first) {
        for (int i = first; i < first + 96; i++) {
            int t = i - 257;
            if ((t & 3) != 0 && t % 5 != 0 && (i & 7) != 0 && line[i] != -18) return i;
        }
        throw new AssertionError("no bend on a long dry slope");
    }

    private record Hill(int spacing, int slope, int bank) implements StepContours.Rows {
        public int center(int t) { return -1800 + (int) Math.round(t * slope / 8.0); }

        public int grade(int t) { return 70 + Math.floorDiv(t, spacing); }

        public boolean open(int t) { return Math.abs(t - bank) > 3; }
    }

    private static void steps() {
        int changed = 0;
        for (int spacing : new int[]{2, 3, 4, 6})
            for (int slope : new int[]{-6, 0, 5})
                for (int width = 3; width <= 5; width++) {
                    var hill = new Hill(spacing, slope, -16);
                    var full = StepContours.shape(hill, 3456, width, -128, 127);
                    for (int first = 112; first >= -128; first -= 16) {
                        var part = StepContours.shape(hill, 3456, width, first, first + 15);
                        for (int t = first; t < first + 16; t++)
                            for (int off = -4; off <= 4; off++) {
                                int shift = StepContours.shift(part, t - first, off);
                                assert shift == StepContours.shift(full, t + 128, off)
                                        : "step differs across a chunk edge";
                                if (off == 0 || Math.abs(t + 16) <= 7)
                                    assert shift == 0 : "a step moved its centre or a crossing";
                                if (shift != 0) changed++;
                            }
                    }
                }
        assert changed > 0 : "every step remains square";
        // Two blocks at the top of an abrupt ridge are already both slabs. No room to shift either one.
        var crest = new StepContours.Rows() {
            public int center(int t) { return 1; }

            public int grade(int t) { return t == 0 || t == 1 ? 71 : 70; }

            public boolean open(int t) { return true; }
        };
        assert StepContours.shape(crest, 7, 5, -8, 8) == null : "a narrow crest was raised";
    }

    private record Straight(boolean eastWest, int across, int width) implements Path {
        public int center(int t) { return across; }

        public int route() { return across; }
    }

    // Two rises only two rows apart. A crossing keeps the first one square. The next must wait
    // for it, even when the two fall in different chunks. Clear land must keep the stagger.
    private static void junction() {
        for (boolean ew : new boolean[]{true, false})
            for (int rise : new int[]{-1, 1}) {
                int foot = rise > 0 ? 15 : -16;
                var road = new Straight(ew, 0, 5);
                var cross = new Straight(!ew, foot - rise, 3);
                var beside = new Straight(ew, 1, 3);
                var far = new Straight(ew, 8, 3);
                var hill = new StepContours.Rows() {
                    public int center(int t) { return 0; }

                    public int grade(int t) {
                        int d = rise * (t - foot);
                        return d < 0 ? 69 : d < 2 ? 70 : d < 4 ? 71 : 72;
                    }

                    // Keep the bridge close enough to prevent the whole flight from turning together.
                    public boolean open(int t) {
                        int d = rise * (t - foot);
                        return d >= -5 && d <= 9;
                    }
                };
                for (int d : new int[]{2, 4}) {
                    int t = foot + d * rise;
                    var shape = StepContours.shape(hill, 7, 5, t, t);
                    int side = StepContours.shift(shape, 0, 2) > 0 ? 2 : -2;
                    var p = road.point(t, side);
                    assert StepContours.shift(shape, 0, side, road, p, rise, List.of(road)) == 1;
                    assert StepContours.shift(shape, 0, side, road, p, rise, List.of(road, far)) == 1;
                    assert StepContours.shift(shape, 0, side, road, p, rise, List.of(road, cross)) == 0
                            : "step advanced past junction";
                    assert StepContours.shift(shape, 0, side, road, p, rise, List.of(beside, road)) == 0
                            : "step advanced past joining lane";
                }
            }
    }

    // Each chunk must produce the same stair pattern as the full diagonal. The stagger stops before a bridge.
    private static void turned() {
        for (int way : new int[]{1, -1})
            for (int climb : new int[]{1, -1})
                for (int spacing : new int[]{2, 3, 5}) {
                    var hill = new StepContours.Rows() {
                        public int center(int t) { return way * t; }

                        public int grade(int t) { return 70 + climb * Math.floorDiv(clamp(t, -6, 6), spacing); }

                        public boolean open(int t) { return t < 60; }
                    };
                    var turns = StepContours.turns(hill, -64, 63);
                    for (int first = -64; first < 64; first += 16) {
                        var part = StepContours.turns(hill, first, first + 15);
                        for (int t = first; t < first + 16; t++)
                            assert (part == null ? 0 : part[t - first]) == turns[t + 64]
                                    : "a step turns differently across a chunk edge";
                    }
                    assert turns[0] == 2 * way && turns[59 + 64] == 0 : "a step turns beside a bridge";
                    for (int t = -60; t < 30; t++) {
                        int run = 0;
                        for (int off = -2; off <= 2; off++) {
                            int y = StepContours.floor(hill, t + StepContours.turn(turns[t + 64], off));
                            boolean slab = false;
                            // A sideways shift between rows changes the offset
                            // of the same neighbour in world coordinates.
                            for (int d = -1; d <= 1; d += 2) {
                                slab |= StepContours.floor(hill, t + StepContours.turn(turns[t + 64], off + d)) > y;
                                slab |= StepContours.floor(hill,
                                        t + d + StepContours.turn(turns[t + d + 64], off - d * way)) > y;
                            }
                            run = slab ? run + 1 : 0;
                            assert run <= 2 : "a plank across a slanting road";
                        }
                    }
                }
    }

    // A five-wide road with a rise on each side of a turn. The two original rows held five and six slabs abreast.
    private static void diagonal(int rise) {
        int[] across = {0, 0, 1, 2, 3, 4, 4, 5, 6, 7, 7, 8, 9, 9, 10};
        var hill = new StepContours.Rows() {
            public int center(int t) { return across[clamp(rise * t, 0, 14)]; }

            public int grade(int t) { return rise * t < 5 ? 69 : rise * t < 10 ? 70 : 71; }

            public boolean open(int t) { return true; }
        };
        for (int seed = 0; seed < 12; seed++) {
            var shape = StepContours.shape(hill, seed, 5, -15, 15);
            var turns = StepContours.turns(hill, -15, 15);
            int[][] floors = new int[15][21];
            for (int i = 0; i < 15; i++)
                for (int off = -3; off <= 3; off++) {
                    if (BridgeAlignment.deckDepth(5, off, across[Math.max(0, i - 1)], across[i],
                            across[Math.min(14, i + 1)]) < 0)
                        continue;
                    int t = i * rise;
                    int base = hill.grade(t) - (i == 5 || i == 10 ? 1 : 0);
                    int turn = off == 0 || turns == null ? 0 : turns[t + 15];
                    floors[i][across[i] + off + 5] = turn != 0
                            ? StepContours.floor(hill, t + StepContours.turn(turn, off))
                            : base + StepContours.shift(shape, t + 15, off);
                }
            // As in RoadCell, put a half slab at the foot of each rise.
            int[][] tops = new int[15][21];
            for (int i = 1; i < 14; i++) {
                int run = 0;
                for (int z = 1; z < 20; z++) {
                    int y = floors[i][z];
                    if (y == 0) continue;
                    boolean slab = floors[i - 1][z] > y || floors[i + 1][z] > y || floors[i][z - 1] > y
                            || floors[i][z + 1] > y;
                    run = slab ? run + 1 : 0;
                    assert run <= 3 : "an unbroken row across a diagonal rise";
                    int top = tops[i][z] = 2 * y + (slab ? 1 : 0);
                    if (z == across[i] + 5)
                        assert Math.abs(top - 2 * hill.grade(i * rise) + (i == 5 || i == 10 ? 1 : 0)) <= 1
                                : "the middle of the road left its height";
                    if (tops[i][z - 1] != 0) assert Math.abs(top - tops[i][z - 1]) <= 1 : "a jump across the road";
                    if (tops[i - 1][z] != 0)
                        assert top >= tops[i - 1][z] && top - tops[i - 1][z] <= 1 : "a jump along the road";
                }
            }
        }
    }
}
