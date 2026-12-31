package dev.fourwinds.roads;

import java.util.Objects;
import java.util.function.IntUnaryOperator;

public final class RoadLayout {
    public static final int SPACING = 176;
    static final int MAX_BEND = 23;

    public static final class Point {
        private final int x;
        private final int z;

        public Point(int x, int z) {
            this.x = x;
            this.z = z;
        }

        public int x() { return x; }

        public int z() { return z; }

        public long distanceSquaredToSquare(int cx, int cz, int half) {
            long dx = Math.max(0L, Math.abs((long) cx - x) - half);
            long dz = Math.max(0L, Math.abs((long) cz - z) - half);
            return dx * dx + dz * dz;
        }

        public long distanceSquared(Point other) {
            long dx = (long) x - other.x, dz = (long) z - other.z;
            return dx * dx + dz * dz;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Point)) return false;
            Point rhs = (Point) other;
            return x == rhs.x
                    && z == rhs.z;
        }

        @Override
        public int hashCode() {
            int hash = x;
            hash = 31 * hash + z;
            return hash;
        }

        public int along(boolean eastWest) { return eastWest ? x : z; }

        public int across(boolean eastWest) { return eastWest ? z : x; }

        /** Fewest block steps if a diagonal counts as one. Three east and four south take four steps. */
        public int gridStepsTo(Point other) {
            return Math.max(Math.abs(x - other.x), Math.abs(z - other.z));
        }

        /** Length on the map. The same three blocks east and four south span five blocks. */
        public double straightDistanceTo(Point other) {
            return Math.hypot(other.x - x, other.z - z);
        }
    }

    // Along is the world X coordinate on an east-west leg and Z on a north-south leg. The offset passed to
    // point() is relative to the centre line.
    public interface Path {
        boolean eastWest();

        int center(int along);

        int width();

        /** Seed for the wear pattern and roadside furniture along this route. */
        int route();

        default boolean contains(int along) { return true; }

        default Point point(int along, int offset) {
            int across = center(along) + offset;
            return eastWest() ? new Point(along, across) : new Point(across, along);
        }
    }

    public static int clamp(int value, int min, int max) {
        if (min > max) throw new IllegalArgumentException("Empty road height range");
        return Math.max(min, Math.min(max, value));
    }

    public static double clamp(double value, double min, double max) {
        if (min > max) throw new IllegalArgumentException("Empty road coordinate range");
        return Math.max(min, Math.min(max, value));
    }

    // Give the extra block of an even width to the negative side. Width four covers -2, -1, 0 and 1.
    public static int edge(int width, int side) { return side < 0 ? -(width / 2) : (width - 1) / 2; }

    static int depth(int width, int offset) { return Math.min(offset - edge(width, -1), edge(width, 1) - offset); }

    static final int CONTOUR_STEP = 16;

    // Leave enough run on either side of a lowered station for the road to climb back to its old grade.
    static int groundedKnot(int planned, int left, int right, int ground) {
        int rise = CONTOUR_STEP / 2;
        int spare = Math.max(0, rise - Math.max(0, Math.max(left, right) - planned));
        return Math.max(planned - spare, Math.min(planned, ground + 1));
    }

    public enum Tread { TURF, PATH, EARTH, GRAVEL }

    // Quality counts tenths of a grade. A bridge or crossroads raises the finish, then it drops by up to one
    // grade every FADE rows.
    public static final int FADE = 10, WIDTH_TAPER = 6;
    public static final int TRODDEN = 1, GRAVELLED = 2, PAVED = 3, DRESSED_STONE = 4;

    // Use noise to choose between adjacent grades. A quality of 25 mixes gravel and setts instead of changing
    // every tile in a row at once.
    public static int finishLevel(int quality, int noise) {
        return clamp((quality * 100 + noise * FADE) / (100 * FADE), TRODDEN, DRESSED_STONE);
    }

    // A main road alternates between maintained setts and gravel as its upkeep drifts along the route.
    public static int highwayFinish(int wear) { return GRAVELLED * FADE + clamp((156 - 3 * wear) / 10, 0, FADE); }

    // A lane leaving a five-block stone deck keeps that width for a few rows, then narrows one block at a time.
    public static int taperedWidth(int width, int distance) { return Math.max(width, 5 - distance / WIDTH_TAPER); }

    // A worn track has two wheel ruts and an irregular margin. Sample along the route,
    // so neither the ruts nor a stretch of exposed gravel restarts at a chunk boundary.
    static Tread track(long seed, Path path, int t, int offset) {
        return track(seed, path, t, offset, depth(path.width(), offset));
    }

    // The wheels are two blocks apart. On a four-wide road the centre lies between tiles,
    // so the pair can occupy (-2, 0) or (-1, 1). On the other widths it stays at (-1, 1).
    public static int leftWheelOffset(long salt, int row, int width) {
        if (width != 4) return -1;
        int drift = field(salt + 51, row, 0, 21, 4);
        return drift < 50 ? -2 : -1;
    }

    // The nearer wheel rut of a cart track. The pair drifts one block across the lane now and then,
    // but only on a straight row, so a rut never jumps two blocks where the lane itself steps sideways.
    public static int rut(long seed, Path path, int t) {
        if (path.width() == 3) return -1;
        int row = t;
        for (int back = 0; back < 64 && path.center(row) != path.center(row - 1); back++)
            row--;
        return field(salt(seed, path) + 51, row, 0, 17, 3) < 50 ? -2 : -1;
    }

    public static boolean rutted(long seed, Path path, int t) {
        return path.width() > 3 && field(salt(seed, path) + 163, t, 0, 41, 1) > 38;
    }

    /**
     * Only draw wheel ruts on straight stretches.
     * Alternating the tile offset on a diagonal produces a chequerboard.
     */
    public static boolean straight(Path path, int t) {
        int center = path.center(t);
        for (int d = 1; d <= 4; d++)
            if (path.center(t - d) != center || path.center(t + d) != center) return false;
        return true;
    }

    public static Tread track(long seed, Path path, int t, int offset, int depth) {
        long salt = salt(seed, path);
        int wear = field(salt, t, offset, 7, 2);
        if (rutted(seed, path, t) && straight(path, t)) {
            int first = rut(seed, path, t);
            // Each rut comes and goes, and one wheel can wear a rut where the other has not.
            for (int side = 0; side < 2; side++) {
                if (offset != first + 2 * side || field(salt + 141 + 12 * side, t, 0, 6, 1) <= 38) continue;
                if (wear > 88) return Tread.GRAVEL;
                return wear < 18 ? Tread.EARTH : Tread.PATH;
            }
            if (offset == first + 1 && field(salt + 131, t, 0, 11, 1) > 48 && wear > 22) return Tread.TURF;
        }
        int verge = field(salt + 97, t, 0, 23, 1) < 50 ? -1 : 1;
        if (depth <= 0 && Integer.signum(offset) == verge && field(salt + 113, t, offset, 4, 1) > 58) return Tread.TURF;
        int patch = blotch(salt + 29, t, offset);
        if (patch > 70) return Tread.PATH;
        if (patch < 13 || wear < 7) return Tread.GRAVEL;
        return Tread.EARTH;
    }

    /** Noise in the range 0 to 99. Nearby samples cluster so a threshold selects patches of material. */
    public static int blotch(long seed, int t, int offset) {
        int coarse = field(seed, t, offset, 5, 3), fine = field(seed + 17, t, offset, 3, 2);
        // Stretch the bunched middle of the averaged noise back over the whole range.
        return clamp(50 + (2 * coarse + fine - 148) * 3 / 5, 0, 99);
    }

    public static long salt(long seed, Path path) {
        return seed ^ (path.route() * 0x9e3779b97f4a7c15L) ^ (path.eastWest() ? 4637L : 7607L);
    }

    // Give the four corners of a patch values from 0 to 99. Blend along the road, then across it.
    // Floor division keeps the patch continuous when a coordinate crosses zero.
    public static int field(long seed, int t, int offset, int length, int width) {
        int row = Math.floorDiv(t, length);
        int column = Math.floorDiv(offset, width);
        int along = Math.floorMod(t, length);
        int across = Math.floorMod(offset, width);
        int left = RoadSection.interpolate(roll(seed, row, column, 100),
                roll(seed, row + 1, column, 100), along, length);
        int right = RoadSection.interpolate(roll(seed, row, column + 1, 100),
                roll(seed, row + 1, column + 1, 100), along, length);
        return RoadSection.interpolate(left, right, across, width);
    }

    // Run the turf up to the kerb of a low embankment, then drop one block per row into the field.
    // The ordinary bank still takes over at a cutting or across a deep hollow.
    public static int highwayBank(int distance, int natural, int deck) {
        if (natural < deck && deck - natural <= 4) return Math.max(natural, deck + 1 - distance);
        return bankHeight(distance, natural, deck, true);
    }

    // Measure wear along the route so the same side stays worn through bends.
    public static Tread highwayVerge(long salt, int t, int side, int distance) {
        if (distance > 2) return Tread.TURF;
        int wear = field(salt + 421 * side, t, 0, 4, 1);
        if (distance == 2) return wear > 83 ? Tread.EARTH : Tread.TURF;
        if (wear < 49) return Tread.TURF;
        return wear > 69 ? Tread.GRAVEL : Tread.EARTH;
    }

    public static int bankHeight(int distance, int natural, int deck, boolean soil) {
        if (natural > deck && soil) {
            int slope = deck + (2 * distance + 1) / 3;
            return Math.max(natural - Math.min(5, 7 - distance), Math.min(natural, slope));
        }
        if (soil && deck - natural <= 4) return Math.max(natural, deck - distance);
        return natural;
    }

    /** One wayside stop candidate per two hundred blocks or so of road, at the same rows for every chunk. */
    public static int stopStation(long seed, Path road, int group) {
        long salt = seed ^ (road.eastWest() ? 14387L : 19471L);
        int half = roll(salt, road.route(), group, 2);
        return group * 2 * SPACING + half * SPACING + (3 + roll(salt + 89, road.route(), group, 5)) * 16 + 7;
    }

    private static final class Knot {
        private final int t;
        private final int offset;

        Knot(int t, int offset) {
            this.t = t;
            this.offset = offset;
        }

        double slopeTo(Knot next) { return (next.offset - offset) / (double) (next.t - t); }
    }

    public static final class Road implements Path {
        private final long seed;
        private final boolean eastWest;
        private final int index;
        private final IntUnaryOperator course;

        Road(long seed, boolean eastWest, int index, IntUnaryOperator course) {
            this.seed = seed;
            this.eastWest = eastWest;
            this.index = index;
            this.course = course;
        }

        public long seed() { return seed; }

        @Override
        public boolean eastWest() { return eastWest; }

        public int index() { return index; }

        @Override
        public int route() { return index; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Road)) return false;
            Road rhs = (Road) other;
            return seed == rhs.seed
                    && eastWest == rhs.eastWest
                    && index == rhs.index
                    && Objects.equals(course, rhs.course);
        }

        @Override
        public int hashCode() {
            int hash = Long.hashCode(seed);
            hash = 31 * hash + Boolean.hashCode(eastWest);
            hash = 31 * hash + index;
            hash = 31 * hash + Objects.hashCode(course);
            return hash;
        }

        Road(long seed, boolean eastWest, int index) { this(seed, eastWest, index, null); }

        @Override
        public int width() { return Math.floorMod(index, 3) == 0 ? 5 : 4; }

        private Knot knot(int number) {
            int span = Math.floorDiv(number, 3), part = Math.floorMod(number, 3);
            int start = span * SPACING;
            if (part == 0) return new Knot(start, 0);
            long channel = seed ^ (eastWest ? 531L : 961L);
            int shape = roll(channel, index, span, 12);
            int side = (shape & 1) == 0 ? 1 : -1;
            int t = (part == 1 ? 40 : 122) + roll(channel + 37, index, number, 12);
            int amplitude = 16 + roll(channel + 73, index, number, MAX_BEND - 15);
            if (part == 2 && shape < 8) side = -side;
            if (shape >= 8 && part == 1 + (shape & 1)) amplitude -= 10;
            return new Knot(start + t, side * amplitude);
        }

        private static double tangent(Knot a, Knot b, Knot c) {
            double incoming = a.slopeTo(b), outgoing = b.slopeTo(c);
            if (incoming * outgoing <= 0) return 0;
            return Math.copySign(Math.min(Math.abs(incoming), Math.abs(outgoing)), incoming);
        }

        @Override
        public int center(int along) {
            if (course != null) return course.applyAsInt(along);
            return seedCenter(along);
        }

        int seedCenter(int along) {
            int first = Math.floorDiv(along, SPACING) * 3;
            if (Math.floorMod(along, SPACING) == 0) return index * SPACING;
            if (along >= knot(first + 2).t)
                first += 2;
            else if (along >= knot(first + 1).t) first++;
            Knot a = knot(first), b = knot(first + 1);
            int length = b.t - a.t;
            double f = (along - a.t) / (double) length, g = 1 - f;
            // The curve passes through both knots.
            // Limit its end slopes to keep a tight turn from overshooting the verge.
            double offset = g * g * ((1 + 2 * f) * a.offset + f * length * tangent(knot(first - 1), a, b))
                    + f * f * ((3 - 2 * f) * b.offset - g * length * tangent(a, b, knot(first + 2)));
            return index * SPACING + (int) Math.round(offset);
        }
    }

    // Along the spur, t runs from the turnoff on the trunk road to the village entrance.
    static final class Spur implements Path {
        private final boolean eastWest;
        private final int turn;
        private final int end;
        private final int across;
        private final int bend;
        private final Point village;
        private final boolean pixies;

        Spur(boolean eastWest, int turn, int end, int across, int bend, Point village, boolean pixies) {
            this.eastWest = eastWest;
            this.turn = turn;
            this.end = end;
            this.across = across;
            this.bend = bend;
            this.village = village;
            this.pixies = pixies;
        }

        @Override
        public boolean eastWest() { return eastWest; }

        public int turn() { return turn; }

        public int end() { return end; }

        public int across() { return across; }

        @Override
        public int route() { return across; }

        public int bend() { return bend; }

        public Point village() { return village; }

        public boolean pixies() { return pixies; }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof Spur)) return false;
            Spur rhs = (Spur) other;
            return eastWest == rhs.eastWest
                    && turn == rhs.turn
                    && end == rhs.end
                    && across == rhs.across
                    && bend == rhs.bend
                    && Objects.equals(village, rhs.village)
                    && pixies == rhs.pixies;
        }

        @Override
        public int hashCode() {
            int hash = Boolean.hashCode(eastWest);
            hash = 31 * hash + turn;
            hash = 31 * hash + end;
            hash = 31 * hash + across;
            hash = 31 * hash + bend;
            hash = 31 * hash + Objects.hashCode(village);
            hash = 31 * hash + Boolean.hashCode(pixies);
            return hash;
        }

        boolean inPixieVillage(Point p) {
            return pixies && Math.abs((p.x >> 4) - (village.x >> 4)) <= 1
                    && Math.abs((p.z >> 4) - (village.z >> 4)) <= 1;
        }

        @Override
        public int width() { return 3; }

        @Override
        public boolean contains(int t) { return t >= Math.min(turn, end) && t <= Math.max(turn, end); }

        @Override
        public int center(int t) {
            if (turn == end) return across;
            double f = RoadLayout.clamp((t - turn) / (double) (end - turn), 0, 1);
            double arch = 4 * f * (1 - f);
            return across + (int) Math.round(bend * arch * arch);
        }

        int signTurn() { return turn + Integer.signum(end - turn) * Math.min(6, Math.abs(end - turn)); }

        Point sign() { return point(signTurn(), 3); }

        // Follow the bent approach to the gate. The last stretch to the centre is inside the village.
        int distanceFromSign() {
            double blocks = Math.sqrt(point(end, 0).distanceSquared(village));
            int step = Integer.signum(end - turn);
            for (int t = signTurn(); t != end; t += step) blocks += Math.hypot(1, center(t + step) - center(t));
            return (int) Math.round(blocks);
        }

        boolean near(Point p, int margin) {
            int t = p.along(eastWest);
            return t >= Math.min(turn, end) - margin && t <= Math.max(turn, end) + margin
                    && Math.abs(p.across(eastWest) - across) <= margin + Math.abs(bend);
        }
    }

    static Road band(long seed, boolean eastWest, Point p) {
        return new Road(seed, eastWest, Math.floorDiv(p.across(eastWest) + SPACING / 2, SPACING));
    }

    static Road nearest(long seed, boolean eastWest, Point p) {
        int across = p.across(eastWest), along = p.along(eastWest);
        int index = Math.floorDiv(across, SPACING);
        Road a = new Road(seed, eastWest, index), b = new Road(seed, eastWest, index + 1);
        return Math.abs(a.center(along) - across) <= Math.abs(b.center(along) - across) ? a : b;
    }

    // Interpolate maintenance along the route, so a worn stretch survives bends and chunk boundaries.
    public static int wear(long seed, Path path, int along) {
        int span = path.width() <= 3 ? 22 : path.width() == 5 ? 56 : 38;
        int route = path.route();
        long salt = seed ^ (path.eastWest() ? 88279L : 99709L);
        int i = Math.floorDiv(along, span), f = Math.floorMod(along, span);
        int a = roll(salt, route, i, 100), b = roll(salt, route, i + 1, 100);
        return (a * (span - f) + b * f) / span;
    }

    static Spur toRoad(long seed, Point door, boolean eastWest, Point village, boolean pixies) {
        int end = door.along(eastWest), across = door.across(eastWest);
        int turn = nearest(seed, !eastWest, door).center(across);
        int bend = (roll(seed, door.x, door.z, 21) - 10) * Math.min(40, Math.abs(end - turn)) / 40;
        return new Spur(eastWest, turn, end, across, bend, village, pixies);
    }

    public static int roll(long seed, int x, int z, int bound) {
        long h = seed ^ (x * 0x9e3779b97f4a7c15L) ^ (z * 0xc2b2ae3d27d4eb4fL);
        h = (h ^ (h >>> 30)) * 0xbf58476d1ce4e5b9L;
        h = (h ^ (h >>> 27)) * 0x94d049bb133111ebL;
        return (int) Long.remainderUnsigned(h ^ (h >>> 31), bound);
    }
}
