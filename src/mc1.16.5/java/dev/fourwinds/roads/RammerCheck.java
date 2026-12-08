package dev.fourwinds.roads;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * QA: {@code -Dfourwinds.rammerCheck=true} runs the newer versions' rammer self-check
 * ({@code src/mc1.21.1/java/dev/fourwinds/roads/RammerCheck.java}) on Minecraft 1.16.5: it walks a stand-in player
 * with rammers past the spawn when the server has started, and logs what was laid, how long each block took, whether
 * earth was made or lost, whether a road block ever drops more or other than its ground, whether a claimed stretch was
 * left alone, and whether the operator's switch works; and that every recipe loads with something in each of its
 * slots, and that a paving pack neither makes nor loses paving. {@code -Dfourwinds.rammerCheck.only=items} checks only
 * the recipes and the pack. {@code -Dfourwinds.rammerCheck.exit=true} stops the server afterwards. Every line starts
 * with "Rammer check".
 */
final class RammerCheck {
    static final boolean ENABLED = Boolean.getBoolean("fourwinds.rammerCheck");
    private static final Logger LOG = LogManager.getLogger("Four Winds Roadworks");
    private static final int HALF = 150;
    private static volatile int claimFrom = Integer.MAX_VALUE, claimTo = Integer.MIN_VALUE;
    private static int failures;
    private static long breaks, places;
    private static final RoadLaying<ServerLevel, ServerPlayer, BlockState, Block, ItemStack, Item> LAYING = ToolApi.LAYING;

    private RammerCheck() {}

    /** The stand-in player the check walks with rammers. It has no connection, so it is told nothing. */
    private static final class Walker extends ServerPlayer {
        Walker(ServerLevel level) {
            super(level.getServer(), level, new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]"),
                    new ServerPlayerGameMode(level));
        }

        @Override public void displayClientMessage(Component message, boolean actionBar) {}
    }

    static void run(MinecraftServer server) {
        RoadLaying.hardName = state -> Registry.BLOCK.getKey(((BlockState)state).getBlock()).getPath();
        try {
            check(server);
        } catch (RuntimeException e) {
            failures++;
            LOG.error("Rammer check: failed", e);
        }
        LOG.info("Rammer check: {}", failures == 0 ? "PASSED" : "FAILED " + failures);
        if (Boolean.getBoolean("fourwinds.rammerCheck.exit")) server.halt(false);
    }

    private static void check(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos spawn = level.getSharedSpawnPos();
        ServerPlayer walker = new Walker(level);
        int x0 = spawn.getX() - HALF, x1 = spawn.getX() + HALF, z0 = spawn.getZ();
        ToolLoader.watch(walker, () -> breaks++, () -> places++, pos -> pos.getX() >= claimFrom && pos.getX() <= claimTo);
        recipes(server);
        pack(level, walker, new BlockPos(spawn.getX(), level.getMaxBuildHeight() - 3, spawn.getZ()));
        if ("items".equals(System.getProperty("fourwinds.rammerCheck.only"))) return;

        // 1. A track along a winding line, then a lane along the same line: every track block becomes lane. Earth is
        // neither made nor lost: the soft ground in the area plus the earth in the walker's inventory stays the same.
        preload(level, x0, x1, z0);
        walker.inventory.clearContent();
        for (int i = 0; i < 4; i++) walker.inventory.add(new ItemStack(Items.DIRT, 64));
        double before = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        long laid = RoadLaying.laid, dug = RoadLaying.dug, breaks0 = breaks, places0 = places;
        long nanos = walk(level, walker, RoadGrade.TRACK, x0, x1, z0, true);
        long trackLaid = RoadLaying.laid - laid;
        List<BlockPos> track = scan(level, x0, x1, z0);
        LOG.info("Rammer check: track laid {} columns over {} m; laying took {} ms, {} us a column; dug {}, banked {}, half "
                + "blocks {}, tried again {}; columns left: {} no ground, {} in the way {}, {} too deep or high, {} water, "
                + "{} no earth, {} generated road; found {}", trackLaid, x1 - x0, nanos / 1_000_000,
                trackLaid == 0 ? 0 : nanos / 1000.0 / trackLaid, RoadLaying.dug, RoadLaying.banked, RoadLaying.halves,
                RoadLaying.retried, RoadLaying.noGround, RoadLaying.notSoft, RoadLaying.HARD, RoadLaying.tooFar,
                RoadLaying.wet, RoadLaying.noEarth, RoadLaying.existing, count(level, track));
        expect(trackLaid > 100, "a track of more than 100 columns was laid");
        LOG.info("Rammer check: events for the track: {} break, {} place", breaks - breaks0, places - places0);
        expect(breaks - breaks0 >= RoadLaying.dug - dug, "every block dug was asked with a break event");
        expect(places - places0 >= trackLaid, "every column laid posted a place event");
        expect(edges(level, track) > 0 && edges(level, track) < track.size(), "the track has edges and a middle");
        if (!RoadLaying.EARTHWORKS.get()) expect(RoadLaying.dug == 0 && RoadLaying.banked == 0 && RoadLaying.halves == 0,
                "without earthworks nothing is dug, banked or laid as a half block");
        double after = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth before {} and after {} (world and inventory)", before, after);
        expect(Math.abs(before - after) < 0.01, "no earth made or lost by the track");
        laid = RoadLaying.laid;
        dug = RoadLaying.dug;
        long banked = RoadLaying.banked;
        RoadLaying.HARD.clear();
        nanos = walk(level, walker, RoadGrade.LANE, x0, x1, z0, true);
        LOG.info("Rammer check: lane laid {} columns, {} us a column; dug {}, banked {}; in the way {}", RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, RoadLaying.banked - banked, RoadLaying.HARD);
        double afterLane = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth after the lane {}", afterLane);
        expect(Math.abs(before - afterLane) < 0.01, "no earth made or lost by the lane");
        List<BlockPos> lane = scan(level, x0, x1, z0);
        long tracksLeft = lane.stream().filter(p -> ((LaidRoadBlock)level.getBlockState(p).getBlock()).grade == RoadGrade.TRACK).count();
        LOG.info("Rammer check: lane over the track: {} road blocks, {} still track", lane.size(), tracksLeft);
        expect(lane.size() >= track.size(), "the lane covers at least the track");

        // 2. A road of setts, then a highway over it, on fresh ground: rock is dug, the road is paved.
        int rz = z0 - 60;
        walker.inventory.clearContent();
        for (int i = 0; i < 4; i++) walker.inventory.add(new ItemStack(Items.DIRT, 64));
        laid = RoadLaying.laid;
        dug = RoadLaying.dug;
        nanos = walk(level, walker, RoadGrade.ROAD, x0, x1, rz, true);
        List<BlockPos> road = scan(level, x0, x1, rz);
        LOG.info("Rammer check: road laid {} columns, {} us a column, dug {}; found {}, {} of them edge", RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, count(level, road), edges(level, road));
        expect(RoadLaying.laid - laid > 100, "a road of more than 100 columns was laid");
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.HIGHWAY, x0, x1, rz, true);
        List<BlockPos> highway = scan(level, x0, x1, rz);
        long notHighway = highway.stream().filter(p -> ((LaidRoadBlock)level.getBlockState(p).getBlock()).grade != RoadGrade.HIGHWAY).count();
        LOG.info("Rammer check: highway laid {} columns over the road; {} road blocks, {} not highway", RoadLaying.laid - laid,
                highway.size(), notHighway);
        expect(highway.size() >= road.size(), "the highway covers at least the road");

        // 3. A track with no earth at all, on fresh ground: it lies on the ground where it would need a bank.
        int ez = z0 - 120;
        walker.inventory.clearContent();
        long followed = RoadLaying.followed, noEarth = RoadLaying.noEarth;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, ez, true);
        LOG.info("Rammer check: track without earth laid {} columns, {} short of earth, {} on the ground",
                RoadLaying.laid - laid, RoadLaying.noEarth - noEarth, RoadLaying.followed - followed);
        expect(RoadLaying.followed - followed >= RoadLaying.noEarth - noEarth, "a column short of earth still gets road");

        // 4. No paving: nothing is laid, the walker is told.
        int pz = z0 + 120;
        walker.inventory.clearContent();
        laid = RoadLaying.laid;
        long noPaving = RoadLaying.noPaving;
        walk(level, walker, RoadGrade.TRACK, x0, x1, pz, false);
        LOG.info("Rammer check: track without roadbed laid {} columns, {} short of paving", RoadLaying.laid - laid, RoadLaying.noPaving - noPaving);
        expect(RoadLaying.laid == laid && RoadLaying.noPaving > noPaving, "no road without paving");

        // 4b. Paving only in a pack: the road takes it from there, one for each block, and stops when it runs out.
        walker.inventory.clearContent();
        ItemStack pack = new ItemStack(RoadTools.pack);
        ToolApi.MC.setContents(pack, Paving.Contents.<Item>empty().add(RoadTools.material(RoadGrade.TRACK), 64));
        walker.inventory.add(pack);
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 180, false);   // away from the other lines
        int left = ToolApi.MC.contents(walker.inventory.getItem(0)).total();
        LOG.info("Rammer check: track from a pack of 64 roadbed laid {} columns, {} left in the pack", RoadLaying.laid - laid, left);
        expect(RoadLaying.laid - laid > 0 && RoadLaying.laid - laid + left == 64, "a pack's paving is used one for each block of road");

        // 4c. Flying: at ground level, as a player is left after spectator mode, the road is laid; a block up, none.
        walker.inventory.clearContent();
        walker.abilities.flying = true;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 240, true);
        long low = RoadLaying.laid - laid;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 300, true, 1);
        long high = RoadLaying.laid - laid;
        walker.abilities.flying = false;
        LOG.info("Rammer check: flying at ground level laid {} columns, a block above the ground {}", low, high);
        expect(low > 0 && high == 0, "flying lays road at ground level and none above it");

        // 5. Drops: a road block gives what its ground gives, by hand, with silk touch and in an explosion, also when
        // it is asked after the block is gone; with no ground kept it gives nothing.
        drops(level, new BlockPos(spawn.getX(), level.getMaxBuildHeight() - 3, spawn.getZ()));

        // 6. A real explosion in the middle of the road: no road item and no paving may appear.
        BlockPos middle = findRoad(level, spawn.getX(), z0);
        if (middle != null) {
            AABB box = new AABB(middle).inflate(8);
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.remove());
            level.explode(null, middle.getX() + 0.5, middle.getY() + 1, middle.getZ() + 0.5, 3f, Explosion.BlockInteraction.BREAK);
            Map<String,Integer> items = new TreeMap<>();
            for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, box)) {
                items.merge(Registry.ITEM.getKey(e.getItem().getItem()).toString(), e.getItem().getCount(), Integer::sum);
            }
            LOG.info("Rammer check: explosion at {} dropped {}", middle, items);
            expect(items.keySet().stream().noneMatch(k -> k.startsWith(FourWinds.ID)), "no road item or paving from an explosion");
        }

        // 7. A claim across the way: the stretch inside stays as it was, the road goes on after it.
        int cz = z0 + 60;
        claimFrom = spawn.getX() - 20;
        claimTo = spawn.getX() + 20;
        walker.inventory.clearContent();
        walk(level, walker, RoadGrade.TRACK, x0, x1, cz, true);
        int inside = 0, outside = 0;
        for (BlockPos s : scan(level, x0, x1, cz)) {
            if (s.getX() >= claimFrom && s.getX() <= claimTo) inside++; else outside++;
        }
        claimFrom = Integer.MAX_VALUE;
        claimTo = Integer.MIN_VALUE;
        LOG.info("Rammer check: claim from x {} to {}: {} road blocks inside, {} outside", spawn.getX() - 20, spawn.getX() + 20, inside, outside);
        expect(inside == 0, "nothing is laid inside a claim");
        expect(outside > 100, "the road goes on outside the claim");

        // 8. The operator's switch, and the settings.
        CommandSourceStack source = server.createCommandSourceStack();
        server.getCommands().performCommand(source, "fourwinds rammers off");
        boolean offWorks = !RoadLaying.enabled();
        server.getCommands().performCommand(source, "fourwinds rammers on");
        LOG.info("Rammer check: /fourwinds rammers off stops them: {}, on starts them again: {}", offWorks, RoadLaying.enabled());
        expect(offWorks && RoadLaying.enabled(), "the operator's switch works");
        LOG.info("Rammer check: roads in the world {}, game rule generateFourWindsRoads {}", RoadConfig.ROADS.get(),
                ToolLoader.gameRuleOn(level, RoadTools.GENERATE));

        // 9. Cost of the budget.
        LOG.info("Rammer check: budget {} us a tick at the current tick time of {} ms", LAYING.budgetNanos(server) / 1000,
                server.getAverageTickTime());
    }

    /** Every recipe of ours loads, and each of its slots takes at least one item, in this game's set of mods. */
    private static void recipes(MinecraftServer server) {
        boolean tfc = ToolLoader.modLoaded("tfc");
        List<String> ids = new ArrayList<>(Arrays.asList("roadbed", "setts", "paving_bricks", "paving_pack"));
        for (String rammer : Arrays.asList("wooden_rammer", "stone_rammer", "iron_rammer", "diamond_rammer")) ids.add(tfc ? rammer + "_tfc" : rammer);
        Map<String,String> report = new TreeMap<>();
        for (String id : ids) {
            Optional<? extends Recipe<?>> recipe = server.getRecipeManager().byKey(FourWinds.id(id));
            if (!recipe.isPresent()) { report.put(id, "missing"); expect(false, "recipe " + id + " loads"); continue; }
            List<Integer> slots = new ArrayList<>();
            for (Ingredient ingredient : recipe.get().getIngredients()) {
                if (ingredient.isEmpty()) continue;
                int items = 0;
                for (Item item : Registry.ITEM) if (ingredient.test(new ItemStack(item))) items++;
                slots.add(items);
                expect(items > 0, "every slot of recipe " + id + " takes an item");
            }
            report.put(id, "items for each slot " + slots);
        }
        String other = tfc ? "wooden_rammer" : "wooden_rammer_tfc";
        expect(!server.getRecipeManager().byKey(FourWinds.id(other)).isPresent(), "only one set of rammer recipes loads");
        LOG.info("Rammer check: recipes with{} TerraFirmaCraft: {}", tfc ? "" : "out", report);
    }

    /** A paving pack takes paving and nothing else, gives back what it took, and drops it all when destroyed. */
    private static void pack(ServerLevel level, ServerPlayer walker, BlockPos at) {
        ToolApi mc = ToolApi.MC;
        walker.inventory.clearContent();
        Item roadbed = RoadTools.material(RoadGrade.TRACK);
        ItemStack pack = new ItemStack(RoadTools.pack);
        walker.inventory.setItem(0, pack);
        PackClicks.Slot<ItemStack> packSlot = PavingPack.slot(new Slot(walker.inventory, 0, 0, 0), walker);
        Slot otherSlot = new Slot(walker.inventory, 1, 0, 0);
        PackClicks.Slot<ItemStack> other = PavingPack.slot(otherSlot, walker);
        ItemStack[] cursor = {ItemStack.EMPTY};
        // Ten stacks offered to a pack that holds nine.
        int made = 0, back = 0;
        for (int i = 0; i < 10; i++) {
            cursor[0] = new ItemStack(roadbed, 64);
            made += 64;
            PackClicks.stackOnPack(mc, pack, cursor[0], packSlot, s -> cursor[0] = s, in -> {});
            back += cursor[0].getCount();
        }
        int held = mc.contents(pack).total();
        expect(held == Paving.CAPACITY && held + back == made, "a pack fills to nine stacks and no more");
        // Nothing but plain paving goes in.
        ItemStack dirt = new ItemStack(Items.DIRT, 10), named = new ItemStack(roadbed, 5), another = new ItemStack(RoadTools.pack);
        named.setHoverName(new TextComponent("x"));
        Paving.Contents<Item> before = mc.contents(pack);
        mc.setContents(pack, Paving.Contents.<Item>empty());
        for (ItemStack wrong : Arrays.asList(dirt, named, another)) {
            int count = wrong.getCount();
            PackClicks.stackOnPack(mc, pack, wrong, packSlot, s -> cursor[0] = s, in -> {});
            expect(wrong.getCount() == count && mc.contents(pack).total() == 0, "a pack refuses " + wrong.getHoverName().getString());
        }
        mc.setContents(pack, before);
        // Emptied a stack at a time, onto the cursor and into a slot.
        int out = 0;
        for (int i = 0; i < 20 && mc.contents(pack).total() > 0; i++) {
            cursor[0] = ItemStack.EMPTY;
            if (i % 2 == 0) {
                PackClicks.stackOnPack(mc, pack, ItemStack.EMPTY, packSlot, s -> cursor[0] = s, in -> {});
                out += cursor[0].getCount();
            } else {
                otherSlot.set(ItemStack.EMPTY);
                PackClicks.packOnSlot(mc, pack, other, in -> {});
                out += otherSlot.getItem().getCount();
            }
        }
        expect(out == held && mc.contents(pack).total() == 0, "a pack gives back what it took");
        // Filled from a slot with the pack on the cursor.
        otherSlot.set(new ItemStack(roadbed, 40));
        PackClicks.packOnSlot(mc, pack, other, in -> {});
        expect(otherSlot.getItem().isEmpty() && mc.contents(pack).total() == 40, "a pack takes paving from a slot");
        // Burnt: what it held falls out, and the pack is empty.
        level.getChunkAt(at);
        ItemEntity entity = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, pack.copy());
        AABB box = new AABB(at).inflate(3);
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.remove());
        level.addFreshEntity(entity);
        RammerHooks.itemDestroyed(entity);
        int dropped = 0;
        for (ItemEntity e : level.getEntitiesOfClass(ItemEntity.class, box)) if (e.getItem().getItem() == roadbed) dropped += e.getItem().getCount();
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.remove());
        expect(dropped == 40 && mc.contents(entity.getItem()).total() == 0, "a destroyed pack drops what it held, once");
        LOG.info("Rammer check: pack took {} of {} roadbed offered, gave back {}, a burnt pack dropped {}", held, made, out, dropped);
        walker.inventory.clearContent();
    }

    private static void drops(ServerLevel level, BlockPos at) {
        level.getChunkAt(at);
        ItemStack silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.enchant(Enchantments.SILK_TOUCH, 1);
        LinkedHashSet<Block> grounds = new LinkedHashSet<>();
        for (String tag : Arrays.asList("rammer/soft", "rammer/rock")) {
            for (Block block : ToolApi.blockTag(tag).getValues()) {
                if (ToolApi.MC.workable(block.defaultBlockState(), RoadGrade.HIGHWAY)) grounds.add(block);
            }
        }
        Vec3 origin = Vec3.atCenterOf(at);
        int compared = 0;
        for (RoadGrade grade : RoadGrade.values()) for (LaidRoadBlock block : Arrays.asList(RoadTools.surface(grade), RoadTools.slab(grade))) {
            for (Block ground : grounds) {
                BlockState road = block.defaultBlockState();
                level.setBlock(at, road, 2);
                RoadChunks.put(level, at.getX(), at.getY(), at.getZ(), ground);
                for (ItemStack tool : Arrays.asList(new ItemStack(Items.DIAMOND_PICKAXE), silk)) {
                    for (Float blast : new Float[]{null, 4f}) {
                        Map<String,Integer> got = rolls(level, road, tool, blast, origin);
                        Map<String,Integer> want = rolls(level, ground.defaultBlockState(), tool, blast, origin);
                        String how = (tool.isEnchanted() ? "silk touch" : "by pickaxe") + (blast == null ? "" : ", explosion");
                        if (!got.keySet().equals(want.keySet())) LOG.warn("Rammer check: {} on {} {}: road drops {} but ground drops {}", block, ground, how, got, want);
                        expect(got.keySet().equals(want.keySet()), Registry.BLOCK.getKey(ground) + " " + how + " drops what its ground drops");
                        for (int n : got.values()) expect(n <= 64 * 4, "no runaway drop count");
                        compared++;
                    }
                }
                // A player's break asks for the drops after the block is gone.
                level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
                Map<String,Integer> late = rolls(level, road, ItemStack.EMPTY, null, origin);
                expect(late.keySet().equals(rolls(level, ground.defaultBlockState(), ItemStack.EMPTY, null, origin).keySet()),
                        "drops asked after the break are still the ground's");
                RoadBases.endOfTick();
                expect(rolls(level, road, ItemStack.EMPTY, null, origin).isEmpty(), "a road with no ground kept drops nothing");
            }
            ItemStack pick = block.getCloneItemStack(level, at, block.defaultBlockState());
            expect(pick.getItem() == RoadTools.material(grade), "pick block gives the paving");
            expect(block.asItem() == Items.AIR, "a road block has no item");
        }
        List<String> names = new ArrayList<>();
        for (Block b : grounds) names.add(Registry.BLOCK.getKey(b).toString());
        LOG.info("Rammer check: drops compared {} times for {} grounds: {}", compared, grounds.size(), names);
    }

    private static void preload(ServerLevel level, int x0, int x1, int z0) {
        for (int x = x0 - 48; x <= x1 + 48; x += 16) for (int z = z0 - 64; z <= z0 + 64; z += 16) level.getChunk(x >> 4, z >> 4);
    }

    private static final int Y0 = 30, Y1 = 160;

    // Soft ground and laid road in the area round the line, each one block.
    private static double earthInWorld(ServerLevel level, int x0, int x1, int z0) {
        double n = 0;
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos();
        for (int x = x0 - 8; x <= x1 + 8; x++) for (int z = z0 - 24; z <= z0 + 24; z++) for (int y = Y0; y <= Y1; y++) {
            BlockState s = level.getBlockState(p.set(x, y, z));
            if (s.getBlock() instanceof LaidRoadBlock || ToolApi.MC.workable(s, RoadGrade.LANE)) n++;
        }
        return n;
    }

    // Earth in an inventory, counted in blocks: a flint is the gravel it came from, a clay ball a quarter of a block.
    private static double earthInInventory(ServerPlayer walker) {
        double n = 0;
        for (ItemStack s : walker.inventory.items) {
            if (LAYING.earth(s, RoadGrade.LANE) != null) n += s.getCount();
            else if (s.getItem() == Items.FLINT) n += s.getCount();
            else if (s.getItem() == Items.CLAY_BALL) n += s.getCount() / 4.0;
        }
        return n;
    }

    // Walks the stand-in east along the line z = z0 + 12 sin(x / 25), a quarter of a block a tick, as a player would,
    // keeping the paving topped up. Returns the nanoseconds spent following and laying, without loading chunks.
    private static long walk(ServerLevel level, ServerPlayer walker, RoadGrade grade, int x0, int x1, int z0, boolean paving) {
        return walk(level, walker, grade, x0, x1, z0, paving, 0);
    }

    // The same, with the walker's feet {@code above} blocks over the ground.
    private static long walk(ServerLevel level, ServerPlayer walker, RoadGrade grade, int x0, int x1, int z0, boolean paving,
                             double above) {
        ItemStack stack = new ItemStack(RoadTools.rammer(grade));
        stack.getOrCreateTag().putBoolean("Unbreakable", true);
        RoadLaying<ServerLevel, ServerPlayer, BlockState, Block, ItemStack, Item>.Crew crew = LAYING.crew(walker, grade, stack);
        preload(level, x0, x1, z0);
        walker.yRot = -90;
        long nanos = 0;
        for (double x = x0; x <= x1; x += 0.25) {
            double z = z0 + 12 * Math.sin(x / 25);
            int bx = (int)Math.floor(x), bz = (int)Math.floor(z);
            level.getChunk(bx >> 4, bz >> 4);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            // Above the ground: above every column the walker's feet cover, and above the leaves, as a flying player
            // who brushes the slope beside them or a leaf is held to be on the ground.
            if (above > 0) for (double cx : new double[]{x - 0.3, x + 0.3}) for (double cz : new double[]{z - 0.3, z + 0.3})
                y = Math.max(y, level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int)Math.floor(cx), (int)Math.floor(cz)));
            walker.setPos(x, y + above, z);
            if (paving) topUp(walker, grade);
            long t = System.nanoTime();
            crew.follow(walker);
            while (!crew.queue.isEmpty()) crew.layNext();
            nanos += System.nanoTime() - t;
        }
        long t = System.nanoTime();
        crew.queue.addAll(crew.retry);
        crew.retry.clear();
        while (!crew.queue.isEmpty()) crew.layNext();
        crew.endStretch();
        return nanos + System.nanoTime() - t;
    }

    private static void topUp(ServerPlayer walker, RoadGrade grade) {
        Item material = RoadTools.material(grade);
        if (walker.inventory.countItem(material) < 64) walker.inventory.add(new ItemStack(material, 64));
    }

    // The top road block of every column round the line.
    private static List<BlockPos> scan(ServerLevel level, int x0, int x1, int z0) {
        List<BlockPos> out = new ArrayList<>();
        for (int x = x0 - 4; x <= x1 + 4; x++) {
            for (int z = z0 - 18; z <= z0 + 18; z++) {
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                for (int y = top; y >= top - 3; y--) {
                    BlockPos p = new BlockPos(x, y, z);
                    if (level.getBlockState(p).getBlock() instanceof LaidRoadBlock) { out.add(p); break; }
                }
            }
        }
        return out;
    }

    private static long edges(ServerLevel level, List<BlockPos> road) {
        return road.stream().filter(p -> level.getBlockState(p).getValue(LaidRoadBlock.EDGE)).count();
    }

    private static BlockPos findRoad(ServerLevel level, int x, int z0) {
        for (BlockPos p : scan(level, x - 2, x + 2, z0)) return p;
        return null;
    }

    // The grounds under the road blocks found, by name.
    private static Map<String,Long> count(ServerLevel level, List<BlockPos> road) {
        Map<String,Long> out = new TreeMap<>();
        for (BlockPos p : road) {
            Block ground = RoadChunks.ground(level, p.getX(), p.getY(), p.getZ());
            out.merge(ground == null ? "none" : Registry.BLOCK.getKey(ground).getPath(), 1L, Long::sum);
        }
        return out;
    }

    // The items, and the most of each, that 400 rolls of a block's drops gave: enough that a rare drop, as flint from
    // gravel in an explosion (one in forty), shows on both sides.
    private static Map<String,Integer> rolls(ServerLevel level, BlockState state, ItemStack tool, Float blast, Vec3 origin) {
        Map<String,Integer> out = new TreeMap<>();
        for (int i = 0; i < 400; i++) {
            // The same random for both sides of a comparison: gravel's flint comes on the same rolls.
            LootContext.Builder params = new LootContext.Builder(level).withRandom(new java.util.Random(i))
                    .withParameter(LootContextParams.ORIGIN, origin)
                    .withParameter(LootContextParams.TOOL, tool);
            if (blast != null) params.withParameter(LootContextParams.EXPLOSION_RADIUS, blast);
            for (ItemStack stack : state.getDrops(params)) {
                out.merge(Registry.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Math::max);
            }
        }
        return out;
    }

    private static void expect(boolean ok, String what) {
        if (!ok) {
            failures++;
            LOG.error("Rammer check: NOT TRUE: {}", what);
        }
    }
}
