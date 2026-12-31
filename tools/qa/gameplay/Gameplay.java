package dev.fourwinds.qa;

import dev.fourwinds.roads.travel.PlayerSignposts;
import dev.fourwinds.roads.travel.RoadMaps;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.Properties;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.animal.horse.Horse;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.saveddata.maps.MapId;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.level.ChunkEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

@Mod("fourwinds_checks")
public final class Gameplay {
    private final String phase = System.getProperty("fourwinds.check");
    private final AtomicInteger loads = new AtomicInteger();
    private int tick;
    private boolean done;

    public Gameplay() {
        if (!"create".equals(phase) && !"reload".equals(phase)) throw new IllegalStateException("Use run.py");
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(ChunkEvent.Load.class, event -> loads.incrementAndGet());
        bus.addListener(EventPriority.HIGHEST, ServerTickEvent.Pre.class, this::before);
        bus.addListener(EventPriority.LOWEST, ServerTickEvent.Post.class, this::after);
        bus.addListener(ServerStoppedEvent.class, event -> log("STOPPED " + phase));
    }

    private static void log(String message) {
        System.out.println("[gameplay] " + message);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static Class<?> api(String name) throws Exception {
        return Class.forName("dev.fourwinds.roads." + name);
    }

    private static Method method(String type, String name, Class<?>... params) throws Exception {
        Method method = api(type).getDeclaredMethod(name, params);
        method.setAccessible(true);
        return method;
    }

    private static final BlockPos DIRT = new BlockPos(466, 170, 136);
    private static final BlockPos SIGN = DIRT.offset(0, 1, 5);
    private static final BlockPos ROAD = new BlockPos(465, 70, 128);
    private static final BlockPos TRACK = DIRT.east(3);
    private static final BlockPos HILL = DIRT.above(26);
    private static final int[] DROP = {0, 0, 1, 0, 1, 1, 2, 1, 2, 3, 2, 3, 3};
    private static final boolean MODES = !Boolean.getBoolean("fourwinds.check.baseline");
    private static final InteractionHand HAND = InteractionHand.MAIN_HAND;
    private static final ResourceLocation BONUS = id("road_pace");
    private static final Path SNAPSHOT = Path.of("snapshot.properties");
    private final Properties snapshot = new Properties();
    private final ArrayList<String> timings = new ArrayList<>();
    private ServerLevel level;
    private ServerPlayer player;
    private Horse horse;
    private long started;
    private long mapStarted;
    private int loadsBefore;
    private double speed;
    private MapItemSavedData map;
    private MapId mapId;
    private ItemStack rammer;
    private LivingEntity obstruction;
    private Method observe;
    private int staleTicks;
    private MapItemSavedData unfinished;
    private Grief grief;
    private boolean unspoiled;

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fourwindsroadworks", path);
    }

    private static void setting(String field, String value) throws Exception {
        var key = api("config.RoadConfig").getDeclaredField(field);
        key.setAccessible(true);
        var set = method("config.RoadConfig", "set", api("config.RoadConfig$Key"), String.class, boolean.class);
        var status = set.invoke(null, key.get(null), value, false);
        require(status.toString().equals("NOW"), "setting " + field + "=" + value + " returned " + status);
    }

    private void start(ServerLevel world) throws Exception {
        level = world;
        require(world.getSeed() == 38473917L, "seed mismatch");
        var constructor = api("rammer.RammerWalker").getDeclaredConstructor(ServerLevel.class);
        constructor.setAccessible(true);
        player = (ServerPlayer) constructor.newInstance(level);
        speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        require(Math.abs(speed - 0.1) < 1e-6, "base speed " + speed);
        level.getChunk(29, 8);
        long[] floors = (long[]) method("travel.RoadPace", "floors", ServerLevel.class, int.class, int.class)
                .invoke(null, level, 29, 8);
        for (int i = 0; i < 4; i++) {
            long x = ROAD.east(i).asLong();
            require(Arrays.stream(floors).anyMatch(f -> f == x), "expected road missing at " + ROAD.east(i));
        }
        require(level.getChunkSource().getChunkNow(5000, -5000) == null, "expected a distant unloaded chunk");
        var tread = method("travel.RoadPace", "tread", ServerLevel.class, int.class, int.class, int.class);
        require(!(boolean) tread.invoke(null, level, 80000, 70, -80000)
                && level.getChunkSource().getChunkNow(5000, -5000) == null, "unloaded road lookup");
        log("generated treads=" + floors.length + " at chunk 29,8");
        if ("reload".equals(phase)) {
            try (var in = Files.newInputStream(SNAPSHOT)) {
                snapshot.load(in);
            }
            require(Arrays.toString(floors).equals(snapshot.getProperty("treads")), "saved tread coordinates");
            mapId = new MapId(Integer.parseInt(snapshot.getProperty("map")));
            map = level.getMapData(mapId);
            checkSign();
            require(rotation() == Integer.parseInt(snapshot.getProperty("angle")), "saved sign rotation");
            require(laid() == Integer.parseInt(snapshot.getProperty("laid")), "saved rammer blocks");
            if (MODES) {
                checkHill();
                for (int mode = 0; mode < PAVING_MODES.length; mode++)
                    checkObstacles(mode);
            }
            require(map != null && map.locked && Arrays.equals(map.colors, Files.readAllBytes(Path.of("map.bin"))),
                    "saved road map");
            log("reload checked tread coordinates, player sign, rammer and 16384 map pixels");
        } else {
            snapshot.setProperty("treads", Arrays.toString(floors));
            wildFruit();
            ground();
            // A disposable staging area in a loaded chunk, clear of the actual generated road.
            for (int x = -1; x <= 12; x++)
                for (int z = -4; z <= 5; z++)
                    level.setBlockAndUpdate(DIRT.offset(x, 0, z), Blocks.DIRT.defaultBlockState());
            if (MODES) {
                for (int x = 0; x < DROP.length; x++)
                    for (int z = -2; z <= 2; z++)
                        for (int y = -9; y < -DROP[x]; y++)
                            level.setBlock(HILL.offset(x, y, z), Blocks.DIRT.defaultBlockState(), 2);
            }
            sign();
            observe = method("rammer.RoadLaying", "observe", ServerPlayer.class);
        }
    }

    private static void stand(LivingEntity actor, BlockPos block) {
        actor.setPos(block.getX() + 0.5, block.getY() + 1, block.getZ() + 0.5);
        actor.setOnGround(true);
    }

    // Saved TFC fruit at (-951,85,-403) on 1.18.2 and (-1884,71,2500) on 1.21.1.
    private static void wildFruit() throws Exception {
        Method match;
        try {
            match = method("roadside.WildFruit", "matches", String.class, CompoundTag.class);
        } catch (ClassNotFoundException old) {
            if (!Boolean.getBoolean("fourwinds.check.baseline")) throw old;
            log("SKIP wild fruit on the old baseline");
            return;
        }
        for (String id : new String[]{"tfc:pumpkin", "tfc:melon"}) {
            var entity = new CompoundTag();
            entity.putString("id", "tfc:decaying");
            var item = new CompoundTag();
            item.putString("id", id);
            entity.put("item", item);
            var data = new CompoundTag();
            item.put(id.equals("tfc:pumpkin") ? "ForgeCaps" : "components", data);
            var food = new CompoundTag();
            data.put("tfc:food", food);
            require(!(boolean) match.invoke(null, id, entity), "unmarked fruit");
            var traits = new ListTag();
            food.put("traits", traits);
            traits.add(StringTag.valueOf("tfc:wild"));
            require((boolean) match.invoke(null, id, entity), "wild fruit " + id);
            require(!(boolean) match.invoke(null, "tfc:rock/cobble/rhyolite", entity), "ordinary blocks");
            entity.putString("id", "minecraft:chest");
            require(!(boolean) match.invoke(null, id, entity), "other block entity");
            entity.putString("id", "tfc:decaying");
            traits.set(0, StringTag.valueOf("tfc:salted"));
            require(!(boolean) match.invoke(null, id, entity), "non-wild fruit");
        }
        log("wild TFC fruit tags and protected blocks");
    }

    private static void bonus(LivingEntity target, boolean expected) {
        var speed = target.getAttribute(Attributes.MOVEMENT_SPEED);
        var bonus = speed.getModifier(BONUS);
        require(expected ? bonus != null && Math.abs(bonus.amount() - 0.15) < 1e-9 : bonus == null,
                "road bonus on " + target.getType() + " expected=" + expected + " actual=" + bonus);
    }

    // ServerPlayer.tick runs the shipped mixin, including the real 8-tick entry and 20-tick grace period.
    private void foot(BlockPos pos, boolean expected) {
        stand(player, pos);
        player.tick();
        bonus(player, expected);
        require(Math.abs(player.getAttributeValue(Attributes.MOVEMENT_SPEED) - speed * (expected ? 1.15 : 1)) < 1e-6,
                "unexpected movement speed at " + pos);
    }

    private void mounted(int step, boolean toggle) throws Exception {
        if (step == 1) {
            horse = EntityType.HORSE.create(level);
            horse.setTamed(true);
            horse.setOwnerUUID(player.getUUID());
            horse.equipSaddle(new ItemStack(Items.SADDLE), null);
            stand(horse, ROAD);
            require(player.startRiding(horse, true) && horse.getControllingPassenger() == player, "saddled horse");
        }
        if (toggle && step == 11) setting("ROAD_SPEED", "0");
        stand(horse, step <= (toggle ? 20 : 100) ? ROAD.east(step % 4) : DIRT);
        player.tick();
        bonus(player, false);
        bonus(horse, step >= 8 && step < (toggle ? 11 : 120));
        if (step == (toggle ? 40 : 120)) {
            player.stopRiding();
            if (toggle) setting("ROAD_SPEED", "0.15");
        }
    }

    // Repeat the off-road regression on a mount, then require a full entry and exit on the next road.
    private void mountedRestart(int step) throws Exception {
        if (step <= 10) {
            mounted(step, false);
            if (step == 10) staleTicks = 0;
            return;
        }
        if (step == 11 || step == 41) {
            setting("ROAD_SPEED", step == 11 ? "0" : "0.15");
            setting("ROAD_ADVANCEMENTS", step == 11 ? "false" : "true");
        }
        boolean road = step == 11 || step >= 66 && step <= 73;
        stand(horse, road ? ROAD : DIRT);
        player.tick();
        bonus(player, false);
        if (step >= 41 && step <= 65) {
            if (horse.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BONUS) != null) staleTicks++;
            if (step == 65) log((staleTicks == 0 ? "OK" : "FINDING")
                    + " mounted re-enable after 29 off-road ticks, boosted ticks=" + staleTicks);
        } else {
            bonus(horse, step >= 73 && step < 93);
        }
        if (step == 93) player.stopRiding();
    }

    // Compare an empty cache, a water probe followed by height, and concurrent lookups.
    private void ground() throws Exception {
        Object survey = method("network.GroundSurvey", "of", ServerLevel.class).invoke(null, level);
        var fresh = api("network.GroundSurvey").getDeclaredConstructor(ServerLevel.class);
        fresh.setAccessible(true);
        Object reference = fresh.newInstance(level);
        Method wet;
        try {
            wet = method("network.GroundSurvey", "wet", int.class, int.class);
        } catch (NoSuchMethodException older) {
            // The 0.7.1 release used full estimates even for water tests.
            if (!Boolean.getBoolean("fourwinds.check.baseline")) throw older;
            log("SKIP wet-only probes on pre-optimization baseline");
            return;
        }
        Method height = method("network.GroundSurvey", "estimate", int.class, int.class);
        var dry = api("terrain.Column").getDeclaredField("DRY_ONLY");
        dry.setAccessible(true);
        int invalid = dry.getShort(null), water = 0, total = 96;
        try (var pool = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < total; i++) {
                int x = i * 3541 - 125639, z = 63895 - i * 4271;
                int answer;
                boolean flooded;
                switch (i % 3) {
                    case 0 -> {
                        flooded = (boolean) wet.invoke(survey, x, z);
                        answer = (int) height.invoke(survey, x, z);
                    }
                    case 1 -> {
                        answer = (int) height.invoke(survey, x, z);
                        flooded = (boolean) wet.invoke(survey, x, z);
                    }
                    default -> {
                        var gate = new CyclicBarrier(2);
                        var a = pool.submit(() -> {
                            gate.await(5, TimeUnit.SECONDS);
                            return (boolean) wet.invoke(survey, x, z);
                        });
                        var b = pool.submit(() -> {
                            gate.await(5, TimeUnit.SECONDS);
                            return (int) height.invoke(survey, x, z);
                        });
                        flooded = a.get(15, TimeUnit.SECONDS);
                        answer = b.get(15, TimeUnit.SECONDS);
                    }
                }
                int expected = (int) height.invoke(reference, x, z);
                require(answer != invalid && answer != Integer.MIN_VALUE && answer == expected
                        && ((answer & 1) != 0) == flooded && answer == (int) height.invoke(survey, x, z),
                        "inconsistent column " + x + "," + z + " actual=" + answer + " reference=" + expected);
                if (flooded) water++;
            }
        }
        require(water > 0 && water < total, "terrain sample lacks wet or dry columns");
        log("ground probes=" + total + " wet=" + water + " dry=" + (total - water) + " concurrent=" + total / 3);
    }

    private int rotation() {
        return level.getBlockState(SIGN).getValue(StandingSignBlock.ROTATION);
    }

    private static String argument(Component line, String key) {
        if (line.getContents() instanceof net.minecraft.network.chat.contents.TranslatableContents text
                && text.getKey().equals("sign.fourwindsroadworks." + key) && text.getArgs().length == 1) {
            Object arg = text.getArgs()[0];
            return arg instanceof Component c ? c.getString() : String.valueOf(arg);
        }
        throw new AssertionError("unexpected sign text " + line);
    }

    private void checkSign() {
        require(level.getBlockEntity(SIGN) instanceof SignBlockEntity sign && PlayerSignposts.is(sign),
                "missing player signpost");
        var text = ((SignBlockEntity) level.getBlockEntity(SIGN)).getFrontText();
        require(argument(text.getMessage(0, false), "player").equals("Riverside")
                && argument(text.getMessage(2, false), "distance").equals("240"),
                "sign text " + text.getMessage(0, false));
    }

    private void sign() throws Exception {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(id("signpost")));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Riverside 240"));
        player.setItemInHand(HAND, stack);
        stand(player, SIGN.below().west());
        player.setYRot(337.5f); // Cross the boundary between rotation steps 15 and 0 in both directions.
        var hit = new BlockHitResult(Vec3.atCenterOf(SIGN.below()), Direction.UP, SIGN.below(), false);
        require(stack.useOn(new UseOnContext(player, HAND, hit)).consumesAction() && stack.isEmpty(), "sign placement");
        checkSign();
        int first = rotation();
        require(PlayerSignposts.turn(level, SIGN, player, ItemStack.EMPTY) && rotation() == (first + 1) % 16, "turn");
        player.setShiftKeyDown(true);
        require(PlayerSignposts.turn(level, SIGN, player, ItemStack.EMPTY) && rotation() == first, "turn back");
        player.setShiftKeyDown(false);
        setting("PLAYER_SIGNPOSTS", "false");
        require(!PlayerSignposts.turn(level, SIGN, player, ItemStack.EMPTY) && rotation() == first, "disabled turn");
        setting("PLAYER_SIGNPOSTS", "true");
        snapshot.setProperty("angle", String.valueOf(first));
        log("player signpost name, distance, rotation, reverse, disabled");
    }

    private int laid() {
        int count = 0;
        var surface = BuiltInRegistries.BLOCK.get(id("trodden_earth"));
        require(surface != Blocks.AIR && level.getBlockState(TRACK).is(surface), "missing player track");
        for (int x = -1; x <= 12; x++)
            for (int z = -4; z <= 5; z++)
                if (level.getBlockState(DIRT.offset(x, 0, z)).is(surface)) count++;
        return count;
    }

    private void paving(int step) throws Exception {
        var bed = BuiltInRegistries.ITEM.get(id("roadbed"));
        if (step == 1) {
            rammer = new ItemStack(BuiltInRegistries.ITEM.get(id("wooden_rammer")));
            player.setItemInHand(HAND, rammer);
            player.getInventory().add(new ItemStack(bed, 64));
            player.setYRot(-90);
            rammer.use(level, player, HAND);
            require(Boolean.TRUE.equals(rammer.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)), "rammer did not start");
        }
        if (step <= 32) {
            player.setPos(DIRT.getX() + step * 0.25, DIRT.getY() + 1, DIRT.getZ() + 0.5);
            player.setOnGround(true);
        }
        if (step == 33) rammer.use(level, player, HAND);
        observe.invoke(null, player);
        if (step == 60) {
            int count = laid();
            require(count >= 16 && count == rammer.getDamageValue()
                    && count == 64 - player.getInventory().countItem(bed), "paving and tool wear " + count);
            snapshot.setProperty("laid", String.valueOf(count));
            log("rammer blocks=" + count + " paving=" + count + " wear=" + rammer.getDamageValue());
        }
    }

    private void checkHill() {
        var full = BuiltInRegistries.BLOCK.get(id("sett_road"));
        var slab = BuiltInRegistries.BLOCK.get(id("sett_road_slab"));
        require(full != Blocks.AIR && slab != Blocks.AIR, "missing road blocks");
        for (int x = 0; x < DROP.length; x++) {
            int halfSteps = x / 2;
            for (int z = -2; z <= 2; z++) {
                BlockPos top = HILL.offset(x, -1 - halfSteps / 2, z);
                require(level.getBlockState(top).is(halfSteps % 2 == 0 ? full : slab)
                        && level.getBlockState(top.above()).isAir(), "straight profile at " + top);
            }
        }
    }

    private void straight(int step) throws Exception {
        var setts = BuiltInRegistries.ITEM.get(id("setts"));
        if (step == 1) {
            player.getInventory().clearContent();
            rammer = new ItemStack(BuiltInRegistries.ITEM.get(id("iron_rammer")));
            player.setItemInHand(HAND, rammer);
            player.getInventory().add(new ItemStack(setts, 64));
            player.getInventory().add(new ItemStack(setts, 64));
            player.getInventory().add(new ItemStack(Items.DIRT, 64));
            stand(player, HILL.below());
            player.setYRot(-90);
            var mode = method("rammer.RammerItem", "mode", ItemStack.class);
            require(mode.invoke(null, rammer).toString().equals("FREE"), "default mode");
            player.setShiftKeyDown(true);
            for (String expected : new String[]{"STRAIGHT", "POINTS", "LEVEL", "CURVE", "REPAIR", "FREE", "STRAIGHT"}) {
                rammer.use(level, player, HAND);
                require(mode.invoke(null, rammer.copy()).toString().equals(expected)
                        && !rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE) && rammer.getDamageValue() == 0,
                        "mode selection should only update the held item: " + expected);
            }
            player.setShiftKeyDown(false);
        }
        if (step == 9) {
            obstruction = EntityType.ARMOR_STAND.create(level);
            stand(obstruction, HILL.east(2).below(2));
            obstruction.setNoGravity(true);
            require(level.addFreshEntity(obstruction), "test obstruction");
            rammer.use(level, player, HAND);
        }
        if (step == 16) {
            require(level.getBlockState(HILL.east(2).below()).isAir()
                    && level.getBlockState(HILL.east(2).north(2).below()).isAir(), "occupied row must wait");
            obstruction.discard();
        }
        if (step >= 9 && step < 60) {
            // Looking around while walking must not steer or add lanes.
            double d = Math.min(10.75, (step - 9) / 4.0);
            if (step > 15) player.setYRot(32);
            player.setPos(HILL.getX() + 0.5 + d, HILL.getY() - d / 4, HILL.getZ() + 0.5 + Math.sin(d));
            player.setOnGround(true);
        }
        if (step == 60) {
            require(Boolean.TRUE.equals(rammer.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)),
                    "straight stopped early");
            player.setShiftKeyDown(true);
            rammer.use(level, player, HAND);
            player.setShiftKeyDown(false);
            require(!rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)
                    && method("rammer.RammerItem", "mode", ItemStack.class).invoke(null, rammer).toString().equals("STRAIGHT"),
                    "stop first");
            checkHill();
            require(player.getInventory().countItem(setts) == 128 - DROP.length * 5, "straight paving cost");
            log("straight rammer, 65 cells, six half steps, fixed heading, sneak to stop");
        }
        if (step == 61) {
            player.setShiftKeyDown(true);
            for (int i = 0; i < 4; i++)
                rammer.use(level, player, HAND);
            player.setShiftKeyDown(false);
        }
        if (step == 69) {
            BlockPos base = HILL.east(10).north(2).below(4);
            level.setBlock(base.above(), Blocks.AIR.defaultBlockState(), 2);
            var hit = new BlockHitResult(Vec3.atCenterOf(base), Direction.UP, base, false);
            require(rammer.useOn(new UseOnContext(player, HAND, hit)).consumesAction(), "repair click");
        }
        if (step == 75) {
            checkHill();
            require(!rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)
                    && player.getInventory().countItem(setts) == 128 - DROP.length * 5 - 1, "one repair, one sett");
            log("repaired a missing kerb slab on its original road base");
        }
        observe.invoke(null, player);
    }

    // Five separate strips in the loaded test chunk. Walk each strip with one activation.
    private static final String[] PAVING_MODES = {"Free", "Straight", "Points", "Level", "Curve"};
    private static final int STRIP_TICKS = 80;
    private static final int LAST_STRIP = 590 + PAVING_MODES.length * STRIP_TICKS;

    private BlockPos strip(int mode) { return DIRT.above(45 + 12 * mode); }

    private void obstacles(int tick) throws Exception {
        int mode = tick / STRIP_TICKS, step = tick % STRIP_TICKS;
        BlockPos start = strip(mode);
        var setts = BuiltInRegistries.ITEM.get(id("setts"));
        if (step == 0) {
            for (int x = 0; x <= 12; x++)
                for (int z = -2; z <= 2; z++)
                    level.setBlock(start.offset(x, 0, z), Blocks.DIRT.defaultBlockState(), 2);
            level.setBlock(start.offset(2, 4, 0), Blocks.BIRCH_LEAVES.defaultBlockState()
                    .setValue(net.minecraft.world.level.block.LeavesBlock.PERSISTENT, true), 2);
            level.setBlock(start.offset(3, 1, -2), Blocks.BIRCH_LOG.defaultBlockState(), 2);
            level.setBlock(start.offset(4, 1, 1), Blocks.CHEST.defaultBlockState(), 2);
            level.setBlock(start.east(5), Blocks.COBBLESTONE.defaultBlockState(), 2);
            level.setBlock(start.offset(6, 0, 2), Blocks.AIR.defaultBlockState(), 2);
            for (int z = -2; z <= 2; z++)
                level.setBlock(start.offset(8, 0, z), BuiltInRegistries.BLOCK.get(id("brick_road")).defaultBlockState(),
                        2);
            player.getInventory().clearContent();
            rammer = new ItemStack(BuiltInRegistries.ITEM.get(id("iron_rammer")));
            player.setItemInHand(HAND, rammer);
            player.getInventory().add(new ItemStack(setts, 64));
            stand(player, start);
            player.setYRot(-90);
            player.setShiftKeyDown(true);
            for (int i = 0; i < mode; i++)
                rammer.use(level, player, HAND);
            player.setShiftKeyDown(false);
        }
        if (mode == 2 && (step == 8 || step == 16)) {
            stand(player, step == 8 ? start.east(12) : start);
            rammer.use(level, player, HAND);
        }
        if (step == 24) rammer.use(level, player, HAND);
        if (step >= 24) {
            player.setPos(start.getX() + 0.5 + Math.min(10.75, (step - 24) * 0.25),
                    start.getY() + 1, start.getZ() + 0.5);
            player.setOnGround(true);
        }
        if (step == STRIP_TICKS - 1) {
            checkObstacles(mode);
            boolean active = rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            require(active == (mode != 2), "unexpected end of " + PAVING_MODES[mode]);
            if (active) rammer.use(level, player, HAND);
            require(rammer.getDamageValue() == 56 && player.getInventory().countItem(setts) == 8,
                    PAVING_MODES[mode] + " must only charge for the 56 new blocks");
            log(PAVING_MODES[mode] + " crossed the obstacle strip with one activation");
        }
        observe.invoke(null, player);
    }

    private void checkObstacles(int mode) {
        BlockPos start = strip(mode);
        var road = BuiltInRegistries.BLOCK.get(id("sett_road"));
        var highway = BuiltInRegistries.BLOCK.get(id("brick_road"));
        for (int x = 0; x <= 12; x++)
            for (int z = -2; z <= 2; z++) {
                var expected = x == 8 ? highway
                        : x == 5 && z == 0 ? Blocks.COBBLESTONE
                                : x == 6 && z == 2 ? Blocks.AIR
                                        : x == 3 && z == -2 || x == 4 && z == 1 ? Blocks.DIRT : road;
                BlockPos at = start.offset(x, 0, z);
                require(level.getBlockState(at).is(expected),
                        PAVING_MODES[mode] + " at " + at + " expected " + expected);
            }
        require(level.getBlockState(start.offset(2, 4, 0)).is(Blocks.BIRCH_LEAVES)
                && level.getBlockState(start.offset(3, 1, -2)).is(Blocks.BIRCH_LOG)
                && level.getBlockState(start.offset(4, 1, 1)).is(Blocks.CHEST), "damaged an obstacle");
    }

    // Reproduce adjacent missing blocks with no intact four-sided border.
    // Then remove the kerb, a full row and a scattered group.
    private static final int[][][] PITS = {
            {{4, 0}, {5, 0}, {5, -1}, {6, -1}, {6, -2}},
            {{4, 2}, {4, 1}, {5, 2}, {5, 1}, {6, 2}},
            {{4, -2}, {4, -1}, {4, 0}, {4, 1}, {4, 2}, {5, -2}, {5, -1}, {5, 0}, {5, 1}, {5, 2}},
            {{3, -2}, {4, -1}, {5, 0}, {6, 1}, {7, 2}, {5, 1}, {4, 1}, {7, -1}}};
    private static final int CLICK_TICKS = 4;
    private static final int LAST_PIT = LAST_STRIP + 1
            + Arrays.stream(PITS).mapToInt(p -> p.length + 1).sum() * CLICK_TICKS;

    private static boolean kerb(BlockPos at) {
        return Math.abs(at.getZ() - DIRT.getZ()) == 2;
    }

    private void pits(int step) throws Exception {
        BlockPos start = DIRT.above(105);
        var brick = BuiltInRegistries.BLOCK.get(id("brick_road"));
        var item = BuiltInRegistries.ITEM.get(id("paving_bricks"));
        var edge = (net.minecraft.world.level.block.state.properties.BooleanProperty) brick.getStateDefinition()
                .getProperty("edge");
        int click = step / CLICK_TICKS, pit = 0;
        while (pit < PITS.length && click > PITS[pit].length)
            click -= PITS[pit++].length + 1;
        if (pit < PITS.length && step % CLICK_TICKS == 0) {
            var holes = PITS[pit];
            if (click == 0) {
                for (int x = 0; x <= 10; x++)
                    for (int z = -3; z <= 3; z++) {
                        BlockPos at = start.offset(x, 0, z);
                        level.setBlock(at.below(), Blocks.DIRT.defaultBlockState(), 2);
                        level.setBlock(at, Math.abs(z) == 3 ? Blocks.GRASS_BLOCK.defaultBlockState()
                                : brick.defaultBlockState().setValue(edge, kerb(at)), 2);
                    }
                for (var hole : holes)
                    level.setBlock(start.offset(hole[0], 0, hole[1]), Blocks.AIR.defaultBlockState(), 2);
                player.getInventory().clearContent();
                rammer = new ItemStack(BuiltInRegistries.ITEM.get(id("diamond_rammer")));
                player.setItemInHand(HAND, rammer);
                player.getInventory().add(new ItemStack(item, holes.length + 3));
                player.getInventory().add(new ItemStack(Items.DIRT, holes.length + 3));
                stand(player, start.east(2));
                player.setShiftKeyDown(true);
                while (!method("rammer.RammerItem", "mode", ItemStack.class).invoke(null, rammer).toString().equals("REPAIR"))
                    rammer.use(level, player, HAND);
                player.setShiftKeyDown(false);
            } else {
                BlockPos last = start.offset(holes[click - 1][0], 0, holes[click - 1][1]).below();
                var hit = new BlockHitResult(Vec3.atCenterOf(last), Direction.UP, last, false);
                require(rammer.useOn(new UseOnContext(player, HAND, hit)).consumesAction(), "repair click");
            }
        }
        observe.invoke(null, player);
        if (pit < PITS.length && step % CLICK_TICKS == CLICK_TICKS - 1 && click > 0) {
            var hole = PITS[pit][click - 1];
            BlockPos at = start.offset(hole[0], 0, hole[1]);
            var state = level.getBlockState(at);
            require(state.is(brick) && state.getValue(edge) == kerb(at),
                    "pit " + pit + " click " + click + " at " + at + " left " + state);
            require(!rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE), "repair must end after one block");
            if (click == PITS[pit].length) {
                require(player.getInventory().countItem(item) == 3 && player.getInventory().countItem(Items.DIRT) == 3,
                        "each repair costs one paving and one earth");
                for (int x = 0; x <= 10; x++)
                    for (int z = -3; z <= 3; z++) {
                        BlockPos any = start.offset(x, 0, z);
                        var found = level.getBlockState(any);
                        require(Math.abs(z) == 3 ? found.is(Blocks.GRASS_BLOCK)
                                : found.is(brick) && found.getValue(edge) == kerb(any),
                                "pit " + pit + " changed " + any);
                    }
                log("mended a pit of " + click + " blocks, one click, one paving and one earth each");
            }
        }
    }

    // Flat ground, a highway across it and a hill beyond. The new road once aimed for the hill and passed over the highway.
    private static final int CROSSINGS = 4, CROSSING_TICKS = 50;
    private static final int LAST_CROSSING = LAST_PIT + CROSSINGS * CROSSING_TICKS;

    private void crossing(int tick) throws Exception {
        int kind = tick / CROSSING_TICKS, step = tick % CROSSING_TICKS;
        boolean diagonal = kind % 2 == 1, points = kind >= 2;
        // Both endpoints have fixed heights in Two points mode.
        // Put the hill farther from the highway and lower its peak.
        int west = points ? 5 : 8, east = points ? 7 : 11, top = points ? 1 : 3;
        BlockPos corner = new BlockPos(464, DIRT.getY() + 125, 128), start = corner.offset(1, 0, diagonal ? 1 : 8);
        var brick = BuiltInRegistries.BLOCK.get(id("brick_road"));
        var item = BuiltInRegistries.ITEM.get(id("paving_bricks"));
        if (step == 0) {
            for (int x = 0; x < 16; x++)
                for (int z = 0; z < 16; z++) {
                    int rise = Math.max(0, Math.min(top, x - 11));
                    for (int y = -4; y <= 5; y++)
                        level.setBlock(corner.offset(x, y, z), (y > rise ? Blocks.AIR
                                : x >= west && x <= east && y == 0 ? brick
                                        : y == rise ? Blocks.GRASS_BLOCK : Blocks.DIRT)
                                .defaultBlockState(), 2);
                }
            player.getInventory().clearContent();
            rammer = new ItemStack(BuiltInRegistries.ITEM.get(id("diamond_rammer")));
            player.setItemInHand(HAND, rammer);
            player.getInventory().add(new ItemStack(item, 64));
            player.getInventory().add(new ItemStack(item, 64));
            player.getInventory().add(new ItemStack(Items.DIRT, 64));
            stand(player, start);
            player.setYRot(diagonal ? -45 : -90);
            player.setShiftKeyDown(true);
            while (!method("rammer.RammerItem", "mode", ItemStack.class).invoke(null, rammer).toString()
                    .equals(points ? "POINTS" : "STRAIGHT"))
                rammer.use(level, player, HAND);
            player.setShiftKeyDown(false);
        }
        if (points && (step == 4 || step == 8)) {
            stand(player, step == 4 ? start.offset(13, top, diagonal ? 13 : 0) : start);
            rammer.use(level, player, HAND);
        }
        if (step == 12) rammer.use(level, player, HAND);
        if (step >= 12) {
            double d = Math.min(diagonal && !points ? 8 : 5, (step - 12) * .25);
            player.setPos(start.getX() + .5 + d, start.getY() + 1, start.getZ() + .5 + (diagonal ? d : 0));
            player.setOnGround(true);
        }
        observe.invoke(null, player);
        if (step < CROSSING_TICKS - 1) return;
        if (rammer.has(DataComponents.ENCHANTMENT_GLINT_OVERRIDE)) rammer.use(level, player, HAND);
        String name = (diagonal ? "diagonal " : "square ") + (points ? "Two points" : "Straight") + " crossing";
        int fresh = 0;
        for (int x = 0; x <= east; x++)
            for (int z = 0; z < 16; z++) {
                BlockPos at = corner.offset(x, 0, z);
                boolean road = level.getBlockState(at).is(brick);
                require((road || level.getBlockState(at).is(Blocks.GRASS_BLOCK))
                        && level.getBlockState(at.above()).isAir(),
                        name + " left the level at " + at + " " + level.getBlockState(at) + " "
                                + level.getBlockState(at.above()));
                if (road && x < west) fresh++;
            }
        require(fresh >= 12 && player.getInventory().countItem(Items.DIRT) == 64,
                name + " laid " + fresh + " and banked earth");
        for (int z = 7; z <= 9; z++)
            if (!diagonal || z <= west)
                require(level.getBlockState(corner.offset(west - 1, 0, diagonal ? z - 1 : z)).is(brick),
                        name + " does not reach the highway");
        log(name + ": " + fresh + " blocks met the highway at its own height");
        // Leave the sky open for the crops of the next phase.
        if (kind == CROSSINGS - 1)
            for (int x = 0; x < 16; x++)
                for (int z = 0; z < 16; z++)
                    for (int y = -4; y <= 5; y++)
                        level.setBlock(corner.offset(x, y, z), Blocks.AIR.defaultBlockState(), 2);
    }

    private MapId offer(int x, int z) {
        var trader = EntityType.WANDERING_TRADER.create(level);
        trader.setPos(x, 71, z);
        var offers = new MerchantOffers();
        RoadMaps.trader(trader, offers);
        require(offers.size() == 1, "road map offer");
        var offer = offers.getFirst();
        require(offer.getCostA().is(Items.EMERALD) && offer.getCostA().getCount() == 8, "road map price");
        var emeralds = new ItemStack(Items.EMERALD, 8);
        require(offer.take(emeralds, ItemStack.EMPTY) && emeralds.isEmpty(), "map payment");
        var stack = offer.assemble();
        require(stack.is(Items.FILLED_MAP), "road map item");
        return stack.get(DataComponents.MAP_ID);
    }

    private void startMap() {
        mapStarted = System.nanoTime();
        mapId = offer(465, 128);
        map = level.getMapData(mapId);
        require(map != null && map.locked && map.scale == 3 && map.colors.length == 128 * 128, "map metadata");
        for (byte color : map.colors)
            require(color == 9, "expected parchment before painting");
    }

    private boolean painted() {
        int roads = 0;
        for (byte color : map.colors)
            if (color == 104 || color == 52 || color == 40) roads++;
        if (roads == 0) return false;
        log("map id=" + mapId.id() + " road pixels=" + roads + " paint ms="
                + (System.nanoTime() - mapStarted) / 1_000_000);
        return true;
    }

    private void before(ServerTickEvent.Pre event) {
        started = System.nanoTime();
        loadsBefore = loads.get();
    }

    private void record(String name) {
        int delta = loads.get() - loadsBefore;
        timings.add(name + "," + tick + "," + (System.nanoTime() - started) + "," + delta);
        require(delta == 0, "unexpected chunk load during " + name);
    }

    private void after(ServerTickEvent.Post event) {
        if (done) return;
        var server = event.getServer();
        try {
            ++tick;
            if (tick == 10) start(server.overworld());
            if (tick <= 40) return;
            if (System.getProperty("fourwinds.check.grief") != null) {
                if (grief == null) grief = new Grief(level, player);
                if (grief.tick()) finish(server);
                return;
            }
            int n = tick - 40;
            if (n <= 120) {
                foot(DIRT, false);
                record("idle");
            } else if (n <= 240) {
                int step = n - 120;
                foot(step <= 100 ? ROAD.east(step % 4) : DIRT, step >= 8 && step < 120);
                record("walk");
                if (step == 120) {
                    var adv = server.getAdvancements().get(id("road/wayfarer"));
                    require(adv != null && player.getAdvancements().getOrStartProgress(adv).isDone(), "Wayfarer");
                    log("walking entry=8 grace=20 +15% Wayfarer awarded");
                }
            } else if (n <= 360) {
                mounted(n - 240, false);
                record("mounted");
                if (n == 360) log("horse entry=8 grace=20 rider unboosted");
            } else if ("reload".equals(phase)) {
                if (n <= 400) {
                    // Set only speed to zero, leaving advancements active and the player moving.
                    if (n == 371) setting("ROAD_SPEED", "0");
                    foot(n <= 380 ? ROAD.east(n % 4) : DIRT, n >= 368 && n <= 370);
                    if (n == 400) setting("ROAD_SPEED", "0.15");
                } else if (n <= 440) {
                    mounted(n - 400, true);
                } else if (n <= 533) {
                    mountedRestart(n - 440);
                } else {
                    foot(TRACK, false);
                }
                if (n == 553) {
                    log("speed 0.0 with advancements active removed bonus mid-walk and mid-ride");
                    unfinished = level.getMapData(offer(33191, 7119));
                }
                if (n >= 553) {
                    boolean painting = Thread.getAllStackTraces().entrySet().stream()
                            .anyMatch(entry -> entry.getKey().getName().equals("Four Winds road maps")
                                    && Arrays.stream(entry.getValue())
                                            .anyMatch(f -> f.getClassName().equals(RoadMaps.class.getName())
                                                    && f.getMethodName().equals("paint")));
                    if (painting) {
                        for (byte color : unfinished.colors)
                            require(color == 9, "partly drawn map");
                        log("shutdown during remote map painting");
                        finish(server);
                    }
                    require(n < 753, "remote map painting was not observed");
                }
            } else if (n <= 370) {
                foot(ROAD, n >= 368);
            } else if (n <= 400) {
                if (n == 371) {
                    setting("ROAD_SPEED", "0");
                    setting("ROAD_ADVANCEMENTS", "false");
                }
                foot(n == 371 ? ROAD : DIRT, false);
                record("disabled");
            } else if (n <= 425) {
                if (n == 401) {
                    setting("ROAD_SPEED", "0.15");
                    setting("ROAD_ADVANCEMENTS", "true");
                }
                stand(player, DIRT);
                player.tick();
                if (player.getAttribute(Attributes.MOVEMENT_SPEED).getModifier(BONUS) != null) staleTicks++;
                if (n == 425) log((staleTicks == 0 ? "OK" : "FINDING")
                        + " re-enable after 29 off-road ticks, boosted ticks=" + staleTicks);
            } else if (n <= 485) {
                paving(n - 425);
                record("rammer");
            } else if (n <= 515) {
                foot(TRACK, false);
                record("track");
            } else if (MODES && n <= 590) {
                straight(n - 515);
                record("straight");
            } else if (MODES && n <= LAST_STRIP) {
                obstacles(n - 591);
                record("obstacles");
            } else if (MODES && n <= LAST_PIT) {
                pits(n - LAST_STRIP - 1);
                record("pits");
            } else if (MODES && n <= LAST_CROSSING) {
                crossing(n - LAST_PIT - 1);
                record("crossing");
            } else if (MODES && !unspoiled) {
                if (grief == null) grief = new Grief(level, player);
                unspoiled = grief.tick();
                timings.add("grief," + tick + "," + (System.nanoTime() - started) + "," + (loads.get() - loadsBefore));
                // Reset the tick counter after the variable-length walks so the map timeout starts here.
                tick--;
            } else {
                if (n == (MODES ? LAST_CROSSING + 1 : 516)) startMap();
                record("map");
                if (painted()) {
                    snapshot.setProperty("map", Integer.toString(mapId.id()));
                    try (var out = Files.newOutputStream(SNAPSHOT)) {
                        snapshot.store(out, null);
                    }
                    Files.write(Path.of("map.bin"), map.colors);
                    finish(server);
                }
                require(n < 2800, "map failed to paint");
            }
        } catch (Throwable error) {
            log((error instanceof AssertionError ? "FAIL " : "ERROR ") + phase + " tick=" + tick + " " + error);
            error.printStackTrace();
            done = true;
            server.halt(false);
        }
    }

    private void finish(MinecraftServer server) throws Exception {
        timings.addFirst("phase,tick,event_ns,chunk_loads");
        Files.write(Path.of(phase + "-ticks.csv"), timings);
        log("COMPLETED " + phase);
        done = true;
        server.halt(false);
    }
}
