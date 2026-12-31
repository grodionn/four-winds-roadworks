package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadPaceApi;
import dev.fourwinds.roads.config.RoadConfig;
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
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;

/**
 * Server-side rammer placement. Each player has a {@link Crew} that queues columns. Free mode follows the
 * player. Guided modes survey the route first and keep its grade across gaps.
 * Heights in the queue count half blocks. Check the real column and loader permissions again at placement time.
 * Charge paving only after a successful placement.
 */
public final class RoadLaying {
    public static final RoadConfig.Flag TOOLS = RoadConfig.flag("roadTools", RoadConfig.NOW, RoadConfig.BASIC, true,
            "Enable rammers. Starting a dedicated server with this set to false allows unmodded clients and "
                    + "converts laid roads to ordinary blocks as chunks load. To pause rammers without converting "
                    + "roads, run /fourwinds rammers off.");
    static final RoadConfig.Whole BUDGET = RoadConfig.whole("roadToolBudget", RoadConfig.NOW, RoadConfig.ADVANCED, 1000,
            0, 20000,
            "Time shared by all rammers per server tick, in microseconds. A budget of 1000 gives them one "
                    + "millisecond out of a normal 50 ms tick.");
    static final RoadConfig.Whole SLOWDOWN = RoadConfig.whole("roadToolSlowdown", RoadConfig.NOW, RoadConfig.ADVANCED,
            40, 1, 49,
            "Start slowing rammers when the average server tick exceeds this many milliseconds. At 50 ms "
                    + "they pause until the server catches up.");
    static final RoadConfig.Flag EARTHWORKS = RoadConfig.flag("roadToolEarthworks", RoadConfig.NOW, RoadConfig.ADVANCED,
            false,
            "Let Free mode cut through rises and fill hollows with soil from the player's inventory. When "
                    + "disabled, it replaces only the top layer of the ground.");
    static final RoadConfig.Flag STRAIGHT_EARTHWORKS = RoadConfig.flag("roadToolStraightEarthworks", RoadConfig.NOW,
            RoadConfig.ADVANCED, true,
            "Allow cutting and filling on guided routes and repairs. Disable this to require prepared "
                    + "ground. Free mode has its own setting.");
    static final RoadConfig.Whole PAVING = RoadConfig.whole("roadToolPaving", RoadConfig.NOW, RoadConfig.ADVANCED, 1, 0,
            64,
            "Road blocks laid per unit of roadbed, setts or paving bricks. Set to 0 to lay roads without "
                    + "spending paving materials.");

    // Free mode lays this many blocks ahead of the player.
    private static final double LEAD = 1.5;
    // Distance between successive road stamps, in blocks.
    private static final double STEP = 0.5;
    private static final int QUEUE = 4096;
    private static final int RETRY_TICKS = 10, RETRIES = 30;
    private static final int LOG_EVERY = 256;
    /**
     * Minecraft 1.16.5 has no constants for these update flags.
     * SAME_SHAPE skips neighbour updates when a full block stays full.
     */
    private static final int UPDATE_ALL = 3, UPDATE_CLIENTS = 2, UPDATE_KNOWN_SHAPE = 16;
    private static final int SAME_SHAPE = UPDATE_CLIENTS | UPDATE_KNOWN_SHAPE;
    private static final int BREAK_PARTICLES = 2001;
    private static final int FULL_TICK_MS = 50;
    private static final Direction[] BESIDE = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST,
            Direction.UP};

    private static final Map<UUID, Crew> CREWS = new LinkedHashMap<>();
    private static int turn;

    // Server-wide counters read by the rammer checks.
    static long laid, spentNanos, dug, banked, halves, followed, retried;
    static long noGround, notSoft, tooFar, wet, noEarth, noPaving, existing;
    // Only collect the obstructing block IDs during a rammer check.
    static final Map<String, Integer> HARD = new java.util.TreeMap<>();

    private RoadLaying() {}

    private static double clampGrade(double height, double min, double max) {
        return Math.max(min, Math.min(max, height));
    }

    static boolean enabled() { return !PlainServer.ON && TOOLS.get() && !RammerSwitch.off(); }

    /** Run once at the end of the server tick, after break handlers have had a chance to request drops. */
    static void tick(MinecraftServer server) {
        if (!CREWS.isEmpty() || enabled())
            for (ServerPlayer player : server.getPlayerList().getPlayers())
                observe(player);
        work(server);
        RoadBases.endOfTick();
    }

    // A preview starts at the second click, where the player now stands, and points back to the first.
    private record Marks(ItemStack stack, String dimension, RammerPath.Point first, RammerPath.Segment path) {
        boolean belongsTo(ItemStack tool, String world) {
            return stack == tool && dimension.equals(world);
        }
    }

    private static final Map<ServerPlayer, Marks> MARKS = new java.util.WeakHashMap<>();

    static void cancelMarks(ServerPlayer player) { MARKS.remove(player); }

    /** Two points mode. Only the third click starts a crew and lets it spend materials. */
    static void mark(ServerPlayer player, ItemStack stack) {
        var crew = new Crew(player, ((RammerItem) stack.getItem()).grade);
        if (player.isSpectator() || !player.mayBuild()) {
            crew.message("refused");
            return;
        }

        int x = Mth.floor(player.getX());
        int z = Mth.floor(player.getZ());
        double feet = player.getY() * 2;
        double surface = crew.groundAt(x, z, feet);
        if (Double.isNaN(surface) || Math.abs(surface - feet) > 1) {
            crew.message("footing");
            return;
        }

        var here = new RammerPath.Point(x, z, (int) Math.round(surface));
        String dimension = RoadGame.keyId(crew.level.dimension()).toString();
        var marks = MARKS.get(player);
        if (marks == null || !marks.belongsTo(stack, dimension)) {
            RammerItem.cooldown(player, stack);
            MARKS.put(player, new Marks(stack, dimension, here, null));
            crew.spark(x + .5, surface / 2.0, z + .5);
            crew.message("first");
        } else if (marks.path == null) {
            previewSegment(crew, marks, here);
        } else {
            confirmSegment(crew, marks, here);
        }
    }

    private static void previewSegment(Crew crew, Marks marks, RammerPath.Point here) {
        RammerItem.cooldown(crew.player, marks.stack);
        var path = new RammerPath.Segment(here, marks.first, crew.grade.width);
        if (!path.inRange()) {
            crew.message("range", RammerPath.Segment.MAX_LENGTH);
            return;
        }
        if (!path.canClimb(crew.grade.slope)) {
            crew.message("steep");
            return;
        }
        if (STRAIGHT_EARTHWORKS.get()) {
            path.survey(crew.grade.slope, crew.grade.cut, crew.grade.fill, crew::groundAt, crew::stays);
        }
        MARKS.put(crew.player, new Marks(marks.stack, marks.dimension, marks.first, path));
        for (int row = 0; row <= path.lastRow; row++) {
            crew.spark(path.x(row), path.height(row) * .5, path.z(row));
        }
        crew.message("confirm", path.lastRow);
    }

    private static void confirmSegment(Crew crew, Marks marks, RammerPath.Point here) {
        var second = marks.path.from;
        boolean atSecond = here.equals(second);
        if (!atSecond && !here.equals(marks.first)) {
            // A misplaced click can be retried. A changed endpoint invalidates the whole preview.
            if (here.sameColumn(marks.first) || here.sameColumn(second)) {
                cancelMarks(crew.player);
                crew.message("changed");
            } else {
                crew.message("endpoint");
            }
            return;
        }

        var otherEnd = atSecond ? marks.first : second;
        if (crew.groundAt(otherEnd.x(), otherEnd.z(), otherEnd.height()) != otherEnd.height()) {
            cancelMarks(crew.player);
            crew.message("changed");
            return;
        }
        crew.segment = atSecond ? marks.path : marks.path.reversed();
        cancelMarks(crew.player);
        crew.start(marks.stack, RammerMode.POINTS);
        crew.message("points");
    }

    static void repair(ServerPlayer player, ItemStack stack, BlockPos pos) {
        var crew = new Crew(player, ((RammerItem) stack.getItem()).grade);
        if (!crew.level.hasChunkAt(pos) || !crew.near(pos)) {
            crew.message("blocked");
            return;
        }
        var row = crew.patch(pos);
        if (row == null) {
            crew.message("unclear");
            return;
        }
        crew.target = pos.immutable();
        crew.pending = row;
        crew.start(stack, RammerMode.REPAIR);
    }

    static void preview(ServerPlayer player, RoadGrade grade) {
        var crew = new Crew(player, grade);
        var line = new StraightRoad(player.getX(), player.getZ(), RoadCompat.yaw(player), grade.width);
        double start = crew.groundAt(player.getX(), player.getZ(), 2 * player.getY());
        if (Double.isNaN(start)) return;
        int[] levels = line.survey(0, (int) Math.round(start), grade.slope, grade.cut, grade.fill, crew::groundAt,
                crew::stays);
        for (int row = 1; row < levels.length && row <= 6 * line.stride(); row++) {
            for (int side = line.first(row); side <= line.right; side += line.stride()) {
                if (side != line.left && side != line.right) continue;
                int x = line.x(row, side), z = line.z(row, side);
                if (crew.level.hasChunkAt(new BlockPos(x, 0, z)))
                    crew.level.sendParticles(ParticleTypes.END_ROD, x + 0.5, levels[row] / 2.0 + 0.10, z + 0.5, 1, 0, 0,
                            0, 0);
            }
        }
    }

    static void observe(ServerPlayer player) {
        if (!MARKS.isEmpty()) {
            var mark = MARKS.get(player);
            if (mark != null
                    && (!enabled() || mark.stack != player.getMainHandItem() && mark.stack != player.getOffhandItem()))
                cancelMarks(player);
        }
        ItemStack stack = working(player);
        Crew crew = CREWS.get(player.getUUID());
        if (stack == null || !enabled()) {
            if (crew != null) {
                if (crew.guided())
                    stopGuided(player, crew.stack);
                else
                    crew.ending = true;
            }
            return;
        }
        var grade = ((RammerItem) stack.getItem()).grade;
        if (crew == null || crew.level != RoadPaceApi.level(player) || crew.grade != grade || crew.player != player
                || crew.stack != stack && (crew.guided() || RammerItem.mode(stack) != RammerMode.FREE)) {
            if (crew != null) {
                if (crew.guided() && crew.stack != stack)
                    stopGuided(player, crew.stack);
                else
                    crew.endStretch();
            }
            crew = new Crew(player, grade);
            crew.mode = RammerItem.mode(stack);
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

    static void work(MinecraftServer server) {
        if (CREWS.isEmpty()) return;
        long start = System.nanoTime();
        long budget = enabled() ? budgetNanos(server) : 0;
        var crews = new ArrayList<>(CREWS.values());
        for (var crew : crews)
            crew.retryDue();
        if (budget > 0) {
            long end = start + budget;
            // Rotate the first crew each tick. A slow column can consume the entire shared budget.
            int first = Math.floorMod(turn++, crews.size());
            boolean busy = true;
            outer: while (busy) {
                busy = false;
                for (int i = 0; i < crews.size(); i++) {
                    var crew = crews.get((first + i) % crews.size());
                    if (crew.stopped || !crew.ready()) continue;
                    busy = true;
                    crew.layNext();
                    if (System.nanoTime() >= end) break outer;
                }
            }
        }
        spentNanos += System.nanoTime() - start;
        CREWS.values().removeIf(c -> {
            boolean done = c.stopped || RoadCompat.removed(c.player) || !enabled()
                    || c.ending && c.queue.isEmpty() && c.retry.isEmpty();
            if (done) c.endStretch();
            return done;
        });
    }

    static long budgetNanos(MinecraftServer server) {
        double micros = BUDGET.get();
        double tick = ToolApi.tickMillis(server);
        int slow = SLOWDOWN.get();
        if (tick >= FULL_TICK_MS) return 0;
        // Reduce the budget linearly from full at the slowdown threshold to zero at 50 ms.
        if (tick > slow) micros *= (FULL_TICK_MS - tick) / (FULL_TICK_MS - slow);
        return (long) (micros * 1000);
    }

    // Changing slots must never start a new cutting in a different direction on return.
    static void stopGuided(Player player, ItemStack stack) {
        var crew = CREWS.get(player.getUUID());
        if (crew != null && crew.guided() && crew.stack == stack) {
            if (!stack.isEmpty() && RammerItem.working(stack)) RammerItem.setWorking(stack, false);
            forget(player);
        }
    }

    static void forget(Player player) {
        var crew = CREWS.remove(player.getUUID());
        if (crew != null) crew.endStretch();
    }

    static void clear() {
        for (var crew : CREWS.values())
            crew.endStretch();
        CREWS.clear();
        MARKS.clear();
    }

    /** Leave planted crops and saplings alone even when they would fit under the clearance limit. */
    static boolean clearable(BlockState state) {
        return state.getFluidState().isEmpty() && (RoadApi.replaceable(state) || RoadApi.plant(state))
                && !state.is(RoadGround.NEVER);
    }

    static Block earth(ItemStack stack, RoadGrade grade) {
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)) return null;
        Block block = item.getBlock();
        return RoadGround.workable(block.defaultBlockState(), grade) ? block : null;
    }

    /** Use world coordinates for wear patterns so adjacent passes of the rammer agree. */
    static int look(long seed, RoadGrade grade, boolean edge, int x, int z) {
        long salt = seed ^ 0x52414d4d4552L ^ grade.ordinal() * 0x9e3779b97f4a7c15L;
        int patch = RoadLayout.blotch(salt, x, z), mend = RoadLayout.blotch(salt + 223, x, z);
        int stone = RoadLayout.roll(salt + 71, x, z, 100);
        return switch (grade) {
            case TRACK -> edge ? (patch < 30 ? 1 : stone < 6 ? 2 : 0) : (patch > 72 ? 1 : stone < 4 ? 2 : 0);
            case LANE -> patch > 86 ? 2 : patch > (edge ? 52 : 68) ? 1 : 0;
            case ROAD -> edge ? (patch > 78 ? 1 : 0) : mend > 84 ? 2 : stone < 9 ? 1 : 0;
            case HIGHWAY -> edge ? (patch > 86 ? 1 : 0) : stone < 10 ? 1 : stone >= 86 ? 2 : 0;
        };
    }

    /** {@code level} is the walking surface in half blocks, including the top of a slab. */
    private record Column(int x, int z, int level, boolean edge, int tries, long due) {
        Column again(long now) { return new Column(x, z, level, edge, tries + 1, now + RETRY_TICKS); }
    }

    static final class Crew {
        final ServerPlayer player;
        final ServerLevel level;
        final RoadGrade grade;
        private final LaidRoadBlock surface;
        private final LaidRoadSlab half;
        ItemStack stack = ItemStack.EMPTY;
        boolean ending, stopped;
        private RammerMode mode = RammerMode.FREE;
        private boolean aside;
        private RammerPath.Segment segment;
        private RammerPath.Row pending;
        private BlockPos target;
        private RammerPath.Guide guide;
        private ArrayDeque<RammerPath.Slice> slices;
        private StraightRoad line;
        private int startRow, nextRow, wanted, lineTop;
        private int[] heights;
        private long blockedTick = Long.MIN_VALUE;
        private int waits, skipped;
        /** The walker as last seen, and the way they are going (a unit vector). */
        private double px = Double.NaN, py, pz, hx, hz;
        /** Where the road's centre line reaches, and its height there in half blocks. */
        private double cx = Double.NaN, cz, cl;
        final ArrayDeque<Column> queue = new ArrayDeque<>();
        final ArrayDeque<Column> retry = new ArrayDeque<>();
        private final LinkedHashSet<Long> recent = new LinkedHashSet<>();
        private final long[] told = new long[5];
        // How many more tiles the last paving item can pay for.
        private int credit;
        private int columns, stretchDug, stretchBanked, minX, minY, minZ, maxX, maxY, maxZ;
        private boolean boxed;
        private int shown;

        Crew(ServerPlayer player, RoadGrade grade) {
            this.player = player;
            this.level = RoadPaceApi.level(player);
            this.grade = grade;
            this.surface = RoadTools.surface(grade);
            this.half = RoadTools.slab(grade);
            Arrays.fill(told, Long.MIN_VALUE);
        }

        void follow(ServerPlayer player) {
            Entity vehicle = player.getVehicle();
            Entity mover = vehicle == null ? player : vehicle;
            if (vehicle != null && !(vehicle instanceof LivingEntity)
                    || player.isSpectator() || !player.mayBuild() || player.isFallFlying() || inFlight(player, mover)
                    || mover.isInWater() || mover.isInLava()) {
                if (guided())
                    halt("off");
                else
                    pause();
                return;
            }
            double x = mover.getX(), y = mover.getY(), z = mover.getZ();
            if (guided()) {
                followGuided(x, y, z);
                return;
            }
            if (Double.isNaN(px)) {
                begin(x, y, z, RoadCompat.yaw(player));
                return;
            }
            double dx = x - px, dz = z - pz, d2 = dx * dx + dz * dz;
            // Treat large jumps as teleports. Don't pave a straight line through the intervening chunks.
            if (d2 > 16 * 16 || Math.abs(y - py) > 24) {
                pause();
                begin(x, y, z, RoadCompat.yaw(player));
                return;
            }
            if (d2 < 0.04) return;
            double d = Math.sqrt(d2);
            // Average the old and new unit headings. A perfect reversal has no average direction.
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

        private void start(ItemStack item, RammerMode type) {
            forget(player);
            stack = item;
            mode = type;
            RammerItem.setWorking(stack, true);
            CREWS.put(player.getUUID(), this);
        }

        private void message(String key, Object... args) {
            ToolApi.overlay(player, RoadGame.translated(RammerMode.MESSAGE + key, args));
        }

        private void spark(double x, double y, double z) {
            level.sendParticles(ParticleTypes.END_ROD, x, y + .12, z, 1, 0, 0, 0, 0);
        }

        private boolean guided() { return mode != RammerMode.FREE; }

        private boolean near(BlockPos at) {
            double dx = player.getX() - at.getX() - .5;
            double dy = player.getY() - at.getY() - .5;
            double dz = player.getZ() - at.getZ() - .5;
            return dx * dx + dy * dy + dz * dz <= 36;
        }

        private RammerPath.Side neighbour(BlockPos at) {
            if (!level.hasChunkAt(at)) return null;
            for (int y = at.getY() + grade.fill + 1; y >= at.getY() - 1; y--) {
                BlockPos p = new BlockPos(at.getX(), y, at.getZ());
                var state = level.getBlockState(p);
                if (state.isAir() || clearable(state)) continue;
                if ((state.getBlock() != surface && state.getBlock() != half) || RoadGround.generatedRoad(level, p))
                    return null;
                return new RammerPath.Side(2 * y + (state.getBlock() == half ? 1 : 2),
                        state.getValue(LaidRoadBlock.EDGE), 1, 0);
            }
            return null;
        }

        private RammerPath.Row patch(BlockPos at) {
            var hit = level.getBlockState(at);
            if (!workable(hit) || hit.getBlock() instanceof LaidRoadBlock && hit.getBlock() != surface
                    || RoadGround.generatedRoad(level, at))
                return null;
            var match = RammerPath.mend(across(at, 0, -1), across(at, 0, 1), across(at, 1, 0), across(at, -1, 0));
            if (match == null) return null;
            int base = (at.getY() + 1) * 2;
            if (match.height() < base || match.height() - base > 2 * grade.fill) return null;
            if (hit.getBlock() == surface
                    && (match.height() != base + 1 || hit.getValue(LaidRoadBlock.EDGE) != match.edge()))
                return null;
            return new RammerPath.Row(match.height(), List.of(new RammerPath.Cell(at.getX(), at.getZ(), match.edge())));
        }

        private boolean paved(BlockPos kerb, int dx, int dz) {
            for (int away = 1; away < RammerPath.GAP; away++) {
                BlockPos p = kerb.offset(dx * away, 0, dz * away);
                var side = neighbour(p);
                if (side != null) return !side.edge();
                if (!level.hasChunkAt(p)) return false;
                var open = level.getBlockState(p.above());
                if (!open.isAir() && !clearable(open)) return false;
            }
            return false;
        }

        // Several blocks can be missing side by side. Look over the open hole to the road on its far side.
        // Anything standing at road level, turf beside the kerb included, ends the search.
        private RammerPath.Side across(BlockPos at, int dx, int dz) {
            for (int away = 1; away <= RammerPath.GAP; away++) {
                BlockPos p = at.offset(dx * away, 0, dz * away);
                var side = neighbour(p);
                if (side != null) {
                    int inner = 0;
                    if (side.edge()) {
                        // Which side of this kerb has the paving: 1 for east or south, -1 for west or north.
                        boolean after = paved(p, Math.abs(dz), Math.abs(dx)),
                                before = paved(p, -Math.abs(dz), -Math.abs(dx));
                        if (after != before) inner = after ? 1 : -1;
                    }
                    return new RammerPath.Side(side.height(), side.edge(), away, inner);
                }
                if (!level.hasChunkAt(p)) return null;
                var open = level.getBlockState(p.above());
                if (!open.isAir() && !clearable(open)) return null;
            }
            return null;
        }

        private void followGuided(double x, double y, double z) {
            if (!Double.isNaN(px) && (Math.hypot(x - px, z - pz) > 16 || Math.abs(y - py) > 24)) {
                halt("off");
                return;
            }
            if (mode == RammerMode.REPAIR) {
                if (target == null || !near(target)) halt("off");
                return;
            }
            if (mode == RammerMode.LEVEL || mode == RammerMode.CURVE) {
                if (guide == null) {
                    cl = groundAt(x, z, y * 2);
                    if (Double.isNaN(cl)) {
                        halt("footing");
                        return;
                    }
                    slices = new ArrayDeque<>();
                    guide = new RammerPath.Guide(x, z, RoadCompat.yaw(player));
                    px = x;
                    pz = z;
                } else if (Math.hypot(x - px, z - pz) < .2) return;
                guide.advance(x, z, x - px, z - pz, LEAD, slices::add);
                if (slices.size() > 24) {
                    halt("behind");
                    return;
                }
                px = x;
                py = y;
                pz = z;
                return;
            }
            if (mode == RammerMode.POINTS) {
                if (segment == null) {
                    halt("off");
                    return;
                }
                track(x, y, z, segment.inside(x, z), segment.reach(x, z, LEAD), 1);
            } else {
                if (line == null) {
                    double ground = groundAt(x, z, 2 * y);
                    if (Double.isNaN(ground)) {
                        halt("footing");
                        return;
                    }
                    line = new StraightRoad(x, z, RoadCompat.yaw(player), grade.width);
                    lineTop = (int) Math.round(ground);
                }
                track(x, y, z, line.inside(x, z), line.reach(x, z, LEAD), line.stride());
            }
        }

        private void track(double x, double y, double z, boolean inside, int reach, int stride) {
            px = x;
            py = y;
            pz = z;
            if (!inside && !aside) message("aside");
            aside = !inside;
            if (aside) return;
            wanted = reach;
            if (wanted - nextRow > 8 * stride)
                halt("behind");
            else if (nextRow - wanted > 8 * stride) halt("off");
        }

        private RammerPath.Row strip() {
            var slice = slices.remove();
            if (mode == RammerMode.CURVE) {
                // Look beyond the paved strip. Jumping or turning the camera cannot raise the grade.
                double sum = 0, weight = 0;
                for (int i = 1; i <= 5; i++) {
                    double ahead = groundAt(slice.x() + slice.ux() * i, slice.z() + slice.uz() * i, cl);
                    if (Double.isNaN(ahead)) break;
                    sum += (6 - i) * ahead;
                    weight += 6 - i;
                }
                double change = 2 * grade.slope * slice.distance();
                if (weight > 0) cl = clampGrade(sum / weight, cl - change, cl + change);
            }
            var cells = new ArrayList<RammerPath.Cell>();
            slice.visit(grade.width, cell -> {
                if (remember(cell.x(), cell.z())) cells.add(cell);
            });
            return new RammerPath.Row((int) Math.round(cl), cells);
        }

        private RammerPath.Row straightRow() {
            // Look again before the end of the last survey: what lay beyond it can change the grade.
            if (heights == null
                    || nextRow - startRow >= (heights.length > line.span ? 2 * line.span / 3 : heights.length)) {
                startRow = Math.max(0, nextRow - 1);
                heights = line.survey(startRow, lineTop, grade.slope, grade.cut, grade.fill, this::groundAt,
                        this::stays);
            }
            var cells = new ArrayList<RammerPath.Cell>(grade.width);
            for (int side = line.first(nextRow); side <= line.right; side += line.stride()) {
                cells.add(new RammerPath.Cell(line.x(nextRow, side), line.z(nextRow, side),
                        side == line.left || side == line.right));
            }
            // A missing centre sample (e.g. one wet block) need not block the whole width.
            // Hold the last grade for this row only. The normal cut and fill limits still apply.
            int offset = nextRow - startRow;
            return new RammerPath.Row(offset < heights.length ? heights[offset] : lineTop, cells);
        }

        // Use the same scan at survey and placement. A canopy above two clear blocks of
        // headroom must neither become the ground nor get removed by a cutting.
        private int surfaceY(BlockPos.MutableBlockPos p, int road, int top, boolean earthworks) {
            int above = earthworks ? grade.cut + 1 : Math.max(3, grade.cut + 1);
            int below = earthworks ? grade.fill + 1 : Math.max(4, grade.fill + 1);
            for (int y = top + above; y >= road - below; y--) {
                var state = level.getBlockState(RoadCompat.atY(p, y));
                if (state.isAir() || clearable(state)) continue;
                if ((!earthworks || y > top + 2) && state.is(BlockTags.LEAVES) && state.getFluidState().isEmpty())
                    continue;
                return y;
            }
            return Integer.MIN_VALUE;
        }

        private enum Site { PAVE, CONNECT, SKIP, STEEP, UNPREPARED, REFUSED }

        private Site inspect(BlockPos.MutableBlockPos p, int g, int road, int top, int height, boolean earthworks) {
            if (g == Integer.MIN_VALUE) return Site.STEEP;
            BlockState ground = level.getBlockState(p);
            if (!ground.getFluidState().isEmpty()) return Site.SKIP;
            int surface2 = 2 * g + (ground.getBlock() instanceof LaidRoadSlab ? 1 : 2);
            if (RoadGround.generatedRoad(level, p)) return Site.CONNECT;
            if (ground.getBlock() instanceof LaidRoadBlock laid && laid.grade.ordinal() >= grade.ordinal()
                    && !(mode == RammerMode.REPAIR && laid == surface && surface2 + 1 == height))
                return Site.CONNECT;
            if (!workable(ground)) {
                // Leave a marked bridge deck or doorstep intact.
                if (segment != null && (nextRow == 0 || nextRow == segment.lastRow) && surface2 == height)
                    return Site.CONNECT;
                return Site.SKIP;
            }
            if (!earthworks && surface2 != height) return Site.UNPREPARED;
            if (surface2 - height > 2 * grade.cut || height - surface2 > 2 * grade.fill) return Site.STEEP;
            if (surface2 > height && supports(p.getX(), (height & 1) == 0 ? top + 1 : top, p.getZ(), g))
                return Site.SKIP;
            for (int y = Math.min(road, g); y <= Math.max(top, g); y++) {
                RoadCompat.atY(p, y);
                if (!level.mayInteract(player, p)) return Site.REFUSED;
                if (y <= g && (RoadGround.generatedRoad(level, p) || !workable(level.getBlockState(p))
                        || y > top && wetBeside(p)))
                    return Site.SKIP;
            }
            return Site.PAVE;
        }

        private boolean nextGuidedRow() {
            if (pending == null) {
                if (segment != null)
                    pending = segment.row(nextRow);
                else if (guide != null)
                    pending = strip();
                else
                    pending = straightRow();
            }
            if (mode == RammerMode.REPAIR && (!near(target) || !pending.equals(patch(target)))) {
                halt("unclear");
                return false;
            }
            int height = pending.height();
            int top = Math.floorDiv(height - 1, 2);
            int road = Math.floorDiv(height, 2) - 1;
            int soil = 0, gaps = 0, steep = 0, unprepared = 0;
            boolean earthworks = STRAIGHT_EARTHWORKS.get();
            // Stage only usable cells. A retry starts from the original row, before any
            // materials, wear or skipped cells have been counted. Loader events run on placement.
            for (var cell : pending.cells()) {
                int x = cell.x(), z = cell.z();
                var p = new BlockPos.MutableBlockPos(x, top, z);
                if (!level.hasChunkAt(p)) {
                    halt("unloaded");
                    return false;
                }
                int g = surfaceY(p, road, top, earthworks);
                Site site = inspect(p, g, road, top, height, earthworks);
                if (site == Site.REFUSED) {
                    halt("refused");
                    return false;
                }
                if (site == Site.CONNECT) continue;
                if (site != Site.PAVE) {
                    if (site == Site.STEEP) steep++;
                    if (site == Site.UNPREPARED) unprepared++;
                    gaps++;
                    continue;
                }
                if (top > g) {
                    if (occupied(x, g + 1, z, top)) {
                        if (waits < 20) {
                            queue.clear();
                            return waitForSpace();
                        }
                        gaps++;
                        continue;
                    }
                    soil += top - g;
                }
                queue.add(new Column(x, z, height, cell.edge(), 0, 0));
            }
            if (gaps > 0 && steep + unprepared == pending.cells().size()) {
                halt(unprepared > 0 ? "level" : "steep");
                return false;
            }
            if (mode == RammerMode.REPAIR && queue.isEmpty()) {
                halt("unclear");
                return false;
            }
            if (!free() && queue.size() > credit &&
                    !Paving.enough(player, grade.paving, (queue.size() - credit + PAVING.get() - 1) / PAVING.get())) {
                halt("paving." + grade.key());
                return false;
            }
            if (soil > 0 && findEarth(soil) == null) {
                halt("earth");
                return false;
            }
            skipped += gaps;
            if (gaps == pending.cells().size() && gaps > 0) {
                var cell = pending.cells().get(gaps / 2);
                tell(4, "skipping", cell.x(), cell.z());
            }
            pending = null;
            nextRow++;
            lineTop = height;
            return true;
        }

        // With a small tick budget the walker can reach a bank between preflight and placement.
        // Keep the same grade and place in the queue. Never spend materials for a blocked cell.
        private boolean waitForSpace() {
            blockedTick = level.getGameTime();
            waits++;
            return false;
        }

        private boolean ready() {
            if (!guided()) return !queue.isEmpty();
            if (ending || aside || blockedTick == level.getGameTime()) return false;
            if (!queue.isEmpty() || pending != null) return true;
            if (guide != null) return !slices.isEmpty();
            return (line != null || segment != null) && nextRow <= wanted;
        }

        private void halt(String reason, Object... args) {
            if (stopped) return;
            stopped = true;
            queue.clear();
            retry.clear();
            if (!stack.isEmpty()) RammerItem.setWorking(stack, false);
            message(reason, args);
        }

        // A player can still have the flying flag after landing,
        // for example after switching from spectator to creative.
        private static boolean inFlight(ServerPlayer player, Entity mover) {
            return RoadCompat.flying(player) && !RoadPaceApi.onGround(mover)
                    && ToolApi.level(mover).noCollision(mover, mover.getBoundingBox().move(0, -1.0 / 16, 0));
        }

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

        private void pause() {
            if (Double.isNaN(px)) return;
            px = Double.NaN;
            cx = Double.NaN;
            endStretch();
        }

        private void reach() {
            double lx = px + hx * LEAD, lz = pz + hz * LEAD;
            double dx = lx - cx, dz = lz - cz, dist = Math.hypot(dx, dz);
            if (dist < STEP) return;
            double target = levelAround(lx, lz);
            double g = Double.isNaN(target) ? cl : target;
            // The slope is in blocks per block, but the queued surface height counts half blocks.
            double climb = 2 * grade.slope * dist;
            g = clampGrade(g, cl - climb, cl + climb);
            double here = groundAt(lx, lz, cl);
            if (!Double.isNaN(here)) g = clampGrade(g, here - 2 * grade.cut, here + 2 * grade.fill);
            stamp(lx, lz, g, dx / dist, dz / dist);
        }

        // Sample up to five positions along the direction of travel. Discard both extremes only if at least
        // four readings succeeded.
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

        // Nearest ground in half blocks.
        // Return NaN over water, outside loaded chunks or when no floor is in reach.
        private double groundAt(double x, double z, double near) {
            int bx = Mth.floor(x), bz = Mth.floor(z);
            if (!level.hasChunkAt(new BlockPos(bx, 0, bz))) return Double.NaN;
            var p = new BlockPos.MutableBlockPos(bx, 0, bz);
            int y0 = Mth.floor((near - 1) / 2);
            if (solid(RoadCompat.atY(p, y0 + 1))) {
                int y = y0 + 1;
                while (y < y0 + grade.cut + 4 && solid(RoadCompat.atY(p, y + 1)))
                    y++;
                return top(RoadCompat.atY(p, y));
            }
            for (int y = y0; y > y0 - grade.fill - 8; y--) {
                BlockState state = level.getBlockState(RoadCompat.atY(p, y));
                if (!state.getFluidState().isEmpty()) return Double.NaN;
                if (solid(p)) return top(p);
            }
            return Double.NaN;
        }

        private boolean stays(int x, int z, int height) {
            var pos = new BlockPos(x, Math.floorDiv(height - 1, 2), z);
            return level.getBlockState(pos).getBlock() instanceof LaidRoadBlock laid
                    ? laid.grade.ordinal() >= grade.ordinal()
                    : RoadGround.generatedRoad(level, pos);
        }

        private boolean solid(BlockPos pos) {
            BlockState state = level.getBlockState(pos);
            if (state.isAir() || clearable(state) || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES))
                return false;
            return !state.getCollisionShape(level, pos).isEmpty();
        }

        private double top(BlockPos pos) {
            double h = level.getBlockState(pos).getCollisionShape(level, pos).max(Direction.Axis.Y);
            return 2 * pos.getY() + Math.max(1, Math.round(2 * h));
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

        // Centre odd widths on a block and even widths on a corner.
        // Otherwise a straight pass can gain an extra column.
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

        private boolean remember(int x, int z) {
            long key = (long) x << 32 | z & 0xffffffffL;
            if (!recent.add(key)) return false;
            if (recent.size() > 1024) {
                Iterator<Long> eldest = recent.iterator();
                eldest.next();
                eldest.remove();
            }
            return true;
        }

        private void add(int x, int z, int level2, boolean edge) {
            if (!remember(x, z)) return;
            if (queue.size() >= QUEUE) {
                tell(0, "behind");
                return;
            }
            queue.add(new Column(x, z, level2, edge, 0, 0));
        }

        void retryDue() {
            if (retry.isEmpty()) return;
            if (ending) {
                retry.clear();
                return;
            }
            long now = level.getGameTime();
            while (!retry.isEmpty() && retry.peekFirst().due <= now)
                queue.addFirst(retry.pollFirst());
        }

        void layNext() {
            if (guided() && queue.isEmpty() && !nextGuidedRow()) return;
            Column c = queue.poll();
            boolean done = c == null || layColumn(c);
            if (!guided() || stopped) return;
            if (!done && blockedTick == level.getGameTime()) return;
            waits = 0;
            if (mode == RammerMode.REPAIR) {
                halt(done ? "repaired" : "unclear");
                return;
            }
            if (!done) skipped++;
            if (queue.isEmpty() && segment != null && nextRow > segment.lastRow) {
                if (skipped == 0)
                    halt("complete");
                else
                    halt("gaps", skipped);
            }
        }

        private boolean layColumn(Column c) {
            if (stack.isEmpty()) {
                stopped = true;
                return false;
            }
            if (!level.hasChunkAt(new BlockPos(c.x, 0, c.z))) return false;
            // An odd level puts a slab above the full block. Use floorDiv below Y=0 too.
            boolean onHalf = (c.level & 1) != 0;
            int road = Math.floorDiv(c.level, 2) - 1;
            int top = road + (onHalf ? 1 : 0);
            boolean earthworks = guided() ? STRAIGHT_EARTHWORKS.get() : EARTHWORKS.get();
            var p = new BlockPos.MutableBlockPos(c.x, 0, c.z);
            int g = surfaceY(p, road, top, earthworks);
            if (g == Integer.MIN_VALUE) {
                noGround++;
                return false;
            }
            BlockState ground = level.getBlockState(p);
            if (!ground.getFluidState().isEmpty()) {
                wet++;
                return false;
            }
            if (RoadGround.generatedRoad(level, RoadCompat.atY(p, g))) {
                existing++;
                return false;
            }
            int surface2 = 2 * g + (ground.getBlock() instanceof LaidRoadSlab ? 1 : 2);
            if (guided() && (!workable(ground) || !earthworks && surface2 != c.level)) return false;
            if (ground.getBlock() instanceof LaidRoadBlock laid && laid.grade.ordinal() >= grade.ordinal()
                    && !(mode == RammerMode.REPAIR && laid == surface && surface2 + 1 == c.level)
                    && (!earthworks || Math.abs(surface2 - c.level) <= 1))
                return false;
            if (!hasPaving()) {
                noPaving++;
                if (guided())
                    halt("paving." + grade.key());
                else
                    tell(3, "paving." + grade.key());
                return false;
            }
            // An air gap below the surface can mean a bridge or a roof. Leave it intact.
            for (int y = top + 1; y < g; y++) {
                BlockState under = level.getBlockState(RoadCompat.atY(p, y));
                if (under.isAir() || clearable(under)) {
                    left(ground);
                    return false;
                }
            }
            boolean done;
            if (!earthworks)
                done = onGround(c, p, g, ground);
            else if (surface2 - c.level > 2 * grade.cut || c.level - surface2 > 2 * grade.fill) {
                tooFar++;
                // Only free mode can follow the existing ground here.
                // Guided roads leave a gap at an unreachable height.
                if (guided()) return false;
                done = onGround(c, p, g, ground);
            } else if (g >= top)
                done = cutting(c, p, road, top, onHalf, g);
            else
                done = bank(c, p, road, top, onHalf, g, ground);
            if (!done) return false;
            usePaving();
            laid++;
            columns++;
            show(new BlockPos(c.x, shown, c.z));
            if (columns >= LOG_EVERY) endStretch();
            return true;
        }

        private boolean workable(BlockState state) {
            if (state.getBlock() instanceof LaidRoadBlock laid) return laid.grade.ordinal() <= grade.ordinal();
            return RoadGround.workable(state, grade);
        }

        private boolean cutting(Column c, BlockPos.MutableBlockPos p, int road, int top, boolean onHalf, int g) {
            for (int y = road; y <= g; y++) {
                BlockState state = level.getBlockState(RoadCompat.atY(p, y));
                if (y <= top) {
                    if (!workable(state)) {
                        left(state);
                        return false;
                    }
                    continue;
                }
                if (state.isAir() || clearable(state)) continue;
                if (!workable(state)) {
                    left(state);
                    return false;
                }
                if (wetBeside(p)) {
                    wet++;
                    return false;
                }
            }
            if (supports(c.x, onHalf ? top : top + 1, c.z, g)) {
                left(level.getBlockState(RoadCompat.atY(p, g)));
                return false;
            }
            // Ask for every block that goes before touching any: the claim mods and loggers see each one.
            for (int y = top + 1; y <= g + 1; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                BlockState state = level.getBlockState(at);
                if (!state.isAir() && !mayBreak(at, state)) {
                    refused();
                    return false;
                }
            }
            BlockPos roadPos = new BlockPos(c.x, road, c.z);
            BlockState roadWas = level.getBlockState(roadPos);
            Block ground = groundOf(roadPos, roadWas);
            if (ground == null) {
                left(roadWas);
                return false;
            }
            // Replacing a full block with another full block doesn't need a shape update.
            boolean same = g == road && !(roadWas.getBlock() instanceof LaidRoadSlab);
            if (!lay(roadPos, surface, ground, c.edge, same ? SAME_SHAPE : UPDATE_ALL)) return false;
            for (int y = g; y > top; y--)
                dig(RoadCompat.atY(p, y));
            if (onHalf) {
                BlockPos at = roadPos.above();
                Block halfGround = groundOf(at, level.getBlockState(at));
                if (halfGround != null && lay(at, half, halfGround, c.edge, UPDATE_ALL))
                    halves++;
                else if (guided()) halt("blocked");
            }
            breakPlants(new BlockPos(c.x, top + 1, c.z));
            wear(1);
            shown = top;
            return true;
        }

        private boolean bank(Column c, BlockPos.MutableBlockPos p, int road, int top, boolean onHalf, int g,
                BlockState ground) {
            boolean roadOnGround = g == road;
            // A bank may cover rock even when the rammer can't dig it. Keep it off floors, chests and farmland.
            if (roadOnGround || ground.getBlock() instanceof LaidRoadBlock ? !workable(ground)
                    : !RoadGround.natural(ground)) {
                left(ground);
                return false;
            }
            for (int y = g + 1; y <= top; y++) {
                BlockState state = level.getBlockState(RoadCompat.atY(p, y));
                if (!state.isAir() && !clearable(state)) {
                    left(state);
                    return false;
                }
            }
            if (occupied(c.x, g + 1, c.z, top)) {
                // Retry once the entity moves. The player using the rammer can be the one in the way.
                if (guided()) {
                    if (waits >= 20) return false;
                    queue.addFirst(c);
                    return waitForSpace();
                }
                if (c.tries < RETRIES) {
                    retry.add(c.again(level.getGameTime()));
                    recent.remove((long) c.x << 32 | c.z & 0xffffffffL);
                    retried++;
                }
                return false;
            }
            int need = top - g;
            List<Block> earth = findEarth(need);
            if (earth == null) {
                noEarth++;
                if (guided()) {
                    halt("earth");
                    return false;
                }
                tell(2, "earth");
                return onGround(c, p, g, ground);
            }
            for (int y = g + 1; y <= top; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                BlockState state = level.getBlockState(at);
                if (!state.isAir() && !mayBreak(at, state)) {
                    refused();
                    return false;
                }
            }
            BlockPos roadPos = new BlockPos(c.x, road, c.z);
            int e = 0;
            Block roadGround = roadOnGround ? groundOf(roadPos, level.getBlockState(roadPos)) : earth.get(e++);
            if (roadGround == null) {
                left(ground);
                return false;
            }
            // A missing slab can leave its original, intact road underneath. Minecraft returns
            // false when asked to replace a block with itself. Only place the missing slab.
            boolean intactBase = mode == RammerMode.REPAIR && roadOnGround && onHalf && ground.getBlock() == surface;
            if (!intactBase && !lay(roadPos, surface, roadGround, c.edge, UPDATE_ALL)) return false;
            // Count a previous road slab as one block of its original material when filling the bank.
            if (!roadOnGround && ground.getBlock() instanceof LaidRoadSlab) {
                BlockPos at = new BlockPos(c.x, g, c.z);
                Block under = RoadBases.ground(level, at);
                if (under != null && under != Blocks.AIR) place(at, under.defaultBlockState(), UPDATE_ALL);
            }
            boolean whole = true;
            for (int y = g + 1; y < road && whole; y++) {
                BlockPos at = new BlockPos(c.x, y, c.z);
                breakPlants(at);
                whole = place(at, earth.get(e).defaultBlockState(), UPDATE_ALL);
                if (whole) e++;
            }
            if (whole && onHalf) {
                BlockPos at = roadPos.above();
                breakPlants(at);
                if (lay(at, half, earth.get(e), c.edge, UPDATE_ALL)) {
                    e++;
                    halves++;
                } else if (intactBase) return false;
            }
            if (guided() && e < need) halt("blocked");
            useEarth(earth.subList(0, e));
            banked += e;
            stretchBanked += e;
            breakPlants(new BlockPos(c.x, top + 1, c.z));
            wear(1 + e);
            shown = top;
            return true;
        }

        private boolean onGround(Column c, BlockPos.MutableBlockPos p, int g, BlockState ground) {
            if (!workable(ground) || ground.getBlock() instanceof LaidRoadBlock laid && laid.grade == grade)
                return false;
            BlockState above = level.getBlockState(RoadCompat.atY(p, g + 1));
            if (!above.isAir() && !clearable(above)) return false;
            BlockPos at = new BlockPos(c.x, g, c.z);
            Block groundBlock = groundOf(at, ground);
            if (groundBlock == null) return false;
            LaidRoadBlock block = ground.getBlock() instanceof LaidRoadSlab ? half : surface;
            boolean same = block == surface && !(ground.getBlock() instanceof LaidRoadSlab);
            if (!lay(at, block, groundBlock, c.edge, same ? SAME_SHAPE : UPDATE_ALL)) return false;
            breakPlants(at.above());
            wear(1);
            followed++;
            shown = g;
            return true;
        }

        private boolean occupied(int x, int from, int z, int to) {
            var box = new AABB(x, from, z, x + 1, to + 1, z + 1);
            return !level.getEntitiesOfClass(Entity.class, box, e -> e.blocksBuilding || e instanceof HangingEntity)
                    .isEmpty();
        }

        // Removing a supporting block could also break an attached torch, ladder, sign or painting.
        private boolean supports(int x, int from, int z, int to) {
            if (from > to) return false;
            for (int y = from; y <= to; y++) {
                var pos = new BlockPos(x, y, z);
                for (var side : Direction.Plane.HORIZONTAL) {
                    var next = pos.relative(side);
                    if (!level.hasChunkAt(next)) continue;
                    var state = level.getBlockState(next);
                    // Petals, wildflowers and leaf litter have a facing too, but they lie on the ground.
                    if (clearable(state) || RoadApi.plant(state)) continue;
                    if (state.hasProperty(BlockStateProperties.HORIZONTAL_FACING)
                            && state.getValue(BlockStateProperties.HORIZONTAL_FACING) == side
                            && !Block.isShapeFullBlock(state.getCollisionShape(level, next)))
                        return true;
                }
            }
            var box = new AABB(x - 0.1, from, z - 0.1, x + 1.1, to + 1.01, z + 1.1);
            return !level.getEntitiesOfClass(HangingEntity.class, box).isEmpty();
        }

        private boolean wetBeside(BlockPos pos) {
            for (var d : BESIDE) {
                var next = pos.relative(d);
                if (guided() && !level.hasChunkAt(next) || !level.getFluidState(next).isEmpty()) return true;
            }
            return false;
        }

        private void left(BlockState state) {
            notSoft++;
            if (RammerCheck.ENABLED) HARD.merge(RoadApi.blockId(state.getBlock()).getPath(), 1, Integer::sum);
        }

        // Recover the original material of an existing road before testing whether this grade can dig it.
        private Block groundOf(BlockPos pos, BlockState state) {
            if (state.getBlock() instanceof LaidRoadBlock laid) {
                if (laid.grade.ordinal() > grade.ordinal()) return null;
                Block ground = RoadBases.ground(level, pos);
                return ground == null || ground == Blocks.AIR ? null : ground;
            }
            return RoadGround.workable(state, grade) ? state.getBlock() : null;
        }

        private boolean lay(BlockPos pos, LaidRoadBlock block, Block ground, boolean edge, int flags) {
            BlockState road = block.defaultBlockState().setValue(LaidRoadBlock.EDGE, edge)
                    .setValue(LaidRoadBlock.LOOK, look(level.getSeed(), grade, edge, pos.getX(), pos.getZ()));
            if (!place(pos, road, flags)) return false;
            RoadBases.put(level, pos, ground);
            grow(pos);
            return true;
        }

        private boolean place(BlockPos pos, BlockState state, int flags) {
            if (!level.mayInteract(player, pos)) {
                refused();
                return false;
            }
            int placed = ToolLoader.place(level, player, pos, state, flags);
            if (placed == ToolLoader.REFUSED) refused();
            return placed == ToolLoader.PLACED;
        }

        private boolean mayBreak(BlockPos pos, BlockState state) {
            return level.mayInteract(player, pos) && ToolLoader.mayBreak(level, player, pos, state);
        }

        private void dig(BlockPos.MutableBlockPos p) {
            BlockPos pos = p.immutable();
            BlockState state = level.getBlockState(pos);
            if (state.isAir()) return;
            if (clearable(state)) {
                level.destroyBlock(pos, true, player);
                return;
            }
            var drops = Block.getDrops(state, level, pos, null, player, stack);
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), UPDATE_ALL);
            level.levelEvent(BREAK_PARTICLES, pos, Block.getId(state));
            dug++;
            stretchDug++;
            grow(pos);
            wear(1);
            if (ToolApi.infinite(player)) return;
            for (var drop : drops)
                if (!RoadCompat.give(player, drop)) ToolApi.drop(player, drop);
        }

        private void breakPlants(BlockPos pos) {
            BlockState state = level.getBlockState(pos);
            if (!state.isAir() && clearable(state) && mayBreak(pos, state)) level.destroyBlock(pos, true, player);
        }

        private void show(BlockPos column) {
            for (int y = column.getY() + 1; y >= column.getY() - 1; y--) {
                BlockPos pos = new BlockPos(column.getX(), y, column.getZ());
                BlockState state = level.getBlockState(pos);
                if (!(state.getBlock() instanceof LaidRoadBlock)) continue;
                double top = y + state.getShape(level, pos).max(Direction.Axis.Y);
                level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), pos.getX() + 0.5, top + 0.05,
                        pos.getZ() + 0.5, 6, 0.3, 0.02, 0.3, 0.05);
                if ((laid & 3) == 0) RoadSounds.pave(level, pos, state);
                return;
            }
        }

        private List<Block> findEarth(int need) {
            var out = new ArrayList<Block>(need);
            if (ToolApi.infinite(player)) {
                for (int i = 0; i < need; i++)
                    out.add(Blocks.DIRT);
                return out;
            }
            var items = ToolApi.mainItems(player);
            for (int slot = 0; slot < items.size() && out.size() < need; slot++) {
                ItemStack s = items.get(slot);
                Block block = earth(s, grade);
                if (block == null) continue;
                for (int i = 0; i < s.getCount() && out.size() < need; i++)
                    out.add(block);
            }
            return out.size() == need ? out : null;
        }

        private void useEarth(List<Block> used) {
            if (ToolApi.infinite(player)) return;
            var items = ToolApi.mainItems(player);
            for (Block block : used) {
                for (ItemStack s : items) {
                    if (earth(s, grade) == block) {
                        s.shrink(1);
                        break;
                    }
                }
            }
        }

        private boolean free() { return ToolApi.infinite(player) || PAVING.get() == 0; }

        private boolean hasPaving() { return free() || credit > 0 || Paving.has(player, grade.paving); }

        // Use loose paving before opening a pack.
        private void usePaving() {
            if (free()) return;
            if (credit == 0) {
                if (!Paving.take(player, grade.paving, false)) return;
                credit = PAVING.get();
            }
            credit--;
        }

        private void wear(int amount) {
            ToolApi.wear(stack, amount, level, player, () -> stopped = true);
            player.causeFoodExhaustion(0.005f * amount);
        }

        private void refused() {
            if (guided()) {
                halt("refused");
                return;
            }
            queue.clear();
            retry.clear();
            tell(1, "refused");
        }

        // Rate-limit each hint separately. Subtracting the initial sentinel overflows.
        private void tell(int which, String key, Object... args) {
            long now = level.getGameTime();
            if (told[which] != Long.MIN_VALUE && now - told[which] < 100) return;
            told[which] = now;
            message(key, args);
        }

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

        void endStretch() {
            if (columns > 0 || stretchDug > 0 || stretchBanked > 0) {
                RammerLog.line(String.format(
                        "%s (%s) laid %d blocks of %s in %s from %d %d %d to %d %d %d; dug %d, banked %d",
                        ToolApi.name(player), player.getUUID(), columns, grade.key(), RoadGame.keyId(level.dimension()),
                        minX, minY, minZ, maxX, maxY, maxZ, stretchDug, stretchBanked));
            }
            columns = stretchDug = stretchBanked = 0;
            boxed = false;
        }
    }
}
