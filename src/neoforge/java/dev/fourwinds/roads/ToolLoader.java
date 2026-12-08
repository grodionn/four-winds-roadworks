package dev.fourwinds.roads;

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
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.RegisterEvent;

/** The rammers' side of NeoForge: registering, the server's events, and asking the claim mods. */
final class ToolLoader {
    /** What {@link #place} did. */
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String,GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void register(IEventBus modBus) {
        RoadTools.init();
        modBus.addListener(RegisterEvent.class, event -> {
            ResourceKey<? extends Registry<?>> key = event.getRegistryKey();
            RoadTools.register(key, (name, value) -> event.register((ResourceKey)key, FourWinds.id(name), () -> value));
            if (key.equals(Registries.CREATIVE_MODE_TAB)) event.register(Registries.CREATIVE_MODE_TAB, FourWinds.id("roadworks"),
                    () -> CreativeModeTab.builder()
                            .title(RoadGame.translated("itemGroup.fourwindsroadworks"))
                            .icon(() -> new ItemStack(RoadTools.rammer(RoadGrade.ROAD)))
                            .displayItems((parameters, output) -> RoadTools.tabItems().forEach(output::accept))
                            .build());
        });
        var bus = NeoForge.EVENT_BUS;
        bus.addListener(ServerTickEvent.Post.class, event -> RoadTools.serverTick(event.getServer()));
        bus.addListener(RegisterCommandsEvent.class, event -> RammerSwitch.register(event.getDispatcher()));
        bus.addListener(ServerStartedEvent.class, event -> RoadTools.serverStarted(event.getServer()));
        bus.addListener(ServerStoppedEvent.class, event -> RoadTools.serverStopped());
    }

    static void gameRule(String name, boolean value) {
        RULES.put(name, GameRules.register(name, GameRules.Category.MISC, GameRules.BooleanValue.create(value)));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().getBoolean(RULES.get(name)); }

    /** The player may break this block by hand here: NeoForge's {@code BreakEvent}, which claim mods cancel. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return !NeoForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player)).isCanceled();
    }

    /** Sets a block as the player placing it would: an {@code EntityPlaceEvent}; a cancelled one puts the old block back. */
    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        // What is there is asked as a break first, as on Fabric: a claim mod may guard only placings into air (Open Parties
        // and Claims does), and the road replaces the ground.
        BlockState was = level.getBlockState(pos);
        if (!was.isAir() && !mayBreak(level, player, pos, was)) return REFUSED;
        BlockSnapshot before = BlockSnapshot.create(level.dimension(), level, pos, flags);
        if (!level.setBlock(pos, state, flags)) return NOT_SET;
        if (EventHooks.onBlockPlace(player, before, Direction.UP)) {
            before.restore(flags);
            return REFUSED;
        }
        return PLACED;
    }

    // ---- for RammerCheck -------------------------------------------------------------------------------------

    static boolean modLoaded(String id) { return ModList.get().isLoaded(id); }

    /** Counts the walker's breaks and placings, and refuses a placing where {@code claimed} says so. */
    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        NeoForge.EVENT_BUS.addListener(BlockEvent.BreakEvent.class, event -> { if (event.getPlayer() == walker) onBreak.run(); });
        NeoForge.EVENT_BUS.addListener(BlockEvent.EntityPlaceEvent.class, event -> {
            if (event.getEntity() != walker) return;
            onPlace.run();
            if (claimed.test(event.getPos())) event.setCanceled(true);
        });
    }
}
