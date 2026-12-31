package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadGame;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.registry.RegistryAttribute;
import net.fabricmc.fabric.api.event.registry.RegistryAttributeHolder;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Ask {@code PlayerBlockBreakEvents.BEFORE} about every block the rammer replaces. Claim mods can veto that
 * event on Fabric. {@link RoadLaying} checks spawn protection and the world border separately.
 */
public final class ToolLoader {
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static volatile Runnable placed = () -> {};

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void register() {
        RoadTools.init();
        List<ResourceKey<? extends Registry<?>>> keys = new ArrayList<>(List.of(Registries.BLOCK, Registries.ITEM));
        keys.addAll(ToolApi.EXTRA);
        for (var key : keys) {
            Registry registry = BuiltInRegistries.REGISTRY.getValue(key.identifier());
            RoadTools.register(key, (name, value) -> Registry.register(registry, FourWinds.id(name), value));
        }
        if (!PlainServer.ON) Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, FourWinds.id("roadworks"), FabricCreativeModeTab.builder()
                .title(RoadGame.translated("itemGroup.fourwindsroadworks"))
                .icon(() -> new ItemStack(RoadTools.rammer(RoadGrade.ROAD)))
                .displayItems((parameters, output) -> RoadTools.tabItems().forEach(output::accept))
                .build());
        if (PlainServer.ON) ServerLifecycleEvents.SERVER_STARTING.register(server -> allowVanillaClients());
        ServerTickEvents.END_SERVER_TICK.register(RoadTools::serverTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, context, environment) -> RammerSwitch.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(RoadTools::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RoadTools.serverStopped());
    }

    private static void allowVanillaClients() {
        var rules = BuiltInRegistries.GAME_RULE;
        var attributes = RegistryAttributeHolder.get(rules);
        if (!attributes.hasAttribute(RegistryAttribute.SYNCED)) return;

        // Fabric syncs game rules since 26.4.1. Keep ours in the save even when the client doesn't know it.
        // OPTIONAL covers the entire registry. Only opt in if our rule is the sole addition at the end.
        var ours = FourWinds.id(ToolApi.ruleId(RoadTools.GENERATE));
        if (!ours.equals(rules.getKey(rules.byId(rules.size() - 1)))) return;
        for (var id : rules.keySet()) {
            if (!"minecraft".equals(id.getNamespace()) && !ours.equals(id)) return;
        }
        attributes.addAttribute(RegistryAttribute.OPTIONAL);
    }

    static void gameRule(String name, boolean value) { ToolApi.gameRule(name, value); }

    static boolean gameRuleOn(ServerLevel level, String name) { return ToolApi.gameRuleOn(level, name); }

    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, level.getBlockEntity(pos));
    }

    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        placed.run();
        if (!mayBreak(level, player, pos, level.getBlockState(pos))) return REFUSED;
        return level.setBlock(pos, state, flags) ? PLACED : NOT_SET;
    }

    public static boolean modLoaded(String id) { return FabricLoader.getInstance().isModLoaded(id); }

    static void watch(ServerPlayer walker, Runnable onBreak, Runnable onPlace, Predicate<BlockPos> claimed) {
        placed = onPlace;
        PlayerBlockBreakEvents.BEFORE.register((level, player, pos, state, entity) -> {
            if (player != walker) return true;
            onBreak.run();
            return !claimed.test(pos);
        });
    }
}
