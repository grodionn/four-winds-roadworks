package dev.fourwinds.roads;

import io.netty.buffer.ByteBuf;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.command.WrongUsageException;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Enchantments;
import net.minecraft.inventory.Container;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.WorldSavedData;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ObfuscationReflectionHelper;
import net.minecraftforge.fml.common.event.FMLServerStartingEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.common.network.NetworkRegistry;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.oredict.OreDictionary;

/**
 * The rammers on Forge 1.12.2: the items, the road blocks and the creative tab; the item and block lists; the game
 * rule, the command and the server's events; the paving pack's clicks, sent from the client's inventory screen, and
 * its contents when it burns.
 *
 * <p>Item lists, the newer versions' item tags: the ore dictionary. Our paving is registered as {@code pavingTrack},
 * {@code pavingLane}, {@code pavingRoad}, {@code pavingHighway} (the tags {@code paving/<grade>}) and
 * {@code pavingPack} (the tag {@code paving_pack}), so a modpack can add its own; a rammer is mended with
 * {@code plankWood} or {@code lumber} (wooden), {@code cobblestone} (stone), {@code ingotIron} or
 * {@code ingotWroughtIron} (iron), {@code gemDiamond} or {@code ingotSteel} (diamond).
 */
final class ClassicTools {
    static final String GENERATE = "generateFourWindsRoads";
    private static final Map<RoadGrade,ClassicRoadBlock> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,ClassicRoadBlock> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,ClassicRammer> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final Map<String,Item> MATERIALS = new LinkedHashMap<>();
    private static final Map<RoadGrade,String[]> REPAIR = new EnumMap<>(RoadGrade.class);
    static ClassicPack pack;
    static SimpleNetworkWrapper channel;

    static {
        REPAIR.put(RoadGrade.TRACK, new String[]{"plankWood", "lumber"});
        REPAIR.put(RoadGrade.LANE, new String[]{"cobblestone"});
        REPAIR.put(RoadGrade.ROAD, new String[]{"ingotIron", "ingotWroughtIron"});
        REPAIR.put(RoadGrade.HIGHWAY, new String[]{"gemDiamond", "ingotSteel"});
    }

    static final CreativeTabs TAB = new CreativeTabs(ClassicRoadMod.ID) {
        @Override public ItemStack createIcon() { return new ItemStack(rammer(RoadGrade.ROAD)); }

        @Override public void displayAllRelevantItems(NonNullList<ItemStack> items) {
            for (Item item : tabItems()) items.add(new ItemStack(item));
        }
    };

    private ClassicTools() {}

    /** When the mod is constructed: the settings declared before the file is written, and the events. */
    static void init() {
        Objects.requireNonNull(RoadLaying.TOOLS);
        Objects.requireNonNull(RammerLog.LOG);
        Objects.requireNonNull(RoadConfig.ROADS);
        Objects.requireNonNull(RammerLists.SOFT);
        MinecraftForge.EVENT_BUS.register(ClassicTools.class);
        MinecraftForge.EVENT_BUS.register(ClassicChunks.class);
        channel = NetworkRegistry.INSTANCE.newSimpleChannel(ClassicRoadMod.ID);
        channel.registerMessage(PackClick.Handler.class, PackClick.class, 0, Side.SERVER);
    }

    // ---- registering ---------------------------------------------------------------------------------------

    @SubscribeEvent public static void blocks(RegistryEvent.Register<Block> event) {
        for (RoadGrade grade : RoadGrade.values()) {
            ClassicRoadBlock surface = new ClassicRoadBlock(grade, false), slab = new ClassicRoadBlock(grade, true);
            SURFACES.put(grade, surface);
            SLABS.put(grade, slab);
            event.getRegistry().register(name(surface, grade.surface));
            event.getRegistry().register(name(slab, grade.surface + "_slab"));
        }
    }

    private static Block name(Block block, String name) {
        return block.setRegistryName(ClassicRoadMod.ID, name).setTranslationKey(ClassicRoadMod.ID + "." + name);
    }

    private static <T extends Item> T name(T item, String name) {
        item.setRegistryName(ClassicRoadMod.ID, name).setTranslationKey(ClassicRoadMod.ID + "." + name).setCreativeTab(TAB);
        return item;
    }

    @SubscribeEvent public static void items(RegistryEvent.Register<Item> event) {
        for (String name : new String[]{"roadbed", "setts", "paving_bricks"}) {
            Item item = name(new Item(), name);
            MATERIALS.put(name, item);
            event.getRegistry().register(item);
        }
        event.getRegistry().register(pack = name(new ClassicPack(), "paving_pack"));
        for (RoadGrade grade : RoadGrade.values()) {
            ClassicRammer rammer = name(new ClassicRammer(grade), grade.rammer());
            RAMMERS.put(grade, rammer);
            event.getRegistry().register(rammer);
        }
        for (RoadGrade grade : RoadGrade.values()) OreDictionary.registerOre(paving(grade), material(grade));
        for (Item item : MATERIALS.values()) OreDictionary.registerOre("pavingPack", item);
    }

    private static String paving(RoadGrade grade) {
        String key = grade.key();
        return "paving" + Character.toUpperCase(key.charAt(0)) + key.substring(1);
    }

    /** The items of the creative tab, in order. */
    static List<Item> tabItems() {
        List<Item> out = new ArrayList<>(RAMMERS.values());
        out.add(pack);
        out.addAll(MATERIALS.values());
        return out;
    }

    static ClassicRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade); }
    static ClassicRoadBlock slab(RoadGrade grade) { return SLABS.get(grade); }
    static ClassicRammer rammer(RoadGrade grade) { return RAMMERS.get(grade); }
    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material); }
    static Iterable<ClassicRoadBlock> roadBlocks() {
        List<ClassicRoadBlock> out = new ArrayList<>(SURFACES.values());
        out.addAll(SLABS.values());
        return out;
    }

    // ---- the lists -------------------------------------------------------------------------------------------

    static boolean ore(ItemStack stack, String name) {
        if (stack.isEmpty() || !OreDictionary.doesOreNameExist(name)) return false;
        int id = OreDictionary.getOreID(name);
        for (int i : OreDictionary.getOreIDs(stack)) if (i == id) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    static boolean ore(IBlockState state, String... names) {
        Item item = Item.getItemFromBlock(state.getBlock());
        if (item == net.minecraft.init.Items.AIR) return false;
        ItemStack stack = new ItemStack(item, 1, state.getBlock().damageDropped(state));
        for (String name : names) if (ore(stack, name)) return true;
        return false;
    }

    static boolean isPaving(ItemStack stack, RoadGrade grade) { return ore(stack, paving(grade)); }
    static boolean packable(ItemStack stack) { return ore(stack, "pavingPack"); }

    static boolean repairs(RoadGrade grade, ItemStack material) {
        for (String name : REPAIR.get(grade)) if (ore(material, name)) return true;
        return false;
    }

    /**
     * The newer versions' {@code rammer/soft}, {@code rammer/rock} and {@code rammer/never} tags: the lists in the
     * settings file, the material of the block (ground, grass, sand, clay: soil of any mod) and the ore dictionary.
     * Never a block with a block entity, never road, only a full block for the soil found by material.
     */
    @SuppressWarnings("deprecation")
    static boolean workable(IBlockState state, RoadGrade grade) {
        Block block = state.getBlock();
        if (block instanceof ClassicRoadBlock || block.hasTileEntity(state) || block.getRegistryName() == null) return false;
        String id = block.getRegistryName().toString();
        int meta = block.getMetaFromState(state);
        if (RammerLists.contains(RammerLists.NEVER, id, meta)) return false;
        if (RammerLists.contains(RammerLists.SOFT, id, meta)) return true;
        Material m = state.getMaterial();
        if ((m == Material.GROUND || m == Material.GRASS || m == Material.SAND || m == Material.CLAY) && state.isFullCube()) return true;
        if (ore(state, "dirt", "grass", "sand", "gravel")) return true;
        return grade.rock && (RammerLists.contains(RammerLists.ROCK, id, meta) || ore(state, "stone", "stoneGranite", "stoneDiorite", "stoneAndesite"));
    }

    /** What a player with {@code tool} would get for breaking {@code state} here, as the block's harvest gives it. */
    static List<ItemStack> drops(World world, BlockPos pos, IBlockState state, EntityPlayer player, ItemStack tool) {
        Block block = state.getBlock();
        NonNullList<ItemStack> drops = NonNullList.create();
        int fortune = EnchantmentHelper.getEnchantmentLevel(Enchantments.FORTUNE, tool);
        boolean silk = EnchantmentHelper.getEnchantmentLevel(Enchantments.SILK_TOUCH, tool) > 0
                && block.canSilkHarvest(world, pos, state, player);
        if (silk) drops.add(silkDrop(block, state));
        else block.getDrops(drops, world, pos, state, fortune);
        float chance = net.minecraftforge.event.ForgeEventFactory.fireBlockHarvesting(drops, world, pos, state, fortune, 1f, silk, player);
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack s : drops) if (!s.isEmpty() && world.rand.nextFloat() <= chance) out.add(s);
        return out;
    }

    private static java.lang.reflect.Method silkTouchDrop;

    /** {@code Block.getSilkTouchDrop}, which is protected. */
    static ItemStack silkDrop(Block block, IBlockState state) {
        try {
            if (silkTouchDrop == null) silkTouchDrop = ObfuscationReflectionHelper.findMethod(Block.class, "func_180643_i", ItemStack.class, IBlockState.class);
            return (ItemStack)silkTouchDrop.invoke(block, state);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    // ---- the game rule ---------------------------------------------------------------------------------------

    /**
     * The game rule {@code generateFourWindsRoads}: false builds no road in the chunks generated from then on.
     * Minecraft 1.12.2 has no Game Rules screen: it is set with {@code /gamerule}.
     */
    @SubscribeEvent public static void worldLoad(WorldEvent.Load event) {
        GameRules rules = event.getWorld().getGameRules();
        if (!event.getWorld().isRemote && !rules.hasRule(GENERATE)) rules.addGameRule(GENERATE, "true", GameRules.ValueType.BOOLEAN_VALUE);
    }

    /** Roads are built in the chunks generated now: the settings file and the game rule both allow it. */
    static boolean generate(World world) {
        GameRules rules = world.getGameRules();
        return RoadConfig.ROADS.get() && (!rules.hasRule(GENERATE) || rules.getBoolean(GENERATE));
    }

    // ---- the command -----------------------------------------------------------------------------------------

    static final class Rammers extends CommandBase {
        @Override public String getName() { return "fourwinds"; }
        @Override public String getUsage(ICommandSender sender) { return "/fourwinds rammers [on|off]"; }
        @Override public int getRequiredPermissionLevel() { return 2; }

        @Override public void execute(MinecraftServer server, ICommandSender sender, String[] args) throws WrongUsageException {
            if (args.length < 1 || args.length > 2 || !args[0].equals("rammers") || args.length == 2 && !args[1].equals("on") && !args[1].equals("off"))
                throw new WrongUsageException(getUsage(sender));
            RammerSwitch.Reply reply = (key, broadcast) -> {
                if (broadcast) notifyCommandListener(sender, this, key);
                else sender.sendMessage(new TextComponentTranslation(key));
            };
            if (args.length == 1) RammerSwitch.report(reply);
            else RammerSwitch.set(store(server), sender.getName(), args[1].equals("off"), reply);
        }

        @Override public List<String> getTabCompletions(MinecraftServer server, ICommandSender sender, String[] args, BlockPos pos) {
            if (args.length == 1) return getListOfStringsMatchingLastWord(args, "rammers");
            if (args.length == 2) return getListOfStringsMatchingLastWord(args, "on", "off");
            return Collections.emptyList();
        }
    }

    static void serverStarting(FMLServerStartingEvent event) { event.registerServerCommand(new Rammers()); }

    /** Whether an operator turned the rammers off in this world: {@code data/fourwindsroadworks_rammers.dat}. */
    static RammerSwitch.Store store(MinecraftServer server) {
        WorldServer overworld = server.getWorld(0);
        SwitchData found = (SwitchData)overworld.getMapStorage().getOrLoadData(SwitchData.class, RammerSwitch.NAME);
        if (found == null) overworld.getMapStorage().setData(RammerSwitch.NAME, found = new SwitchData(RammerSwitch.NAME));
        SwitchData data = found;
        return new RammerSwitch.Store() {
            @Override public boolean load() { return data.off; }
            @Override public void save(boolean off) {
                data.off = off;
                data.markDirty();
            }
        };
    }

    public static final class SwitchData extends WorldSavedData {
        boolean off;

        public SwitchData(String name) { super(name); }

        @Override public void readFromNBT(NBTTagCompound tag) { off = tag.getBoolean("off"); }

        @Override public NBTTagCompound writeToNBT(NBTTagCompound tag) {
            tag.setBoolean("off", off);
            return tag;
        }
    }

    // ---- the server's events -----------------------------------------------------------------------------------

    static void serverAboutToStart() { RoadConfig.load(); }

    static void serverStarted(MinecraftServer server) {
        RammerSwitch.load(store(server));
        if (ClassicCheck.ENABLED) new ClassicRammerCheck(server).run();
    }

    @SubscribeEvent public static void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        packsBurnt();
        ClassicToolApi.LAYING.tick(FMLCommonHandler.instance().getMinecraftServerInstance());
    }

    static void serverStopped() {
        ClassicToolApi.LAYING.clear();
        RammerSwitch.unload();
        RoadBases.endOfTick();
        RammerLog.close();
        PACKS.clear();
    }

    // ---- a pack that burns ---------------------------------------------------------------------------------

    /** Packs lying on the ground; one destroyed (burnt, blown up) drops what it held, as a bundle does. */
    private static final Set<EntityItem> PACKS = Collections.newSetFromMap(new WeakHashMap<>());
    private static Field health;

    @SubscribeEvent public static void joined(EntityJoinWorldEvent event) {
        if (!event.getWorld().isRemote && event.getEntity() instanceof EntityItem
                && ((EntityItem)event.getEntity()).getItem().getItem() instanceof ClassicPack) PACKS.add((EntityItem)event.getEntity());
    }

    private static void packsBurnt() {
        if (PACKS.isEmpty()) return;
        for (Iterator<EntityItem> it = PACKS.iterator(); it.hasNext(); ) {
            EntityItem entity = it.next();
            if (!entity.isDead) continue;
            it.remove();
            if (destroyed(entity)) ClassicPack.destroyed(entity);
        }
    }

    /** Dead with its health spent: destroyed, not picked up or despawned. */
    static boolean destroyed(EntityItem entity) {
        try {
            if (health == null) health = ObfuscationReflectionHelper.findField(EntityItem.class, "field_70291_e");
            return health.getInt(entity) <= 0 && entity.getItem().getItem() instanceof ClassicPack;
        } catch (ReflectiveOperationException e) {
            return false;
        }
    }

    // ---- the pack's clicks -----------------------------------------------------------------------------------

    /** A right-click on a slot of the open screen, which the client left to the pack. */
    public static final class PackClick implements IMessage {
        int window, slot;

        public PackClick() {}

        PackClick(int window, int slot) {
            this.window = window;
            this.slot = slot;
        }

        @Override public void fromBytes(ByteBuf buf) {
            window = buf.readInt();
            slot = buf.readInt();
        }

        @Override public void toBytes(ByteBuf buf) {
            buf.writeInt(window);
            buf.writeInt(slot);
        }

        public static final class Handler implements IMessageHandler<PackClick, IMessage> {
            @Override public IMessage onMessage(PackClick message, MessageContext context) {
                EntityPlayerMP player = context.getServerHandler().player;
                player.getServerWorld().addScheduledTask(() -> {
                    Container open = player.openContainer;
                    if (open == null || open.windowId != message.window || message.slot < 0 || message.slot >= open.inventorySlots.size()) return;
                    Slot slot = open.getSlot(message.slot);
                    if (ClassicPack.click(slot, player)) {
                        open.detectAndSendChanges();
                        player.updateHeldItem();
                    }
                });
                return null;
            }
        }
    }

    static final List<String> NAMES = Arrays.asList("roadbed", "setts", "paving_bricks");
}
