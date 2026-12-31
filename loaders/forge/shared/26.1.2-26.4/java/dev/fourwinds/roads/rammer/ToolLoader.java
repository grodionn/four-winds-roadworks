package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadGame;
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
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.Result;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.RegisterEvent;

public final class ToolLoader {
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void register(FMLJavaModLoadingContext context) {
        RoadTools.init();
        if (PlainServer.ON) {
            // Allow clients without the mod to join when the server has disabled modded content.
            context.registerExtensionPoint(
                    net.minecraftforge.fml.IExtensionPoint.DisplayTest.class,
                    () -> new net.minecraftforge.fml.IExtensionPoint.DisplayTest(
                            () -> net.minecraftforge.fml.IExtensionPoint.DisplayTest.IGNORESERVERONLY,
                            (version, network) -> true));
            // PlainServer converts saved blocks and items.
            // Ignore the missing registry entries only in that mode.
            net.minecraftforge.registries.MissingMappingsEvent.BUS.addListener(event -> {
                event.getMappings(net.minecraftforge.registries.ForgeRegistries.Keys.BLOCKS, FourWinds.ID)
                        .forEach(net.minecraftforge.registries.MissingMappingsEvent.Mapping::ignore);
                event.getMappings(net.minecraftforge.registries.ForgeRegistries.Keys.ITEMS, FourWinds.ID)
                        .forEach(net.minecraftforge.registries.MissingMappingsEvent.Mapping::ignore);
            });
        }
        RegisterEvent.getBus(context.getModBusGroup()).addListener(event -> {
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
        TickEvent.ServerTickEvent.Post.BUS.addListener(event -> RoadTools.serverTick(event.server()));
        RegisterCommandsEvent.BUS.addListener(event -> RammerSwitch.register(event.getDispatcher()));
        ServerStartedEvent.BUS.addListener(event -> RoadTools.serverStarted(event.getServer()));
        ServerStoppedEvent.BUS.addListener(event -> RoadTools.serverStopped());
    }

    static void gameRule(String name, boolean value) { ToolApi.gameRule(name, value); }

    static boolean gameRuleOn(ServerLevel level, String name) { return ToolApi.gameRuleOn(level, name); }

    /** Forge 26.x listeners can cancel the event or set its result to DENY. Honour both. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        var event = new BlockEvent.BreakEvent(level, pos, state, player, Result.DEFAULT);
        return !BlockEvent.BreakEvent.BUS.post(event) && !event.getResult().isDenied();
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

    public static boolean modLoaded(String id) { return ModList.isLoaded(id); }

    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        BlockEvent.BreakEvent.BUS.addListener(event -> { if (event.getPlayer() == walker) onBreak.run(); });
        BlockEvent.EntityPlaceEvent.BUS.addListener((Predicate<BlockEvent.EntityPlaceEvent>) event -> {
            if (event.getEntity() != walker) return false;
            onPlace.run();
            return claimed.test(event.getPos());
        });
    }
}
