package dev.fourwinds.roads.bridge;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

public final class EasyGradeCheck {
    private static void require(boolean ok, String what) { if (!ok) throw new AssertionError(what); }

    public static void check() {
        // Smooth out a one-row hump and a four-row dip.
        int[] hump = new int[80];
        for (int i = 0; i < 80; i++)
            hump[i] = 64 + (i == 40 ? 1 : 0) + (i >= 55 && i <= 58 ? -1 : 0);
        for (int i = 0; i < 80; i++)
            require(at(hump, i, List.of()) == 64, "a short hump or dip stayed at " + i);
        // The input climbs six blocks in six rows.
        // The smoothed road may climb at most one block every two rows.
        int[] climb = new int[120];
        for (int i = 0; i < 120; i++)
            climb[i] = 64 + Math.max(0, Math.min(6, i - 60));
        for (int i = 2; i < 118; i++)
            require(Math.abs(at(climb, i + 1, List.of()) - at(climb, i - 1, List.of())) <= 1,
                    "a short climb kept its stairs at " + i);
        var random = new Random(41);
        int before = 0, after = 0, rows = 0;
        for (int round = 0; round < 3000; round++) {
            int n = 60 + random.nextInt(260);
            int[] y = new int[n];
            double level = 70, slope = 0;
            for (int i = 0; i < n; i++) {
                if (random.nextInt(12) == 0) slope = (random.nextInt(7) - 3) / 4.0;
                level += Math.max(-.75, Math.min(.75, slope));
                y[i] = (int) Math.round(level);
            }
            var holds = new ArrayList<EasyGrade.Hold>();
            holds.add(new EasyGrade.Hold(0, y[0], 1));
            holds.add(new EasyGrade.Hold(n - 1, y[n - 1], 1));
            int[] out = new int[n];
            for (int i = 0; i < n; i++)
                out[i] = at(y, i, holds);
            require(out[0] == y[0] && out[n - 1] == y[n - 1], "an end moved");
            for (int i = 1; i < n; i++) {
                require(Math.abs(out[i] - out[i - 1]) <= 1,
                        "a jump of " + (out[i] - out[i - 1]) + " at " + i + " in round " + round);
                rows++;
                if (i > 1) {
                    if (Math.abs(y[i] - y[i - 2]) == 2) before++;
                    if (Math.abs(out[i] - out[i - 2]) == 2) after++;
                }
                require(Math.abs(out[i] - y[i]) <= EasyGrade.SHIFT + 4, "the road left the land by " + (out[i] - y[i]));
            }
        }
        require(after * 4 < before, "stairs left: " + after + " of " + before);
        System.out.println("Easy grades: rows of stairs " + before + " -> " + after + " of " + rows);
    }

    private static int at(int[] y, int t, Iterable<EasyGrade.Hold> holds) {
        return EasyGrade.at(t, i -> {
            require(Math.abs(i - t) <= EasyGrade.REACH, "looked too far");
            return y[i];
        }, 0, y.length - 1, holds);
    }
}
