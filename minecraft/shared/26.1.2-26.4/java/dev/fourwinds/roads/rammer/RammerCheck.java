package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.RoadConfig;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.BiomeTags;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.ShapedRecipe;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.storage.loot.LootParams;
import net.minecraft.world.level.storage.loot.parameters.LootContextParams;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Run with {@code -Dfourwinds.rammerCheck=true} on a disposable server world.
 * The full run modifies terrain around spawn and tests drops, claims and the operator switch.
 * Set {@code -Dfourwinds.rammerCheck.only=items} to limit it to recipes and pack transfers.
 * Add {@code -Dfourwinds.rammerCheck.exit=true} to stop after the result.
 */
final class RammerCheck {
    static final boolean ENABLED = Boolean.getBoolean("fourwinds.rammerCheck");
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final int HALF = 150;
    private static volatile int claimFrom = Integer.MAX_VALUE, claimTo = Integer.MIN_VALUE;
    private static int failures;
    private static long breaks, places;

    private RammerCheck() {}

    /**
     * Spawn chunks no longer stay loaded. Force a five-by-five area and wait for entities before checking
     * drops. Use {@code -Dfourwinds.rammerCheck.at=x,z} to repeat a run at fixed coordinates.
     */
    static void run(MinecraftServer server) {
        ServerLevel level = server.overworld();
        BlockPos spawn = level.getRespawnData().globalPos().pos(), origin;
        String at = System.getProperty("fourwinds.rammerCheck.at");
        if (at != null && at.matches("-?\\d+,-?\\d+")) {
            String[] xz = at.split(",");
            origin = new BlockPos(Integer.parseInt(xz[0]), spawn.getY(), Integer.parseInt(xz[1]));
        } else {
            origin = origin(level, spawn);
        }
        int cx = origin.getX() >> 4, cz = origin.getZ() >> 4;
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                level.setChunkForced(cx + dx, cz + dz, true);
        await(server, level, origin, server.getTickCount());
    }

    private static void await(MinecraftServer server, ServerLevel level, BlockPos origin, int start) {
        int cx = origin.getX() >> 4, cz = origin.getZ() >> 4;
        boolean ready = true;
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++) {
                ready &= level.areEntitiesActuallyLoadedAndTicking(new ChunkPos(cx + dx, cz + dz));
            }
        if (!ready && server.getTickCount() - start < 1200) {
            // Poll on a delay. Immediately resubmitting
            // to the server can starve the chunk tasks we're waiting for.
            java.util.concurrent.CompletableFuture
                    .delayedExecutor(50, java.util.concurrent.TimeUnit.MILLISECONDS, server)
                    .execute(() -> await(server, level, origin, start));
            return;
        }
        LOG.info("Rammer check: walking round {} (spawn {}), chunks there ready: {}", origin.toShortString(),
                level.getRespawnData().globalPos().pos().toShortString(), ready);
        try {
            check(server, origin);
        } catch (RuntimeException e) {
            failures++;
            LOG.error("Rammer check: failed", e);
        }
        LOG.info("Rammer check: {}", failures == 0 ? "PASSED" : "FAILED " + failures);
        for (int dx = -2; dx <= 2; dx++)
            for (int dz = -2; dz <= 2; dz++)
                level.setChunkForced(cx + dx, cz + dz, false);
        if (Boolean.getBoolean("fourwinds.rammerCheck.exit")) server.halt(false);
    }

    /**
     * Look for open ground in 512-block rings around spawn. Coastal or wooded starts make the walks unreliable.
     */
    private static BlockPos origin(ServerLevel level, BlockPos spawn) {
        BlockPos best = spawn;
        int bestScore = Integer.MAX_VALUE;
        for (int ring = 0; ring <= 6 && bestScore > 0; ring++) {
            for (int i = -ring; i <= ring && bestScore > 0; i++)
                for (int j = -ring; j <= ring && bestScore > 0; j++) {
                    if (Math.max(Math.abs(i), Math.abs(j)) != ring) continue;
                    int x = spawn.getX() + 512 * i, z = spawn.getZ() + 512 * j, score = 0;
                    for (int sx = x - HALF - 32; sx <= x + HALF + 32; sx += 16)
                        for (int sz = z - 330; sz <= z + 150; sz += 16) {
                            var biome = RoadGame.biome(level.getChunkSource(), sx >> 2, 16, sz >> 2);
                            if (biome.is(BiomeTags.IS_OCEAN) || biome.is(BiomeTags.IS_RIVER)
                                    || biome.is(BiomeTags.IS_BEACH)
                                    || biome.is(BiomeTags.IS_FOREST) || biome.is(BiomeTags.IS_JUNGLE)
                                    || biome.is(BiomeTags.IS_TAIGA)
                                    || biome.is(BiomeTags.IS_MOUNTAIN) || biome.is(BiomeTags.IS_BADLANDS)
                                    || biome.is(Biomes.SWAMP)
                                    || biome.is(Biomes.MANGROVE_SWAMP))
                                score++;
                        }
                    if (score < bestScore) {
                        bestScore = score;
                        best = new BlockPos(x, spawn.getY(), z);
                    }
                }
        }
        return best;
    }

    private static void check(MinecraftServer server, BlockPos spawn) {
        ServerLevel level = server.overworld();
        ServerPlayer walker = new RammerWalker(level);
        int x0 = spawn.getX() - HALF, x1 = spawn.getX() + HALF, z0 = spawn.getZ();
        ToolLoader.watch(walker, () -> breaks++, () -> places++,
                pos -> pos.getX() >= claimFrom && pos.getX() <= claimTo);
        recipes(server);
        pack(level, walker, new BlockPos(spawn.getX(), RoadGame.maxY(level) - 3, spawn.getZ()));
        if ("items".equals(System.getProperty("fourwinds.rammerCheck.only"))) return;

        // Upgrade a winding track in place. Count earth in both the walker inventory and the world so digging
        // can't create or destroy blocks unnoticed.
        preload(level, x0, x1, z0);
        walker.getInventory().clearContent();
        for (int i = 0; i < 4; i++)
            walker.getInventory().add(new ItemStack(Items.DIRT, 64));
        double before = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        long laid = RoadLaying.laid, dug = RoadLaying.dug, breaks0 = breaks, places0 = places;
        long nanos = walk(level, walker, RoadGrade.TRACK, x0, x1, z0, true);
        long trackLaid = RoadLaying.laid - laid;
        var track = scan(level, x0, x1, z0);
        LOG.info(
                "Rammer check: track laid {} columns over {} m; laying took {} ms, {} us a column; dug {}, banked {}, half "
                        + "blocks {}, tried again {}; columns left: {} no ground, {} in the way {}, {} too deep or high, {} water, "
                        + "{} no earth, {} generated road; found {}",
                trackLaid, x1 - x0, nanos / 1_000_000,
                trackLaid == 0 ? 0 : nanos / 1000.0 / trackLaid, RoadLaying.dug, RoadLaying.banked, RoadLaying.halves,
                RoadLaying.retried, RoadLaying.noGround, RoadLaying.notSoft, RoadLaying.HARD, RoadLaying.tooFar,
                RoadLaying.wet, RoadLaying.noEarth, RoadLaying.existing, count(level, track));
        expect(trackLaid > 100, "a track of more than 100 columns was laid");
        LOG.info("Rammer check: events for the track: {} break, {} place", breaks - breaks0, places - places0);
        expect(breaks - breaks0 >= RoadLaying.dug - dug, "every block dug was asked with a break event");
        expect(places - places0 >= trackLaid, "every column laid posted a place event");
        expect(edges(level, track) > 0 && edges(level, track) < track.size(), "the track has edges and a middle");
        if (!RoadLaying.EARTHWORKS.get())
            expect(RoadLaying.dug == 0 && RoadLaying.banked == 0 && RoadLaying.halves == 0,
                    "without earthworks nothing is dug, banked or laid as a half block");
        double after = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth before {} and after {} (world and inventory)", before, after);
        expect(Math.abs(before - after) < 0.01, "no earth made or lost by the track");
        laid = RoadLaying.laid;
        dug = RoadLaying.dug;
        long banked = RoadLaying.banked;
        RoadLaying.HARD.clear();
        nanos = walk(level, walker, RoadGrade.LANE, x0, x1, z0, true);
        LOG.info("Rammer check: lane laid {} columns, {} us a column; dug {}, banked {}; in the way {}",
                RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, RoadLaying.banked - banked,
                RoadLaying.HARD);
        double afterLane = earthInWorld(level, x0, x1, z0) + earthInInventory(walker);
        LOG.info("Rammer check: earth after the lane {}", afterLane);
        expect(Math.abs(before - afterLane) < 0.01, "no earth made or lost by the lane");
        var lane = scan(level, x0, x1, z0);
        long tracksLeft = lane.stream()
                .filter(p -> ((LaidRoadBlock) level.getBlockState(p).getBlock()).grade == RoadGrade.TRACK).count();
        LOG.info("Rammer check: lane over the track: {} road blocks, {} still track", lane.size(), tracksLeft);
        expect(lane.size() >= track.size(), "the lane covers at least the track");

        // Build the highway on top of setts to exercise a second upgrade path.
        int rz = z0 - 60;
        walker.getInventory().clearContent();
        for (int i = 0; i < 4; i++)
            walker.getInventory().add(new ItemStack(Items.DIRT, 64));
        laid = RoadLaying.laid;
        dug = RoadLaying.dug;
        nanos = walk(level, walker, RoadGrade.ROAD, x0, x1, rz, true);
        var road = scan(level, x0, x1, rz);
        LOG.info("Rammer check: road laid {} columns, {} us a column, dug {}; found {}, {} of them edge",
                RoadLaying.laid - laid,
                nanos / 1000.0 / Math.max(1, RoadLaying.laid - laid), RoadLaying.dug - dug, count(level, road),
                edges(level, road));
        expect(RoadLaying.laid - laid > 100, "a road of more than 100 columns was laid");
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.HIGHWAY, x0, x1, rz, true);
        var highway = scan(level, x0, x1, rz);
        long notHighway = highway.stream()
                .filter(p -> ((LaidRoadBlock) level.getBlockState(p).getBlock()).grade != RoadGrade.HIGHWAY).count();
        LOG.info("Rammer check: highway laid {} columns over the road; {} road blocks, {} not highway",
                RoadLaying.laid - laid,
                highway.size(), notHighway);
        expect(highway.size() >= road.size(), "the highway covers at least the road");

        // With no spare earth, the track should follow the terrain where it would need an embankment.
        int ez = z0 - 120;
        walker.getInventory().clearContent();
        long followed = RoadLaying.followed, noEarth = RoadLaying.noEarth;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, ez, true);
        LOG.info("Rammer check: track without earth laid {} columns, {} short of earth, {} on the ground",
                RoadLaying.laid - laid, RoadLaying.noEarth - noEarth, RoadLaying.followed - followed);
        expect(RoadLaying.followed - followed >= RoadLaying.noEarth - noEarth,
                "a column short of earth still gets road");

        // No paving should leave the ground untouched.
        int pz = z0 + 120;
        walker.getInventory().clearContent();
        laid = RoadLaying.laid;
        long noPaving = RoadLaying.noPaving;
        walk(level, walker, RoadGrade.TRACK, x0, x1, pz, false);
        LOG.info("Rammer check: track without roadbed laid {} columns, {} short of paving", RoadLaying.laid - laid,
                RoadLaying.noPaving - noPaving);
        expect(RoadLaying.laid == laid && RoadLaying.noPaving > noPaving, "no road without paving");

        // Supply all paving from the pack. The rammer should stop exactly when the pack runs out.
        walker.getInventory().clearContent();
        ItemStack pack = new ItemStack(RoadTools.pack);
        ToolApi.setContents(pack, Paving.Contents.EMPTY.add(RoadTools.material(RoadGrade.TRACK), 64));
        walker.getInventory().add(pack);
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 180, false);
        int left = Paving.contents(walker.getInventory().getItem(0)).total();
        LOG.info("Rammer check: track from a pack of 64 roadbed laid {} columns, {} left in the pack",
                RoadLaying.laid - laid, left);
        expect(RoadLaying.laid - laid > 0 && RoadLaying.laid - laid + left == 64,
                "a pack's paving is used one for each block of road");

        // Spectator mode can leave a player flying at ground level. Check both contact and a one-block gap.
        walker.getInventory().clearContent();
        walker.getAbilities().flying = true;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 240, true);
        long low = RoadLaying.laid - laid;
        laid = RoadLaying.laid;
        walk(level, walker, RoadGrade.TRACK, x0, x1, z0 - 300, true, 1);
        long high = RoadLaying.laid - laid;
        walker.getAbilities().flying = false;
        LOG.info("Rammer check: flying at ground level laid {} columns, a block above the ground {}", low, high);
        expect(low > 0 && high == 0, "flying lays road at ground level and none above it");

        // Compare against the original ground, including Silk Touch, explosions and delayed drop queries.
        drops(level, new BlockPos(spawn.getX(), RoadGame.maxY(level) - 3, spawn.getZ()));

        // Trigger an actual explosion as well as querying the loot table.
        BlockPos middle = findRoad(level, spawn.getX(), z0);
        if (middle != null) {
            var box = new AABB(middle).inflate(8);
            level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.discard());
            level.explode(null, middle.getX() + 0.5, middle.getY() + 1, middle.getZ() + 0.5, 3f,
                    Level.ExplosionInteraction.TNT);
            var items = new TreeMap<String, Integer>();
            for (var e : level.getEntitiesOfClass(ItemEntity.class, box)) {
                items.merge(BuiltInRegistries.ITEM.getKey(e.getItem().getItem()).toString(), e.getItem().getCount(),
                        Integer::sum);
            }
            LOG.info("Rammer check: explosion at {} dropped {}", middle, items);
            expect(items.keySet().stream().noneMatch(k -> k.startsWith(FourWinds.ID)),
                    "no road item or paving from an explosion");
        }

        // Leave the claimed strip intact and resume paving beyond it.
        int cz = z0 + 60;
        claimFrom = spawn.getX() - 20;
        claimTo = spawn.getX() + 20;
        walker.getInventory().clearContent();
        walk(level, walker, RoadGrade.TRACK, x0, x1, cz, true);
        int inside = 0, outside = 0;
        for (var s : scan(level, x0, x1, cz)) {
            if (s.getX() >= claimFrom && s.getX() <= claimTo)
                inside++;
            else
                outside++;
        }
        claimFrom = Integer.MAX_VALUE;
        claimTo = Integer.MIN_VALUE;
        LOG.info("Rammer check: claim from x {} to {}: {} road blocks inside, {} outside", spawn.getX() - 20,
                spawn.getX() + 20, inside, outside);
        expect(inside == 0, "nothing is laid inside a claim");
        expect(outside > 100, "the road goes on outside the claim");

        var source = server.createCommandSourceStack();
        server.getCommands().performPrefixedCommand(source, "fourwinds rammers off");
        boolean offWorks = !RoadLaying.enabled();
        server.getCommands().performPrefixedCommand(source, "fourwinds rammers on");
        LOG.info("Rammer check: /fourwinds rammers off stops them: {}, on starts them again: {}", offWorks,
                RoadLaying.enabled());
        expect(offWorks && RoadLaying.enabled(), "the operator's switch works");
        LOG.info("Rammer check: roads in the world {}, game rule generateFourWindsRoads {}", RoadConfig.ROADS.get(),
                ToolLoader.gameRuleOn(level, RoadTools.GENERATE));

        LOG.info("Rammer check: budget {} us a tick at the current tick time of {} ms",
                RoadLaying.budgetNanos(server) / 1000,
                server.getAverageTickTimeNanos() / 1_000_000.0);
    }

    private static void recipes(MinecraftServer server) {
        boolean tfc = ToolLoader.modLoaded("tfc");
        var ids = new ArrayList<>(List.of("roadbed", "setts", "paving_bricks", "paving_pack"));
        for (String rammer : List.of("wooden_rammer", "stone_rammer", "iron_rammer", "diamond_rammer"))
            ids.add(tfc ? rammer + "_tfc" : rammer);
        var report = new TreeMap<String, String>();
        for (String id : ids) {
            var recipe = server.getRecipeManager().byKey(recipeKey(id));
            if (recipe.isEmpty()) {
                report.put(id, "missing");
                expect(false, "recipe " + id + " loads");
                continue;
            }
            var slots = new ArrayList<Integer>();
            for (Ingredient ingredient : ingredients(recipe.get().value(), id)) {
                int items = (int) ingredient.items().count();
                slots.add(items);
                expect(items > 0, "every slot of recipe " + id + " takes an item");
            }
            report.put(id, "items for each slot " + slots);
        }
        String other = tfc ? "wooden_rammer" : "wooden_rammer_tfc";
        expect(server.getRecipeManager().byKey(recipeKey(other)).isEmpty(), "only one set of rammer recipes loads");
        LOG.info("Rammer check: recipes with{} TerraFirmaCraft: {}", tfc ? "" : "out", report);
    }

    private static ResourceKey<Recipe<?>> recipeKey(String id) {
        return ResourceKey.create(Registries.RECIPE, FourWinds.id(id));
    }

    // Since 1.21.2 an unplaceable recipe can report no slots. Treat that as a missing ingredient so an empty
    // tag can't pass unnoticed.
    private static List<Ingredient> ingredients(Recipe<?> recipe, String id) {
        if (recipe instanceof ShapedRecipe shaped)
            return shaped.getIngredients().stream().flatMap(java.util.Optional::stream).toList();
        var placement = recipe.placementInfo();
        expect(!placement.isImpossibleToPlace(), "every slot of recipe " + id + " takes an item");
        return placement.ingredients();
    }

    private static void pack(ServerLevel level, ServerPlayer walker, BlockPos at) {
        var inventory = walker.getInventory();
        inventory.clearContent();
        var roadbed = RoadTools.material(RoadGrade.TRACK);
        ItemStack pack = new ItemStack(RoadTools.pack);
        inventory.setItem(0, pack);
        Slot packSlot = ToolVersion.slot(inventory, 0);
        Slot other = ToolVersion.slot(inventory, 1);
        ItemStack[] cursor = {ItemStack.EMPTY};
        SlotAccess hand = new SlotAccess() {
            @Override
            public ItemStack get() { return cursor[0]; }

            @Override
            public boolean set(ItemStack stack) {
                cursor[0] = stack;
                return true;
            }
        };
        // Ten stacks offered to a pack that holds nine.
        int made = 0, back = 0;
        for (int i = 0; i < 10; i++) {
            cursor[0] = new ItemStack(roadbed, 64);
            made += 64;
            pack.overrideOtherStackedOnMe(cursor[0], packSlot, ClickAction.SECONDARY, walker, hand);
            back += cursor[0].getCount();
        }
        int held = Paving.contents(pack).total();
        expect(held == Paving.CAPACITY && held + back == made, "a pack fills to nine stacks and no more");
        ItemStack dirt = new ItemStack(Items.DIRT, 10), named = new ItemStack(roadbed, 5),
                another = new ItemStack(RoadTools.pack);
        named.set(DataComponents.CUSTOM_NAME, Component.literal("x"));
        Paving.Contents before = Paving.contents(pack);
        ToolApi.setContents(pack, Paving.Contents.EMPTY);
        for (ItemStack wrong : List.of(dirt, named, another)) {
            int count = wrong.getCount();
            pack.overrideOtherStackedOnMe(wrong, packSlot, ClickAction.SECONDARY, walker, hand);
            expect(wrong.getCount() == count && Paving.contents(pack).total() == 0,
                    "a pack refuses " + wrong.getHoverName().getString());
        }
        ToolApi.setContents(pack, before);
        // Test withdrawals to both the cursor and a slot.
        int out = 0;
        for (int i = 0; i < 20 && Paving.contents(pack).total() > 0; i++) {
            cursor[0] = ItemStack.EMPTY;
            if (i % 2 == 0) {
                pack.overrideOtherStackedOnMe(ItemStack.EMPTY, packSlot, ClickAction.SECONDARY, walker, hand);
                out += cursor[0].getCount();
            } else {
                other.set(ItemStack.EMPTY);
                pack.overrideStackedOnOther(other, ClickAction.SECONDARY, walker);
                out += other.getItem().getCount();
            }
        }
        expect(out == held && Paving.contents(pack).total() == 0, "a pack gives back what it took");
        other.set(new ItemStack(roadbed, 40));
        pack.overrideStackedOnOther(other, ClickAction.SECONDARY, walker);
        expect(other.getItem().isEmpty() && Paving.contents(pack).total() == 40, "a pack takes paving from a slot");
        // Burning the pack must release its contents exactly once.
        var entity = new ItemEntity(level, at.getX() + 0.5, at.getY(), at.getZ() + 0.5, pack.copy());
        var box = new AABB(at).inflate(3);
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.discard());
        level.addFreshEntity(entity);
        entity.getItem().getItem().onDestroyed(entity);
        int dropped = 0;
        for (var e : level.getEntitiesOfClass(ItemEntity.class, box))
            if (e.getItem().is(roadbed)) dropped += e.getItem().getCount();
        level.getEntitiesOfClass(ItemEntity.class, box).forEach(e -> e.discard());
        expect(dropped == 40 && Paving.contents(entity.getItem()).total() == 0,
                "a destroyed pack drops what it held, once");
        // Load a 1.20.1 pack after migration to custom data, with one of its item mods removed.
        var old = new ItemStack(RoadTools.pack);
        var list = new net.minecraft.nbt.ListTag();
        for (String[] e : new String[][]{{"fourwindsroadworks:roadbed", "30"}, {"gonemod:gravel", "12"}}) {
            var entry = new net.minecraft.nbt.CompoundTag();
            entry.putString("id", e[0]);
            entry.putInt("count", Integer.parseInt(e[1]));
            list.add(entry);
        }
        var tag = new net.minecraft.nbt.CompoundTag();
        tag.put(FourWinds.ID + ":paving_pack", list);
        old.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
        int fromOld = Paving.contents(old).total();
        Paving.removeOne(old);
        expect(fromOld == 30 && Paving.contents(old).total() == 0 && !old.has(DataComponents.CUSTOM_DATA),
                "a pack from 1.20.1 keeps its paving, drops a removed mod's, and moves to the new form");
        LOG.info("Rammer check: pack took {} of {} roadbed offered, gave back {}, a burnt pack dropped {}", held, made,
                out, dropped);
        inventory.clearContent();
    }

    private static void drops(ServerLevel level, BlockPos at) {
        level.getChunkAt(at);
        var silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.enchant(level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(Enchantments.SILK_TOUCH),
                1);
        var grounds = new LinkedHashSet<Block>();
        for (var tag : List.of(RoadGround.SOFT, RoadGround.ROCK)) {
            for (var holder : BuiltInRegistries.BLOCK.getTagOrEmpty(tag)) {
                if (RoadGround.workable(holder.value().defaultBlockState(), RoadGrade.HIGHWAY))
                    grounds.add(holder.value());
            }
        }
        var origin = Vec3.atCenterOf(at);
        int compared = 0;
        for (var grade : RoadGrade.values())
            for (LaidRoadBlock block : List.of(RoadTools.surface(grade), RoadTools.slab(grade))) {
                for (Block ground : grounds) {
                    BlockState road = block.defaultBlockState();
                    level.setBlock(at, road, Block.UPDATE_CLIENTS);
                    RoadBases.put(level, at, ground);
                    for (var tool : List.of(new ItemStack(Items.DIAMOND_PICKAXE), silk)) {
                        for (Float blast : new Float[]{null, 4f}) {
                            var got = rolls(level, road, tool, blast, origin);
                            var want = rolls(level, ground.defaultBlockState(), tool, blast, origin);
                            String how = (tool.getEnchantments().isEmpty() ? "by pickaxe" : "silk touch")
                                    + (blast == null ? "" : ", explosion");
                            if (!got.keySet().equals(want.keySet()))
                                LOG.warn("Rammer check: {} on {} {}: road drops {} but ground drops {}", block, ground,
                                        how, got, want);
                            expect(got.keySet().equals(want.keySet()), BuiltInRegistries.BLOCK.getKey(ground) + " "
                                    + how + " drops what its ground drops");
                            for (var e : got.entrySet())
                                expect(e.getValue() <= 64 * 4, "no runaway drop count");
                            compared++;
                        }
                    }
                    // Player mining requests drops after the block has already been removed.
                    level.setBlock(at, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
                    var late = rolls(level, road, ItemStack.EMPTY, null, origin);
                    expect(late.keySet()
                            .equals(rolls(level, ground.defaultBlockState(), ItemStack.EMPTY, null, origin).keySet()),
                            "drops asked after the break are still the ground's");
                    RoadBases.endOfTick();
                    expect(rolls(level, road, ItemStack.EMPTY, null, origin).isEmpty(),
                            "a road with no ground kept drops nothing");
                }
                var pick = block.getCloneItemStack(level, at, block.defaultBlockState(), false);
                expect(pick.getItem() == RoadTools.material(grade), "pick block gives the paving");
                expect(block.asItem() == Items.AIR, "a road block has no item");
            }
        LOG.info("Rammer check: drops compared {} times for {} grounds: {}", compared, grounds.size(),
                grounds.stream().map(b -> BuiltInRegistries.BLOCK.getKey(b).toString()).toList());
    }

    private static void preload(ServerLevel level, int x0, int x1, int z0) {
        for (int x = x0 - 48; x <= x1 + 48; x += 16)
            for (int z = z0 - 64; z <= z0 + 64; z += 16)
                level.getChunk(x >> 4, z >> 4);
    }

    private static final int Y0 = 30, Y1 = 160;

    private static double earthInWorld(ServerLevel level, int x0, int x1, int z0) {
        double n = 0;
        var p = new BlockPos.MutableBlockPos();
        for (int x = x0 - 8; x <= x1 + 8; x++)
            for (int z = z0 - 24; z <= z0 + 24; z++)
                for (int y = Y0; y <= Y1; y++) {
                    BlockState s = level.getBlockState(p.set(x, y, z));
                    if (s.getBlock() instanceof LaidRoadBlock || RoadGround.workable(s, RoadGrade.LANE)) n++;
                }
        return n;
    }

    // Count flint as one gravel block and each clay ball as a quarter block.
    private static double earthInInventory(ServerPlayer walker) {
        double n = 0;
        for (var s : walker.getInventory().getNonEquipmentItems()) {
            if (RoadLaying.earth(s, RoadGrade.LANE) != null)
                n += s.getCount();
            else if (s.is(Items.FLINT))
                n += s.getCount();
            else if (s.is(Items.CLAY_BALL)) n += s.getCount() / 4.0;
        }
        return n;
    }

    // Walk a sine curve at a quarter block per tick. Exclude chunk loading from the recorded time.
    private static long walk(ServerLevel level, ServerPlayer walker, RoadGrade grade, int x0, int x1, int z0,
            boolean paving) {
        return walk(level, walker, grade, x0, x1, z0, paving, 0);
    }

    private static long walk(ServerLevel level, ServerPlayer walker, RoadGrade grade, int x0, int x1, int z0,
            boolean paving,
            double above) {
        var stack = new ItemStack(RoadTools.rammer(grade));
        stack.set(DataComponents.UNBREAKABLE, Unit.INSTANCE);
        var crew = new RoadLaying.Crew(walker, grade);
        crew.stack = stack;
        preload(level, x0, x1, z0);
        walker.setYRot(-90);
        long nanos = 0;
        for (double x = x0; x <= x1; x += 0.25) {
            double z = z0 + 12 * Math.sin(x / 25);
            int bx = (int) Math.floor(x), bz = (int) Math.floor(z);
            level.getChunk(bx >> 4, bz >> 4);
            int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
            // Clear the entire width of the player, including leaves.
            // Brushing a slope would make this a grounded walk.
            if (above > 0)
                for (double cx : new double[]{x - 0.3, x + 0.3})
                    for (double cz : new double[]{z - 0.3, z + 0.3})
                        y = Math.max(y, level.getHeight(Heightmap.Types.MOTION_BLOCKING, (int) Math.floor(cx),
                                (int) Math.floor(cz)));
            walker.setPos(x, y + above, z);
            if (paving) topUp(walker, grade);
            long t = System.nanoTime();
            crew.follow(walker);
            while (!crew.queue.isEmpty())
                crew.layNext();
            nanos += System.nanoTime() - t;
        }
        long t = System.nanoTime();
        crew.queue.addAll(crew.retry);
        crew.retry.clear();
        while (!crew.queue.isEmpty())
            crew.layNext();
        crew.endStretch();
        return nanos + System.nanoTime() - t;
    }

    private static void topUp(ServerPlayer walker, RoadGrade grade) {
        var material = RoadTools.material(grade);
        if (walker.getInventory().countItem(material) < 64) walker.getInventory().add(new ItemStack(material, 64));
    }

    private static List<BlockPos> scan(ServerLevel level, int x0, int x1, int z0) {
        var out = new ArrayList<BlockPos>();
        for (int x = x0 - 4; x <= x1 + 4; x++) {
            for (int z = z0 - 18; z <= z0 + 18; z++) {
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z);
                for (int y = top; y >= top - 3; y--) {
                    var p = new BlockPos(x, y, z);
                    if (level.getBlockState(p).getBlock() instanceof LaidRoadBlock) {
                        out.add(p);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static long edges(ServerLevel level, List<BlockPos> road) {
        return road.stream().filter(p -> level.getBlockState(p).getValue(LaidRoadBlock.EDGE)).count();
    }

    private static BlockPos findRoad(ServerLevel level, int x, int z0) {
        for (var p : scan(level, x - 2, x + 2, z0))
            return p;
        return null;
    }

    private static Map<String, Long> count(ServerLevel level, List<BlockPos> road) {
        var out = new TreeMap<String, Long>();
        for (var p : road) {
            Block ground = RoadBases.ground(level, p);
            out.merge(ground == null ? "none" : BuiltInRegistries.BLOCK.getKey(ground).getPath(), 1L, Long::sum);
        }
        return out;
    }

    private static Map<String, Integer> rolls(ServerLevel level, BlockState state, ItemStack tool, Float blast,
            Vec3 origin) {
        var out = new TreeMap<String, Integer>();
        for (int i = 0; i < 100; i++) {
            var params = new LootParams.Builder(level)
                    .withParameter(LootContextParams.ORIGIN, origin)
                    .withParameter(LootContextParams.TOOL, tool);
            if (blast != null) params.withParameter(LootContextParams.EXPLOSION_RADIUS, blast);
            for (var stack : state.getDrops(params)) {
                out.merge(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount(), Math::max);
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
