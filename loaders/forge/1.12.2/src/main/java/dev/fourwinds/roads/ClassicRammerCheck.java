package dev.fourwinds.roads;

import com.mojang.authlib.GameProfile;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.IntPredicate;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Enchantments;
import net.minecraft.init.Items;
import net.minecraft.inventory.InventoryBasic;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.IRecipe;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.registry.ForgeRegistries;

/** Forge bindings for the test player in {@link ClassicCheck}. */
final class ClassicRammerCheck
        extends ClassicCheck<WorldServer, EntityPlayerMP, IBlockState, IBlockState, ItemStack, Item> {
    private final MinecraftServer server;

    ClassicRammerCheck(MinecraftServer server) {
        super(ClassicToolApi.MC, ClassicToolApi.LAYING);
        this.server = server;
    }

    @Override
    WorldServer overworld() { return server.getWorld(0); }

    @Override
    int[] spawn() {
        BlockPos spawn = overworld().getSpawnPoint();
        return new int[]{spawn.getX(), spawn.getZ()};
    }

    @Override
    int top(WorldServer world) { return world.getHeight(); }

    /** The stand-in player. It has no connection, so it is told nothing. */
    @Override
    EntityPlayerMP walker(WorldServer world) {
        return new FakePlayer(world,
                new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae77"), "[Rammer check]")) {
            @Override
            public void sendStatusMessage(ITextComponent message, boolean actionBar) {}

            @Override
            public void sendMessage(ITextComponent message) {}
        };
    }

    @Override
    void loadChunk(WorldServer world, int cx, int cz) { world.getChunk(cx, cz); }

    @Override
    int height(WorldServer world, int x, int z, boolean leaves) {
        BlockPos.MutableBlockPos p = new BlockPos.MutableBlockPos(x, world.getHeight(x, z), z);
        // The height map counts leaves and plants; below them is the ground, unless the leaves are wanted.
        while (p.getY() > 0) {
            IBlockState s = world.getBlockState(p.move(net.minecraft.util.EnumFacing.DOWN));
            if (!s.getMaterial().blocksMovement() && !s.getMaterial().isLiquid()) continue;
            if (!leaves && (mc.leaves(s) || mc.logs(s))) continue;
            return p.getY() + 1;
        }
        return 0;
    }

    @Override
    void setPos(EntityPlayerMP walker, double x, double y, double z, float yaw) {
        walker.setPosition(x, y, z);
        walker.rotationYaw = yaw;
    }

    @Override
    void setFlying(EntityPlayerMP walker, boolean flying) { walker.capabilities.isFlying = flying; }

    @Override
    void clearInventory(EntityPlayerMP walker) { walker.inventory.clear(); }

    @Override
    void add(EntityPlayerMP walker, ItemStack stack) { walker.inventory.addItemStackToInventory(stack); }

    @Override
    ItemStack slot(EntityPlayerMP walker, int index) { return walker.inventory.getStackInSlot(index); }

    @Override
    int count(EntityPlayerMP walker, Item kind) {
        int n = 0;
        for (ItemStack s : walker.inventory.mainInventory)
            if (s.getItem() == kind) n += s.getCount();
        return n;
    }

    @Override
    ItemStack dirt(int count) { return new ItemStack(Blocks.DIRT, count); }

    @Override
    double otherEarth(ItemStack stack) {
        if (stack.getItem() == Items.FLINT) return stack.getCount();
        if (stack.getItem() == Items.CLAY_BALL) return stack.getCount() / 4.0;
        return 0;
    }

    @Override
    ItemStack rammer(RoadGrade grade) {
        ItemStack stack = new ItemStack(ClassicTools.rammer(grade));
        stack.setTagCompound(new net.minecraft.nbt.NBTTagCompound());
        stack.getTagCompound().setBoolean("Unbreakable", true);
        return stack;
    }

    @Override
    Item material(RoadGrade grade) { return ClassicTools.material(grade); }

    @Override
    ItemStack pack() { return new ItemStack(ClassicTools.pack); }

    @Override
    boolean edge(IBlockState state) { return state.getValue(ClassicRoadBlock.EDGE); }

    @Override
    String groundName(IBlockState ground) {
        return ground.getBlock().getRegistryName().getPath() + ":" + ground.getBlock().getMetaFromState(ground);
    }

    @Override
    void watch(EntityPlayerMP walker, Runnable onBreak, Runnable onPlace, IntPredicate claimedX) {
        MinecraftForge.EVENT_BUS.register(new Object() {
            @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
            public void broken(BlockEvent.BreakEvent event) {
                if (event.getPlayer() == walker) onBreak.run();
            }

            @net.minecraftforge.fml.common.eventhandler.SubscribeEvent
            public void placed(BlockEvent.PlaceEvent event) {
                if (event.getPlayer() != walker) return;
                onPlace.run();
                if (claimedX.test(event.getPos().getX())) event.setCanceled(true);
            }
        });
    }

    @Override
    void recipes() {
        boolean tfc = Loader.isModLoaded("tfc");
        List<String> ids = Arrays.asList("roadbed", "setts", "paving_bricks", "paving_pack", "wooden_rammer",
                "stone_rammer",
                "iron_rammer", "diamond_rammer");
        Map<String, String> report = new TreeMap<>();
        for (String id : ids) {
            IRecipe recipe = ForgeRegistries.RECIPES.getValue(new ResourceLocation(ClassicRoadMod.ID, id));
            if (recipe == null) {
                report.put(id, "missing");
                expect(false, "recipe " + id + " loads");
                continue;
            }
            List<Integer> slots = new ArrayList<>();
            for (Ingredient ingredient : recipe.getIngredients()) {
                if (ingredient == Ingredient.EMPTY) continue;
                int items = ingredient.getMatchingStacks().length;
                slots.add(items);
                expect(items > 0, "every slot of recipe " + id + " takes an item");
            }
            report.put(id, "items for each slot " + slots);
        }
        LOG.info("Rammer check: recipes with{} TerraFirmaCraft: {}", tfc ? "" : "out", report);
    }

    @Override
    void pack(WorldServer world, EntityPlayerMP walker, int x, int y, int z) {
        ClassicToolApi mc = ClassicToolApi.MC;
        clearInventory(walker);
        Item roadbed = material(RoadGrade.TRACK);
        ItemStack pack = pack();
        InventoryBasic box = new InventoryBasic("check", false, 2);
        box.setInventorySlotContents(0, pack);
        PackClicks.Slot<ItemStack> packSlot = ClassicPack.slot(new Slot(box, 0, 0, 0), walker);
        Slot otherSlot = new Slot(box, 1, 0, 0);
        PackClicks.Slot<ItemStack> other = ClassicPack.slot(otherSlot, walker);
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
        named.setStackDisplayName("x");
        Paving.Contents<Item> before = mc.contents(pack);
        mc.setContents(pack, Paving.Contents.<Item>empty());
        for (ItemStack wrong : Arrays.asList(dirt, named, another)) {
            int count = wrong.getCount();
            PackClicks.stackOnPack(mc, pack, wrong, packSlot, s -> cursor[0] = s, in -> {});
            expect(wrong.getCount() == count && mc.contents(pack).total() == 0,
                    "a pack refuses " + wrong.getDisplayName());
        }
        mc.setContents(pack, before);
        int out = 0;
        for (int i = 0; i < 20 && mc.contents(pack).total() > 0; i++) {
            cursor[0] = ItemStack.EMPTY;
            if (i % 2 == 0) {
                PackClicks.stackOnPack(mc, pack, ItemStack.EMPTY, packSlot, s -> cursor[0] = s, in -> {});
                out += cursor[0].getCount();
            } else {
                otherSlot.putStack(ItemStack.EMPTY);
                PackClicks.packOnSlot(mc, pack, other, in -> {});
                out += otherSlot.getStack().getCount();
            }
        }
        expect(out == held && mc.contents(pack).total() == 0, "a pack gives back what it took");
        otherSlot.putStack(new ItemStack(roadbed, 40));
        PackClicks.packOnSlot(mc, pack, other, in -> {});
        expect(otherSlot.getStack().isEmpty() && mc.contents(pack).total() == 40, "a pack takes paving from a slot");
        // Burnt in lava: what it held falls out, once, and the pack is empty.
        BlockPos at = new BlockPos(x, y, z);
        world.getChunk(at);
        AxisAlignedBB around = new AxisAlignedBB(at).grow(3);
        for (EntityItem e : world.getEntitiesWithinAABB(EntityItem.class, around))
            e.setDead();
        EntityItem entity = new EntityItem(world, x + 0.5, y, z + 0.5, pack.copy());
        world.spawnEntity(entity);
        for (int i = 0; i < 10 && !entity.isDead; i++)
            entity.attackEntityFrom(net.minecraft.util.DamageSource.LAVA, 4);
        ClassicTools.tick(new net.minecraftforge.fml.common.gameevent.TickEvent.ServerTickEvent(
                net.minecraftforge.fml.common.gameevent.TickEvent.Phase.END));
        int dropped = 0;
        for (EntityItem e : world.getEntitiesWithinAABB(EntityItem.class, around))
            if (!e.isDead && e.getItem().getItem() == roadbed) dropped += e.getItem().getCount();
        for (EntityItem e : world.getEntitiesWithinAABB(EntityItem.class, around))
            e.setDead();
        expect(dropped == 40 && mc.contents(entity.getItem()).total() == 0,
                "a destroyed pack drops what it held, once");
        LOG.info("Rammer check: pack took {} of {} roadbed offered, gave back {}, a burnt pack dropped {}", held, made,
                out, dropped);
        clearInventory(walker);
    }

    @Override
    void drops(WorldServer world, int x, int y, int z) {
        BlockPos at = new BlockPos(x, y, z);
        world.getChunk(at);
        ItemStack pick = new ItemStack(Items.DIAMOND_PICKAXE), silk = new ItemStack(Items.DIAMOND_PICKAXE);
        silk.addEnchantment(Enchantments.SILK_TOUCH, 1);
        LinkedHashSet<IBlockState> grounds = new LinkedHashSet<>();
        for (Block block : ForgeRegistries.BLOCKS) {
            for (int meta = 0; meta < 16; meta++) {
                IBlockState state;
                try {
                    @SuppressWarnings("deprecation")
                    IBlockState candidate = block.getStateFromMeta(meta);
                    if (block.getMetaFromState(candidate) != meta) continue;
                    state = candidate;
                } catch (RuntimeException invalidMeta) {
                    // Mods may reject unused values in the four-bit metadata range.
                    continue;
                }
                if (mc.workable(state, RoadGrade.HIGHWAY)) grounds.add(state);
            }
        }
        MinecraftForge.EVENT_BUS.register(this);
        FakePlayer player = new FakePlayer(world,
                new GameProfile(UUID.fromString("41c82c87-7afb-4024-ba57-13d2c99cae78"), "[Rammer check 2]"));
        int compared = 0;
        for (ClassicRoadBlock block : ClassicTools.roadBlocks()) {
            for (IBlockState ground : grounds) {
                IBlockState road = block.getDefaultState();
                for (ItemStack tool : Arrays.asList(pick, silk)) {
                    for (boolean blast : new boolean[]{false, true}) {
                        world.setBlockState(at, road, 2);
                        ClassicChunks.put(world, x, y, z, ground);
                        Map<String, int[]> got = rolls(world, at, road, tool, blast, player);
                        Map<String, int[]> want = rolls(world, at, ground, tool, blast, player);
                        String how = (tool == silk ? "silk touch" : "by pickaxe") + (blast ? ", explosion" : "");
                        if (!same(got, want)) LOG.warn("Rammer check: {} on {} {}: road drops {} but ground drops {}",
                                block.getRegistryName(), ground, how, names(got), names(want));
                        expect(same(got, want), ground + " " + how + " drops what its ground drops");
                        for (int[] n : got.values())
                            expect(n[0] <= 64 * 4, "no runaway drop count");
                        compared++;
                    }
                }
                // A player's break asks for the drops after the block is gone.
                world.setBlockState(at, road, 2);
                ClassicChunks.put(world, x, y, z, ground);
                world.setBlockState(at, Blocks.AIR.getDefaultState(), 2);
                expect(same(rolls(world, at, road, ItemStack.EMPTY, false, player),
                        rolls(world, at, ground, ItemStack.EMPTY, false, player)),
                        "drops asked after the break are still the ground's");
                RoadBases.endOfTick();
                expect(rolls(world, at, road, ItemStack.EMPTY, false, player).isEmpty(),
                        "a road with no ground kept drops nothing");
            }
            ItemStack picked = block.getPickBlock(block.getDefaultState(), null, world, at, player);
            expect(picked.getItem() == ClassicTools.material(block.grade), "pick block gives the paving");
            expect(Item.getItemFromBlock(block) == Items.AIR, "a road block has no item");
        }
        world.setBlockState(at, Blocks.AIR.getDefaultState(), 2);
        List<String> names = new ArrayList<>();
        for (IBlockState g : grounds)
            names.add(ClassicChunks.id(g));
        LOG.info("Rammer check: drops compared {} times for {} grounds: {}", compared, grounds.size(), names);
    }

    private List<ItemStack> capturing;

    /** The drops of the harvests and explosions below, kept from the world. */
    @net.minecraftforge.fml.common.eventhandler.SubscribeEvent(priority = net.minecraftforge.fml.common.eventhandler.EventPriority.LOWEST)
    public void harvested(net.minecraftforge.event.world.BlockEvent.HarvestDropsEvent event) {
        if (capturing == null) return;
        for (ItemStack s : event.getDrops())
            if (!s.isEmpty() && event.getWorld().rand.nextFloat() <= event.getDropChance()) capturing.add(s);
        event.getDrops().clear();
    }

    /**
     * Both gave the same drops: each item that came in at least one harvest in a hundred on one side came on the
     * other too. A rarer drop, as a gem from TerraFirmaCraft's raw rock, may show on one side only.
     */
    private static boolean same(Map<String, int[]> a, Map<String, int[]> b) {
        for (Map.Entry<String, int[]> e : a.entrySet())
            if (e.getValue()[1] >= 4 && !b.containsKey(e.getKey())) return false;
        for (Map.Entry<String, int[]> e : b.entrySet())
            if (e.getValue()[1] >= 4 && !a.containsKey(e.getKey())) return false;
        return true;
    }

    private static Map<String, String> names(Map<String, int[]> drops) {
        Map<String, String> out = new TreeMap<>();
        for (Map.Entry<String, int[]> e : drops.entrySet())
            out.put(e.getKey(), "up to " + e.getValue()[0] + " in " + e.getValue()[1] + " harvests");
        return out;
    }

    // The items that 400 harvests of a block by a player with the tool (or explosions) gave: the most of each, and in
    // how many harvests each came. Enough that a rare drop, as flint from gravel in an explosion, shows on both sides.
    private Map<String, int[]> rolls(WorldServer world, BlockPos at, IBlockState state, ItemStack tool, boolean blast,
            FakePlayer player) {
        Map<String, int[]> out = new TreeMap<>();
        player.setHeldItem(net.minecraft.util.EnumHand.MAIN_HAND, tool);
        for (int i = 0; i < 400; i++) {
            capturing = new ArrayList<>();
            world.rand.setSeed(i); // the same random for both sides of a comparison
            if (blast)
                state.getBlock().dropBlockAsItemWithChance(world, at, state, 0.25f, 0);
            else
                state.getBlock().harvestBlock(world, player, at, state, null, tool);
            for (ItemStack stack : capturing) {
                int[] seen = out.computeIfAbsent(stack.getItem().getRegistryName() + ":" + stack.getMetadata(),
                        k -> new int[2]);
                seen[0] = Math.max(seen[0], stack.getCount());
                seen[1]++;
            }
            capturing = null;
        }
        return out;
    }

    @Override
    Map<String, Integer> explode(WorldServer world, int x, int y, int z) {
        AxisAlignedBB box = new AxisAlignedBB(new BlockPos(x, y, z)).grow(8);
        for (EntityItem e : world.getEntitiesWithinAABB(EntityItem.class, box))
            e.setDead();
        world.newExplosion(null, x + 0.5, y + 1, z + 0.5, 3f, false, true);
        Map<String, Integer> items = new TreeMap<>();
        for (EntityItem e : world.getEntitiesWithinAABB(EntityItem.class, box)) {
            if (!e.isDead) items.merge(String.valueOf(e.getItem().getItem().getRegistryName()), e.getItem().getCount(),
                    Integer::sum);
        }
        return items;
    }

    @Override
    void command(String command) { server.getCommandManager().executeCommand(server, command); }

    @Override
    boolean gameRuleOn(WorldServer world) { return ClassicTools.generate(world); }

    @Override
    Object server() { return server; }

    @Override
    void halt() { server.initiateShutdown(); }
}
