package dev.fourwinds.roads;

import com.mojang.authlib.GameProfile;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.entity.ItemEntity;
import net.minecraft.entity.damage.DamageSource;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.inventory.SimpleInventory;
import net.minecraft.inventory.slot.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.recipe.Ingredient;
import net.minecraft.recipe.RecipeDispatcher;
import net.minecraft.recipe.RecipeType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerInteractionManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;

/** The rammer self-check ({@link ClassicCheck}) on Legacy Fabric 1.12.2. */
final class FabricRammerCheck extends ClassicCheck<ServerWorld, ServerPlayerEntity, BlockState, BlockState, ItemStack, Item> {
    private final MinecraftServer server;

    FabricRammerCheck(MinecraftServer server) {
        super(FabricToolApi.MC, FabricToolApi.LAYING);
        this.server = server;
    }

    @Override ServerWorld overworld() { return server.getWorld(0); }

    @Override int[] spawn() {
        BlockPos spawn = overworld().getSpawnPos();
        return new int[]{spawn.getX(), spawn.getZ()};
    }

    @Override int top(ServerWorld world) { return world.getMaxBuildHeight(); }

    /** A stand-in player. It has no connection, so it is told nothing. */
    private static ServerPlayerEntity player(ServerWorld world, String id, String name) {
        return new ServerPlayerEntity(world.getServer(), world, new GameProfile(UUID.fromString(id), name), new ServerPlayerInteractionManager(world)) {
            @Override public void sendMessage(Text message, boolean actionBar) {}
            @Override public void sendMessage(Text message) {}
        };
    }

    @Override ServerPlayerEntity walker(ServerWorld world) { return player(world, "41c82c87-7afb-4024-ba57-13d2c99cae77", "[Rammer check]"); }

    @Override void loadChunk(ServerWorld world, int cx, int cz) { world.getChunk(cx, cz); }

    @Override int height(ServerWorld world, int x, int z, boolean leaves) {
        BlockPos.Mutable p = new BlockPos.Mutable(x, world.getHighestBlockY(x, z), z);
        // The height map counts leaves and plants; below them is the ground, unless the leaves are wanted.
        while (p.getY() > 0) {
            BlockState s = world.getBlockState(p.move(Direction.DOWN));
            if (!s.getMaterial().blocksMovement() && !s.getMaterial().isFluid()) continue;
            if (!leaves && (mc.leaves(s) || mc.logs(s))) continue;
            return p.getY() + 1;
        }
        return 0;
    }

    @Override void setPos(ServerPlayerEntity walker, double x, double y, double z, float yaw) {
        walker.updatePosition(x, y, z);
        walker.yaw = yaw;
    }

    @Override void setFlying(ServerPlayerEntity walker, boolean flying) { walker.abilities.flying = flying; }
    @Override void clearInventory(ServerPlayerEntity walker) { walker.inventory.clear(); }
    @Override void add(ServerPlayerEntity walker, ItemStack stack) { walker.inventory.insertStack(stack); }
    @Override ItemStack slot(ServerPlayerEntity walker, int index) { return walker.inventory.getInvStack(index); }

    @Override int count(ServerPlayerEntity walker, Item kind) {
        int n = 0;
        for (ItemStack s : walker.inventory.field_15082) if (s.getItem() == kind) n += s.getCount();
        return n;
    }

    @Override ItemStack dirt(int count) { return new ItemStack(Blocks.DIRT, count); }

    @Override double otherEarth(ItemStack stack) {
        if (stack.getItem() == Items.FLINT) return stack.getCount();
        if (stack.getItem() == Items.CLAY_BALL) return stack.getCount() / 4.0;
        return 0;
    }

    @Override ItemStack rammer(RoadGrade grade) {
        ItemStack stack = new ItemStack(FabricTools.rammer(grade));
        stack.setNbt(new NbtCompound());
        stack.getNbt().putBoolean("Unbreakable", true);
        return stack;
    }

    @Override Item material(RoadGrade grade) { return FabricTools.material(grade); }
    @Override ItemStack pack() { return new ItemStack(FabricTools.pack); }
    @Override boolean edge(BlockState state) { return state.get(FabricRoadBlock.EDGE); }

    @Override String groundName(BlockState ground) {
        return Block.REGISTRY.getIdentifier(ground.getBlock()).getPath() + ":" + ground.getBlock().getData(ground);
    }

    @Override void watch(ServerPlayerEntity walker, Runnable onBreak, Runnable onPlace, IntPredicate claimedX) {
        FabricToolApi.GUARDS.add(new FabricToolApi.Guard() {
            @Override public boolean mayBreak(ServerWorld world, ServerPlayerEntity player, BlockPos pos, BlockState state) {
                if (player == walker) onBreak.run();
                return true;
            }

            @Override public boolean mayPlace(ServerWorld world, ServerPlayerEntity player, BlockPos pos, BlockState state) {
                if (player != walker) return true;
                onPlace.run();
                return !claimedX.test(pos.getX());
            }
        });
    }

    @Override void recipes() {
        List<String> ids = Arrays.asList("roadbed", "setts", "paving_bricks", "paving_pack", "wooden_rammer", "stone_rammer",
                "iron_rammer", "diamond_rammer");
        Map<String,String> report = new TreeMap<>();
        for (String id : ids) {
            RecipeType recipe = RecipeDispatcher.get(new Identifier(FabricTools.ID, id));
            if (recipe == null) { report.put(id, "missing"); expect(false, "recipe " + id + " loads"); continue; }
            List<Integer> slots = new ArrayList<>();
            for (Ingredient ingredient : recipe.method_14252()) {
                if (ingredient == Ingredient.field_15680) continue;
                int items = stacks(ingredient).length;
                slots.add(items);
                expect(items > 0, "every slot of recipe " + id + " takes an item");
            }
            report.put(id, "items for each slot " + slots);
        }
        LOG.info("Rammer check: recipes without TerraFirmaCraft: {}", report);
    }

    /** The items an ingredient takes: Minecraft 1.12.2 asks for them on the client only. */
    private static ItemStack[] stacks(Ingredient ingredient) {
        try {
            for (Field field : Ingredient.class.getDeclaredFields()) {
                if (field.getType() != ItemStack[].class || Modifier.isStatic(field.getModifiers())) continue;
                field.setAccessible(true);
                return (ItemStack[])field.get(ingredient);
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("No items in " + ingredient);
    }

    @Override void pack(ServerWorld world, ServerPlayerEntity walker, int x, int y, int z) {
        FabricToolApi mc = FabricToolApi.MC;
        clearInventory(walker);
        Item roadbed = material(RoadGrade.TRACK);
        ItemStack pack = pack();
        SimpleInventory box = new SimpleInventory("check", false, 2);
        box.setInvStack(0, pack);
        PackClicks.Slot<ItemStack> packSlot = FabricPack.slot(new Slot(box, 0, 0, 0), walker);
        Slot otherSlot = new Slot(box, 1, 0, 0);
        PackClicks.Slot<ItemStack> other = FabricPack.slot(otherSlot, walker);
        ItemStack[] cursor = {ItemStack.EMPTY};
        int made = 0, back = 0;
        for (int i = 0; i < 10; i++) {
            cursor[0] = new ItemStack(roadbed, 64);
            made += 64;
            PackClicks.stackOnPack(mc, pack, cursor[0], packSlot, s -> cursor[0] = s, in -> {});
            back += cursor[0].getCount();
        }
        int held = mc.contents(pack).total();
        expect(held == Paving.CAPACITY && held + back == made, "a pack fills to nine stacks and no more");
        ItemStack dirt = new ItemStack(Blocks.DIRT, 10), named = new ItemStack(roadbed, 5), another = pack();
        named.setCustomName("x");
        Paving.Contents<Item> before = mc.contents(pack);
        mc.setContents(pack, Paving.Contents.<Item>empty());
        for (ItemStack wrong : Arrays.asList(dirt, named, another)) {
            int count = wrong.getCount();
            PackClicks.stackOnPack(mc, pack, wrong, packSlot, s -> cursor[0] = s, in -> {});
            expect(wrong.getCount() == count && mc.contents(pack).total() == 0, "a pack refuses " + wrong);
        }
        mc.setContents(pack, before);
        int out = 0;
        for (int i = 0; i < 20 && mc.contents(pack).total() > 0; i++) {
            cursor[0] = ItemStack.EMPTY;
            if (i % 2 == 0) {
                PackClicks.stackOnPack(mc, pack, ItemStack.EMPTY, packSlot, s -> cursor[0] = s, in -> {});
                out += cursor[0].getCount();
            } else {
                otherSlot.setStack(ItemStack.EMPTY);
                PackClicks.packOnSlot(mc, pack, other, in -> {});
                out += otherSlot.getStack().getCount();
            }
        }
        expect(out == held && mc.contents(pack).total() == 0, "a pack gives back what it took");
        otherSlot.setStack(new ItemStack(roadbed, 40));
        PackClicks.packOnSlot(mc, pack, other, in -> {});
        expect(otherSlot.getStack().isEmpty() && mc.contents(pack).total() == 40, "a pack takes paving from a slot");
        // A right-click in an inventory screen, as the client sends it: the pack takes the stack on the cursor.
        walker.inventory.setCursorStack(new ItemStack(roadbed, 24));
        Slot held2 = new Slot(box, 0, 0, 0);
        boolean took = FabricPack.click(held2, walker);
        expect(took && walker.inventory.getCursorStack().isEmpty() && mc.contents(pack).total() == 64, "a click puts the cursor's paving in the pack");
        walker.inventory.setCursorStack(ItemStack.EMPTY);
        // Burnt in lava: what it held falls out, once, and the pack is empty.
        BlockPos at = new BlockPos(x, y, z);
        world.getChunk(at);
        Box around = new Box(at).expand(3);
        for (ItemEntity e : world.getEntitiesInBox(ItemEntity.class, around)) e.remove();
        ItemEntity entity = new ItemEntity(world, x + 0.5, y, z + 0.5, pack.copy());
        world.spawnEntity(entity);
        for (int i = 0; i < 10 && !entity.removed; i++) entity.damage(DamageSource.LAVA, 4);
        for (int i = 0; i < 3; i++) entity.damage(DamageSource.LAVA, 4);
        int dropped = 0;
        for (ItemEntity e : world.getEntitiesInBox(ItemEntity.class, around))
            if (!e.removed && e.getItemStack().getItem() == roadbed) dropped += e.getItemStack().getCount();
        for (ItemEntity e : world.getEntitiesInBox(ItemEntity.class, around)) e.remove();
        expect(dropped == 64 && mc.contents(entity.getItemStack()).total() == 0, "a destroyed pack drops what it held, once");
        LOG.info("Rammer check: pack took {} of {} roadbed offered, gave back {}, a burnt pack dropped {}", held, made, out, dropped);
        clearInventory(walker);
    }

    @Override void drops(ServerWorld world, int x, int y, int z) {
        BlockPos at = new BlockPos(x, y, z);
        world.getChunk(at);
        ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE), silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.addEnchantment(Enchantments.SILK_TOUCH, 1);
        LinkedHashSet<BlockState> grounds = new LinkedHashSet<>();
        for (Block block : Block.REGISTRY) {
            for (int meta = 0; meta < 16; meta++) {
                try {
                    BlockState state = block.stateFromData(meta);
                    if (block.getData(state) == meta && mc.workable(state, RoadGrade.HIGHWAY)) grounds.add(state);
                } catch (RuntimeException e) {
                    // not a kind of this block
                }
            }
        }
        ServerPlayerEntity player = player(world, "41c82c87-7afb-4024-ba57-13d2c99cae78", "[Rammer check 2]");
        int compared = 0;
        for (FabricRoadBlock block : FabricTools.roadBlocks()) {
            for (BlockState ground : grounds) {
                BlockState road = block.getDefaultState();
                for (ItemStack tool : Arrays.asList(pick, silk)) {
                    for (boolean blast : new boolean[]{false, true}) {
                        world.setBlockState(at, road, 2);
                        FabricChunks.put(world, x, y, z, ground);
                        Map<String,int[]> got = rolls(world, at, road, tool, blast, player);
                        Map<String,int[]> want = rolls(world, at, ground, tool, blast, player);
                        String how = (tool == silk ? "silk touch" : "by pickaxe") + (blast ? ", explosion" : "");
                        if (!same(got, want)) LOG.warn("Rammer check: {} on {} {}: road drops {} but ground drops {}",
                                Block.REGISTRY.getIdentifier(block), ground, how, names(got), names(want));
                        expect(same(got, want), ground + " " + how + " drops what its ground drops");
                        for (int[] n : got.values()) expect(n[0] <= 64 * 4, "no runaway drop count");
                        compared++;
                    }
                }
                // A player's break asks for the drops after the block is gone.
                world.setBlockState(at, road, 2);
                FabricChunks.put(world, x, y, z, ground);
                world.setBlockState(at, Blocks.AIR.getDefaultState(), 2);
                expect(same(rolls(world, at, road, ItemStack.EMPTY, false, player), rolls(world, at, ground, ItemStack.EMPTY, false, player)),
                        "drops asked after the break are still the ground's");
                RoadBases.endOfTick();
                expect(rolls(world, at, road, ItemStack.EMPTY, false, player).isEmpty(), "a road with no ground kept drops nothing");
            }
            ItemStack picked = block.getItemStack(world, at, block.getDefaultState());
            expect(picked.getItem() == FabricTools.material(block.grade), "pick block gives the paving");
            expect(Item.fromBlock(block) == Items.AIR, "a road block has no item");
        }
        world.setBlockState(at, Blocks.AIR.getDefaultState(), 2);
        List<String> names = new ArrayList<>();
        for (BlockState g : grounds) names.add(FabricChunks.id(g));
        LOG.info("Rammer check: drops compared {} times for {} grounds: {}", compared, grounds.size(), names);
    }

    /**
     * Both gave the same drops: each item that came in at least one harvest in a hundred on one side came on the
     * other too. A rarer drop, as a gem from TerraFirmaCraft's raw rock, may show on one side only.
     */
    private static boolean same(Map<String,int[]> a, Map<String,int[]> b) {
        for (Map.Entry<String,int[]> e : a.entrySet()) if (e.getValue()[1] >= 4 && !b.containsKey(e.getKey())) return false;
        for (Map.Entry<String,int[]> e : b.entrySet()) if (e.getValue()[1] >= 4 && !a.containsKey(e.getKey())) return false;
        return true;
    }

    private static Map<String,String> names(Map<String,int[]> drops) {
        Map<String,String> out = new TreeMap<>();
        for (Map.Entry<String,int[]> e : drops.entrySet()) out.put(e.getKey(), "up to " + e.getValue()[0] + " in " + e.getValue()[1] + " harvests");
        return out;
    }

    // The items that 400 harvests of a block by a player with the tool (or explosions) gave: the most of each, and in
    // how many harvests each came. Enough that a rare drop, as flint from gravel in an explosion, shows on both sides.
    private Map<String,int[]> rolls(ServerWorld world, BlockPos at, BlockState state, ItemStack tool, boolean blast, ServerPlayerEntity player) {
        Map<String,int[]> out = new TreeMap<>();
        player.equipStack(Hand.MAIN_HAND, tool);
        for (int i = 0; i < 400; i++) {
            world.random.setSeed(i);   // the same random for both sides of a comparison
            List<ItemStack> drops = FabricTools.capture(() -> {
                if (blast) state.getBlock().randomDropAsItem(world, at, state, 0.25f, 0);
                else state.getBlock().method_8651(world, player, at, state, null, tool);
            });
            for (ItemStack stack : drops) {
                int[] seen = out.computeIfAbsent(Item.REGISTRY.getIdentifier(stack.getItem()) + ":" + stack.getData(), k -> new int[2]);
                seen[0] = Math.max(seen[0], stack.getCount());
                seen[1]++;
            }
        }
        return out;
    }

    @Override Map<String,Integer> explode(ServerWorld world, int x, int y, int z) {
        Box box = new Box(new BlockPos(x, y, z)).expand(8);
        for (ItemEntity e : world.getEntitiesInBox(ItemEntity.class, box)) e.remove();
        world.createExplosion(null, x + 0.5, y + 1, z + 0.5, 3f, false, true);
        Map<String,Integer> items = new TreeMap<>();
        for (ItemEntity e : world.getEntitiesInBox(ItemEntity.class, box)) {
            if (!e.removed) items.merge(String.valueOf(Item.REGISTRY.getIdentifier(e.getItemStack().getItem())), e.getItemStack().getCount(), Integer::sum);
        }
        return items;
    }

    @Override void command(String command) { server.getCommandManager().execute(server, command); }
    @Override boolean gameRuleOn(ServerWorld world) { return FabricTools.generate(world); }
    @Override Object server() { return server; }
    @Override void halt() { server.stopRunning(); }
}
