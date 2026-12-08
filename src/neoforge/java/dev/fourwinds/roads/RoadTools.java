package dev.fourwinds.roads;

import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * The rammers, the paving they use, the pack that carries it and the road blocks they lay, in a creative tab of their
 * own; and the game rule that turns the roads off. The paving is an item, not a block: it is only what the road is
 * made of, and is never placed.
 */
final class RoadTools {
    private static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(FourWinds.ID);
    private static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(FourWinds.ID);
    private static final Map<RoadGrade,DeferredBlock<LaidRoadBlock>> SURFACES = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,DeferredBlock<LaidRoadSlab>> SLABS = new EnumMap<>(RoadGrade.class);
    private static final Map<RoadGrade,DeferredItem<RammerItem>> RAMMERS = new EnumMap<>(RoadGrade.class);
    private static final DeferredRegister<CreativeModeTab> TABS = DeferredRegister.create(Registries.CREATIVE_MODE_TAB, FourWinds.ID);
    private static final DeferredRegister.DataComponents COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, FourWinds.ID);
    private static final Map<String,DeferredItem<Item>> MATERIALS = new LinkedHashMap<>();

    /** What a {@link PavingPack} holds. */
    static final DeferredHolder<DataComponentType<?>,DataComponentType<PavingPack.Contents>> PACK_CONTENTS =
            COMPONENTS.registerComponentType("paving_pack", builder -> builder
                    .persistent(PavingPack.Contents.CODEC).networkSynchronized(PavingPack.Contents.STREAM).cacheEncoding());
    static final DeferredItem<PavingPack> PACK = ITEMS.register("paving_pack", () -> new PavingPack(new Item.Properties()));

    /**
     * The game rule {@code generateFourWindsRoads}: false builds no road in the chunks generated from then on. It is on
     * the Game Rules screen when a world is created, for a single player world where only the rammers are wanted; a
     * server has {@code roads=false} in the settings file for the same.
     */
    static final GameRules.Key<GameRules.BooleanValue> GENERATE =
            GameRules.register("generateFourWindsRoads", GameRules.Category.MISC, GameRules.BooleanValue.create(true));

    static {
        // Paving: what the rammers lay their road with, one block for each block of road.
        for (String name : new String[] {"roadbed", "setts", "paving_bricks"})
            MATERIALS.put(name, ITEMS.registerSimpleItem(name));
        // The road: a full block and a half block of each grade, looking like the vanilla blocks the generated roads
        // are laid with. A paved road needs a pickaxe, as stone does.
        surface(RoadGrade.TRACK, () -> road(MapColor.DIRT, 0.8f, SoundType.GRAVEL));
        surface(RoadGrade.LANE, () -> road(MapColor.STONE, 0.8f, SoundType.GRAVEL));
        surface(RoadGrade.ROAD, () -> road(MapColor.STONE, 2.0f, SoundType.STONE).requiresCorrectToolForDrops());
        surface(RoadGrade.HIGHWAY, () -> road(MapColor.STONE, 1.5f, SoundType.STONE).requiresCorrectToolForDrops());
        // One durability for each block of road, and one for each block dug out or banked up.
        rammer(RoadGrade.TRACK, "wooden_rammer", 768);
        rammer(RoadGrade.LANE, "stone_rammer", 2048);
        rammer(RoadGrade.ROAD, "iron_rammer", 3072);
        rammer(RoadGrade.HIGHWAY, "diamond_rammer", 6144);
    }

    private RoadTools() {}

    // A road block stays where it was laid: a piston would part it from the ground kept with the chunk.
    private static BlockBehaviour.Properties road(MapColor colour, float strength, SoundType sound) {
        return BlockBehaviour.Properties.of().mapColor(colour).strength(strength).sound(sound).pushReaction(PushReaction.BLOCK);
    }

    private static void surface(RoadGrade grade, Supplier<BlockBehaviour.Properties> properties) {
        SURFACES.put(grade, BLOCKS.register(grade.surface, () -> new LaidRoadBlock(grade, properties.get())));
        SLABS.put(grade, BLOCKS.register(grade.surface + "_slab", () -> new LaidRoadSlab(grade, properties.get())));
    }

    private static void rammer(RoadGrade grade, String name, int durability) {
        RAMMERS.put(grade, ITEMS.register(name, () -> new RammerItem(grade, new Item.Properties().durability(durability))));
    }

    static LaidRoadBlock surface(RoadGrade grade) { return SURFACES.get(grade).get(); }
    static LaidRoadSlab slab(RoadGrade grade) { return SLABS.get(grade).get(); }
    static RammerItem rammer(RoadGrade grade) { return RAMMERS.get(grade).get(); }
    /** The paving block a grade's road is laid with. */
    static Item material(RoadGrade grade) { return MATERIALS.get(grade.material).get(); }

    static void register(IEventBus modBus) {
        // Declares the rammer settings before the settings file is first written.
        Objects.requireNonNull(RoadLaying.TOOLS);
        Objects.requireNonNull(RammerLog.LOG);
        RoadFeature.allowed = level -> level.getGameRules().getBoolean(GENERATE);
        BLOCKS.register(modBus);
        ITEMS.register(modBus);
        COMPONENTS.register(modBus);
        RoadBases.register(modBus);
        TABS.register("roadworks", () -> CreativeModeTab.builder()
                .title(Component.translatable("itemGroup.fourwindsroadworks"))
                .icon(() -> new ItemStack(rammer(RoadGrade.ROAD)))
                .displayItems((parameters, output) -> {
                    for (var item : RAMMERS.values()) output.accept(item.get());
                    output.accept(PACK.get());
                    for (var item : MATERIALS.values()) output.accept(item.get());
                })
                .build());
        TABS.register(modBus);
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(PlayerTickEvent.Post.class, event -> {
            if (event.getEntity() instanceof ServerPlayer player) RoadLaying.observe(player);
        });
        bus.addListener(ServerTickEvent.Post.class, event -> {
            RoadLaying.work(event.getServer());
            RoadBases.endOfTick();
        });
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent.class, event -> RoadLaying.forget(event.getEntity()));
        bus.addListener(RegisterCommandsEvent.class, RammerSwitch::register);
        bus.addListener(ServerStartedEvent.class, event -> RammerSwitch.load(event.getServer()));
        bus.addListener(ServerStoppedEvent.class, event -> {
            RoadLaying.clear();
            RammerSwitch.unload();
            RoadBases.endOfTick();
            RammerLog.close();
        });
        if (RammerCheck.ENABLED) bus.addListener(ServerStartedEvent.class, event -> RammerCheck.run(event.getServer()));
    }
}
