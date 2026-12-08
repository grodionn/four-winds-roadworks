package dev.fourwinds.roads;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;

/**
 * The rammers, the paving they use, the pack that carries it and the road blocks they lay, in a creative tab of their
 * own; and the game rule that turns the roads off. The paving is an item, not a block: it is only what the road is
 * made of, and is never placed.
 *
 * <p>The same on every loader. The loader calls {@link #init} when the mod is constructed, {@link #register} once for
 * each registry while it registers (blocks before items), and the server hooks below; {@link ToolLoader} is the
 * loader's side, {@link ToolApi} the Minecraft version's.
 */
final class RoadTools {
    private static final Map<RoadGrade,LaidRoadBlock> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,LaidRoadSlab> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,RammerItem> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final Map<String,Item> MATERIALS = new LinkedHashMap<>();
    /** Paving: what the rammers lay their road with, one block for each block of road. */
    private static final List<String> PAVING = List.of("roadbed", "setts", "paving_bricks");
    private static final Map<RoadGrade,String> RAMMER_NAMES = Map.of(RoadGrade.TRACK, "wooden_rammer",
            RoadGrade.LANE, "stone_rammer", RoadGrade.ROAD, "iron_rammer", RoadGrade.HIGHWAY, "diamond_rammer");
    /** One durability for each block of road, and one for each block dug out or banked up. */
    private static final Map<RoadGrade,Integer> DURABILITY = Map.of(RoadGrade.TRACK, 768, RoadGrade.LANE, 2048,
            RoadGrade.ROAD, 3072, RoadGrade.HIGHWAY, 6144);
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
        ToolLoader.gameRule(GENERATE, true);
        RoadFeature.allowed = level -> ToolLoader.gameRuleOn(level, GENERATE);
    }

    /** Registers what belongs in this registry: blocks, items, and whatever else this version keeps ({@link ToolApi}). */
    static void register(ResourceKey<?> registry, BiConsumer<String,Object> sink) {
        if (registry.equals(RoadApi.BLOCK)) {
            // The road: a full block and a half block of each grade, looking like the vanilla blocks the generated
            // roads are laid with. A paved road needs a pickaxe, as stone does.
            for (RoadGrade grade : RoadGrade.values()) {
                boolean paved = grade.rock;
                float strength = switch (grade) { case TRACK, LANE -> 0.8f; case ROAD -> 2.0f; case HIGHWAY -> 1.5f; };
                var surface = new LaidRoadBlock(grade, ToolApi.roadProperties(grade != RoadGrade.TRACK, strength, paved, grade.surface));
                var slab = new LaidRoadSlab(grade, ToolApi.roadProperties(grade != RoadGrade.TRACK, strength, paved, grade.surface + "_slab"));
                SURFACES.put(grade, surface);
                SLABS.put(grade, slab);
                sink.accept(grade.surface, surface);
                sink.accept(grade.surface + "_slab", slab);
            }
        } else if (registry.equals(ToolApi.ITEM)) {
            for (String name : PAVING) {
                var item = new Item(ToolApi.itemProperties(name));
                MATERIALS.put(name, item);
                sink.accept(name, item);
            }
            pack = new PavingPack(ToolApi.itemProperties("paving_pack"));
            sink.accept("paving_pack", pack);
            for (RoadGrade grade : RoadGrade.values()) {
                String name = RAMMER_NAMES.get(grade);
                var rammer = new RammerItem(grade, ToolApi.rammerProperties(name, DURABILITY.get(grade)));
                RAMMERS.put(grade, rammer);
                sink.accept(name, rammer);
            }
        }
        ToolApi.register(registry, sink);
    }

    /** The items of the creative tab, in order. */
    static List<Item> tabItems() {
        var out = new java.util.ArrayList<Item>(RAMMERS.values());
        out.add(pack);
        out.addAll(MATERIALS.values());
        return out;
    }

    static LaidRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade); }
    static LaidRoadSlab slab(RoadGrade grade) { return SLABS.get(grade); }
    static RammerItem rammer(RoadGrade grade) { return RAMMERS.get(grade); }
    /** The paving block a grade's road is laid with. */
    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material); }
    static Block anySurface() { return SURFACES.get(RoadGrade.TRACK); }

    // ---- server hooks, called by every loader ----------------------------------------------------------------

    static void serverStarted(MinecraftServer server) {
        RammerSwitch.load(server);
        if (RammerCheck.ENABLED) RammerCheck.run(server);
    }

    static void serverTick(MinecraftServer server) { RoadLaying.tick(server); }

    static void serverStopped() {
        RoadLaying.clear();
        RammerSwitch.unload();
        RoadBases.endOfTick();
        RammerLog.close();
    }
}
