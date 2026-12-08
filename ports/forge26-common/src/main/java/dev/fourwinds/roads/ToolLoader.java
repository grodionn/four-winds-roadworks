package dev.fourwinds.roads;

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
import net.minecraftforge.eventbus.api.bus.BusGroup;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.registries.RegisterEvent;

/**
 * The rammers' side of Forge: registering, the server's events, and asking the claim mods. Forge 26.x lets a break
 * be refused either way, by cancelling the {@code BreakEvent} or by setting its result to deny; both count.
 */
final class ToolLoader {
    /** What {@link #place} did. */
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void register(BusGroup modBus) {
        RoadTools.init();
        RegisterEvent.getBus(modBus).addListener(event -> {
            ResourceKey<? extends Registry<?>> key = event.getRegistryKey();
            RoadTools.register(key, (name, value) -> event.register((ResourceKey)key, FourWinds.id(name), () -> value));
            if (key.equals(Registries.CREATIVE_MODE_TAB)) event.register(Registries.CREATIVE_MODE_TAB, FourWinds.id("roadworks"),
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

    /** The player may break this block by hand here: Forge's {@code BreakEvent}, which claim mods cancel or deny. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        var event = new BlockEvent.BreakEvent(level, pos, state, player, Result.DEFAULT);
        return !BlockEvent.BreakEvent.BUS.post(event) && !event.getResult().isDenied();
    }

    /** Sets a block as the player placing it would: an {@code EntityPlaceEvent}; a cancelled one puts the old block back. */
    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        // What is there is asked as a break first, as on Fabric: a claim mod may guard only placings into air (Open Parties
        // and Claims does), and the road replaces the ground.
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

    // ---- for RammerCheck -------------------------------------------------------------------------------------

    static boolean modLoaded(String id) { return ModList.isLoaded(id); }

    /** Counts the walker's breaks and placings, and refuses a placing where {@code claimed} says so. */
    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        BlockEvent.BreakEvent.BUS.addListener(event -> { if (event.getPlayer() == walker) onBreak.run(); });
        BlockEvent.EntityPlaceEvent.BUS.addListener((Predicate<BlockEvent.EntityPlaceEvent>)event -> {
            if (event.getEntity() != walker) return false;
            onPlace.run();
            return claimed.test(event.getPos());
        });
    }
}
