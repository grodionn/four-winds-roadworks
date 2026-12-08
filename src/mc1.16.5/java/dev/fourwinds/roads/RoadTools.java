package dev.fourwinds.roads;

import com.mojang.brigadier.CommandDispatcher;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * The rammers, the paving they use, the pack that carries it and the road blocks they lay, in a creative tab of their
 * own; the game rule that turns the roads off; the command; and the server hooks. As on the newer versions, the same
 * on both loaders: {@link ToolLoader} calls {@link #init} when the mod is constructed, {@link #registerBlocks} and
 * {@link #registerItems} while it registers, and the hooks below.
 */
final class RoadTools {
    private static final Map<RoadGrade,LaidRoadBlock> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,LaidRoadSlab> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,RammerItem> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final Map<String,Item> MATERIALS = new LinkedHashMap<>();
    /** Paving: what the rammers lay their road with, one block for each block of road. */
    private static final String[] PAVING = {"roadbed", "setts", "paving_bricks"};
    static PavingPack pack;

    /**
     * The game rule {@code generateFourWindsRoads}: false builds no road in the chunks generated from then on. It is on
     * the Game Rules screen when a world is created, for a single player world where only the rammers are wanted; a
     * server has {@code roads=false} in the settings file for the same.
     */
    static final String GENERATE = "generateFourWindsRoads";

    private RoadTools() {}

    /** When the mod is constructed: the game rule, and the rammer settings declared before the file is written. */
    static void init() {
        Objects.requireNonNull(RoadLaying.TOOLS);
        Objects.requireNonNull(RammerLog.LOG);
        Objects.requireNonNull(RoadConfig.ROADS);
        ToolLoader.gameRule(GENERATE, true);
    }

    /** Roads are built in the chunks generated now: the settings file and the game rule both allow it. */
    static boolean generate(ServerLevel level) {
        return RoadConfig.ROADS.get() && ToolLoader.gameRuleOn(level, GENERATE);
    }

    // The road: a full block and a half block of each grade, looking like the vanilla blocks the generated roads are
    // laid with. A paved road needs a pickaxe, as stone does.
    static void registerBlocks(BiConsumer<String,Block> sink) {
        for (RoadGrade grade : RoadGrade.values()) {
            LaidRoadBlock surface = new LaidRoadBlock(grade, ToolLoader.roadProperties(grade));
            LaidRoadSlab slab = new LaidRoadSlab(grade, ToolLoader.roadProperties(grade));
            SURFACES.put(grade, surface);
            SLABS.put(grade, slab);
            sink.accept(grade.surface, surface);
            sink.accept(grade.surface + "_slab", slab);
        }
    }

    static void registerItems(BiConsumer<String,Item> sink) {
        for (String name : PAVING) {
            Item item = new Item(ToolLoader.itemProperties());
            MATERIALS.put(name, item);
            sink.accept(name, item);
        }
        pack = new PavingPack(ToolLoader.itemProperties());
        sink.accept("paving_pack", pack);
        for (RoadGrade grade : RoadGrade.values()) {
            RammerItem rammer = new RammerItem(grade, ToolLoader.itemProperties().durability(grade.durability()));
            RAMMERS.put(grade, rammer);
            sink.accept(grade.rammer(), rammer);
        }
    }

    /** The items of the creative tab, in order. */
    static List<Item> tabItems() {
        List<Item> out = new ArrayList<>(RAMMERS.values());
        out.add(pack);
        out.addAll(MATERIALS.values());
        return out;
    }

    static LaidRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade); }
    static LaidRoadSlab slab(RoadGrade grade) { return SLABS.get(grade); }
    static RammerItem rammer(RoadGrade grade) { return RAMMERS.get(grade); }
    /** The paving block a grade's road is laid with. */
    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material); }

    // ---- the command -------------------------------------------------------------------------------------------

    static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("fourwinds").then(Commands.literal("rammers")
                .requires(source -> source.hasPermission(2))
                .executes(context -> RammerSwitch.report(reply(context.getSource())))
                .then(Commands.literal("on").executes(context -> RammerSwitch.set(store(context.getSource().getServer()),
                        context.getSource().getTextName(), false, reply(context.getSource()))))
                .then(Commands.literal("off").executes(context -> RammerSwitch.set(store(context.getSource().getServer()),
                        context.getSource().getTextName(), true, reply(context.getSource()))))));
    }

    private static RammerSwitch.Reply reply(CommandSourceStack source) {
        return (key, broadcast) -> source.sendSuccess(new TranslatableComponent(key), broadcast);
    }

    /** Whether an operator turned the rammers off in this world: {@code data/fourwindsroadworks_rammers.dat}. */
    static RammerSwitch.Store store(MinecraftServer server) {
        SwitchData data = server.overworld().getDataStorage().computeIfAbsent(SwitchData::new, RammerSwitch.NAME);
        return new RammerSwitch.Store() {
            @Override public boolean load() { return data.off; }
            @Override public void save(boolean off) {
                data.off = off;
                data.setDirty();
            }
        };
    }

    private static final class SwitchData extends SavedData {
        boolean off;

        SwitchData() { super(RammerSwitch.NAME); }

        @Override public void load(CompoundTag tag) { off = tag.getBoolean("off"); }

        @Override public CompoundTag save(CompoundTag tag) {
            tag.putBoolean("off", off);
            return tag;
        }
    }

    // ---- server hooks, called by both loaders ----------------------------------------------------------------

    /** Before the worlds load: the settings file is read again. */
    static void serverStarting() { RoadConfig.load(); }

    static void serverStarted(MinecraftServer server) {
        RammerSwitch.load(store(server));
        if (RammerCheck.ENABLED) RammerCheck.run(server);
    }

    static void serverTick(MinecraftServer server) { ToolApi.LAYING.tick(server); }

    static void serverStopped() {
        ToolApi.LAYING.clear();
        RammerSwitch.unload();
        RoadBases.endOfTick();
        RammerLog.close();
    }

    static boolean overworld(Level level) { return level.dimension() == Level.OVERWORLD; }
}
