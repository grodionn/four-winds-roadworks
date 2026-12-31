package dev.fourwinds.roads.route;

import dev.fourwinds.roads.RoadLayout;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

/** The edge of a half step can turn across the road, with the centre staying at the surveyed height. */
final class StepContours {
    private static final int BACK = 16, CLEAR = 4, REACH = 4;

    // Bits 0..8 select the columns. An early step also remembers how many rows back its flight began.
    private static final int BITS = 2 * REACH + 1;

    interface Rows {
        int center(int t);

        int grade(int t);

        boolean open(int t);
    }

    private StepContours() {}

    static final int MOST = 2;
    private static final int LOOK = 6, TIGHT = 18, LAG = 4;
    static final double SLANT = 0.2;

    static double slope(Rows rows, int t) { return (rows.center(t + LOOK) - rows.center(t - LOOK)) / (2.0 * LOOK); }

    /**
     * On a diagonal, borrow a neighbouring row's height so the step runs across the direction of travel. Reduce
     * the shift near a bridge or the end of the road.
     */
    static byte[] turns(Rows rows, int first, int last) {
        byte[] out = null;
        for (int t = first; t <= last; t++) {
            int turns = turns(rows, t);
            if (turns == 0) continue;
            if (out == null) out = new byte[last - first + 1];
            out[t - first] = (byte) turns;
        }
        return out;
    }

    private static int turns(Rows rows, int t) {
        if (!tight(rows, t)) return free(rows, t);
        // Use one angle for the whole flight.
        // Changing it between consecutive steps can remove the only flat tile between them.
        int[] run = run(rows, t);
        if (run == null) return 0;
        int a = run[0] - 1, b = run[1] + 1, aside = rows.center(b) - rows.center(a), way = Integer.signum(aside);
        boolean ahead = Math.abs(aside) < SLANT * (b - a);
        if (way == 0) way = RoadLayout.roll(rows.center(a), a, rows.grade(a), 2) == 0 ? -1 : 1;
        boolean back = false, open = true;
        for (int u = a; u < b; u++)
            back |= (rows.center(u + 1) - rows.center(u)) * way < 0;
        for (int u = a; u <= b; u++)
            open &= level(rows, u);
        int free = 0;
        while (!back && open && free <= 3 * MOST + 2 && level(rows, b + free) && level(rows, a - free))
            free++;
        int most = Math.min(ahead ? 1 : MOST, free / 3 - 1);
        return most > 0 ? way * most : lag(rows, t, a, b);
    }

    // At a bend or bridge, only let the shoulder lag if it has a level stretch to catch up on. Keep the same
    // world column on the shoulder until then.
    private static int lag(Rows rows, int t, int a, int b) {
        for (int from = -1; from <= 1; from += 2) {
            int near = from < 0 ? a : b, far = from < 0 ? b : a, s = far + from;
            for (int d = 1; d <= 5; d++)
                if (!level(rows, far - from * d)) s = far;
            if (s == far || !level(rows, far)) continue;
            while (s != near && level(rows, s + from))
                s += from;
            if ((t - s) * from > 0 || t == far || t == s) continue;
            int side = 0;
            boolean swings = false;
            for (int u = s; u != far; u -= from) {
                int aside = Integer.signum(rows.center(u) - rows.center(u - from));
                if (aside == 0) continue;
                swings |= side != 0 && side != aside;
                side = aside;
            }
            if (swings) continue;
            if (side == 0) side = RoadLayout.roll(rows.center(far), far, rows.grade(far), 2) == 0 ? -1 : 1;
            return side * (from < 0 ? LAG : LAG + 1);
        }
        return 0;
    }

    private static int free(Rows rows, int t) {
        int way = way(rows, t), free = 0;
        if (way == 0) return 0;
        while (free <= 3 * MOST + 2 && gentle(rows, t + free, way) && gentle(rows, t - free, way))
            free++;
        return way * Math.max(0, Math.min(MOST, free / 3 - 1));
    }

    static int[] run(Rows rows, int t) {
        int a = t, b = t;
        if (tight(rows, t)) {
            while (b - a <= TIGHT && tight(rows, a - 1))
                a--;
            while (b - a <= TIGHT && tight(rows, b + 1))
                b++;
        }
        return b - a > TIGHT ? null : new int[]{a, b};
    }

    private static boolean tight(Rows rows, int t) {
        return narrow(rows, t) || narrow(rows, t - 1) || narrow(rows, t + 1);
    }

    private static boolean narrow(Rows rows, int t) {
        int y = floor(rows, t), n = 1;
        while (n < 4 && floor(rows, t - n) == y)
            n++;
        for (int d = 1; n < 4 && floor(rows, t + d) == y; d++)
            n++;
        return n < 4;
    }

    private static int way(Rows rows, int t) {
        double slope = slope(rows, t);
        return Math.abs(slope) < SLANT ? 0 : slope > 0 ? 1 : -1;
    }

    private static boolean gentle(Rows rows, int t, int way) {
        return way(rows, t) == way && level(rows, t);
    }

    private static boolean level(Rows rows, int t) {
        return rows.open(t) && Math.abs(rows.grade(t + 1) - rows.grade(t - 1)) <= 1;
    }

    /** Signed row offset for a tile at {@code off} blocks from the centre. */
    static int turn(int turns, int off) {
        int most = Math.abs(turns);
        if (most >= LAG) return off * Integer.signum(turns) < 1 ? 0 : most == LAG ? -1 : 1;
        return RoadLayout.clamp(Math.floorDiv(off * Integer.signum(turns) + 1, 2), -most, most);
    }

    /** A slab sits on the lower of the two floors it joins. */
    static int floor(Rows rows, int t) {
        int y = rows.grade(t), prev = rows.grade(t - 1), next = rows.grade(t + 1);
        return prev < y && next == y || next < y && prev == y ? y - 1 : y;
    }

    /**
     * Positive masks start the upper floor a row early. Negative masks extend the lower floor. Read an extra
     * step at both ends so adjacent segments agree.
     */
    static short[] shape(Rows rows, long salt, int width, int first, int last) {
        short[] line = null;
        for (int t = first - 1; t <= last + 1; t++) {
            int y = rows.grade(t), prev = rows.grade(t - 1), next = rows.grade(t + 1);
            int rise = prev == y - 1 && next == y ? 1 : next == y - 1 && prev == y ? -1 : 0;
            // Leave stairs and a two-row crest alone. Both ends of that crest can already be slabs.
            if (rise == 0 || rows.grade(t + 2 * rise) < y || !clear(rows, t)) continue;
            int run = flight(rows, t, rise, y);
            if (run < 0 || turned(rows, t - rise * (run + 1), t + 2 * rise)) continue;
            int foot = t - rise * run;
            int turn = rows.center(foot + 3 * rise) - rows.center(foot - 3 * rise);
            int lean = lean(salt, foot, turn, width);
            boolean room = run == 0 && lean != 0 && rows.grade(t + 2 * rise) == y && rows.grade(t + 3 * rise) == y
                    && rows.open(t + (CLEAR + 1) * rise);
            int early = 0, late = 0;
            for (int off = -REACH; off <= REACH; off++) {
                if (off == 0) continue;
                int across = rows.center(t) + off;
                if (leads(lean, across - rows.center(foot)) && beside(rows, t, rise, run, across))
                    early |= 1 << (REACH + off);
                // Offset on the next row can refer to a different column on a bend.
                if (room && leads(-lean, rows.center(t + rise) + off - rows.center(t))) late |= 1 << (REACH + off);
            }
            if (early == 0 && late == 0) continue;
            if (line == null) line = new short[last - first + 1];
            if (early != 0 && t >= first && t <= last) line[t - first] = (short) (early | run << BITS);
            int high = t + rise;
            if (late != 0 && high >= first && high <= last) line[high - first] = (short) -late;
        }
        return line;
    }

    static int shift(short[] line, int row, int offset) {
        if (line == null) return 0;
        int mask = line[row];
        return (Math.abs(mask) & (1 << (REACH + offset))) == 0 ? 0 : Integer.signum(mask);
    }

    // A junction leaves a step square. Moving a later one without it would put two ascending slabs
    // side by side, a full block apart. Follow the same column to the foot of this flight, allowing
    // the widest reach of a lane on a bend. Only the route lines are needed, never neighbouring chunks.
    static int shift(short[] line, int row, int offset, Path road, Point p, int rise, List<? extends Path> roads) {
        int move = shift(line, row, offset);
        if (move <= 0 || roads.size() < 2) return move;
        int run = line[row] >> BITS;
        if (run == 0) return move;
        int t = p.along(road.eastWest()), across = p.across(road.eastWest());
        for (int i = 0; i < roads.size(); i++) {
            var other = roads.get(i);
            if (other == road) continue;
            if (other.eastWest() != road.eastWest()) {
                if (!other.contains(across)) continue;
                int back = (t - other.center(across)) * rise;
                if (back >= 2 - REACH && back <= run + REACH) return 0;
            } else
                for (int d = 2; d <= run; d += 2) {
                    int at = t - d * rise;
                    if (other.contains(at) && Math.abs(other.center(at) - across) <= REACH) return 0;
                }
        }
        return move;
    }

    private static boolean turned(Rows rows, int a, int b) {
        for (int t = Math.min(a, b); t <= Math.max(a, b); t++)
            if (turns(rows, t) != 0) return true;
        return false;
    }

    private static boolean clear(Rows rows, int t) {
        for (int d = -CLEAR; d <= CLEAR; d++)
            if (!rows.open(t + d)) return false;
        return true;
    }

    // A rise every other row uses all the room available. All preceding steps of this flight
    // must move with this one, back to where there is a spare flat row. Otherwise leave it alone.
    private static int flight(Rows rows, int t, int rise, int y) {
        for (int d = 0; d <= BACK; d += 2, y--) {
            int row = t - d * rise;
            if (rows.grade(row - 2 * rise) != y - 1) return -1;
            int below = rows.grade(row - 3 * rise);
            if (below >= y - 1) return d;
            if (below != y - 2 || !rows.open(row - (CLEAR + 1) * rise) || !rows.open(row - (CLEAR + 2) * rise))
                return -1;
        }
        return -1;
    }

    // Follow the same column down the flight. Never borrow space from the centre of a turning road.
    private static boolean beside(Rows rows, int t, int rise, int run, int across) {
        for (int d = 0; d <= run + 1; d++) {
            int off = across - rows.center(t - d * rise);
            if (off == 0 || Math.abs(off) > REACH) return false;
        }
        return true;
    }

    // Lead with the uphill side on bends. On a straight both edges can lead together.
    private static int lean(long salt, int row, int turn, int width) {
        int patch = RoadLayout.roll(salt + 397, Math.floorDiv(row, 8), 0, 5);
        if (width >= 5 && Math.abs(turn) < 2 && patch == 0) return 0;
        int side = Math.abs(turn) >= 2 ? turn : RoadLayout.field(salt + 413, row, 0, 10, 1) - 50;
        return (side < 0 ? -1 : 1) * (width >= 5 && patch < 2 ? 2 : 1);
    }

    private static boolean leads(int lean, int off) {
        return lean == 0 ? Math.abs(off) >= 2 : lean > 0 ? off >= lean : off <= lean;
    }
}
