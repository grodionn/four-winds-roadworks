package dev.fourwinds.roads;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LevelEvent;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Lays road under and just ahead of the players who carry a working {@link RammerItem}.
 *
 * <p><b>The line.</b> The road reaches {@link #LEAD} blocks ahead of the walker, in the way they are going: when a
 * player starts, the block under them and the one in front are laid at once, and as they walk the line is stamped on
 * from where it reached to the new point ahead. A disc as wide as the road is stamped every half block along it, and
 * every column it covers waits in the crew's queue; the outer columns are the road's {@link LaidRoadBlock#EDGE}.
 * Walking, running and jumping lay road, and so does flying with the feet on the ground; flying above it, gliding,
 * swimming, a boat or a minecart lay none, and a jump of more than 16 blocks starts a new stretch.
 *
 * <p><b>The grade.</b> The height of the road is taken from the ground ahead, not from the walker, so a jump or a
 * leap down a slope does not dent it: the ground is read at five points round the point ahead, the highest and the
 * lowest are dropped and the rest averaged, in half blocks. The road climbs no faster than the grade's
 * {@link RoadGrade#slope}. Trees, leaves and plants are not ground.
 *
 * <p><b>A column.</b> By default ({@link #EARTHWORKS} false) the road only replaces the ground: the top block of the
 * ground near the road's height becomes road, at the height it is, and no block is dug out or added; a half block
 * of road stays a half block. Only the ground in {@link RoadGround}'s tags is turned into road, so a path, a wall, a
 * floor, rock under a track and a road this mod generated are left as they are; grass, flowers and snow on it are
 * broken as a player would break them. Every block of road uses one block of paving ({@link RoadGrade#paving},
 * {@link #PAVING} sets how many blocks one lays), loose from the inventory first and then from a {@link PavingPack};
 * without it the road stops and the player is told. The ground the road was made from is kept ({@link RoadBases});
 * a lower grade's road is raised to this grade.
 *
 * <p><b>Earthworks</b> ({@link #EARTHWORKS} true) keep the grade: where it is half a block up, the road's top is a
 * {@link LaidRoadSlab}, so it is walked without jumping. The road lies at most {@link RoadGrade#cut} blocks below the
 * ground and {@link RoadGrade#fill} above it: further than that the grade gives way and the road steepens. Where the
 * ground is higher than the road it is dug out (a cutting); where it is lower it is banked up (a bank). A column is
 * left when water is next to what would be dug. A column where a creature stands in the way of a bank is tried again
 * a little later. What is dug goes into the player's inventory as the blocks' own drops (on the ground beside them
 * when it is full); a bank takes its earth from the inventory. A player in creative mode neither gets nor gives
 * anything. Where the grade cannot be kept, because there is no earth for a bank or the ground is too far above or
 * below, the road lies on the ground as it is, so it has no hole.
 *
 * <p><b>Land that is not the player's, and block loggers.</b> Every block is changed as the player would change it by
 * hand: spawn protection, the world border and adventure mode are asked first; every block dug and every plant broken
 * posts NeoForge's {@code BreakEvent} for the player before anything is touched, and every block of road, bank and
 * half block posts an {@code EntityPlaceEvent} with the block it replaced. Claim and colony mods (FTB Chunks, Open
 * Parties and Claims, MineColonies and the like) cancel those, and block-logging mods record them. A cancelled
 * column is put back as it was, the rest of the queue is dropped, and the player is told. Each stretch is also
 * written to {@link RammerLog}. Operators stop every rammer with {@link RammerSwitch}.
 *
 * <p><b>The server's time.</b> All crews together spend at most {@link #BUDGET} microseconds of a tick, taking a
 * column from each in turn. When the server's average tick is slower than {@link #SLOWDOWN} milliseconds the budget
 * shrinks, and at 50 ms it stops until the server catches up. A queue never holds more than {@link #QUEUE} columns; a
 * player who outruns it is told, and the road has a gap there. Nothing is loaded: a column in a chunk that is not
 * loaded is skipped. Turning level ground into road replaces a full block with a full block, so no light is worked out
 * again and no neighbour is told; only digging and banking do that.
 */
final class RoadLaying {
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
    /** Block flags for turning ground into road: tell the clients, nothing else; a full block stays a full block. */
    private static final int SAME_SHAPE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
    private static final int FULL_TICK_MS = 50;
    private static final Direction[] BESIDE = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    private static final Map<UUID,Crew> CREWS = new LinkedHashMap<>();
    private static int turn;

    /** QA counters since the server started: columns laid, nanoseconds spent, blocks dug and banked, half blocks laid. */
    static long laid, spentNanos, dug, banked, halves, followed, retried;
    /** QA counters of columns left: no ground, in the way, too deep or high, water, no earth, no paving, a road. */
    static long noGround, notSoft, tooFar, wet, noEarth, noPaving, existing;
    /** QA: what was in the way where a column was left, filled only during {@link RammerCheck}. */
    static final Map<String,Integer> HARD = new java.util.TreeMap<>();

    private RoadLaying() {}

    /** Rammers work on this server: neither the settings file nor an operator has stopped them. */
    static boolean enabled() { return TOOLS.get() && !RammerSwitch.off(); }

    /** Every server tick, for every player. */
    static void observe(ServerPlayer player) {
        ItemStack stack = working(player);
        Crew crew = CREWS.get(player.getUUID());
        if (stack == null || !enabled()) {
            if (crew != null) crew.ending = true;
            return;
        }
        var grade = ((RammerItem)stack.getItem()).grade;
        if (crew == null || crew.level != player.serverLevel() || crew.grade != grade || crew.player != player) {
            if (crew != null) crew.endStretch();
            crew = new Crew(player, grade);
            CREWS.put(player.getUUID(), crew);
        }
        crew.ending = false;
        crew.stack = stack;
        crew.follow(player);
    }

    private static ItemStack working(Player player) {
        if (RammerItem.working(player.getMainHandItem())) return player.getMainHandItem();
        if (RammerItem.working(player.getOffhandItem())) return player.getOffhandItem();
        return null;
    }

    /** At the end of every server tick. */
    static void work(MinecraftServer server) {
        if (CREWS.isEmpty()) return;
        long start = System.nanoTime();
        long budget = enabled() ? budgetNanos(server) : 0;
        var crews = new ArrayList<>(CREWS.values());
        for (var crew : crews) crew.retryDue();
        if (budget > 0) {
            long end = start + budget;
            int first = Math.floorMod(turn++, crews.size());
            boolean busy = true;
            outer:
            while (busy) {
                busy = false;
                for (int i = 0; i < crews.size(); i++) {
                    var crew = crews.get((first + i) % crews.size());
                    if (crew.stopped || crew.queue.isEmpty()) continue;
                    busy = true;
                    crew.layNext();
                    if (System.nanoTime() >= end) break outer;
                }
            }
        }
        spentNanos += System.nanoTime() - start;
        CREWS.values().removeIf(c -> {
            boolean done = c.stopped || c.player.isRemoved() || !enabled()
                    || c.ending && c.queue.isEmpty() && c.retry.isEmpty();
            if (done) c.endStretch();
            return done;
        });
    }

    static long budgetNanos(MinecraftServer server) {
        double micros = BUDGET.get();
        double tick = server.getAverageTickTimeNanos() / 1e6;
        int slow = SLOWDOWN.get();
        if (tick >= FULL_TICK_MS) return 0;
        if (tick > slow) micros *= (FULL_TICK_MS - tick) / (FULL_TICK_MS - slow);
        return (long)(micros * 1000);
    }

    static void forget(Player player) {
        var crew = CREWS.remove(player.getUUID());
        if (crew != null) crew.endStretch();
    }

    static void clear() {
        for (var crew : CREWS.values()) crew.endStretch();
        CREWS.clear();
    }

    /** Grass, flowers, ferns, snow and the like on the ground: broken to make way for the road. */
    static boolean clearable(BlockState state) {
        return state.getFluidState().isEmpty() && (state.canBeReplaced() || RoadApi.plant(state));
    }

    /** A block of earth from the inventory a bank of this grade may use: the block it places, or null. */
    static Block earth(ItemStack stack, RoadGrade grade) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)) return null;
        Block block = item.getBlock();
        return RoadGround.workable(block.defaultBlockState(), grade) ? block : null;
    }

    /**
     * Which of its grade's blocks a block of road shows ({@link LaidRoadBlock#LOOK}), in the pattern of the generated
     * roads ({@code RoadPaving}): broad worn or mossy patches, smaller mends and the odd stone, nothing in rows.
     */
    static int look(long seed, RoadGrade grade, boolean edge, int x, int z) {
        long salt = seed ^ 0x52414d4d4552L ^ grade.ordinal() * 0x9e3779b97f4a7c15L;
        int patch = RoadLayout.blotch(salt, x, z), mend = RoadLayout.blotch(salt + 223, x, z);
        int stone = RoadLayout.roll(salt + 71, x, z, 100);
        return switch (grade) {
            // Trodden earth: a smooth tread, rough where it is less used, a little gravel kicked in.
            case TRACK -> edge ? (patch < 30 ? 1 : stone < 6 ? 2 : 0) : (patch > 72 ? 1 : stone < 4 ? 2 : 0);
            // Gravel over earth, worn through to the earth in blotches, trodden smooth at their heart.
            case LANE -> patch > 86 ? 2 : patch > (edge ? 52 : 68) ? 1 : 0;
            // Setts with a kerb: mossy stones and squarer mends here and there.
            case ROAD -> edge ? (patch > 78 ? 1 : 0) : mend > 84 ? 2 : stone < 9 ? 1 : 0;
            // Dressed stone with a smooth kerb, the odd mossy block and a few setts.
            case HIGHWAY -> edge ? (patch > 86 ? 1 : 0) : stone < 10 ? 1 : stone >= 86 ? 2 : 0;
        };
    }

    /** A column of road: where, the height of the road's top in half blocks, whether it is the road's edge. */
    private record Column(int x, int z, int level, boolean edge, int tries, long due) {
        Column again(long now) { return new Column(x, z, level, edge, tries + 1, now + RETRY_TICKS); }
    }

    /** The road one player is laying. */
    static final class Crew {
        final ServerPlayer player;
        final ServerLevel level;
        final RoadGrade grade;
        private final LaidRoadBlock surface;
        private final LaidRoadSlab half;
        ItemStack stack = ItemStack.EMPTY;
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

        Crew(ServerPlayer player, RoadGrade grade) {
            this.player = player;
            this.level = player.serverLevel();
            this.grade = grade;
            this.surface = RoadTools.surface(grade);
            this.half = RoadTools.slab(grade);
            Arrays.fill(told, Long.MIN_VALUE);
        }

        /** Follows the walker: called every tick while the rammer works. */
        void follow(ServerPlayer player) {
            Entity vehicle = player.getVehicle();
            Entity mover = vehicle == null ? player : vehicle;
            if (vehicle != null && !(vehicle instanceof LivingEntity)
                    || player.isSpectator() || !player.mayBuild() || player.isFallFlying() || inFlight(player, mover)
                    || mover.isInWater() || mover.isInLava()) {
                pause();
                return;
            }
            double x = mover.getX(), y = mover.getY(), z = mover.getZ();
            if (Double.isNaN(px)) { begin(x, y, z, player.getYRot()); return; }
            double dx = x - px, dz = z - pz, d2 = dx * dx + dz * dz;
            if (d2 > 16 * 16 || Math.abs(y - py) > 24) {
                pause();
                begin(x, y, z, player.getYRot());
                return;
            }
            if (d2 < 0.04) return;
            double d = Math.sqrt(d2);
            double nx = hx + dx / d, nz = hz + dz / d, n = Math.hypot(nx, nz);
            if (n > 1e-3) { hx = nx / n; hz = nz / n; }
            px = x;
            py = y;
            pz = z;
            reach();
        }

        // Flying above the ground. A player can be left flying at ground level, as after leaving spectator mode for
        // creative, and walks there as on foot; that lays road.
        private static boolean inFlight(ServerPlayer player, Entity mover) {
            return player.getAbilities().flying && !mover.onGround()
                    && mover.level().noCollision(mover, mover.getBoundingBox().move(0, -1.0 / 16, 0));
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
            disc(x, z, (int)Math.round(cl), hx, hz);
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
            g = Mth.clamp(g, cl - climb, cl + climb);
            double here = groundAt(lx, lz, cl);
            if (!Double.isNaN(here)) g = Mth.clamp(g, here - 2 * grade.cut, here + 2 * grade.fill);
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
            for (int i = from; i < to; i++) sum += h[i];
            return sum / (to - from);
        }

        // The top of the ground nearest the given height, in half blocks: up through solid ground or down through
        // air. Trees, leaves, plants and snow are not ground. NaN over water or with nothing in reach.
        private double groundAt(double x, double z, double near) {
            int bx = Mth.floor(x), bz = Mth.floor(z);
            if (!level.hasChunkAt(new BlockPos(bx, 0, bz))) return Double.NaN;
            var p = new BlockPos.MutableBlockPos(bx, 0, bz);
            int y0 = Mth.floor((near - 1) / 2);   // the block the road's top is in
            if (solid(p.setY(y0 + 1))) {
                int y = y0 + 1;
                while (y < y0 + grade.cut + 4 && solid(p.setY(y + 1))) y++;
                return top(p.setY(y));
            }
            for (int y = y0; y > y0 - grade.fill - 8; y--) {
                BlockState state = level.getBlockState(p.setY(y));
                if (!state.getFluidState().isEmpty()) return Double.NaN;
                if (solid(p)) return top(p);
            }
            return Double.NaN;
        }

        private boolean solid(BlockPos pos) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || clearable(state) || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) return false;
            return !state.getCollisionShape(level, pos).isEmpty();
        }

        private double top(BlockPos pos) {
            double h = level.getBlockState(pos).getCollisionShape(level, pos).max(Direction.Axis.Y);
            return 2 * pos.getY() + Math.max(1, Math.round(2 * h));
        }

        private void stamp(double x, double z, double level2, double ux, double uz) {
            double dx = x - cx, dz = z - cz;
            int steps = Math.max(1, (int)Math.ceil(Math.sqrt(dx * dx + dz * dz) / STEP));
            for (int k = 1; k <= steps; k++) {
                double t = (double)k / steps;
                disc(cx + dx * t, cz + dz * t, (int)Math.round(cl + (level2 - cl) * t), ux, uz);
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
            for (int bx = Mth.floor(ox - r); bx <= Mth.floor(ox + r); bx++) {
                for (int bz = Mth.floor(oz - r); bz <= Mth.floor(oz + r); bz++) {
                    double dx = bx + 0.5 - ox, dz = bz + 0.5 - oz;
                    if (dx * dx + dz * dz > r * r + 1e-6) continue;
                    double across = Math.abs(dx * uz - dz * ux);
                    add(bx, bz, level2, across > r - 1 + 1e-6);
                }
            }
        }

        private void add(int x, int z, int level2, boolean edge) {
            long key = (long)x << 32 | z & 0xffffffffL;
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
            if (ending) { retry.clear(); return; }
            long now = level.getGameTime();
            while (!retry.isEmpty() && retry.peekFirst().due <= now) queue.addFirst(retry.pollFirst());
        }

        /** Lays one column. */
        void layNext() {
            Column c = queue.poll();
            if (c == null) return;
            if (stack.isEmpty()) { stopped = true; return; }
            if (!level.hasChunkAt(new BlockPos(c.x, 0, c.z))) return;
            boolean onHalf = (c.level & 1) != 0;
            int road = Math.floorDiv(c.level, 2) - 1;           // the full block of road
            int top = road + (onHalf ? 1 : 0);                  // the top block of the road, full or half
            // The ground: the highest block from just above the deepest cutting down to just below the highest bank;
            // without earthworks, the top of the ground near the road's height, under any leaves.
            boolean earthworks = EARTHWORKS.get();
            int above = earthworks ? grade.cut + 1 : Math.max(3, grade.cut + 1), below = earthworks ? grade.fill + 1 : Math.max(4, grade.fill + 1);
            var p = new BlockPos.MutableBlockPos(c.x, 0, c.z);
            BlockState ground = null;
            int g = 0;
            for (int y = top + above; y >= road - below; y--) {
                BlockState state = level.getBlockState(p.setY(y));
                if (state.isAir() || clearable(state) || !earthworks && state.is(BlockTags.LEAVES)) continue;
                ground = state;
                g = y;
                break;
            }
            if (ground == null) { noGround++; return; }
            if (!ground.getFluidState().isEmpty()) { wet++; return; }
            if (RoadGround.generatedRoad(level, p.setY(g))) { existing++; return; }
            int surface2 = 2 * g + (ground.getBlock() instanceof LaidRoadSlab ? 1 : 2);   // the ground's top, in half blocks
            if (ground.getBlock() instanceof LaidRoadBlock laid && laid.grade.ordinal() >= grade.ordinal()
                    && (!earthworks || Math.abs(surface2 - c.level) <= 1)) return;   // this road, or a better one, is here
            if (!hasPaving()) {
                noPaving++;
                tell(3, "message.fourwindsroadworks.rammer.paving." + grade.key());
                return;
            }
            boolean done;
            if (!earthworks) done = onGround(c, p, g, ground);
            else if (surface2 - c.level > 2 * grade.cut || c.level - surface2 > 2 * grade.fill) {
                tooFar++;
                done = onGround(c, p, g, ground);
            } else if (g >= top) done = cutting(c, p, road, top, onHalf, g);
            else done = bank(c, p, road, top, onHalf, g, ground);
            if (!done) return;
            usePaving();
            laid++;
            columns++;
            show(new BlockPos(c.x, shown, c.z));
            if (columns >= LOG_EVERY) endStretch();
        }

        /** True when the block at this height of the column may become road, or be dug out, by this grade. */
        private boolean workable(BlockState state) {
            if (state.getBlock() instanceof LaidRoadBlock laid) return laid.grade.ordinal() <= grade.ordinal();
            return RoadGround.workable(state, grade);
        }

        // The ground reaches the top of the road or higher: turn the ground into road and dig out what is above.
        private boolean cutting(Column c, BlockPos.MutableBlockPos p, int road, int top, boolean onHalf, int g) {
            for (int y = road; y <= g; y++) {
                BlockState state = level.getBlockState(p.setY(y));
                if (y <= top) {
                    // The road is made of the ground itself, so the ground must be there.
                    if (!workable(state)) { left(state); return false; }
                    continue;
                }
                if (state.isAir() || clearable(state)) continue;
                if (!workable(state)) { left(state); return false; }
                if (wetBeside(p)) { wet++; return false; }
            }
            // Ask for every block that goes before touching any: the claim mods and loggers see each one.
            for (int y = top + 1; y <= g + 1; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                BlockState state = level.getBlockState(at);
                if (!state.isAir() && !mayBreak(at, state)) { refused(); return false; }
            }
            BlockPos roadPos = new BlockPos(c.x, road, c.z);
            BlockState roadWas = level.getBlockState(roadPos);
            Block ground = groundOf(roadPos, roadWas);
            if (ground == null) { left(roadWas); return false; }
            // Level ground needs nothing but the same block made road: a full block stays a full block.
            boolean same = g == road && !(roadWas.getBlock() instanceof LaidRoadSlab);
            if (!lay(roadPos, surface, ground, c.edge, same ? SAME_SHAPE : Block.UPDATE_ALL)) return false;
            for (int y = g; y > top; y--) dig(p.setY(y));
            if (onHalf) {
                BlockPos at = roadPos.above();
                Block halfGround = groundOf(at, level.getBlockState(at));
                if (halfGround != null && lay(at, half, halfGround, c.edge, Block.UPDATE_ALL)) halves++;
            }
            breakPlants(new BlockPos(c.x, top + 1, c.z));
            wear(1);
            shown = top;
            return true;
        }

        // The ground is below the top of the road: bank it up with earth from the inventory and lay road on top.
        private boolean bank(Column c, BlockPos.MutableBlockPos p, int road, int top, boolean onHalf, int g, BlockState ground) {
            boolean roadOnGround = g == road;                  // only a half block goes on top of the ground
            if (roadOnGround ? !workable(ground) : ground.is(BlockTags.LEAVES) || ground.is(BlockTags.LOGS)) {
                left(ground);
                return false;
            }
            for (int y = g + 1; y <= top; y++) {
                BlockState state = level.getBlockState(p.setY(y));
                if (!state.isAir() && !clearable(state)) { left(state); return false; }
            }
            var box = new AABB(c.x, g + 1, c.z, c.x + 1, top + 1, c.z + 1);
            if (!level.getEntitiesOfClass(LivingEntity.class, box).isEmpty()) {
                // A creature, often the walker, stands where earth would go: try again when it has moved on.
                if (c.tries < RETRIES) {
                    retry.add(c.again(level.getGameTime()));
                    recent.remove((long)c.x << 32 | c.z & 0xffffffffL);
                    retried++;
                }
                return false;
            }
            int need = top - g;
            List<Block> earth = findEarth(need);
            if (earth == null) {
                noEarth++;
                tell(2, "message.fourwindsroadworks.rammer.earth");
                return onGround(c, p, g, ground);
            }
            for (int y = g + 1; y <= top; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                BlockState state = level.getBlockState(at);
                if (!state.isAir() && !mayBreak(at, state)) { refused(); return false; }
            }
            BlockPos roadPos = new BlockPos(c.x, road, c.z);
            int e = 0;
            Block roadGround = roadOnGround ? groundOf(roadPos, level.getBlockState(roadPos)) : earth.get(e++);
            if (roadGround == null) { left(ground); return false; }
            if (!lay(roadPos, surface, roadGround, c.edge, Block.UPDATE_ALL)) return false;
            // A half block of older road under the bank becomes a whole block of its own ground: still one block.
            if (!roadOnGround && ground.getBlock() instanceof LaidRoadSlab) {
                BlockPos at = new BlockPos(c.x, g, c.z);
                Block under = RoadBases.ground(level, at);
                if (under != null && under != Blocks.AIR) place(at, under.defaultBlockState(), Block.UPDATE_ALL);
            }
            boolean whole = true;
            for (int y = g + 1; y < road && whole; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                breakPlants(at);
                whole = place(at, earth.get(e).defaultBlockState(), Block.UPDATE_ALL);
                if (whole) e++;
            }
            if (whole && onHalf) {
                BlockPos at = roadPos.above();
                breakPlants(at);
                if (lay(at, half, earth.get(e), c.edge, Block.UPDATE_ALL)) {
                    e++;
                    halves++;
                }
            }
            useEarth(earth.subList(0, e));
            banked += e;
            stretchBanked += e;
            breakPlants(new BlockPos(c.x, top + 1, c.z));
            wear(1 + e);
            shown = top;
            return true;
        }

        // Where the road cannot keep its grade, it lies on the ground as it is, so it has no hole.
        private boolean onGround(Column c, BlockPos.MutableBlockPos p, int g, BlockState ground) {
            if (!workable(ground) || ground.getBlock() instanceof LaidRoadBlock laid && laid.grade == grade) return false;
            BlockState above = level.getBlockState(p.setY(g + 1));
            if (!above.isAir() && !clearable(above)) return false;
            BlockPos at = new BlockPos(c.x, g, c.z);
            Block groundBlock = groundOf(at, ground);
            if (groundBlock == null) return false;
            LaidRoadBlock block = ground.getBlock() instanceof LaidRoadSlab ? half : surface;
            boolean same = block == surface && !(ground.getBlock() instanceof LaidRoadSlab);
            if (!lay(at, block, groundBlock, c.edge, same ? SAME_SHAPE : Block.UPDATE_ALL)) return false;
            breakPlants(at.above());
            wear(1);
            followed++;
            shown = g;
            return true;
        }

        private boolean wetBeside(BlockPos pos) {
            for (var d : BESIDE) if (!level.getFluidState(pos.relative(d)).isEmpty()) return true;
            return false;
        }

        private void left(BlockState state) {
            notSoft++;
            if (RammerCheck.ENABLED) HARD.merge(RoadApi.blockId(state.getBlock()).getPath(), 1, Integer::sum);
        }

        // The ground a block at this position is or was made from; null when it is not this grade's to work.
        private Block groundOf(BlockPos pos, BlockState state) {
            if (state.getBlock() instanceof LaidRoadBlock laid) {
                if (laid.grade.ordinal() > grade.ordinal()) return null;
                Block ground = RoadBases.ground(level, pos);
                return ground == null || ground == Blocks.AIR ? null : ground;
            }
            return RoadGround.workable(state, grade) ? state.getBlock() : null;
        }

        // Lays a block of road made from the given ground and keeps the ground with the chunk.
        private boolean lay(BlockPos pos, LaidRoadBlock block, Block ground, boolean edge, int flags) {
            BlockState road = block.defaultBlockState().setValue(LaidRoadBlock.EDGE, edge)
                    .setValue(LaidRoadBlock.LOOK, look(level.getSeed(), grade, edge, pos.getX(), pos.getZ()));
            if (!place(pos, road, flags)) return false;
            RoadBases.put(level, pos, ground);
            grow(pos);
            return true;
        }

        // Sets a block where the player could have placed it, or puts the old block back and stops.
        private boolean place(BlockPos pos, BlockState state, int flags) {
            if (!level.mayInteract(player, pos)) { refused(); return false; }
            BlockSnapshot before = BlockSnapshot.create(level.dimension(), level, pos, flags);
            if (!level.setBlock(pos, state, flags)) return false;
            if (EventHooks.onBlockPlace(player, before, Direction.UP)) {
                before.restore(flags);
                refused();
                return false;
            }
            return true;
        }

        // The player may break this block by hand here: asked of the claim mods and seen by the loggers.
        private boolean mayBreak(BlockPos pos, BlockState state) {
            if (!level.mayInteract(player, pos)) return false;
            return !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player)).isCanceled();
        }

        // Digs one block out of a cutting: its drops go to the player, as if they had dug it.
        private void dig(BlockPos.MutableBlockPos p) {
            BlockPos pos = p.immutable();
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) return;
            if (clearable(state)) { level.destroyBlock(pos, true, player); return; }
            var drops = Block.getDrops(state, level, pos, null, player, stack);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.levelEvent(LevelEvent.PARTICLES_DESTROY_BLOCK, pos, Block.getId(state));
            dug++;
            stretchDug++;
            grow(pos);
            wear(1);
            if (player.hasInfiniteMaterials()) return;
            for (var drop : drops) if (!player.getInventory().add(drop)) player.drop(drop, false);
        }

        private void breakPlants(BlockPos pos) {
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && clearable(state) && mayBreak(pos, state)) level.destroyBlock(pos, true, player);
        }

        // A little dust where the road was laid, and now and then the sound of it.
        private void show(BlockPos column) {
            for (int y = column.getY() + 1; y >= column.getY() - 1; y--) {
                BlockPos pos = new BlockPos(column.getX(), y, column.getZ());
                BlockState state = level.getBlockState(pos);
                if (!(state.getBlock() instanceof LaidRoadBlock)) continue;
                double top = y + state.getShape(level, pos).max(Direction.Axis.Y);
                level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), pos.getX() + 0.5, top + 0.05,
                        pos.getZ() + 0.5, 6, 0.3, 0.02, 0.3, 0.05);
                if ((laid & 3) == 0) {
                    var sound = state.getSoundType(level, pos, player);
                    level.playSound(null, pos, sound.getPlaceSound(), SoundSource.BLOCKS, 0.5f * sound.getVolume(),
                            0.8f * sound.getPitch());
                }
                return;
            }
        }

        // The earth a bank needs, in order from the inventory, or null when there is not enough.
        private List<Block> findEarth(int need) {
            var out = new ArrayList<Block>(need);
            if (player.hasInfiniteMaterials()) {
                for (int i = 0; i < need; i++) out.add(Blocks.DIRT);
                return out;
            }
            var items = player.getInventory().items;
            for (int slot = 0; slot < items.size() && out.size() < need; slot++) {
                ItemStack s = items.get(slot);
                Block block = earth(s, grade);
                if (block == null) continue;
                for (int i = 0; i < s.getCount() && out.size() < need; i++) out.add(block);
            }
            return out.size() == need ? out : null;
        }

        private void useEarth(List<Block> used) {
            if (player.hasInfiniteMaterials()) return;
            var items = player.getInventory().items;
            for (Block block : used) {
                for (ItemStack s : items) {
                    if (earth(s, grade) == block) { s.shrink(1); break; }
                }
            }
        }

        private boolean free() { return player.hasInfiniteMaterials() || PAVING.get() == 0; }

        private boolean hasPaving() { return free() || credit > 0 || PavingPack.has(player, grade.paving); }

        // Paving comes loose from the inventory first, then from a paving pack.
        private void usePaving() {
            if (free()) return;
            if (credit == 0) {
                if (!PavingPack.take(player, grade.paving, false)) return;
                credit = PAVING.get();
            }
            credit--;
        }

        private void wear(int amount) {
            stack.hurtAndBreak(amount, level, player, item -> stopped = true);
            player.causeFoodExhaustion(0.005f * amount);
        }

        private void refused() {
            queue.clear();
            retry.clear();
            tell(1, "message.fourwindsroadworks.rammer.refused");
        }

        // Tells the player once every five seconds at most: 0 falling behind, 1 refused, 2 no earth, 3 no paving.
        private void tell(int which, String key) {
            long now = level.getGameTime();
            if (now - told[which] < 100) return;
            told[which] = now;
            player.displayClientMessage(Component.translatable(key), true);
        }

        // Widens the stretch's box for the log.
        private void grow(BlockPos pos) {
            if (!boxed) {
                boxed = true;
                minX = maxX = pos.getX();
                minY = maxY = pos.getY();
                minZ = maxZ = pos.getZ();
            }
            minX = Math.min(minX, pos.getX());
            minY = Math.min(minY, pos.getY());
            minZ = Math.min(minZ, pos.getZ());
            maxX = Math.max(maxX, pos.getX());
            maxY = Math.max(maxY, pos.getY());
            maxZ = Math.max(maxZ, pos.getZ());
        }

        /** Writes the stretch laid since the last line to the log. */
        void endStretch() {
            if (columns > 0 || stretchDug > 0 || stretchBanked > 0) {
                RammerLog.line(String.format("%s (%s) laid %d blocks of %s in %s from %d %d %d to %d %d %d; dug %d, banked %d",
                        player.getGameProfile().getName(), player.getUUID(), columns, grade.key(), level.dimension().location(),
                        minX, minY, minZ, maxX, maxY, maxZ, stretchDug, stretchBanked));
            }
            columns = stretchDug = stretchBanked = 0;
            boxed = false;
        }
    }
}
