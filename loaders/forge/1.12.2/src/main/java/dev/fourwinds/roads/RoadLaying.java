package dev.fourwinds.roads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** One server tick can involve several players. Check permissions and paving before changing each block. */
final class RoadLaying<W, P, S, G, I, K> {
    static final RoadConfig.Flag TOOLS = RoadConfig.flag("roadTools", true,
            "Rammers: a tool that lays a road where the player who carries it walks. false stops every rammer on this "
                    + "server; roads already laid stay. Operators can also stop them for a while with /fourwinds rammers off.");
    static final RoadConfig.Whole BUDGET = RoadConfig.whole("roadToolBudget", 1000, 0, 20000,
            "The time, in microseconds of every server tick (a tick is 50,000), that all rammers together may spend "
                    + "laying road. 1000 is enough for several players riding at full speed.");
    static final RoadConfig.Whole SLOWDOWN = RoadConfig.whole("roadToolSlowdown", 40, 1, 49,
            "When the server's average tick is slower than this many milliseconds, rammers work more slowly, and at "
                    + "50 they wait until the server catches up.");
    static final RoadConfig.Flag EARTHWORKS = RoadConfig.flag("roadToolEarthworks", false,
            "Rammers keep the road's grade: they dig through a rise and bank up a hollow with earth from the player's "
                    + "inventory. false (the default): the road only replaces the top blocks of the ground as it lies, and "
                    + "nothing is dug out or built up.");
    static final RoadConfig.Whole PAVING = RoadConfig.whole("roadToolPaving", 1, 0, 64,
            "Blocks of road laid with one block of paving (roadbed, setts, paving bricks). 1: every block of road uses "
                    + "one. 0 lays road without paving.");

    /** How far ahead of the walker the road reaches, in blocks. */
    private static final double LEAD = 1.5;
    /** The line is stamped on when its end has moved this far. */
    private static final double STEP = 0.5;
    /** Columns a crew may have waiting. */
    private static final int QUEUE = 4096;
    /** A column with a creature in the way is tried again after this many ticks, this many times. */
    private static final int RETRY_TICKS = 10, RETRIES = 30;
    /** A stretch is written to the log at least every this many columns. */
    private static final int LOG_EVERY = 256;
    private static final int FULL_TICK_MS = 50;

    /** QA counters since the server started: columns laid, nanoseconds spent, blocks dug and banked, half blocks laid. */
    static long laid, spentNanos, dug, banked, halves, followed, retried;
    /** QA counters of columns left: no ground, in the way, too deep or high, water, no earth, no paving, a road. */
    static long noGround, notSoft, tooFar, wet, noEarth, noPaving, existing;
    /** QA: what was in the way where a column was left, filled only during the rammer check. */
    static final Map<String, Integer> HARD = new TreeMap<>();
    /** QA: names a block for {@link #HARD}; set by the rammer check. */
    static volatile java.util.function.Function<Object, String> hardName;

    final RammerPlatform<W, P, S, G, I, K> mc;
    private final Map<UUID, Crew> crews = new LinkedHashMap<>();
    private int turn;

    RoadLaying(RammerPlatform<W, P, S, G, I, K> mc) { this.mc = mc; }

    /** Rammers work on this server: neither the settings file nor an operator has stopped them. */
    static boolean enabled() {
        return TOOLS.get() && !RammerSwitch.off();
    }

    /**
     * At the end of every server tick, on every loader: follows each player who carries a working rammer, lays what
     * the budget allows, and forgets the grounds of the road blocks broken in this tick.
     */
    void tick(Object server) {
        if (!crews.isEmpty() || enabled()) for (P player : mc.players(server))
            observe(player);
        work(server);
        RoadBases.endOfTick();
    }

    /** Every server tick, for every player. */
    void observe(P player) {
        I stack = mc.workingRammer(player);
        Crew crew = crews.get(mc.uuid(player));
        if (stack == null || !enabled()) {
            if (crew != null) crew.ending = true;
            return;
        }
        RoadGrade grade = mc.rammerGrade(stack);
        // A respawn can keep the UUID but replace the player object. Finish the old stretch before laying more.
        if (crew == null || crew.level != mc.level(player) || crew.grade != grade || crew.player != player) {
            if (crew != null) crew.endStretch();
            crew = new Crew(player, grade);
            crews.put(mc.uuid(player), crew);
        }
        crew.ending = false;
        crew.stack = stack;
        crew.follow(player);
    }

    /** At the end of every server tick. */
    void work(Object server) {
        if (crews.isEmpty()) return;
        long start = System.nanoTime();
        long budget = enabled() ? budgetNanos(server) : 0;
        List<Crew> list = new ArrayList<>(crews.values());
        for (Crew crew : list)
            crew.retryDue();
        if (budget > 0) {
            long end = start + budget;
            int first = Math.floorMod(turn++, list.size());
            boolean busy = true;
            outer: while (busy) {
                busy = false;
                for (int i = 0; i < list.size(); i++) {
                    Crew crew = list.get((first + i) % list.size());
                    if (crew.stopped || crew.queue.isEmpty()) continue;
                    busy = true;
                    crew.layNext();
                    if (System.nanoTime() >= end) break outer;
                }
            }
        }
        spentNanos += System.nanoTime() - start;
        crews.values().removeIf(c -> {
            boolean done = c.stopped || mc.removed(c.player) || !enabled()
                    || c.ending && c.queue.isEmpty() && c.retry.isEmpty();
            if (done) c.endStretch();
            return done;
        });
    }

    long budgetNanos(Object server) {
        double micros = BUDGET.get();
        double tick = mc.tickMillis(server);
        int slow = SLOWDOWN.get();
        if (tick >= FULL_TICK_MS) return 0;
        if (tick > slow) micros *= (FULL_TICK_MS - tick) / (FULL_TICK_MS - slow);
        return (long) (micros * 1000);
    }

    void forget(P player) {
        Crew crew = crews.remove(mc.uuid(player));
        if (crew != null) crew.endStretch();
    }

    void clear() {
        for (Crew crew : crews.values())
            crew.endStretch();
        crews.clear();
    }

    /** A block of earth from the inventory a bank of this grade may use: the ground it places, or null. */
    G earth(I stack, RoadGrade grade) {
        return mc.empty(stack) ? null : mc.earth(stack, grade);
    }

    /**
     * Which of its grade's blocks a block of road shows, in the pattern of the generated roads: broad worn or mossy
     * patches, smaller mends and the odd stone, nothing in rows. The same numbers as on the newer versions.
     */
    static int look(long seed, RoadGrade grade, boolean edge, int x, int z) {
        long salt = seed ^ 0x52414d4d4552L ^ grade.ordinal() * 0x9e3779b97f4a7c15L;
        int patch = RoadLayout.blotch(salt, x, z), mend = RoadLayout.blotch(salt + 223, x, z);
        int stone = RoadLayout.roll(salt + 71, x, z, 100);
        switch (grade) {
            // Trodden earth: a smooth tread, rough where it is less used, a little gravel kicked in.
            case TRACK:
                return edge ? (patch < 30 ? 1 : stone < 6 ? 2 : 0) : (patch > 72 ? 1 : stone < 4 ? 2 : 0);
            // Gravel over earth, worn through to the earth in blotches, trodden smooth at their heart.
            case LANE:
                return patch > 86 ? 2 : patch > (edge ? 52 : 68) ? 1 : 0;
            // Setts with a kerb: mossy stones and squarer mends here and there.
            case ROAD:
                return edge ? (patch > 78 ? 1 : 0) : mend > 84 ? 2 : stone < 9 ? 1 : 0;
            // Dressed stone with a smooth kerb, the odd mossy block and a few setts.
            default:
                return edge ? (patch > 86 ? 1 : 0) : stone < 10 ? 1 : stone >= 86 ? 2 : 0;
        }
    }

    /** A column of road: where, the height of the road's top in half blocks, whether it is the road's edge. */
    static final class Column {
        final int x, z, level, tries;
        final boolean edge;
        final long due;

        Column(int x, int z, int level, boolean edge, int tries, long due) {
            this.x = x;
            this.z = z;
            this.level = level;
            this.edge = edge;
            this.tries = tries;
            this.due = due;
        }

        Column again(long now) { return new Column(x, z, level, edge, tries + 1, now + RETRY_TICKS); }
    }

    /** A new crew for the rammer check, which walks it by hand. */
    Crew crew(P player, RoadGrade grade, I stack) {
        Crew crew = new Crew(player, grade);
        crew.stack = stack;
        return crew;
    }

    /** The road one player is laying. */
    final class Crew {
        final P player;
        final W level;
        final RoadGrade grade;
        I stack;
        boolean ending, stopped;
        /** The walker as last seen, and the way they are going (a unit vector). */
        private double px = Double.NaN, py, pz, hx, hz;
        /** Where the road's centre line reaches, and its height there in half blocks. */
        private double cx = Double.NaN, cz, cl;
        final ArrayDeque<Column> queue = new ArrayDeque<>();
        final ArrayDeque<Column> retry = new ArrayDeque<>();
        private final LinkedHashSet<Long> recent = new LinkedHashSet<>();
        private final long[] told = new long[4];
        /** Blocks of road the last paving block still lays. */
        private int credit;
        /** The stretch for the log. */
        private int columns, stretchDug, stretchBanked, minX, minY, minZ, maxX, maxY, maxZ;
        private boolean boxed;
        /** The height of the top block of the column just laid. */
        private int shown;

        Crew(P player, RoadGrade grade) {
            this.player = player;
            this.level = mc.level(player);
            this.grade = grade;
            Arrays.fill(told, Long.MIN_VALUE);
        }

        /** Follows the walker: called every tick while the rammer works. */
        void follow(P player) {
            if (!mc.onFoot(player)) {
                pause();
                return;
            }
            double x = mc.x(player), y = mc.y(player), z = mc.z(player);
            if (Double.isNaN(px)) {
                begin(x, y, z, mc.yaw(player));
                return;
            }
            double dx = x - px, dz = z - pz, d2 = dx * dx + dz * dz;
            if (d2 > 16 * 16 || Math.abs(y - py) > 24) {
                pause();
                begin(x, y, z, mc.yaw(player));
                return;
            }
            if (d2 < 0.04) return;
            double d = Math.sqrt(d2);
            double nx = hx + dx / d, nz = hz + dz / d, n = Math.hypot(nx, nz);
            if (n > 1e-3) {
                hx = nx / n;
                hz = nz / n;
            }
            px = x;
            py = y;
            pz = z;
            reach();
        }

        // A new stretch: road under the walker and ahead of them, the way they face.
        private void begin(double x, double y, double z, float yaw) {
            px = x;
            py = y;
            pz = z;
            double a = Math.toRadians(yaw);
            hx = -Math.sin(a);
            hz = Math.cos(a);
            double ground = groundAt(x, z, 2 * y);
            cl = Double.isNaN(ground) ? Math.round(2 * y) : ground;
            cx = x;
            cz = z;
            disc(x, z, (int) Math.round(cl), hx, hz);
            reach();
        }

        // The walker left the ground for the air or the water: the next step starts a new stretch.
        private void pause() {
            if (Double.isNaN(px)) return;
            px = Double.NaN;
            cx = Double.NaN;
            endStretch();
        }

        // Stamps the line on to the point ahead of the walker.
        private void reach() {
            double lx = px + hx * LEAD, lz = pz + hz * LEAD;
            double dx = lx - cx, dz = lz - cz, dist = Math.hypot(dx, dz);
            if (dist < STEP) return;
            double target = levelAround(lx, lz);
            double g = Double.isNaN(target) ? cl : target;
            double climb = 2 * grade.slope * dist;
            g = clamp(g, cl - climb, cl + climb);
            double here = groundAt(lx, lz, cl);
            if (!Double.isNaN(here)) g = clamp(g, here - 2 * grade.cut, here + 2 * grade.fill);
            stamp(lx, lz, g, dx / dist, dz / dist);
        }

        // The height of the ground round a point, in half blocks: five points along the way, the highest and the
        // lowest dropped, the rest averaged. NaN when there is no ground near the road's height.
        private double levelAround(double x, double z) {
            double[] h = new double[5];
            int n = 0;
            for (int k = -2; k <= 2; k++) {
                double g = groundAt(x + hx * k, z + hz * k, cl);
                if (!Double.isNaN(g)) h[n++] = g;
            }
            if (n == 0) return Double.NaN;
            Arrays.sort(h, 0, n);
            int from = n >= 4 ? 1 : 0, to = n >= 4 ? n - 1 : n;
            double sum = 0;
            for (int i = from; i < to; i++)
                sum += h[i];
            return sum / (to - from);
        }

        // The top of the ground nearest the given height, in half blocks: up through solid ground or down through
        // air. Trees, leaves, plants and snow are not ground. NaN over water or with nothing in reach.
        private double groundAt(double x, double z, double near) {
            int bx = floor(x), bz = floor(z);
            if (!mc.loaded(level, bx, bz)) return Double.NaN;
            int y0 = floor((near - 1) / 2); // the block the road's top is in
            if (solid(bx, y0 + 1, bz)) {
                int y = y0 + 1;
                while (y < y0 + grade.cut + 4 && solid(bx, y + 1, bz))
                    y++;
                return top(bx, y, bz);
            }
            for (int y = y0; y > y0 - grade.fill - 8; y--) {
                S state = mc.state(level, bx, y, bz);
                if (mc.fluid(state)) return Double.NaN;
                if (solid(bx, y, bz)) return top(bx, y, bz);
            }
            return Double.NaN;
        }

        private boolean solid(int x, int y, int z) {
            S state = mc.state(level, x, y, z);
            if (mc.air(state) || mc.clearable(state) || mc.logs(state) || mc.leaves(state)) return false;
            return mc.collides(level, x, y, z, state);
        }

        private double top(int x, int y, int z) {
            double h = mc.collisionTop(level, x, y, z, mc.state(level, x, y, z));
            return 2 * y + Math.max(1, Math.round(2 * h));
        }

        private void stamp(double x, double z, double level2, double ux, double uz) {
            double dx = x - cx, dz = z - cz;
            int steps = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dz * dz) / STEP));
            for (int k = 1; k <= steps; k++) {
                double t = (double) k / steps;
                disc(cx + dx * t, cz + dz * t, (int) Math.round(cl + (level2 - cl) * t), ux, uz);
            }
            cx = x;
            cz = z;
            cl = level2;
        }

        // A disc as wide as the road. An odd width is centred on a block, an even width on a corner, so a straight
        // road keeps its width; the columns furthest from the line, across it, are the road's edge.
        private void disc(double x, double z, int level2, double ux, double uz) {
            int w = grade.width;
            double r = w / 2.0;
            double ox = w % 2 == 1 ? Math.floor(x) + 0.5 : Math.rint(x);
            double oz = w % 2 == 1 ? Math.floor(z) + 0.5 : Math.rint(z);
            for (int bx = floor(ox - r); bx <= floor(ox + r); bx++) {
                for (int bz = floor(oz - r); bz <= floor(oz + r); bz++) {
                    double dx = bx + 0.5 - ox, dz = bz + 0.5 - oz;
                    if (dx * dx + dz * dz > r * r + 1e-6) continue;
                    double across = Math.abs(dx * uz - dz * ux);
                    add(bx, bz, level2, across > r - 1 + 1e-6);
                }
            }
        }

        private void add(int x, int z, int level2, boolean edge) {
            long key = (long) x << 32 | z & 0xffffffffL;
            if (!recent.add(key)) return;
            if (recent.size() > 1024) {
                Iterator<Long> eldest = recent.iterator();
                eldest.next();
                eldest.remove();
            }
            if (queue.size() >= QUEUE) {
                tell(0, "message.fourwindsroadworks.rammer.behind");
                return;
            }
            queue.add(new Column(x, z, level2, edge, 0, 0));
        }

        /** Puts the columns whose wait is over back at the head of the queue. */
        void retryDue() {
            if (retry.isEmpty()) return;
            if (ending) {
                retry.clear();
                return;
            }
            long now = mc.time(level);
            while (!retry.isEmpty() && retry.peekFirst().due <= now)
                queue.addFirst(retry.pollFirst());
        }

        /** Lays one column. */
        void layNext() {
            Column c = queue.poll();
            if (c == null) return;
            if (mc.empty(stack)) {
                stopped = true;
                return;
            }
            if (!mc.loaded(level, c.x, c.z)) return;
            boolean onHalf = (c.level & 1) != 0;
            int road = Math.floorDiv(c.level, 2) - 1; // the full block of road
            int top = road + (onHalf ? 1 : 0); // the top block of the road, full or half
            boolean earthworks = EARTHWORKS.get();
            // Without earthworks we follow the existing surface, even just outside the cut and fill limits.
            int above = earthworks ? grade.cut + 1 : Math.max(3, grade.cut + 1);
            int below = earthworks ? grade.fill + 1 : Math.max(4, grade.fill + 1);
            S ground = null;
            int g = 0;
            for (int y = top + above; y >= road - below; y--) {
                S state = mc.state(level, c.x, y, c.z);
                if (mc.air(state) || mc.clearable(state) || !earthworks && mc.leaves(state)) continue;
                ground = state;
                g = y;
                break;
            }
            if (ground == null) {
                noGround++;
                return;
            }
            if (mc.fluid(ground)) {
                wet++;
                return;
            }
            if (mc.generatedRoad(level, c.x, g, c.z)) {
                existing++;
                return;
            }
            int surface2 = 2 * g + (mc.roadHalf(ground) ? 1 : 2); // the ground's top, in half blocks
            RoadGrade laidGrade = mc.roadGrade(ground);
            if (laidGrade != null && laidGrade.ordinal() >= grade.ordinal()
                    && (!earthworks || Math.abs(surface2 - c.level) <= 1))
                return; // this road, or a better one, is here
            if (!hasPaving()) {
                noPaving++;
                tell(3, "message.fourwindsroadworks.rammer.paving." + grade.key());
                return;
            }
            if (!placeSurface(c, ground, g, road, top, onHalf, earthworks, surface2)) return;
            usePaving();
            laid++;
            columns++;
            show(c.x, shown, c.z);
            if (columns >= LOG_EVERY) endStretch();
        }

        private boolean placeSurface(Column c, S ground, int y, int road, int top, boolean onHalf,
                boolean earthworks, int surface2) {
            if (!earthworks) return onGround(c, y, ground);
            if (surface2 - c.level > 2 * grade.cut || c.level - surface2 > 2 * grade.fill) {
                tooFar++;
                return onGround(c, y, ground);
            }
            if (y >= top) return cutting(c, road, top, onHalf, y);
            return bank(c, road, top, onHalf, y, ground);
        }

        /** True when the block at this height of the column may become road, or be dug out, by this grade. */
        private boolean workable(S state) {
            RoadGrade laidGrade = mc.roadGrade(state);
            if (laidGrade != null) return laidGrade.ordinal() <= grade.ordinal();
            return mc.workable(state, grade);
        }

        // The ground reaches the top of the road or higher: turn the ground into road and dig out what is above.
        private boolean cutting(Column c, int road, int top, boolean onHalf, int g) {
            for (int y = road; y <= g; y++) {
                S state = mc.state(level, c.x, y, c.z);
                if (y <= top) {
                    // The road is made of the ground itself, so the ground must be there.
                    if (!workable(state)) {
                        left(state);
                        return false;
                    }
                    continue;
                }
                if (mc.air(state) || mc.clearable(state)) continue;
                if (!workable(state)) {
                    left(state);
                    return false;
                }
                if (mc.wetBeside(level, c.x, y, c.z)) {
                    wet++;
                    return false;
                }
            }
            // Ask for every block that goes before touching any: the claim mods and loggers see each one.
            for (int y = top + 1; y <= g + 1; y++) {
                S state = mc.state(level, c.x, y, c.z);
                if (!mc.air(state) && !mayBreak(c.x, y, c.z, state)) {
                    refused();
                    return false;
                }
            }
            S roadWas = mc.state(level, c.x, road, c.z);
            G ground = groundOf(c.x, road, c.z, roadWas);
            if (ground == null) {
                left(roadWas);
                return false;
            }
            // Level ground needs nothing but the same block made road: a full block stays a full block.
            boolean same = g == road && !mc.roadHalf(roadWas);
            if (!lay(c.x, road, c.z, false, ground, c.edge, same)) return false;
            for (int y = g; y > top; y--)
                dig(c.x, y, c.z);
            if (onHalf) {
                G halfGround = groundOf(c.x, road + 1, c.z, mc.state(level, c.x, road + 1, c.z));
                if (halfGround != null && lay(c.x, road + 1, c.z, true, halfGround, c.edge, false)) halves++;
            }
            breakPlants(c.x, top + 1, c.z);
            wear(1);
            shown = top;
            return true;
        }

        // The ground is below the top of the road: bank it up with earth from the inventory and lay road on top.
        private boolean bank(Column c, int road, int top, boolean onHalf, int g, S ground) {
            boolean roadOnGround = g == road; // only a half block goes on top of the ground
            if (roadOnGround ? !workable(ground) : mc.leaves(ground) || mc.logs(ground)) {
                left(ground);
                return false;
            }
            for (int y = g + 1; y <= top; y++) {
                S state = mc.state(level, c.x, y, c.z);
                if (!mc.air(state) && !mc.clearable(state)) {
                    left(state);
                    return false;
                }
            }
            if (mc.creatureIn(level, c.x, g + 1, c.z, top + 1)) {
                // A creature, often the walker, stands where earth would go: try again when it has moved on.
                if (c.tries < RETRIES) {
                    retry.add(c.again(mc.time(level)));
                    recent.remove((long) c.x << 32 | c.z & 0xffffffffL);
                    retried++;
                }
                return false;
            }
            int need = top - g;
            List<G> earth = findEarth(need);
            if (earth == null) {
                noEarth++;
                tell(2, "message.fourwindsroadworks.rammer.earth");
                return onGround(c, g, ground);
            }
            for (int y = g + 1; y <= top; y++) {
                S state = mc.state(level, c.x, y, c.z);
                if (!mc.air(state) && !mayBreak(c.x, y, c.z, state)) {
                    refused();
                    return false;
                }
            }
            int e = 0;
            G roadGround = roadOnGround ? groundOf(c.x, road, c.z, mc.state(level, c.x, road, c.z)) : earth.get(e++);
            if (roadGround == null) {
                left(ground);
                return false;
            }
            if (!lay(c.x, road, c.z, false, roadGround, c.edge, false)) return false;
            // A half block of older road under the bank becomes a whole block of its own ground: still one block.
            if (!roadOnGround && mc.roadHalf(ground)) {
                G under = mc.keptGround(level, c.x, g, c.z);
                if (!mc.noGround(under)) place(c.x, g, c.z, mc.groundState(under), false);
            }
            boolean whole = true;
            for (int y = g + 1; y < road && whole; y++) {
                breakPlants(c.x, y, c.z);
                whole = place(c.x, y, c.z, mc.groundState(earth.get(e)), false);
                if (whole) e++;
            }
            if (whole && onHalf) {
                breakPlants(c.x, road + 1, c.z);
                if (lay(c.x, road + 1, c.z, true, earth.get(e), c.edge, false)) {
                    e++;
                    halves++;
                }
            }
            useEarth(earth.subList(0, e));
            banked += e;
            stretchBanked += e;
            breakPlants(c.x, top + 1, c.z);
            wear(1 + e);
            shown = top;
            return true;
        }

        // Where the road cannot keep its grade, it lies on the ground as it is, so it has no hole.
        private boolean onGround(Column c, int g, S ground) {
            if (!workable(ground) || mc.roadGrade(ground) == grade) return false;
            S above = mc.state(level, c.x, g + 1, c.z);
            if (!mc.air(above) && !mc.clearable(above)) return false;
            G groundBlock = groundOf(c.x, g, c.z, ground);
            if (groundBlock == null) return false;
            boolean half = mc.roadHalf(ground);
            if (!lay(c.x, g, c.z, half, groundBlock, c.edge, !half)) return false;
            breakPlants(c.x, g + 1, c.z);
            wear(1);
            followed++;
            shown = g;
            return true;
        }

        private void left(S state) {
            notSoft++;
            java.util.function.Function<Object, String> name = hardName;
            if (name != null) HARD.merge(name.apply(state), 1, Integer::sum);
        }

        // The ground a block at this position is or was made from; null when it is not this grade's to work.
        private G groundOf(int x, int y, int z, S state) {
            RoadGrade laidGrade = mc.roadGrade(state);
            if (laidGrade != null) {
                if (laidGrade.ordinal() > grade.ordinal()) return null;
                G ground = mc.keptGround(level, x, y, z);
                return mc.noGround(ground) ? null : ground;
            }
            return mc.workable(state, grade) ? mc.groundOf(state) : null;
        }

        // Lays a block of road made from the given ground and keeps the ground with the chunk.
        private boolean lay(int x, int y, int z, boolean half, G ground, boolean edge, boolean sameShape) {
            S road = mc.roadState(grade, half, edge, look(mc.seed(level), grade, edge, x, z));
            if (!place(x, y, z, road, sameShape)) return false;
            mc.keepGround(level, x, y, z, ground);
            grow(x, y, z);
            return true;
        }

        // Sets a block where the player could have placed it, or puts the old block back and stops.
        private boolean place(int x, int y, int z, S state, boolean sameShape) {
            if (!mc.mayInteract(level, player, x, y, z)) {
                refused();
                return false;
            }
            int placed = mc.place(level, player, x, y, z, state, sameShape);
            if (placed == RammerPlatform.REFUSED) refused();
            return placed == RammerPlatform.PLACED;
        }

        // The player may break this block by hand here: asked of the claim mods and seen by the loggers.
        private boolean mayBreak(int x, int y, int z, S state) {
            return mc.mayInteract(level, player, x, y, z) && mc.mayBreak(level, player, x, y, z, state);
        }

        // Digs one block out of a cutting: its drops go to the player, as if they had dug it.
        private void dig(int x, int y, int z) {
            S state = mc.state(level, x, y, z);
            if (mc.air(state)) return;
            if (mc.clearable(state)) {
                mc.destroy(level, player, x, y, z);
                return;
            }
            List<I> drops = mc.dig(level, player, x, y, z, state, stack);
            dug++;
            stretchDug++;
            grow(x, y, z);
            wear(1);
            if (mc.infinite(player)) return;
            for (I drop : drops)
                mc.give(player, drop);
        }

        private void breakPlants(int x, int y, int z) {
            S state = mc.state(level, x, y, z);
            if (!mc.air(state) && mc.clearable(state) && mayBreak(x, y, z, state)) mc.destroy(level, player, x, y, z);
        }

        // A little dust where the road was laid, and now and then the sound of it.
        private void show(int x, int columnY, int z) {
            for (int y = columnY + 1; y >= columnY - 1; y--) {
                S state = mc.state(level, x, y, z);
                if (mc.roadGrade(state) == null) continue;
                mc.show(level, x, y, z, state, (laid & 3) == 0);
                return;
            }
        }

        // The earth a bank needs, in order from the inventory, or null when there is not enough.
        private List<G> findEarth(int need) {
            List<G> out = new ArrayList<>(need);
            if (mc.infinite(player)) {
                for (int i = 0; i < need; i++)
                    out.add(mc.dirt());
                return out;
            }
            List<I> items = mc.mainItems(player);
            for (int slot = 0; slot < items.size() && out.size() < need; slot++) {
                I s = items.get(slot);
                G block = earth(s, grade);
                if (block == null) continue;
                for (int i = 0; i < mc.count(s) && out.size() < need; i++)
                    out.add(block);
            }
            return out.size() == need ? out : null;
        }

        private void useEarth(List<G> used) {
            if (mc.infinite(player)) return;
            List<I> items = mc.mainItems(player);
            for (G block : used) {
                for (I s : items) {
                    G kind = earth(s, grade);
                    if (kind != null && kind.equals(block)) {
                        mc.shrink(s, 1);
                        break;
                    }
                }
            }
        }

        private boolean free() { return mc.infinite(player) || PAVING.get() == 0; }

        private boolean hasPaving() { return free() || credit > 0 || Paving.has(mc, player, grade); }

        // Paving comes loose from the inventory first, then from a paving pack.
        private void usePaving() {
            if (free()) return;
            if (credit == 0) {
                if (!Paving.take(mc, player, grade, false)) return;
                credit = PAVING.get();
            }
            credit--;
        }

        private void wear(int amount) {
            mc.wear(stack, amount, level, player, () -> stopped = true);
            mc.exhaust(player, 0.005f * amount);
        }

        private void refused() {
            queue.clear();
            retry.clear();
            tell(1, "message.fourwindsroadworks.rammer.refused");
        }

        // Tells the player once every five seconds at most: 0 falling behind, 1 refused, 2 no earth, 3 no paving.
        private void tell(int which, String key) {
            long now = mc.time(level);
            if (now - told[which] < 100) return;
            told[which] = now;
            mc.tell(player, key);
        }

        // Widens the stretch's box for the log.
        private void grow(int x, int y, int z) {
            if (!boxed) {
                boxed = true;
                minX = maxX = x;
                minY = maxY = y;
                minZ = maxZ = z;
            }
            minX = Math.min(minX, x);
            minY = Math.min(minY, y);
            minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x);
            maxY = Math.max(maxY, y);
            maxZ = Math.max(maxZ, z);
        }

        /** Writes the stretch laid since the last line to the log. */
        void endStretch() {
            if (columns > 0 || stretchDug > 0 || stretchBanked > 0) {
                RammerLog.line(
                        String.format("%s (%s) laid %d blocks of %s in %s from %d %d %d to %d %d %d; dug %d, banked %d",
                                mc.name(player), mc.uuid(player), columns, grade.key(), mc.dimension(level),
                                minX, minY, minZ, maxX, maxY, maxZ, stretchDug, stretchBanked));
            }
            columns = stretchDug = stretchBanked = 0;
            boxed = false;
        }
    }

    private static int floor(double v) {
        int i = (int) v;
        return v < i ? i - 1 : i;
    }

    private static double clamp(double v, double min, double max) { return v < min ? min : v > max ? max : v; }
}
