package dev.fourwinds.roads;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Predicate;
import net.fabricmc.fabric.api.client.itemgroup.FabricItemGroupBuilder;
import net.fabricmc.fabric.api.command.v1.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleFactory;
import net.fabricmc.fabric.api.gamerule.v1.GameRuleRegistry;
import net.fabricmc.fabric.api.object.builder.v1.block.FabricBlockSettings;
import net.fabricmc.fabric.api.tool.attribute.v1.FabricToolTags;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Material;
import net.minecraft.world.level.material.MaterialColor;

/**
 * The rammers' side of Fabric 1.16.5: registering, the server's events, and asking the claim mods.
 *
 * <p>Fabric has no event for a block a player places, so every block a rammer changes, the ground it turns into road
 * as well as the blocks it digs out, is first asked as a break by the player ({@code PlayerBlockBreakEvents.BEFORE}),
 * the event claim mods on Fabric refuse a break with, as on the newer versions. Spawn protection and the world border
 * are asked by {@link RoadLaying} itself on every loader.
 */
final class ToolLoader {
    private static final Map<String,GameRules.Key<GameRules.BooleanValue>> RULES = new HashMap<>();
    private static volatile Runnable placed = () -> {};
    /** The creative tab, "Four Winds Roadworks": the rammers, the pack and the paving, in that order. */
    private static CreativeModeTab tab;

    private ToolLoader() {}

    static void register() {
        RoadTools.init();
        tab = FabricItemGroupBuilder.create(FourWinds.id("roadworks"))
                .icon(() -> new ItemStack(RoadTools.rammer(RoadGrade.ROAD)))
                .appendItems(stacks -> { for (Item item : RoadTools.tabItems()) stacks.add(new ItemStack(item)); })
                .build();
        RoadTools.registerBlocks((name, block) -> Registry.register(Registry.BLOCK, FourWinds.id(name), block));
        RoadTools.registerItems((name, item) -> Registry.register(Registry.ITEM, FourWinds.id(name), item));
        ServerTickEvents.END_SERVER_TICK.register(RoadTools::serverTick);
        CommandRegistrationCallback.EVENT.register((dispatcher, dedicated) -> RoadTools.registerCommands(dispatcher));
        ServerLifecycleEvents.SERVER_STARTING.register(server -> RoadTools.serverStarting());
        ServerLifecycleEvents.SERVER_STARTED.register(RoadTools::serverStarted);
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> RoadTools.serverStopped());
    }

    // ---- what the blocks and items are made with --------------------------------------------------------------

    /** Earth roads dig as earth does, by shovel; paved ones need a pickaxe, as stone does. */
    static BlockBehaviour.Properties roadProperties(RoadGrade grade) {
        FabricBlockSettings settings = FabricBlockSettings.of(grade.rock ? Material.STONE : Material.DIRT,
                grade == RoadGrade.TRACK ? MaterialColor.DIRT : MaterialColor.STONE).strength(grade.strength())
                .sounds(grade.rock ? SoundType.STONE : SoundType.GRAVEL)
                .breakByTool(grade.rock ? FabricToolTags.PICKAXES : FabricToolTags.SHOVELS);
        return grade.rock ? settings.requiresTool() : settings;
    }

    static Item.Properties itemProperties() { return new Item.Properties().tab(tab); }

    static boolean hasBlockEntity(BlockState state) { return state.getBlock() instanceof EntityBlock; }

    // ---- the game rule ---------------------------------------------------------------------------------------

    static void gameRule(String name, boolean value) {
        RULES.put(name, GameRuleRegistry.register(name, GameRules.Category.MISC, GameRuleFactory.createBooleanRule(value)));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().getBoolean(RULES.get(name)); }

    // ---- the claim mods ------------------------------------------------------------------------------------

    /** The player may break this block by hand here: Fabric's {@code BEFORE} break event, which claim mods refuse. */
    static boolean mayBreak(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state) {
        return PlayerBlockBreakEvents.BEFORE.invoker().beforeBlockBreak(level, player, pos, state, level.getBlockEntity(pos));
    }

    /** Sets a block where the player may break what is there now (see the class comment). */
    static int place(ServerLevel level, ServerPlayer player, BlockPos pos, BlockState state, int flags) {
        placed.run();
        if (!mayBreak(level, player, pos, level.getBlockState(pos))) return RammerPlatform.REFUSED;
        return level.setBlock(pos, state, flags) ? RammerPlatform.PLACED : RammerPlatform.NOT_SET;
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
