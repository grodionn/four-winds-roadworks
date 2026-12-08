package dev.fourwinds.roads;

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

/** The rammers' side of Forge 1.18.2: registering, the server's events, and asking the claim mods. */
final class ToolLoader {
    /** What {@link #place} did. */
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String,GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();

    private ToolLoader() {}

    static void register(IEventBus modBus) {
        RoadTools.init();
        ToolApi.tab = new CreativeModeTab(FourWinds.ID) {
            @Override public ItemStack makeIcon() { return new ItemStack(RoadTools.rammer(RoadGrade.ROAD)); }
            @Override public void fillItemList(NonNullList<ItemStack> items) { ToolApi.fillTab(items); }
        };
        modBus.addGenericListener(Block.class, (RegistryEvent.Register<Block> event) -> RoadTools.register(RoadApi.BLOCK,
                (name, value) -> event.getRegistry().register(((Block)value).setRegistryName(FourWinds.id(name)))));
        modBus.addGenericListener(Item.class, (RegistryEvent.Register<Item> event) -> RoadTools.register(ToolApi.ITEM,
                (name, value) -> event.getRegistry().register(((Item)value).setRegistryName(FourWinds.id(name)))));
        var bus = MinecraftForge.EVENT_BUS;
        bus.addListener((TickEvent.ServerTickEvent event) -> {
            if (event.phase == TickEvent.Phase.END) RoadTools.serverTick(ServerLifecycleHooks.getCurrentServer());
        });
        bus.addListener((RegisterCommandsEvent event) -> RammerSwitch.register(event.getDispatcher()));
        bus.addListener((ServerStartedEvent event) -> RoadTools.serverStarted(event.getServer()));
        bus.addListener((ServerStoppedEvent event) -> RoadTools.serverStopped());
    }

    // GameRules.BooleanValue.create(boolean) is not public on this Forge; its SRG name is m_46250_.
    @SuppressWarnings("unchecked")
    static void gameRule(String name, boolean value) {
        GameRules.Type<GameRules.BooleanValue> type;
        try {
            type = (GameRules.Type<GameRules.BooleanValue>)ObfuscationReflectionHelper
                    .findMethod(GameRules.BooleanValue.class, "m_46250_", boolean.class).invoke(null, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot make the game rule " + name, e);
        }
        RULES.put(name, GameRules.register(name, GameRules.Category.MISC, type));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().getBoolean(RULES.get(name)); }

    /** The player may break this block by hand here: Forge's {@code BreakEvent}, which claim mods cancel. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return !MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, pos, state, player));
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

    static boolean modLoaded(String id) { return ModList.get().isLoaded(id); }

    /** Counts the walker's breaks and placings, and refuses a placing where {@code claimed} says so. */
    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.BreakEvent event) -> { if (event.getPlayer() == walker) onBreak.run(); });
        MinecraftForge.EVENT_BUS.addListener((BlockEvent.EntityPlaceEvent event) -> {
            if (event.getEntity() != walker) return;
            onPlace.run();
            if (claimed.test(event.getPos())) event.setCanceled(true);
        });
    }
}
