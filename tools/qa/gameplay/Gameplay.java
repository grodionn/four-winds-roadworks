package dev.fourwinds.qa;

import dev.fourwinds.roads.PlayerSignposts;
import dev.fourwinds.roads.RoadMaps;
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
    private Method observe;
    private int staleTicks;
    private MapItemSavedData unfinished;

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath("fourwindsroadworks", path);
    }

    private static void setting(String field, String value) throws Exception {
        var key = api("RoadConfig").getDeclaredField(field);
        key.setAccessible(true);
        var set = method("RoadConfig", "set", api("RoadConfig$Key"), String.class, boolean.class);
        var status = set.invoke(null, key.get(null), value, false);
        require(status.toString().equals("NOW"), "setting " + field + "=" + value + " returned " + status);
    }

    private void start(ServerLevel world) throws Exception {
        level = world;
        require(world.getSeed() == 38473917L, "seed mismatch");
        var constructor = api("RammerWalker").getDeclaredConstructor(ServerLevel.class);
        constructor.setAccessible(true);
        player = (ServerPlayer) constructor.newInstance(level);
        speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        require(Math.abs(speed - 0.1) < 1e-6, "base speed " + speed);
        level.getChunk(29, 8);
        long[] floors = (long[]) method("RoadPace", "floors", ServerLevel.class, int.class, int.class)
                .invoke(null, level, 29, 8);
        for (int i = 0; i < 4; i++) {
            long x = ROAD.east(i).asLong();
            require(Arrays.stream(floors).anyMatch(f -> f == x), "expected road missing at " + ROAD.east(i));
        }
        require(level.getChunkSource().getChunkNow(5000, -5000) == null, "expected a distant unloaded chunk");
        var tread = method("RoadPace", "tread", ServerLevel.class, int.class, int.class, int.class);
        require(!(boolean) tread.invoke(null, level, 80000, 70, -80000)
                && level.getChunkSource().getChunkNow(5000, -5000) == null, "unloaded road lookup");
        log("generated treads=" + floors.length + " at chunk 29,8");
        if ("reload".equals(phase)) {
            try (var in = Files.newInputStream(SNAPSHOT)) { snapshot.load(in); }
            require(Arrays.toString(floors).equals(snapshot.getProperty("treads")), "saved tread coordinates");
            mapId = new MapId(Integer.parseInt(snapshot.getProperty("map")));
            map = level.getMapData(mapId);
            checkSign();
            require(rotation() == Integer.parseInt(snapshot.getProperty("angle")), "saved sign rotation");
            require(laid() == Integer.parseInt(snapshot.getProperty("laid")), "saved rammer blocks");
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
            sign();
            observe = method("RoadLaying", "observe", ServerPlayer.class);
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
            match = method("WildFruit", "matches", String.class, CompoundTag.class);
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
        Object survey = method("GroundSurvey", "of", ServerLevel.class).invoke(null, level);
        var fresh = api("GroundSurvey").getDeclaredConstructor(ServerLevel.class);
        fresh.setAccessible(true);
        Object reference = fresh.newInstance(level);
        Method wet;
        try {
            wet = method("GroundSurvey", "wet", int.class, int.class);
        } catch (NoSuchMethodException older) {
            // The 0.7.1 release used full estimates even for water tests.
            if (!Boolean.getBoolean("fourwinds.check.baseline")) throw older;
            log("SKIP wet-only probes on pre-optimization baseline");
            return;
        }
        Method height = method("GroundSurvey", "estimate", int.class, int.class);
        var dry = api("Column").getDeclaredField("DRY_ONLY");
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
                        var a = pool.submit(() -> { gate.await(5, TimeUnit.SECONDS); return (boolean) wet.invoke(survey, x, z); });
                        var b = pool.submit(() -> { gate.await(5, TimeUnit.SECONDS); return (int) height.invoke(survey, x, z); });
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
                        && argument(text.getMessage(2, false), "distance").equals("240"), "sign text " + text.getMessage(0,false));
    }

    private void sign() throws Exception {
        var stack = new ItemStack(BuiltInRegistries.ITEM.get(id("signpost")));
        stack.set(DataComponents.CUSTOM_NAME, Component.literal("Riverside 240"));
        player.setItemInHand(HAND, stack);
        stand(player, SIGN.below().west());
        player.setYRot(337.5f); // Turn across the 15 -> 0 boundary and back.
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
        for (byte color : map.colors) require(color == 9, "expected parchment before painting");
    }

    private boolean painted() {
        int roads = 0;
        for (byte color : map.colors) if (color == 104 || color == 52 || color == 40) roads++;
        if (roads == 0) return false;
        log("map id=" + mapId.id() + " road pixels=" + roads + " paint ms=" + (System.nanoTime() - mapStarted) / 1_000_000);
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
                    boolean painting = Thread.getAllStackTraces().entrySet().stream().anyMatch(entry ->
                            entry.getKey().getName().equals("Four Winds road maps")
                            && Arrays.stream(entry.getValue()).anyMatch(f ->
                                    f.getClassName().equals(RoadMaps.class.getName()) && f.getMethodName().equals("paint")));
                    if (painting) {
                        for (byte color : unfinished.colors) require(color == 9, "partly drawn map");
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
            } else {
                if (n == 516) startMap();
                record("map");
                if (painted()) {
                    snapshot.setProperty("map", Integer.toString(mapId.id()));
                    try (var out = Files.newOutputStream(SNAPSHOT)) { snapshot.store(out, null); }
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
