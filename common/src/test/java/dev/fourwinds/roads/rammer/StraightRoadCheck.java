package dev.fourwinds.roads.rammer;

import java.util.Arrays;
import java.util.HashSet;

public final class StraightRoadCheck {
    public static void check() {
        int[] hill = {0, 0, 0, -2, -2, -2, 0, 0, 0, -2, -4, -6, -6, -6, -6, -8, -10, -10, -10, -10, -8, -10, -12, -12,
                -12};
        int[] down = RammerHeights.profile(hill, 24, 1.0 / 3);
        int[] back = new int[25];
        for (int i = 0; i <= 24; i++)
            back[i] = hill[24 - i];
        int[] up = RammerHeights.profile(back, 24, 1.0 / 3);
        for (int i = 0; i <= 24; i++) {
            assert down[i] == -(i / 2) && down[i] == up[24 - i];
        }
        int[] landing = new int[25];
        for (int i = 0; i <= 24; i++)
            landing[i] = -Math.min(4, i / 3);
        assert RammerHeights.profile(landing, 24, 1.0 / 3)[12] == -4;
        int[] hollow = new int[25];
        Arrays.fill(hollow, 9, 15, -4);
        assert Arrays.equals(RammerHeights.profile(hollow, 24, .25), new int[25]);
        int[] cliff = new int[25];
        Arrays.fill(cliff, 4, 25, -40);
        int[] capped = RammerHeights.profile(cliff, 24, .25);
        assert capped[24] == -12;
        for (int i = 1; i <= 24; i++)
            assert capped[i - 1] - capped[i] <= 1;

        for (int width = 3; width <= 5; width++)
            for (int yaw = -180; yaw < 180; yaw += 45) {
                var line = new StraightRoad(-20.5, 12.5, yaw, width);
                var seen = new HashSet<Long>();
                int edges = 0;
                for (int row = 0; row < 64; row++) {
                    for (int s = line.first(row); s <= line.right; s += line.stride()) {
                        int x = line.x(row, s), z = line.z(row, s);
                        assert seen.add((long) x << 32 | z & 0xffffffffL);
                        assert line.inside(x + 0.5, z + 0.5) && line.reach(x + 0.5, z + 0.5, 0) == row;
                        if (s == line.left || s == line.right) edges++;
                    }
                }
                assert seen.size() == 64 / line.stride() * Math.round(width * Math.sqrt(line.stride()));
                assert edges == 128 / line.stride();
            }
        var east = new StraightRoad(0.5, 0.5, -90, 5);
        assert east.reach(3.5, 1.4, 1.5) == east.reach(3.5, 0.5, 1.5);
        assert !east.inside(3.5, 4.5);
        // The wooden rammer used to dig too early, then stop on the flat before a descent.
        int[] shelf = {140, 140, 140, 140, 140, 142, 140, 140, 140, 140, 140, 140, 140, 140, 140, 140, 140, 138, 138,
                136, 136, 134, 134, 132, 130};
        int[] original = RammerHeights.profile(shelf, 24, .5);
        assert original[16] < 138;
        int[] fitted = east.survey(0, 140, .5, 1, 1, (x, z, h) -> shelf[x]);
        assert fitted[0] == 140;
        for (int i = 1; i <= 24; i++) {
            assert Math.abs(fitted[i] - shelf[i]) <= 2;
            assert fitted[i] <= fitted[i - 1] && fitted[i] >= fitted[i - 1] - 1;
        }
        assert RammerHeights.fit(down, hill, 1.0 / 3, 3, 3) == down;
        assert RammerHeights.fit(capped, cliff, .25, 4, 4) == capped;
        // A five-block wall 15 blocks beyond a completed descent must not raise its landing.
        for (int sign : new int[]{1, -1}) {
            StraightRoad.Ground ledge = (x, z, h) -> x < 39 ? 148 : 148 + sign * (10 + 2 * (x - 39));
            int[] flat = east.survey(24, 148, 1.0 / 3, 3, 3, ledge);
            assert flat.length == 15 && Arrays.stream(flat).allMatch(v -> v == 148);
            assert east.survey(38, 148, 1.0 / 3, 3, 3, ledge).length == 1;
        }
        assert east.survey(0, 0, .5, 3, 3, (x, z, h) -> x < 5 ? -x : Double.NaN).length == 5;
        crossings();
    }

    private static void crossings() {
        // A diagonal highway used to pass two blocks above a junction
        // because the height survey picked up a hill beyond it.
        int[] slope = {22, 22, 22, 22, 24, 24, 24, 24, 24, 24, 24, 25, 25, 32, 34, 34, 34, 34, 34, 36, 36, 38, 38, 38,
                38, 38, 38};
        var diagonal = new StraightRoad(90.5, -3062.5, -45, 5);
        int[] joined = diagonal.survey(0, 22, .25, 4, 4, (x, z, h) -> slope[x - 90], (x, z, h) -> x >= 98 && x <= 102);
        for (int i = 0; i < joined.length; i++) {
            int x = 90 + i / 2;
            assert Math.abs(joined[i] - slope[Math.min(x - 90, 12)]) <= 2;
            if (i >= 13 && x <= 100) assert joined[i] == 24 : "missed the road at row " + i;
        }
        assert joined.length < 30 : "the hill beyond the road is for the next survey";

        // Level ground with a hill at the end stays level until the hill.
        var east = new StraightRoad(.5, .5, -90, 5);
        int[] foot = east.survey(0, 100, .25, 4, 4, (x, z, h) -> x < 16 ? 100 : 100 + (x - 15));
        for (int i = 0; i < 12; i++)
            assert foot[i] == 100;

        var random = new java.util.Random(7);
        long before = 0, after = 0;
        for (int n = 0; n < 4000; n++) {
            int yaw = 45 * random.nextInt(8), width = 3 + random.nextInt(3), reach = width == 3 ? 1 : width - 1;
            double grade = width == 3 ? .5 : width == 4 ? 1 / 3.0 : .25;
            var line = new StraightRoad(.5, .5, yaw, width);
            boolean straight = line.stride() == 1;
            int[] ground = new int[line.span + 2];
            int road = random.nextInt(3) == 0 ? Integer.MAX_VALUE : 1 + random.nextInt(line.span),
                    end = road + 3 + random.nextInt(6);
            for (int i = 1; i < ground.length; i++)
                ground[i] = i > road && i <= end ? ground[i - 1]
                        : ground[i - 1] + (random.nextInt(4) == 0 ? 2 * random.nextInt(3) - 2 : 0);
            int[] reads = {0};
            StraightRoad.Ground sample = (x, z, h) -> {
                reads[0]++;
                return ground[row(x, z, straight)];
            };
            int[] plan = line.survey(0, 0, grade, reach, reach, sample, (x, z, h) -> {
                int i = row(x, z, straight);
                return i >= road && i <= end;
            });
            assert plan[0] == 0 && plan.length <= line.span + 1 && reads[0] <= line.span : "unbounded survey";
            double step = 2 * grade / Math.sqrt(line.stride());
            for (int i = 1; i < plan.length; i++)
                for (int k = Math.max(0, i - 6); k < i; k++)
                    assert Math.abs(plan[i] - plan[k]) <= step * (i - k) + 1 + 1e-6 : "too steep at row " + i;
            if (road <= line.span) {
                int meet = Math.max(1, road - (line.right - line.left) / 2);
                if (Math.abs(ground[road]) <= step * meet)
                    for (int i = meet; i <= Math.min(end, line.span); i++)
                        assert plan[i] == ground[road] : "a step at the road in row " + i;
            } else {
                int[] raw = java.util.Arrays.copyOf(ground, line.span + 1);
                int[] old = RammerHeights.fit(RammerHeights.profile(raw, line.span, step / 2), raw, step / 2, reach,
                        reach);
                for (int i = 0; i <= line.span; i++) {
                    before += work(old[i] - raw[i], reach);
                    after += work(plan[i] - raw[i], reach);
                }
            }
        }
        assert after < before * 3 / 4 : "earthworks " + before + " -> " + after;
        System.out.println("Straight road check: 4000 random grounds, roads met at their own height, earthworks "
                + before + " -> " + after + " half blocks");
    }

    private static int row(int x, int z, boolean straight) {
        return straight ? Math.max(Math.abs(x), Math.abs(z)) : Math.abs(x) + Math.abs(z);
    }

    private static int work(int off, int reach) { return Math.abs(off) + (Math.abs(off) > 2 * reach ? 20 : 0); }
}
