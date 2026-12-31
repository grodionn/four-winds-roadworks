package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadSection;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.List;

/**
 * Add small bends after routing. Anchor the movement to the world so shared stretches stay together. Hold the
 * ends, water crossings and rows near obstructions in place.
 */
final class RouteSway {
    static final int MOST = 5;
    private static final int LOOK = 5, STILL = 4, EASE = 10;

    private static final double BEND = 0.3;

    private RouteSway() {}

    static List<PlannedLeg> sway(List<PlannedLeg> legs, SearchGround land, RoutePlanner.Ground ground) {
        var out = new ArrayList<PlannedLeg>(legs.size());
        for (var leg : legs) {
            var centers = ground.softBends() ? rounded(leg, land, ground) : sway(leg, land, ground);
            out.add(centers == null ? leg
                    : new PlannedLeg(leg.eastWest(), leg.start(), centers, leg.stations(), leg.elevations(),
                            leg.reversed()));
        }
        return out;
    }

    // Ease a dry stretch into its bends, while holding the original line at water and at both ends.
    private static int[] rounded(PlannedLeg leg, SearchGround land, RoutePlanner.Ground ground) {
        int[] old = leg.centers();
        int n = old.length;
        if (n < 2 * (STILL + EASE)) return null;
        int[] far = new int[n];
        double[] aim = new double[n];
        boolean ew = leg.eastWest();
        boolean bank = false;
        double left = 0, right = 0;
        int anchor = 0, until = 0;
        for (int i = 0; i < n; i++) {
            int t = leg.start() + i, c = old[i], x = ew ? t : c, z = ew ? c : t;
            // Look at the bend on the same lattice as the ground, then interpolate between samples.
            if (i == until && i < n - 1) {
                anchor = i;
                until = Math.min(n - 1, i + LOOK - Math.floorMod(t, LOOK));
                left = i == 0 ? drift(x, z, t) : right;
                int next = leg.start() + until, across = old[until];
                right = drift(ew ? next : across, ew ? across : next, next);
            }
            // Average the guide before rounding it to blocks. Repeated diagonal steps should read as one curve.
            int mean = 0;
            for (int d = -6; d <= 6; d++)
                mean += (old[Math.max(0, Math.min(n - 1, i + d))] - c) * (7 - Math.abs(d));
            double drift = left + (right - left) * (i - anchor) / (until - anchor);
            aim[i] = RoadLayout.clamp(mean / 49.0 + drift, -MOST, MOST);
            far[i] = Math.min(i, n - 1 - i);
            // SearchGround samples water on a four-block grid. Reuse the four corners within one cell.
            if (i == 0 || (t & 3) == 0 || (c >> 2) != (old[i - 1] >> 2))
                bank = land.water(x, z) || land.water(x + 4, z + 4) || land.water(x + 4, z) || land.water(x, z + 4);
            if (bank) far[i] = -1;
        }
        // A bend can end just inside a building or a hillside, between the regular soundings.
        // Bound the neighbouring rows on both sides of each sounding, including a change of direction.
        for (int i = Math.floorMod(-leg.start(), LOOK); i < n; i += LOOK) {
            if (far[i] <= STILL) continue;
            int t = leg.start() + i, c = old[i], leftmost = c, rightmost = c;
            for (int j = Math.max(0, i - LOOK + 1); j <= Math.min(n - 1, i + LOOK - 1); j++) {
                int by = (int) Math.round(aim[j]);
                if (by < 0) leftmost = Math.min(leftmost, old[j] + by - 2);
                if (by > 0) rightmost = Math.max(rightmost, old[j] + by + 2);
            }
            if (leftmost < c && !shoulder(leg, t, Math.max(c - MOST - 2, leftmost), ground)
                    || rightmost > c && !shoulder(leg, t, Math.min(c + MOST + 2, rightmost), ground))
                far[i] = -1;
        }
        int[] low = new int[n], high = new int[n], checked = old;
        // A stream can lie wholly between four-block survey points. Check only a moved centre,
        // then let the neighbouring bends settle again around any newly held row.
        for (int pass = 0; pass < 3; pass++) {
            int[] line = draw(old, aim, far, low, high);
            boolean held = false;
            for (int i = 0; i < n; i++) {
                if (i >= 6 && i < n - 6 && corner(line, i) && !corner(old, i)) {
                    for (int j = i - 6; j <= i + 6; j++)
                        aim[j] *= .5;
                    held = true;
                }
                if (line[i] == old[i] || line[i] == checked[i]) continue;
                int t = leg.start() + i, x = ew ? t : line[i], z = ew ? line[i] : t;
                if (ground.wet(x, z) || ground.occupied(x, z, grade(leg, t)) > 0) {
                    far[i] = -1;
                    held = true;
                }
            }
            if (!held) return java.util.Arrays.equals(old, line) ? null : line;
            checked = line;
        }
        return null;
    }

    // The chords are (6, a) and (6, b). At 45 degrees the absolute cross product equals the dot product. Larger
    // turns need a fixed centre.
    private static boolean corner(int[] line, int i) {
        int a = line[i] - line[i - 6], b = line[i + 6] - line[i];
        return 6 * Math.abs(a - b) >= 36 + a * b;
    }

    // The grade was surveyed before the bend. Reuse it instead of sounding the original centre again.
    private static int grade(PlannedLeg leg, int t) {
        int[] stations = leg.stations(), y = leg.elevations();
        int i = java.util.Arrays.binarySearch(stations, t);
        if (i >= 0) return y[i];
        i = -i - 2;
        return RoadSection.interpolate(y[i], y[i + 1], t - stations[i], stations[i + 1] - stations[i]);
    }

    private static boolean shoulder(PlannedLeg leg, int t, int c, RoutePlanner.Ground ground) {
        int x = leg.eastWest() ? t : c, z = leg.eastWest() ? c : t;
        int there = ground.column(x, z), y = Column.top(there);
        return !Column.wet(there) && Math.abs(y - grade(leg, t)) <= 3 && ground.occupied(x, z, y) <= 0;
    }

    private static int[] draw(int[] old, double[] aim, int[] far, int[] low, int[] high) {
        int n = old.length;
        int[] line = new int[n];
        for (int i = 1; i < n; i++)
            far[i] = Math.min(far[i], far[i - 1] + 1);
        for (int i = n - 2; i >= 0; i--)
            far[i] = Math.min(far[i], far[i + 1] + 1);
        // Solve from the far end first. Even on a diagonal the next fixed approach must be reachable
        // in steps of at most one block. The forward pass then picks the nearest feasible centre.
        for (int i = n - 1; i >= 0; i--) {
            int room = far[i] <= STILL ? 0 : MOST;
            low[i] = old[i] - room;
            high[i] = old[i] + room;
            if (i < n - 1) {
                low[i] = Math.max(low[i], low[i + 1] - 1);
                high[i] = Math.min(high[i], high[i + 1] + 1);
            }
        }
        for (int i = 0; i < n; i++) {
            double share = RoadLayout.clamp((far[i] - STILL) / 14.0, 0, 1);
            share = share * share * (3 - 2 * share);
            double want = old[i] + share * aim[i];
            int last = i == 0 ? old[0] : line[i - 1];
            int pick = Math.abs(want - last) < .54 ? last : (int) Math.round(want);
            line[i] = RoadLayout.clamp(pick, Math.max(last - 1, low[i]), Math.min(last + 1, high[i]));
        }
        // Rounding near a peak can send the line out for a few rows and immediately back.
        // Trim only those runs that are entirely clear of held rows.
        for (int i = 1; i < n - 1; i++) {
            if (line[i] == line[i - 1]) continue;
            int j = i;
            while (j < n && j - i < 6 && line[j] == line[i] && far[j] > STILL && Math.abs(old[j] - line[i - 1]) <= MOST)
                j++;
            if (j < n && line[j] == line[i - 1] && j - i <= 5) {
                java.util.Arrays.fill(line, i, j, line[i - 1]);
                // A short peak can sit on a second, equally short peak.
                i = Math.max(0, i - 6);
            }
        }
        return line;
    }

    private static double drift(int x, int z, int t) {
        double row = t / 33.0 + wave(x, z, 91, 0x5a13L) * .55;
        int k = (int) Math.floor(row);
        double part = row - k;
        part = part * part * (3 - 2 * part);
        double lift = 3 + wave(x, z, 40, 0x5a14L) * 1.5;
        return ((k & 1) == 0 ? 1 : -1) * (2 * part - 1) * lift + wave(x, z, 56, 0x5a11L) * 2.75;
    }

    private static int[] sway(PlannedLeg leg, SearchGround land, RoutePlanner.Ground ground) {
        int[] old = leg.centers();
        int n = old.length;
        if (n < 2 * (STILL + EASE)) return null;
        double[] drift = new double[n], room = new double[n];
        int[] far = new int[n];
        for (int i = 0; i < n; i++) {
            int t = leg.start() + i, x = leg.eastWest() ? t : old[i], z = leg.eastWest() ? old[i] : t;
            drift[i] = drift(x, z);
            far[i] = Math.min(i, n - 1 - i) + STILL - 2;
            if (land.water(x, z) || land.water(x + 4, z + 4)) far[i] = 0;
            // On a slope, limit the sideways shift to ground near the surveyed height.
            room[i] = MOST;
            if (i % LOOK == 0)
                for (double part : new double[]{1, 0.6, 0.3, 0}) {
                    room[i] = Math.abs(drift[i]) * part;
                    if (part == 0 || level(leg.eastWest(), t, old[i], (int) Math.round(drift[i] * part), land, ground))
                        break;
                }
        }
        for (int i = 1; i < n; i++) {
            far[i] = Math.min(far[i], far[i - 1] + 1);
            room[i] = Math.min(room[i], room[i - 1] + BEND);
        }
        for (int i = n - 2; i >= 0; i--) {
            far[i] = Math.min(far[i], far[i + 1] + 1);
            room[i] = Math.min(room[i], room[i + 1] + BEND);
        }
        int[] line = new int[n];
        boolean moved = false;
        for (int i = 0; i < n; i++) {
            double share = Math.max(0, Math.min(1, (far[i] - STILL) / (double) EASE));
            share = share * share * (3 - 2 * share);
            double mean = 0;
            for (int d = -4; d <= 4; d++)
                mean += old[Math.max(0, Math.min(n - 1, i + d))];
            double want = old[i] + share * (mean / 9 - old[i] + Math.max(-room[i], Math.min(room[i], drift[i])));
            int last = i == 0 ? old[0] : line[i - 1];
            line[i] = share == 0 ? old[i] : Math.abs(want - last) <= 0.65 ? last : (int) Math.round(want);
        }
        // A road moves at most one block across in each row.
        for (int i = 1; i < n; i++)
            line[i] = Math.max(line[i - 1] - 1, Math.min(line[i - 1] + 1, line[i]));
        if (line[n - 1] != old[n - 1]) line[n - 1] = old[n - 1];
        for (int i = n - 2; i >= 0; i--)
            line[i] = Math.max(line[i + 1] - 1, Math.min(line[i + 1] + 1, line[i]));
        if (line[0] != old[0]) return null;
        for (int i = 0; i < n; i++)
            moved |= line[i] != old[i];
        return moved ? line : null;
    }

    // Check one block beyond the proposed centre so the new edge doesn't clip water or a wall.
    private static boolean level(boolean eastWest, int t, int center, int by, SearchGround land,
            RoutePlanner.Ground ground) {
        int here = Column.top(ground.column(eastWest ? t : center, eastWest ? center : t));
        int side = by < 0 ? -1 : 1, c = center + by + side * 2, x = eastWest ? t : c, z = eastWest ? c : t;
        if (land.water(x, z)) return false;
        int there = ground.column(x, z);
        return !Column.wet(there) && Math.abs(Column.top(there) - here) <= 3
                && ground.occupied(x, z, Column.top(there)) <= 0;
    }

    private static double drift(int x, int z) {
        double d = wave(x, z, 29, 0x5a11L) * 8 + wave(x, z, 13, 0x5a12L) * 1.6;
        return Math.max(-MOST, Math.min(MOST, d));
    }

    // Smooth noise from -1 to 1 with features of about {@code size} blocks.
    private static double wave(int x, int z, int size, long salt) {
        int i = Math.floorDiv(x, size), j = Math.floorDiv(z, size);
        double a = Math.floorMod(x, size) / (double) size, b = Math.floorMod(z, size) / (double) size;
        a = a * a * (3 - 2 * a);
        b = b * b * (3 - 2 * b);
        double near = corner(salt, i, j) * (1 - a) + corner(salt, i + 1, j) * a,
                next = corner(salt, i, j + 1) * (1 - a) + corner(salt, i + 1, j + 1) * a;
        return near * (1 - b) + next * b;
    }

    private static double corner(long salt, int i, int j) { return RoadLayout.roll(salt, i, j, 2001) / 1000.0 - 1; }
}
