package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadApi;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.NonNullList;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.RegistryEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.util.ObfuscationReflectionHelper;
import net.minecraftforge.server.ServerLifecycleHooks;

public final class ToolLoader {
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String, GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();

    private ToolLoader() {}

    public static void register(IEventBus modBus) {
        RoadTools.init();
        // Allow clients without the mod to join when the server has disabled modded content.
        if (PlainServer.ON) net.minecraftforge.fml.ModLoadingContext.get().registerExtensionPoint(
                net.minecraftforge.fml.IExtensionPoint.DisplayTest.class,
                () -> new net.minecraftforge.fml.IExtensionPoint.DisplayTest(
                        () -> net.minecraftforge.network.NetworkConstants.IGNORESERVERONLY,
                        (version, network) -> true));
        ToolApi.tab = new CreativeModeTab(FourWinds.ID) {
            @Override
            public ItemStack makeIcon() { return new ItemStack(RoadTools.rammer(RoadGrade.ROAD)); }

            @Override
            public void fillItemList(NonNullList<ItemStack> items) { ToolApi.fillTab(items); }
        };
        modBus.addGenericListener(Block.class, (RegistryEvent.Register<Block> event) -> RoadTools.register(
                RoadApi.BLOCK,
                (name, value) -> event.getRegistry().register(((Block) value).setRegistryName(FourWinds.id(name)))));
        modBus.addGenericListener(Item.class, (RegistryEvent.Register<Item> event) -> RoadTools.register(ToolApi.ITEM,
                (name, value) -> event.getRegistry().register(((Item) value).setRegistryName(FourWinds.id(name)))));
        var bus = MinecraftForge.EVENT_BUS;
        // PlainServer converts saved blocks and items. Ignore the missing registry entries only in that mode.
        if (PlainServer.ON) {
            bus.addGenericListener(Block.class, (RegistryEvent.MissingMappings<Block> event) -> event
                    .getMappings(FourWinds.ID).forEach(RegistryEvent.MissingMappings.Mapping::ignore));
            bus.addGenericListener(Item.class, (RegistryEvent.MissingMappings<Item> event) -> event
                    .getMappings(FourWinds.ID).forEach(RegistryEvent.MissingMappings.Mapping::ignore));
        }
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) RoadTools.serverTick(ServerLifecycleHooks.getCurrentServer());
        });
        bus.addListener((RegisterCommandsEvent event) -> RammerSwitch.register(event.getDispatcher()));
        bus.addListener((ServerStartedEvent event) -> RoadTools.serverStarted(event.getServer()));
        bus.addListener((ServerStoppedEvent event) -> RoadTools.serverStopped());
    }

    // The boolean rule factory is private on this Forge version. Its SRG name is m_46250_.
    @SuppressWarnings("unchecked")
    static void gameRule(String name, boolean value) {
        GameRules.Type<GameRules.BooleanValue> type;
        try {
            type = (GameRules.Type<GameRules.BooleanValue>) ObfuscationReflectionHelper
                    .findMethod(GameRules.BooleanValue.class, "m_46250_", boolean.class).invoke(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot make the game rule " + name, e);
        }
        RULES.put(name, GameRules.register(name, GameRules.Category.MISC, type));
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
