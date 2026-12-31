package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.RoadApi;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.command.v1.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.fabricmc.fabric.api.object.builder.v1.block.FabricBlockSettings;
import net.fabricmc.fabric.api.tool.attribute.v1.FabricToolTags;
import net.fabricmc.fabric.impl.item.group.ItemGroupExtensions;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Material;
import net.minecraft.world.level.material.MaterialColor;

/**
 * Ask {@code PlayerBlockBreakEvents.BEFORE} about every block the rammer replaces. Claim mods can veto that
 * event on Fabric. {@link RoadLaying} checks spawn protection and the world border separately.
 */
public final class ToolLoader {
    static final int PLACED = 0, NOT_SET = 1, REFUSED = 2;
    private static final Map<String, GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();
    private static volatile Runnable placed = () -> {};

    private ToolLoader() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static void register() {
        RoadTools.init();
        // Construct the tab directly to keep the shared translation key. Fabric's builder would append a path.
        ((ItemGroupExtensions)CreativeModeTab.TAB_BUILDING_BLOCKS).fabric_expandArray();
        ToolApi.tab = new CreativeModeTab(CreativeModeTab.TABS.length - 1, FourWinds.ID) {
            @Override public ItemStack makeIcon() { return new ItemStack(RoadTools.rammer(RoadGrade.ROAD)); }
            @Override public void fillItemList(NonNullList<ItemStack> items) { ToolApi.fillTab(items); }
        };
        RoadTools.register(RoadApi.BLOCK, (name, value) -> Registry.register((Registry)Registry.BLOCK, FourWinds.id(name), value));
        RoadTools.register(ToolApi.ITEM, (name, value) -> Registry.register((Registry)Registry.ITEM, FourWinds.id(name), value));
        ServerTickEvents.END_SERVER_TICK.register(RoadTools::serverTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, dedicated) -> RammerSwitch.register(dispatcher));
        ServerLifecycleEvents.SERVER_STARTED.register(RoadTools::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RoadTools.serverStopped());
    }

    static void gameRule(String name, boolean value) {
        RULES.put(name, GameRuleRegistry.register(name, GameRules.Category.MISC, GameRuleFactory.createBooleanRule(value)));
    }

    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved) {
        FabricBlockSettings settings = FabricBlockSettings.of(paved ? Material.STONE : Material.DIRT,
                stoneColour ? MaterialColor.STONE : MaterialColor.DIRT).strength(strength)
                .sounds(paved ? SoundType.STONE : SoundType.GRAVEL)
                .breakByTool(paved ? FabricToolTags.PICKAXES : FabricToolTags.SHOVELS);
        return paved ? settings.requiresTool() : settings;
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().getBoolean(RULES.get(name)); }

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
