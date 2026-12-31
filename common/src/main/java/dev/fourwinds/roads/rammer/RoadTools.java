package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.gen.RoadGeneration;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.travel.RoadTraders;
import dev.fourwinds.roads.travel.SignpostItem;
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
 * Register blocks before items on each loader. {@link ToolLoader} handles loader events and {@link ToolApi}
 * handles game version differences. Paving supplies are inventory items with no placeable block.
 */
public final class RoadTools {
    private static final Map<RoadGrade, LaidRoadBlock> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade, LaidRoadSlab> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade, RammerItem> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final Map<String, Item> MATERIALS = new LinkedHashMap<>();
    private static final List<String> PAVING = List.of("roadbed", "setts", "paving_bricks");
    private static final Map<RoadGrade, String> RAMMER_NAMES = Map.of(RoadGrade.TRACK, "wooden_rammer",
            RoadGrade.LANE, "stone_rammer", RoadGrade.ROAD, "iron_rammer", RoadGrade.HIGHWAY, "diamond_rammer");
    // Charge durability for each laid tile and each block dug or filled.
    private static final Map<RoadGrade, Integer> DURABILITY = Map.of(RoadGrade.TRACK, 768, RoadGrade.LANE, 2048,
            RoadGrade.ROAD, 3072, RoadGrade.HIGHWAY, 6144);
    static PavingPack pack;
    private static Item signpost;

    static final String GENERATE = "generateFourWindsRoads";

    private RoadTools() {}

    /** Force the rammer settings to register before the config template is written. */
    static void init() {
        Objects.requireNonNull(RoadLaying.TOOLS);
        Objects.requireNonNull(RammerLog.LOG);
        ToolLoader.gameRule(GENERATE, true);
        RoadGeneration.setRule(level -> ToolLoader.gameRuleOn(level, GENERATE));
    }

    static void register(ResourceKey<?> registry, BiConsumer<String, Object> sink) {
        if (PlainServer.ON) { // Game rules need registration even without tools on 26.1 and later.
            ToolApi.register(registry, sink);
            return;
        }
        if (registry.equals(RoadApi.BLOCK)) {
            for (RoadGrade grade : RoadGrade.values()) {
                boolean paved = grade.rock;
                float strength = switch (grade) {
                    case TRACK, LANE -> 0.8f;
                    case ROAD -> 2.0f;
                    case HIGHWAY -> 1.5f;
                };
                var surface = new LaidRoadBlock(grade,
                        ToolApi.roadProperties(grade != RoadGrade.TRACK, strength, paved, grade.surface));
                var slab = new LaidRoadSlab(grade,
                        ToolApi.roadProperties(grade != RoadGrade.TRACK, strength, paved, grade.surface + "_slab"));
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
            signpost = new SignpostItem(ToolApi.itemProperties("signpost").stacksTo(16));
            sink.accept("signpost", signpost);
        }
        ToolApi.register(registry, sink);
    }

    static List<Item> tabItems() {
        var out = new java.util.ArrayList<Item>(RAMMERS.values());
        out.add(pack);
        out.add(signpost);
        out.addAll(MATERIALS.values());
        return out;
    }

    static LaidRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade); }

    static LaidRoadSlab slab(RoadGrade grade) { return SLABS.get(grade); }

    static RammerItem rammer(RoadGrade grade) { return RAMMERS.get(grade); }

    /** Null until item registration finishes. */
    public static Item signpost() { return signpost; }

    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material); }

    static Block anySurface() { return SURFACES.get(RoadGrade.TRACK); }

    static void serverStarted(MinecraftServer server) {
        RammerSwitch.load(server);
        PlainServer.report();
        if (RammerCheck.ENABLED) RammerCheck.run(server);
    }

    static void serverTick(MinecraftServer server) {
        RoadLaying.tick(server);
        RoadTraders.tick(server);
    }

    static void serverStopped() {
        RoadNetwork.flushDumps();
        RoadLaying.clear();
        RoadTraders.clear();
        RammerSwitch.unload();
        RoadBases.endOfTick();
        RammerLog.close();
    }
}
