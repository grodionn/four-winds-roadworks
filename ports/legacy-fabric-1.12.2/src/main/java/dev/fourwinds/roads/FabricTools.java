package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.material.Material;
import net.minecraft.command.AbstractCommand;
import net.minecraft.command.CommandException;
import net.minecraft.command.CommandSource;
import net.minecraft.command.IncorrectUsageException;
import net.minecraft.enchantment.EnchantmentHelper;
import net.minecraft.enchantment.Enchantments;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.item.itemgroup.ItemGroup;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.TranslatableText;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.GameRuleManager;
import net.minecraft.world.PersistentState;
import net.minecraft.world.World;

/**
 * The rammers on Legacy Fabric 1.12.2, which has no mod loading API of its own: the items and the road blocks, which
 * mixins register with Minecraft's own; the item and block lists; the game rule, the command and the server's
 * events.
 *
 * <p>Item lists, the newer versions' item tags, are fixed here: the paving of a grade is our own paving item, a pack
 * takes roadbed, setts and paving bricks, a rammer is mended with planks (wooden), cobblestone (stone), iron ingots
 * (iron) or diamonds (diamond). The items sit in the Tools tab: Minecraft 1.12.2's creative screen has room for no
 * more tabs.
 */
public final class FabricTools {
    public static final String ID = "fourwindsroadworks";
    static final String GENERATE = "generateFourWindsRoads";
    /** The raw ids of the road blocks and the items: 1.12.2 saves blocks by number, so they stay the same. */
    public static final int FIRST_BLOCK = 500, FIRST_ITEM = 31900;
    private static final Map<RoadGrade,FabricRoadBlock> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,FabricRoadBlock> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,FabricRammer> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final Map<String,Item> MATERIALS = new LinkedHashMap<>();
    static FabricPack pack;

    private FabricTools() {}

    // ---- registering ---------------------------------------------------------------------------------------

    /** The road blocks by name, in the order of their raw ids; made once, when Minecraft registers its blocks. */
    public static Map<String,Block> blocks() {
        Objects.requireNonNull(RoadLaying.TOOLS);
        Objects.requireNonNull(RammerLog.LOG);
        Objects.requireNonNull(RoadConfig.ROADS);
        Objects.requireNonNull(RammerLists.SOFT);
        Map<String,Block> out = new LinkedHashMap<>();
        for (RoadGrade grade : RoadGrade.values()) {
            FabricRoadBlock surface = new FabricRoadBlock(grade, false), slab = new FabricRoadBlock(grade, true);
            SURFACES.put(grade, surface);
            SLABS.put(grade, slab);
            out.put(grade.surface, surface.setTranslationKey(ID + "." + grade.surface));
            out.put(grade.surface + "_slab", slab.setTranslationKey(ID + "." + grade.surface + "_slab"));
        }
        return out;
    }

    /** The items by name, in the order of their raw ids and of the Tools tab. */
    public static Map<String,Item> items() {
        Map<String,Item> out = new LinkedHashMap<>();
        for (RoadGrade grade : RoadGrade.values()) {
            FabricRammer rammer = new FabricRammer(grade);
            RAMMERS.put(grade, rammer);
            out.put(grade.rammer(), rammer);
        }
        out.put("paving_pack", pack = new FabricPack());
        for (String name : new String[]{"roadbed", "setts", "paving_bricks"}) {
            Item item = new Item();
            MATERIALS.put(name, item);
            out.put(name, item);
        }
        for (Map.Entry<String,Item> e : out.entrySet()) e.getValue().setTranslationKey(ID + "." + e.getKey()).setItemGroup(ItemGroup.TOOLS);
        return out;
    }

    /** Our recipes, read from {@code assets/fourwindsroadworks/recipes}, which Minecraft 1.12.2 does not read itself. */
    public static final List<String> RECIPES = Collections.unmodifiableList(java.util.Arrays.asList("roadbed", "setts",
            "paving_bricks", "paving_pack", "wooden_rammer", "stone_rammer", "iron_rammer", "diamond_rammer"));
    /** The advancements that unlock them in the recipe book, under {@code assets/fourwindsroadworks/advancements}. */
    public static final List<String> RECIPE_ADVANCEMENTS = Collections.unmodifiableList(java.util.Arrays.asList(
            "recipes/misc/roadbed", "recipes/misc/setts", "recipes/misc/paving_bricks", "recipes/tools/paving_pack",
            "recipes/tools/wooden_rammer", "recipes/tools/stone_rammer", "recipes/tools/iron_rammer", "recipes/tools/diamond_rammer"));

    /** Our items, in the order of the Tools tab. */
    public static List<Item> tabItems() {
        List<Item> out = new ArrayList<>(RAMMERS.values());
        out.add(pack);
        out.addAll(MATERIALS.values());
        return out;
    }

    static FabricRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade); }
    static FabricRoadBlock slab(RoadGrade grade) { return SLABS.get(grade); }
    static FabricRammer rammer(RoadGrade grade) { return RAMMERS.get(grade); }
    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material); }

    /** The unpaved road blocks, which a shovel digs fast. */
    public static List<Block> shovelled() {
        List<Block> out = new ArrayList<>();
        for (RoadGrade grade : RoadGrade.values()) if (!grade.rock) Collections.addAll(out, SURFACES.get(grade), SLABS.get(grade));
        return out;
    }

    static List<FabricRoadBlock> roadBlocks() {
        List<FabricRoadBlock> out = new ArrayList<>(SURFACES.values());
        out.addAll(SLABS.values());
        return out;
    }

    // ---- the lists -------------------------------------------------------------------------------------------

    static boolean isPaving(Item item, RoadGrade grade) { return item == material(grade); }
    static boolean packable(Item item) { return MATERIALS.containsValue(item); }

    static boolean repairs(RoadGrade grade, ItemStack material) {
        Item item = material.getItem();
        switch (grade) {
            case TRACK: return item == Item.fromBlock(Blocks.PLANKS);
            case LANE: return item == Item.fromBlock(Blocks.COBBLESTONE);
            case ROAD: return item == Items.IRON_INGOT;
            default: return item == Items.DIAMOND;
        }
    }

    /**
     * The newer versions' {@code rammer/soft}, {@code rammer/rock} and {@code rammer/never} tags: the lists in the
     * settings file, and the material of the block (ground, grass, sand, clay: soil of any mod). Never a block with a
     * block entity, never road, only a full block for the soil found by material.
     */
    static boolean workable(BlockState state, RoadGrade grade) {
        Block block = state.getBlock();
        if (block instanceof FabricRoadBlock || block.hasBlockEntity()) return false;
        Object name = Block.REGISTRY.getIdentifier(block);
        if (name == null) return false;
        String id = name.toString();
        int meta = block.getData(state);
        if (RammerLists.contains(RammerLists.NEVER, id, meta)) return false;
        if (RammerLists.contains(RammerLists.SOFT, id, meta)) return true;
        Material m = state.getMaterial();
        if ((m == Material.DIRT || m == Material.GRASS || m == Material.SAND || m == Material.CLAY) && state.method_11730()) return true;
        return grade.rock && RammerLists.contains(RammerLists.ROCK, id, meta);
    }

    // ---- drops -----------------------------------------------------------------------------------------------

    /** Drops being kept from the world instead of falling into it ({@code Block.onBlockBreak}), or null. */
    private static List<ItemStack> capturing;

    /** The items {@code drop} would have spilt into the world. */
    static List<ItemStack> capture(Runnable drop) {
        List<ItemStack> outer = capturing, out = new ArrayList<>();
        capturing = out;
        try {
            drop.run();
        } finally {
            capturing = outer;
        }
        return out;
    }

    /** Called for every item a block spills into the world: true when it was kept instead. */
    public static boolean captured(World world, ItemStack stack) {
        if (capturing == null || world.isClient || stack.isEmpty()) return false;
        capturing.add(stack);
        return true;
    }

    /** What a player with {@code tool} would get for breaking {@code state} here, as the block's harvest gives it. */
    static List<ItemStack> drops(World world, BlockPos pos, BlockState state, ItemStack tool) {
        Block block = state.getBlock();
        int fortune = EnchantmentHelper.getLevel(Enchantments.FORTUNE, tool);
        boolean silk = EnchantmentHelper.getLevel(Enchantments.SILK_TOUCH, tool) > 0 && ((Silk)block).fourwinds$silky();
        if (silk) {
            ItemStack drop = ((Silk)block).fourwinds$silkDrop(state);
            return drop.isEmpty() ? new ArrayList<>() : new ArrayList<>(Collections.singletonList(drop));
        }
        return capture(() -> block.dropAsItem(world, pos, state, fortune));
    }

    /** A block's silk touch, which 1.12.2 keeps protected: a mixin gives every block this. */
    public interface Silk {
        boolean fourwinds$silky();
        ItemStack fourwinds$silkDrop(BlockState state);
    }

    // ---- the game rule ---------------------------------------------------------------------------------------

    /**
     * The game rule {@code generateFourWindsRoads}: false builds no road in the chunks generated from then on.
     * Minecraft 1.12.2 has no Game Rules screen: it is set with {@code /gamerule}.
     */
    public static void addRule(GameRuleManager rules) {
        if (!rules.contains(GENERATE)) rules.addGameRule(GENERATE, "true", GameRuleManager.VariableType.BOOLEAN);
    }

    /** Roads are built in the chunks generated now: the settings file and the game rule both allow it. */
    public static boolean generate(World world) {
        GameRuleManager rules = world.getGameRules();
        return RoadConfig.ROADS.get() && (!rules.contains(GENERATE) || rules.getBoolean(GENERATE));
    }

    // ---- the command -----------------------------------------------------------------------------------------

    public static final class Rammers extends AbstractCommand {
        @Override public String getCommandName() { return "fourwinds"; }
        @Override public String getUsageTranslationKey(CommandSource sender) { return "/fourwinds rammers [on|off]"; }
        @Override public int getPermissionLevel() { return 2; }

        @Override public void method_3279(MinecraftServer server, CommandSource sender, String[] args) throws CommandException {
            if (args.length < 1 || args.length > 2 || !args[0].equals("rammers") || args.length == 2 && !args[1].equals("on") && !args[1].equals("off"))
                throw new IncorrectUsageException(getUsageTranslationKey(sender));
            RammerSwitch.Reply reply = (key, broadcast) -> {
                if (broadcast) run(sender, this, key);
                else sender.sendMessage(new TranslatableText(key));
            };
            if (args.length == 1) RammerSwitch.report(reply);
            else RammerSwitch.set(store(server), sender.getTranslationKey(), args[1].equals("off"), reply);
        }

        @Override public List<String> method_10738(MinecraftServer server, CommandSource sender, String[] args, BlockPos pos) {
            if (args.length == 1) return method_2894(args, "rammers");
            if (args.length == 2) return method_2894(args, "on", "off");
            return Collections.emptyList();
        }
    }

    /** Whether an operator turned the rammers off in this world: {@code data/fourwindsroadworks_rammers.dat}. */
    static RammerSwitch.Store store(MinecraftServer server) {
        ServerWorld overworld = server.getWorld(0);
        SwitchData found = (SwitchData)overworld.getPersistentStateManager().getOrCreate(SwitchData.class, RammerSwitch.NAME);
        if (found == null) overworld.getPersistentStateManager().replace(RammerSwitch.NAME, found = new SwitchData(RammerSwitch.NAME));
        SwitchData data = found;
        return new RammerSwitch.Store() {
            @Override public boolean load() { return data.off; }
            @Override public void save(boolean off) {
                data.off = off;
                data.markDirty();
            }
        };
    }

    public static final class SwitchData extends PersistentState {
        boolean off;

        public SwitchData(String name) { super(name); }

        @Override public void fromNbt(NbtCompound tag) { off = tag.getBoolean("off"); }

        @Override public NbtCompound toNbt(NbtCompound tag) {
            tag.putBoolean("off", off);
            return tag;
        }
    }

    // ---- the server's events -----------------------------------------------------------------------------------

    private static MinecraftServer started;

    /** Before the worlds load: the settings file. */
    public static void serverAboutToStart() { RoadConfig.load(); }

    /** The end of every server tick; the first one, the server has started. */
    public static void tick(MinecraftServer server) {
        if (started != server) {
            started = server;
            RammerSwitch.load(store(server));
            if (ClassicCheck.ENABLED) new FabricRammerCheck(server).run();
        }
        FabricToolApi.LAYING.tick(server);
    }

    public static void serverStopped() {
        started = null;
        FabricToolApi.LAYING.clear();
        RammerSwitch.unload();
        RoadBases.endOfTick();
        RammerLog.close();
    }
}
