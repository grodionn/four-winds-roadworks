package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.state.BlockState;

/**
 * The rammers' side of Fabric: registering, the server's events, and asking the claim mods.
 *
 * <p>Fabric has no event for a block a player places, so every block a rammer changes, the ground it turns into road
 * as well as the blocks it digs out, is first asked as a break by the player ({@code PlayerBlockBreakEvents.BEFORE}),
 * the event claim mods on Fabric refuse a break with. Spawn protection and the world border are asked by
 * {@link RoadLaying} itself on every loader.
 */
final class ToolLoader {
    /** What {@link #place} did. */
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String,GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();
    private static volatile Runnable placed = () -> {};

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    static void register() {
        RoadTools.init();
        List<ResourceKey<? extends Registry<?>>> keys = new ArrayList<>(List.of(Registries.BLOCK, Registries.ITEM));
        keys.addAll(ToolApi.EXTRA);
        for (var key : keys) {
            Registry registry = BuiltInRegistries.REGISTRY.get(key.location());
            RoadTools.register(key, (name, value) -> Registry.register(registry, FourWinds.id(name), value));
        }
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, FourWinds.id("roadworks"), FabricItemGroup.builder()
                .title(RoadGame.translated("itemGroup.fourwindsroadworks"))
                .icon(() -> new ItemStack(RoadTools.rammer(RoadGrade.ROAD)))
                .displayItems((parameters, output) -> RoadTools.tabItems().forEach(output::accept))
                .build());
        ServerTickEvents.END_SERVER_TICK.register(RoadTools::serverTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) -> RammerSwitch.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(RoadTools::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RoadTools.serverStopped());
    }

    static void gameRule(String name, boolean value) {
        RULES.put(name, GameRuleRegistry.register(name, GameRules.Category.MISC, GameRuleFactory.createBooleanRule(value)));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().getBoolean(RULES.get(name)); }

    /** The player may break this block by hand here: Fabric's {@code BEFORE} break event, which claim mods refuse. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, level.getBlockEntity(pos));
    }

    /** Sets a block where the player may break what is there now (see the class comment). */
    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        placed.run();
        if (!mayBreak(level, player, pos, level.getBlockState(pos))) return REFUSED;
        return level.setBlock(pos, state, flags) ? PLACED : NOT_SET;
    }

    // ---- for RammerCheck -------------------------------------------------------------------------------------

    static boolean modLoaded(String id) { return FabricLoader.getInstance().isModLoaded(id); }

    /** Counts the walker's breaks and placings, and refuses a placing where {@code claimed} says so. */
    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        placed = onPlace;
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
            if (player != walker) return true;
            onBreak.run();
            return !claimed.test(pos);
        });
    }
}
