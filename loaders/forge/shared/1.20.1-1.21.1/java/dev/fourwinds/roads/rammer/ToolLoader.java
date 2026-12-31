package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadGame;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.RegisterEvent;
import net.minecraftforge.server.ServerLifecycleHooks;

public final class ToolLoader {
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String, GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void register(IEventBus modBus) {
        RoadTools.init();
        // Allow clients without the mod to join when the server has disabled modded content.
        if (PlainServer.ON) net.minecraftforge.fml.ModLoadingContext.get().registerExtensionPoint(
                net.minecraftforge.fml.IExtensionPoint.DisplayTest.class,
                () -> new net.minecraftforge.fml.IExtensionPoint.DisplayTest(
                        () -> net.minecraftforge.fml.IExtensionPoint.DisplayTest.IGNORESERVERONLY,
                        (version, network) -> true));
        modBus.addListener((RegisterEvent event) -> {
            ResourceKey<? extends Registry<?>> key = event.getRegistryKey();
            RoadTools.register(key,
                    (name, value) -> event.register((ResourceKey) key, FourWinds.id(name), () -> value));
            if (!PlainServer.ON && key.equals(Registries.CREATIVE_MODE_TAB))
                event.register(Registries.CREATIVE_MODE_TAB, FourWinds.id("roadworks"),
                        () -> CreativeModeTab.builder()
                                .title(RoadGame.translated("itemGroup.fourwindsroadworks"))
                                .icon(() -> new ItemStack(RoadTools.rammer(RoadGrade.ROAD)))
                                .displayItems((parameters, output) -> RoadTools.tabItems().forEach(output::accept))
                                .build());
        });
        var bus = MinecraftForge.EVENT_BUS;
        // PlainServer converts saved blocks and items. Ignore the missing registry entries only in that mode.
        if (PlainServer.ON) bus.addListener((net.minecraftforge.registries.MissingMappingsEvent event) -> {
            event.getMappings(net.minecraftforge.registries.ForgeRegistries.Keys.BLOCKS, FourWinds.ID)
                    .forEach(net.minecraftforge.registries.MissingMappingsEvent.Mapping::ignore);
            event.getMappings(net.minecraftforge.registries.ForgeRegistries.Keys.ITEMS, FourWinds.ID)
                    .forEach(net.minecraftforge.registries.MissingMappingsEvent.Mapping::ignore);
        });
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) RoadTools.serverTick(ServerLifecycleHooks.getCurrentServer());
        });
        bus.addListener((RegisterCommandsEvent event) -> RammerSwitch.register(event.getDispatcher()));
        bus.addListener((ServerStartedEvent event) -> RoadTools.serverStarted(event.getServer()));
        bus.addListener((ServerStoppedEvent event) -> RoadTools.serverStopped());
    }

    static void gameRule(String name, boolean value) {
        RULES.put(name, GameRules.register(name, GameRules.Category.MISC, GameRules.BooleanValue.create(value)));
    }

    static boolean gameRuleOn(ServerLevel level, String name) {
        return level.getGameRules().getBoolean(RULES.get(name));
    }

    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return !MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player));
    }

    /** Restore the snapshot if a placement listener vetoes the new road block. */
    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        // Some claim mods only guard placements into air. Ask about breaking the existing ground first.
        BlockState was = level.getBlockState(pos);
        if (!was.isAir() && !mayBreak(level, player, pos, was)) return REFUSED;
        BlockSnapshot before = BlockSnapshot.create(level.dimension(), level, pos, flags);
        if (!level.setBlock(pos, state, flags)) return NOT_SET;
        if (ForgeEventFactory.onBlockPlace(player, before, Direction.UP)) {
            before.restore(true, false);
            return REFUSED;
        }
        return PLACED;
    }

    public static boolean modLoaded(String id) { return ModList.get().isLoaded(id); }

    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.BreakEvent event) -> {
            if (event.getPlayer() == walker) onBreak.run();
        });
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent event) -> {
            if (event.getEntity() != walker) return;
            onPlace.run();
            if (claimed.test(event.getPos())) event.setCanceled(true);
        });
    }
}
