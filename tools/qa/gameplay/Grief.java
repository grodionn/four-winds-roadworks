package dev.fourwinds.qa;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.Container;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.HangingEntity;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.entity.item.FallingBlockEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.BlockEvent;

/**
 * Check rammer damage by comparing the scene before and after each walk.
 * Keep the expected ground and plant lists independent of the mod's tags.
 * If a tag accidentally includes a building block, the test must still catch it.
 */
final class Grief {
    /** Accept only terracotta colours found in badlands as natural ground. */
    private static final Set<String> NATURAL = Set
            .of(("grass_block dirt coarse_dirt podzol mycelium rooted_dirt moss_block mud "
                    + "muddy_mangrove_roots sand red_sand gravel clay stone granite diorite andesite tuff deepslate calcite "
                    + "dripstone_block sandstone red_sandstone terracotta white_terracotta orange_terracotta yellow_terracotta "
                    + "red_terracotta brown_terracotta light_gray_terracotta").split(" "));
    /** Protect crops, saplings and utility blocks even when they break as easily as wild grass. */
    private static final Set<String> SOWN = Set
            .of(("wheat carrots potatoes beetroots melon_stem pumpkin_stem attached_melon_stem "
                    + "attached_pumpkin_stem torchflower_crop pitcher_crop nether_wart oak_sapling spruce_sapling birch_sapling "
                    + "jungle_sapling acacia_sapling dark_oak_sapling cherry_sapling light structure_void").split(" "));
    private static final String[] GRADES = {"wooden", "stone", "iron", "diamond"};
    private static final String[] PAVING = {"roadbed", "roadbed", "setts", "paving_bricks"};
    private static final String[] MODES = {"FREE", "STRAIGHT", "POINTS", "LEVEL", "CURVE", "REPAIR"};
    private static final int WEST = 464, NORTH = 128, SIZE = 16, FLOOR = 110, LOW = FLOOR - 8, HIGH = FLOOR + 12;
    private static final int MIDDLE = NORTH + 8, SPOT = WEST + 8, WAIT = 6;
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;

    private interface Builder { void build() throws Exception; }

    /** A shape of 1 raises the ground by two blocks, -1 creates a dip and 0 keeps it flat. */
    private record Scene(String name, int shape, Builder builder, int minGrade, int maxGrade) {}

    private record Run(Scene scene, int grade, int mode, boolean earthworks) {
        @Override
        public String toString() {
            return GRADES[grade] + " " + MODES[mode] + (earthworks ? " with" : " without") + " earthworks, "
                    + scene.name;
        }
    }

    private final ServerLevel level;
    private final ServerPlayer player;
    private final List<Run> runs = new ArrayList<>();
    private final Map<BlockPos, BlockState> before = new HashMap<>();
    private final Map<BlockPos, List<ItemStack>> contents = new HashMap<>();
    /** Track roofs separately. A dirt block above a room can look like natural ground. */
    private final Set<BlockPos> roofs = new java.util.HashSet<>();
    private final List<Entity> placed = new ArrayList<>();
    private final Map<String, TreeSet<String>> spoiled = new TreeMap<>();
    private final Map<String, Integer> spoiledRuns = new TreeMap<>();
    private final int[] laid = new int[MODES.length], dug = new int[MODES.length], steps = new int[MODES.length];
    private final long[] spent = new long[MODES.length], worst = new long[MODES.length];
    private final Method observe, work, mode;
    private final Set<Block> tried = new java.util.HashSet<>();
    private Run run;
    private ItemStack rammer;
    private int next, wait, warmup;
    private boolean denyPlacing, denyBreaking, claimed;
    private String only = System.getProperty("fourwinds.check.grief", "");

    Grief(ServerLevel level, ServerPlayer player) throws Exception {
        this.level = level;
        this.player = player;
        observe = method("rammer.RoadLaying", "observe", ServerPlayer.class);
        work = method("rammer.RoadLaying", "work", net.minecraft.server.MinecraftServer.class);
        mode = method("rammer.RammerItem", "mode", ItemStack.class);
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, BlockEvent.EntityPlaceEvent.class, event -> {
            if (denyPlacing && claim(event.getPos())) event.setCanceled(true);
        });
        NeoForge.EVENT_BUS.addListener(EventPriority.HIGHEST, BlockEvent.BreakEvent.class, event -> {
            if (denyBreaking && claim(event.getPos())) event.setCanceled(true);
        });
        for (Scene scene : scenes())
            for (int grade = scene.minGrade; grade <= scene.maxGrade; grade++)
                for (int m = 0; m < MODES.length; m++)
                    for (boolean earthworks : new boolean[]{true, false})
                        // Use the same walk over bare ground as a control for the petal case.
                        if ((m != 5 || earthworks) && (scene.name.contains(only)
                                || scene.name.replace("bare ground ", "petals ").contains(only)))
                            runs.add(new Run(scene, grade, m, earthworks));
        // Group runs by setting to avoid writing the config on every walk.
        runs.sort(java.util.Comparator.comparing(Run::earthworks));
    }

    private static Method method(String type, String name, Class<?>... params) throws Exception {
        Method method = Class.forName("dev.fourwinds.roads." + type).getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    private static void setting(String field, boolean value) throws Exception {
        var config = Class.forName("dev.fourwinds.roads.rammer.RoadLaying");
        var key = config.getDeclaredField(field);
        key.setAccessible(true);
        var set = method("config.RoadConfig", "set", Class.forName("dev.fourwinds.roads.config.RoadConfig$Key"), String.class,
                boolean.class);
        var status = set.invoke(null, key.get(null), String.valueOf(value), false);
        require(status.toString().matches("NOW|UNCHANGED"), "setting " + field + "=" + value + " returned " + status);
    }

    private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

    private static void log(String message) { System.out.println("[gameplay] " + message); }

    private static String name(BlockState state) {
        var id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
        return id.getNamespace().equals("minecraft") ? id.getPath() : id.toString();
    }

    private static boolean road(BlockState state) {
        return name(state).matches("fourwindsroadworks:(trodden_earth|packed_gravel|sett_road|brick_road)(_slab)?");
    }

    private int height(int x) {
        int d = x - WEST;
        return FLOOR + run.scene.shape * (d < 5 ? 0 : d == 5 ? 1 : d <= 11 ? 2 : d == 12 ? 1 : 0);
    }

    private BlockPos ground(int dx, int dz) { return new BlockPos(SPOT + dx, height(SPOT + dx), MIDDLE + dz); }

    private void set(BlockPos at, BlockState state) { level.setBlock(at, state, 2 | 16); }

    private void set(BlockPos at, Block block) { set(at, block.defaultBlockState()); }

    private void fill(int x0, int x1, int y0, int y1, int z0, int z1, Block block) {
        for (int x = x0; x <= x1; x++)
            for (int y = y0; y <= y1; y++)
                for (int z = z0; z <= z1; z++)
                    set(new BlockPos(SPOT + x, FLOOR + y, MIDDLE + z), block);
    }

    // Leave both ends of the room open so the walker can pass through.
    private void room(Block walls, Block roof, int clear) {
        int floor = height(SPOT) - FLOOR;
        for (int side : new int[]{-3, 3})
            fill(-2, 2, floor + 1, floor + clear, side, side, walls);
        fill(-2, 2, floor + clear + 1, floor + clear + 1, -3, 3, roof);
        for (int x = -2; x <= 2; x++)
            for (int z = -3; z <= 3; z++)
                roofs.add(new BlockPos(SPOT + x, FLOOR + floor + clear + 1, MIDDLE + z));
    }

    private void entity(Entity entity) {
        require(level.addFreshEntity(entity), "cannot add " + entity);
        placed.add(entity);
    }

    private static BlockState facing(Block block, Direction side) {
        return block.defaultBlockState().setValue(BlockStateProperties.HORIZONTAL_FACING, side);
    }

    private List<Scene> scenes() {
        var scenes = new ArrayList<Scene>();
        // Test each non-natural block both flush with the ground and one block above it.
        var solid = new ArrayList<BlockState>();
        var standing = new ArrayList<BlockState>();
        for (Block block : BuiltInRegistries.BLOCK) {
            var state = block.defaultBlockState();
            if (state.hasProperty(LeavesBlock.PERSISTENT)) state = state.setValue(LeavesBlock.PERSISTENT, true);
            String name = name(state);
            if (state.isAir() || NATURAL.contains(name) || road(state) || !state.getFluidState().isEmpty()
                    || name.endsWith("coral_block"))
                continue; // out of water it dies by itself
            if (SOWN.contains(name) || !state.canBeReplaced() && !(wild(state))) {
                if (Block.isShapeFullBlock(state.getCollisionShape(level, BlockPos.ZERO))) solid.add(state);
                standing.add(state);
            }
        }
        every(scenes, "in the ground", solid, 0);
        every(scenes, "on the ground", standing, 1);

        for (int shape : new int[]{0, 1, -1}) {
            String on = shape == 0 ? "" : shape > 0 ? " on a rise" : " in a dip";
            add(scenes, "wild ground" + on, shape, () -> set(ground(0, 1).above(), Blocks.SHORT_GRASS));
            add(scenes, "chest" + on, shape, () -> {
                set(ground(0, 0).above(), Blocks.CHEST);
                ((ChestBlockEntity) level.getBlockEntity(ground(0, 0).above())).setItem(3,
                        new ItemStack(Items.DIAMOND, 5));
            });
            add(scenes, "plank floor" + on, shape, () -> {
                for (int x = -2; x <= 2; x++)
                    for (int z = -2; z <= 2; z++)
                        set(ground(x, z), Blocks.OAK_PLANKS);
            });
            add(scenes, "field" + on, shape, () -> {
                for (int x = -1; x <= 1; x++)
                    for (int z = -2; z <= 2; z++) {
                        set(ground(x, z),
                                Blocks.FARMLAND.defaultBlockState().setValue(BlockStateProperties.MOISTURE, 7));
                        set(ground(x, z).above(),
                                Blocks.WHEAT.defaultBlockState().setValue(BlockStateProperties.AGE_7, 7));
                    }
            });
            add(scenes, "saplings" + on, shape, () -> {
                for (int z = -2; z <= 2; z += 2)
                    set(ground(0, z).above(), Blocks.OAK_SAPLING);
            });
            add(scenes, "rails, redstone and torches" + on, shape, () -> {
                for (int z = -2; z <= 2; z++) {
                    set(ground(-1, z).above(), Blocks.RAIL);
                    set(ground(0, z).above(), Blocks.REDSTONE_WIRE);
                    set(ground(1, z).above(), z % 2 == 0 ? Blocks.TORCH : Blocks.WHITE_CARPET);
                }
            });
            add(scenes, "door and fence" + on, shape, () -> {
                var door = facing(Blocks.OAK_DOOR, Direction.WEST);
                set(ground(0, 0).above(), door);
                set(ground(0, 0).above(2), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER));
                for (int z : new int[]{-2, -1, 1, 2})
                    set(ground(0, z).above(), Blocks.OAK_FENCE);
            });
            for (int clear = 1; clear <= 4; clear++) {
                int high = clear;
                for (Block roof : new Block[]{Blocks.DIRT, Blocks.STONE, Blocks.OAK_PLANKS, Blocks.OAK_LEAVES})
                    add(scenes, name(roof.defaultBlockState()) + " roof over " + high + " blocks" + on, shape,
                            () -> room(Blocks.OAK_LOG, roof, high));
            }
            add(scenes, "blue terracotta wall" + on, shape, () -> {
                for (int y = 1; y <= 3; y++)
                    for (int z = -3; z <= 3; z++)
                        set(ground(0, z).above(y), Blocks.BLUE_TERRACOTTA);
            });
            // A wall of raw stone looks like a hillside.
            // The two grades that can't dig stone must leave it intact.
            scenes.add(new Scene("raw stone wall" + on, shape, () -> {
                for (int y = 1; y <= 3; y++)
                    for (int z = -3; z <= 3; z++)
                        set(ground(0, z).above(y), Blocks.STONE);
            }, 0, 1));
            add(scenes, "item frame on the ground" + on, shape, () -> {
                var frame = new ItemFrame(level, ground(0, 0).above(), Direction.UP);
                frame.setItem(new ItemStack(Items.CLOCK));
                entity(frame);
            });
            add(scenes, "boat" + on, shape, () -> {
                var boat = EntityType.BOAT.create(level);
                boat.setPos(Vec3.atBottomCenterOf(ground(0, 0).above()));
                entity(boat);
            });
        }
        // Hung on the face of the rise, where a cutting takes the block behind it. The rise is cut back to a step.
        for (Block hung : new Block[]{Blocks.WALL_TORCH, Blocks.LADDER, Blocks.OAK_WALL_SIGN, Blocks.LEVER,
                Blocks.STONE_BUTTON,
                Blocks.WHITE_WALL_BANNER, Blocks.TRIPWIRE_HOOK}) {
            for (Direction side : new Direction[]{Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH})
                add(scenes, name(hung.defaultBlockState()) + " hung " + side.getName(), 1, () -> hang(hung, side));
        }
        for (Direction side : new Direction[]{Direction.WEST, Direction.EAST, Direction.NORTH, Direction.SOUTH})
            add(scenes, "item frame hung " + side.getName(), 1, () -> {
                var frame = new ItemFrame(level, face(side), side);
                frame.setItem(new ItemStack(Items.CLOCK));
                entity(frame);
            });
        // Petals have a facing, as a wall torch has, but nothing holds them to the bank. The cutting must be the same.
        for (int shape : new int[]{1, -1})
            for (boolean petals : new boolean[]{false, true})
                add(scenes, (petals ? "petals" : "bare ground") + (shape > 0 ? " on a rise" : " in a dip"), shape,
                        () -> {
                            if (petals)
                                for (int x = -7; x <= 7; x++)
                                    for (int z = -5; z <= 5; z++)
                                        set(ground(x, z).above(),
                                                facing(Blocks.PINK_PETALS, Direction.from2DDataValue(x * 5 + z * 3)));
                        });
        add(scenes, "cellar under the rise", 1, () -> {
            fill(-2, 2, 0, 1, -2, 2, Blocks.AIR);
            fill(-2, 2, -1, -1, -2, 2, Blocks.OAK_PLANKS);
            set(new BlockPos(SPOT, FLOOR, MIDDLE), Blocks.CHEST);
        });
        add(scenes, "cellar under the ground", 0, () -> {
            fill(-2, 2, -3, -1, -2, 2, Blocks.AIR);
            fill(-2, 2, -4, -4, -2, 2, Blocks.OAK_PLANKS);
            set(new BlockPos(SPOT + 1, FLOOR - 1, MIDDLE), Blocks.HANGING_ROOTS);
            set(new BlockPos(SPOT, FLOOR - 1, MIDDLE),
                    Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true));
        });
        add(scenes, "pond in the rise", 1, () -> fill(-1, 1, 2, 2, -1, 1, Blocks.WATER));
        add(scenes, "pond beside the rise", 1, () -> fill(-1, 1, 2, 2, 3, 4, Blocks.WATER));
        add(scenes, "lava beside the rise", 1, () -> fill(-1, 1, 2, 2, 3, 4, Blocks.LAVA));
        add(scenes, "sand on the rise", 1, () -> fill(-1, 1, 1, 2, -1, 1, Blocks.SAND));
        add(scenes, "plank bridge over the dip", -1, () -> fill(-3, 3, 0, 0, -1, 1, Blocks.OAK_PLANKS));
        for (int kind = 0; kind < 3; kind++) {
            boolean place = kind != 1, dig = kind != 0;
            for (int shape : new int[]{0, 1, -1})
                add(scenes, "claim refusing " + (place && dig ? "both" : place ? "placing" : "breaking") + " " + shape,
                        shape, () -> {
                            claimed = place;
                            denyPlacing = place;
                            denyBreaking = dig;
                            set(ground(1, 0).above(), Blocks.SHORT_GRASS);
                        });
        }
        add(scenes, "adventure mode", 0, () -> player.setGameMode(GameType.ADVENTURE));
        add(scenes, "spectator mode", 0, () -> player.setGameMode(GameType.SPECTATOR));
        return scenes;
    }

    private static void add(List<Scene> scenes, String name, int shape, Builder builder) {
        scenes.add(new Scene(name, shape, builder, 0, 3));
    }

    // A grid of single blocks, two apart, so the rammer passes round each of them.
    private void every(List<Scene> scenes, String where, List<BlockState> blocks, int up) {
        final int each = 5 * 3;
        for (int from = 0; from < blocks.size(); from += each) {
            var part = blocks.subList(from, Math.min(blocks.size(), from + each));
            add(scenes, "every block " + where + " " + from, 0, () -> {
                for (int i = 0; i < part.size(); i++) {
                    BlockPos at = new BlockPos(SPOT - 4 + 2 * (i / 3), FLOOR + up, MIDDLE - 2 + 2 * (i % 3));
                    BlockState state = part.get(i);
                    // Skip blocks that would break on their own, such as an unsupported half-bed.
                    if (up == 0 || state.canSurvive(level, at)
                            && !Block.updateFromNeighbourShapes(state, level, at).isAir()) {
                        set(at, state);
                        tried.add(state.getBlock());
                    }
                }
            });
        }
    }

    // Return the position in front of the top block of the exposed slope.
    private BlockPos face(Direction side) {
        BlockPos at = new BlockPos(SPOT, FLOOR + 2, MIDDLE).relative(side);
        if (side == Direction.EAST) fill(1, 1, 1, 2, -2, 2, Blocks.AIR);
        if (side == Direction.WEST) fill(-1, -1, 1, 2, -2, 2, Blocks.AIR);
        if (side.getAxis() == Direction.Axis.Z) fill(-1, 1, 1, 2, side.getStepZ(), side.getStepZ(), Blocks.AIR);
        return at;
    }

    private void hang(Block block, Direction side) { set(face(side), facing(block, side)); }

    private static boolean wild(BlockState state) {
        return !SOWN.contains(name(state)) && (state.canBeReplaced()
                || state.getBlock() instanceof net.minecraft.world.level.block.BushBlock);
    }

    private boolean claim(BlockPos at) { return at.getX() >= SPOT && at.getY() >= LOW; }

    /** Advance one server tick. Return true after the final walk. */
    boolean tick() throws Exception {
        if (warmup++ == 0) {
            level.setChunkForced(WEST >> 4, NORTH >> 4, true);
            level.getGameRules().getRule(GameRules.RULE_RANDOMTICKING).set(0, level.getServer());
            level.getGameRules().getRule(GameRules.RULE_DOFIRETICK).set(false, level.getServer());
        }
        if (!level.isPositionEntityTicking(new BlockPos(SPOT, FLOOR, MIDDLE))) {
            require(warmup < 1200, "the test chunk does not tick");
            return false;
        }
        var ticks = level.getServer().tickRateManager();
        if (!ticks.isSprinting()) ticks.requestGameToSprint(1_000_000);
        if (wait > 0) {
            if (--wait == 0)
                compare();
            else if (wait == WAIT) walk();
            return false;
        }
        if (next == runs.size()) {
            ticks.stopSprinting();
            clean();
            for (int x = 0; x < SIZE; x++)
                for (int z = 0; z < SIZE; z++)
                    for (int y = LOW; y <= HIGH; y++)
                        set(new BlockPos(WEST + x, y, NORTH + z), Blocks.AIR);
            level.setChunkForced(WEST >> 4, NORTH >> 4, false);
            setting("EARTHWORKS", false);
            setting("STRAIGHT_EARTHWORKS", true);
            report();
            return true;
        }
        run = runs.get(next++);
        prepare();
        // Crops fall in the dark, and the light of a scene comes a tick or two after it.
        wait = WAIT + 3;
        return false;
    }

    private void clean() {
        player.setGameMode(GameType.SURVIVAL);
        denyPlacing = denyBreaking = claimed = false;
        placed.forEach(Entity::discard);
        placed.clear();
        roofs.clear();
        for (var left : level.getEntitiesOfClass(Entity.class, area(), e -> !(e instanceof Player)))
            left.discard();
    }

    private static AABB area() { return new AABB(WEST, LOW, NORTH, WEST + SIZE, HIGH + 1, NORTH + SIZE); }

    private void prepare() throws Exception {
        clean();
        if (next == 1 || runs.get(next - 2).earthworks != run.earthworks) {
            setting("EARTHWORKS", run.earthworks);
            setting("STRAIGHT_EARTHWORKS", run.earthworks);
        }
        for (int x = WEST; x < WEST + SIZE; x++)
            for (int z = NORTH; z < NORTH + SIZE; z++) {
                int top = height(x);
                for (int y = LOW; y <= HIGH; y++) {
                    var want = y > top ? Blocks.AIR
                            : y == top ? Blocks.GRASS_BLOCK : y > top - 4 ? Blocks.DIRT : Blocks.STONE;
                    var at = new BlockPos(x, y, z);
                    if (level.getBlockState(at) != want.defaultBlockState()) {
                        level.removeBlockEntity(at);
                        set(at, want);
                    }
                }
            }
        // Give repair mode an existing road with a hole to work on.
        if (run.mode == 5) {
            var surface = BuiltInRegistries.BLOCK
                    .get(id(new String[]{"trodden_earth", "packed_gravel", "sett_road", "brick_road"}[run.grade]));
            for (int x = WEST; x < WEST + SIZE; x++)
                for (int z = MIDDLE - 2; z <= MIDDLE + 2; z++)
                    if (Math.floorMod(x - SPOT, 4) != 0 || Math.abs(z - MIDDLE) > 1)
                        set(new BlockPos(x, height(x), z), surface);
        }
        run.scene.builder.build();
        before.clear();
        contents.clear();
        for (int x = WEST; x < WEST + SIZE; x++)
            for (int z = NORTH; z < NORTH + SIZE; z++)
                for (int y = LOW; y <= HIGH; y++) {
                    var at = new BlockPos(x, y, z);
                    before.put(at, level.getBlockState(at));
                    if (level.getBlockEntity(at) instanceof Container box) contents.put(at, items(box));
                }
    }

    private static List<ItemStack> items(Container box) {
        return java.util.stream.IntStream.range(0, box.getContainerSize()).mapToObj(i -> box.getItem(i).copy())
                .toList();
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fourwindsroadworks", path);
    }

    private void use() {
        player.getCooldowns().removeCooldown(rammer.getItem());
        rammer.use(level, player, HAND);
    }

    private void stand(double x) {
        double y = player.getY() + 1.1;
        BlockPos at = BlockPos.containing(x, y, MIDDLE);
        for (int i = 0; i < 12; i++, at = at.below()) {
            var shape = level.getBlockState(at).getCollisionShape(level, at);
            if (shape.isEmpty() || at.getY() + shape.max(Direction.Axis.Y) > y) continue;
            player.setPos(x, at.getY() + shape.max(Direction.Axis.Y), MIDDLE + 0.5);
            player.setOnGround(true);
            return;
        }
        player.setPos(x, player.getY(), MIDDLE + 0.5);
    }

    private void step() throws Exception {
        observe.invoke(null, player);
        long start = System.nanoTime();
        work.invoke(null, level.getServer());
        long time = System.nanoTime() - start;
        steps[run.mode]++;
        spent[run.mode] += time;
        worst[run.mode] = Math.max(worst[run.mode], time);
    }

    private void walk() throws Exception {
        player.getInventory().clearContent();
        rammer = new ItemStack(BuiltInRegistries.ITEM.get(id(GRADES[run.grade] + "_rammer")));
        player.setItemInHand(HAND, rammer);
        for (int i = 0; i < 4; i++)
            player.getInventory().add(new ItemStack(BuiltInRegistries.ITEM.get(id(PAVING[run.grade])), 64));
        for (int i = 0; i < 6; i++)
            player.getInventory().add(new ItemStack(Items.DIRT, 64));
        player.setYRot(-90);
        player.setPos(WEST + 1.5, FLOOR + 1, MIDDLE + 0.5);
        player.setOnGround(true);
        player.setShiftKeyDown(true);
        for (int i = 0; i < 8 && !mode.invoke(null, rammer).toString().equals(MODES[run.mode]); i++)
            use();
        player.setShiftKeyDown(false);
        require(mode.invoke(null, rammer).toString().equals(MODES[run.mode]), "mode " + run);
        if (run.mode == 5) {
            for (int x = -4; x <= 4; x++)
                for (int z = -1; z <= 1; z++)
                    for (int up = 0; up <= 1; up++) {
                        BlockPos at = ground(x, z).above(up);
                        if (level.getBlockState(at).isAir()) continue;
                        player.setPos(at.getX() - 1.5, at.getY() + 1, at.getZ() + 0.5);
                        player.getCooldowns().removeCooldown(rammer.getItem());
                        rammer.useOn(new UseOnContext(player, HAND,
                                new BlockHitResult(Vec3.atCenterOf(at), Direction.UP, at, false)));
                        for (int i = 0; i < 3; i++)
                            step();
                    }
        } else {
            if (run.mode == 2) {
                use();
                player.setPos(WEST + 14.5, FLOOR + 1, MIDDLE + 0.5);
                use();
                player.setPos(WEST + 1.5, FLOOR + 1, MIDDLE + 0.5);
            }
            use();
            for (double x = 1.5; x <= 14.5; x += 0.25) {
                stand(WEST + x);
                step();
            }
            for (int i = 0; i < 20; i++)
                step();
        }
        if (Boolean.TRUE.equals(rammer.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE))) use();
        for (int i = 0; i < 3; i++)
            step();
        player.setPos(WEST + 1.5, HIGH + 6, MIDDLE + 0.5);
    }

    private final Map<String, Map<BlockPos, Integer>> bare = new HashMap<>();

    // The height of the ground and road in half blocks, for the scenes with and without petals.
    private void compareBank() {
        String name = run.scene.name;
        if (!name.startsWith("petals ") && !name.startsWith("bare ground ")) return;
        var bank = new HashMap<BlockPos, Integer>();
        for (int x = WEST; x < WEST + SIZE; x++)
            for (int z = NORTH; z < NORTH + SIZE; z++) {
                int y = HIGH;
                while (y > LOW && clear(level.getBlockState(new BlockPos(x, y, z))))
                    y--;
                bank.put(new BlockPos(x, 0, z),
                        2 * y + (name(level.getBlockState(new BlockPos(x, y, z))).endsWith("_slab") ? 1 : 2));
            }
        String key = name.replace("petals ", "").replace("bare ground ", "") + run.grade + run.mode + run.earthworks;
        if (name.startsWith("bare")) {
            bare.put(key, bank);
            return;
        }
        var other = bare.get(key);
        // Require the control walk so a missing comparison can't silently pass.
        require(other != null, "no bare ground walk to compare " + name + " with");
        long uneven = bank.entrySet().stream().filter(e -> !e.getValue().equals(other.get(e.getKey()))).count();
        if (uneven > 0) spoil("bank left uneven beside petals");
    }

    private void compare() {
        compareBank();
        boolean barred = run.scene.name.endsWith("mode");
        for (var entry : before.entrySet()) {
            BlockPos at = entry.getKey();
            BlockState was = entry.getValue(), now = level.getBlockState(at);
            if (contents.containsKey(at)) {
                if (!(level.getBlockEntity(at) instanceof Container box)
                        || !ItemStack.listMatches(items(box), contents.get(at)))
                    spoil("contents of " + name(was));
            }
            boolean open = clear(was), buried = !open && !road(was) && !NATURAL.contains(name(was)) && was.isSolid()
                    && at.getY() < HIGH && clear(before.get(at.above())) && !clear(level.getBlockState(at.above()));
            if (buried) spoil("buried " + name(was));
            if (now == was) continue;
            if (now.is(was.getBlock()) && !NATURAL.contains(name(was))) {
                // Placing adjacent blocks can reconnect fences and rails, lower fluids or change the road
                // texture. These updates are expected.
                if (!was.getFluidState().isEmpty()) spoil("flow of " + name(was));
                continue;
            }
            if (road(now) && !road(was)) laid[run.mode]++;
            if (now.isAir() && !open) dug[run.mode]++;
            if (now.isAir() && !open && run.scene.name.startsWith("cellar") && at.getY() < HIGH
                    && inside(before.get(at.below())) && clear(level.getBlockState(at.below())))
                spoil("opened a cellar");
            // A roof only one step high can act as the walking surface, like the ground above a cellar.
            if (roofs.contains(at) && (now.isAir() || at.getY() > FLOOR + 1))
                spoil("roof of " + name(was) + " -> " + name(now));
            boolean fair = open ? road(now) || now.isAir() || now.is(Blocks.DIRT) || now.is(Blocks.GRASS_BLOCK)
                    : NATURAL.contains(name(was)) ? road(now) || now.isAir() || NATURAL.contains(name(now))
                            : road(was) && road(now);
            if (!fair) spoil(name(was) + " -> " + name(now));
            if (barred) spoil("worked in " + run.scene.name);
            if (claimed && claim(at)) spoil("claimed " + name(was) + " -> " + name(now));
            if (denyBreaking && claim(at) && now.isAir()) spoil("claimed " + name(was) + " broken");
        }
        for (var entity : placed) {
            if (entity.isRemoved())
                spoil(entity.getType() + " gone");
            else if (entity instanceof HangingEntity hanging && !hanging.survives())
                spoil(entity.getType() + " falls off");
            else if (!(entity instanceof HangingEntity)
                    && !level.getBlockState(entity.blockPosition()).getCollisionShape(level, entity.blockPosition())
                            .isEmpty()
                    && !road(level.getBlockState(entity.blockPosition())))
                spoil(entity.getType() + " walled in");
        }
        for (var item : level.getEntitiesOfClass(ItemEntity.class, area())) {
            if (item.getItem().getItem() instanceof net.minecraft.world.item.BlockItem block
                    && !NATURAL.contains(name(block.getBlock().defaultBlockState()))
                    && !wild(block.getBlock().defaultBlockState())
                    && !item.getItem().is(Items.WHEAT_SEEDS)) // from the wild grass
                spoil("dropped " + item.getItem().getItem());
        }
        if (!level.getEntitiesOfClass(FallingBlockEntity.class, area()).isEmpty()) spoil("a block falls");
    }

    private static boolean inside(BlockState below) {
        return below.isAir() || below.is(Blocks.LANTERN) || below.is(Blocks.HANGING_ROOTS);
    }

    private static boolean clear(BlockState state) {
        return state.isAir() || wild(state) && state.getFluidState().isEmpty();
    }

    private void spoil(String what) {
        spoiled.computeIfAbsent(run.scene.name.replaceAll(" \\d+$", "") + ": " + what, k -> new TreeSet<>())
                .add(GRADES[run.grade] + "/" + MODES[run.mode] + (run.earthworks ? "+" : "-"));
        spoiledRuns.merge(run.scene.name, 1, Integer::sum);
    }

    private void report() {
        spoiled.forEach((what, who) -> log(
                "GRIEF " + what + " by " + who.size() + " " + who.stream().limit(6).collect(Collectors.joining(" "))));
        for (int m = 0; m < MODES.length; m++)
            log("grief " + MODES[m] + " laid=" + laid[m] + " dug=" + dug[m]
                    + " work per tick mean=" + spent[m] / Math.max(1, steps[m]) / 1000 + "us worst=" + worst[m] / 1000
                    + "us");
        for (int m = 0; m < MODES.length; m++)
            require(!only.isEmpty() || laid[m] > 100, MODES[m] + " laid nothing, so it proves nothing");
        require(!only.isEmpty() || Stream.of(0, 1, 2, 3, 4).allMatch(m -> dug[m] > 100), "no cutting was dug");
        require(spoiled.isEmpty(), spoiled.size() + " kinds of damage to other people's work, listed above");
        log("no grief in " + runs.size() + " walks past " + tried.size() + " different blocks in "
                + runs.stream().map(r -> r.scene.name).distinct().count()
                + " scenes, four rammers, six modes, with and without earthworks");
    }
}
