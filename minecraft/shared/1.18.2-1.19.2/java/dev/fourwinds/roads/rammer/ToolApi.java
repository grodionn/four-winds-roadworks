package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.travel.RoadMaps;
import dev.fourwinds.roads.travel.TraderTypes;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.NonNullList;
import net.minecraft.core.Registry;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.Material;
import net.minecraft.world.level.saveddata.SavedData;

/**
 * Pack NBT stores item ids and counts with the most recent entry last.
 * The rammer's working flag also controls the glint.
 */
public final class ToolApi {
    static final ResourceKey<? extends Registry<Item>> ITEM = Registry.ITEM_REGISTRY;
    static final List<ResourceKey<? extends Registry<?>>> EXTRA = List.of();
    static final String PACK = FourWinds.ID + ":paving_pack";
    static final String WORKING = FourWinds.ID + ":working";
    /** Create the creative tab before constructing items. Their properties hold the tab directly. */
    static CreativeModeTab tab;

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registry.ITEM_REGISTRY, FourWinds.id(path)); }

    static void register(ResourceKey<?> registry, BiConsumer<String, Object> sink) {}

    // The material controls map colour. LaidRoadBlock blocks pistons to keep the saved ground in place.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of(stoneColour ? Material.STONE : Material.DIRT)
                .strength(strength).sound(paved ? SoundType.STONE : SoundType.GRAVEL);
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) { return new Item.Properties().tab(tab); }

    static Item.Properties rammerProperties(String name, int durability) {
        return new Item.Properties().tab(tab).durability(durability);
    }

    static void fillTab(NonNullList<ItemStack> out) {
        for (Item item : RoadTools.tabItems())
            out.add(new ItemStack(item));
    }

    static Paving.Contents contents(ItemStack pack) {
        CompoundTag tag = pack.getTag();
        if (tag == null || !tag.contains(PACK, Tag.TAG_LIST)) return Paving.Contents.EMPTY;
        ListTag list = tag.getList(PACK, Tag.TAG_COMPOUND);
        var stored = new ArrayList<Paving.Stored>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            var id = ResourceLocation.tryParse(entry.getString("id"));
            Item item = id == null ? Items.AIR : Registry.ITEM.get(id);
            int count = entry.getInt("count");
            if (item != Items.AIR && count > 0) stored.add(new Paving.Stored(item, count));
        }
        return new Paving.Contents(stored);
    }

    static void setContents(ItemStack pack, Paving.Contents contents) {
        if (contents.stored().isEmpty()) {
            pack.removeTagKey(PACK);
            return;
        }
        var list = new ListTag();
        for (Paving.Stored s : contents.stored()) {
            var entry = new CompoundTag();
            entry.putString("id", Registry.ITEM.getKey(s.item()).toString());
            entry.putInt("count", s.count());
            list.add(entry);
        }
        pack.getOrCreateTag().put(PACK, list);
    }

    /** Only accept plain stacks. The pack stores item ids and counts, so it couldn't restore custom data. */
    static boolean plain(ItemStack stack) {
        return !stack.hasTag();
    }

    static int maxStack(Item item) { return item.getMaxStackSize(); }

    static boolean working(ItemStack stack) { return stack.getTag() != null && stack.getTag().getBoolean(WORKING); }

    static void setWorking(ItemStack stack, boolean working) {
        if (working)
            stack.getOrCreateTag().putBoolean(WORKING, true);
        else
            stack.removeTagKey(WORKING);
    }

    static NonNullList<ItemStack> mainItems(Player player) { return player.getInventory().items; }

    static NonNullList<ItemStack> offhand(Player player) { return player.getInventory().offhand; }

    static boolean infinite(Player player) { return player.getAbilities().instabuild; }

    static String name(Player player) { return player.getGameProfile().getName(); }

    public static void overlay(ServerPlayer player, Component text) { player.displayClientMessage(text, true); }

    static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false); }

    public static Level level(Entity entity) { return entity.level; }

    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        stack.hurtAndBreak(amount, player, p -> broken.run());
    }

    /** Skip unused entries in the tick history during the first 100 ticks. */
    static double tickMillis(MinecraftServer server) {
        long sum = 0;
        for (long t : server.tickTimes)
            sum += t;
        return sum / (double) Math.min(100, Math.max(server.getTickCount(), 1)) / 1e6;
    }

    public static boolean operator(CommandSourceStack source) { return source.hasPermission(2); }

    public static void reply(CommandSourceStack source, Component text, boolean broadcast) {
        source.sendSuccess(text, broadcast);
    }

    public static Component hover(net.minecraft.network.chat.MutableComponent text, Component more) {
        return text.withStyle(style -> style.withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, more)));
    }

    public static void fail(CommandSourceStack source, Component text) { source.sendFailure(text); }

    public static Component click(net.minecraft.network.chat.MutableComponent text, String command, boolean run,
            Component hover) {
        return net.minecraft.network.chat.ComponentUtils.wrapInSquareBrackets(text).withStyle(style -> style
                .withColor(net.minecraft.ChatFormatting.GREEN)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent(
                        run ? net.minecraft.network.chat.ClickEvent.Action.RUN_COMMAND
                                : net.minecraft.network.chat.ClickEvent.Action.SUGGEST_COMMAND,
                        command))
                .withHoverEvent(new net.minecraft.network.chat.HoverEvent(
                        net.minecraft.network.chat.HoverEvent.Action.SHOW_TEXT, hover)));
    }

    static boolean loadSwitch(MinecraftServer server) { return switchData(server).off; }

    static void saveSwitch(MinecraftServer server, boolean off) {
        var data = switchData(server);
        data.off = off;
        data.setDirty();
    }

    private static SwitchData switchData(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(SwitchData::read, SwitchData::new,
                RammerSwitch.NAME);
    }

    private static final class SwitchData extends SavedData {
        boolean off;

        static SwitchData read(CompoundTag tag) {
            var data = new SwitchData();
            data.off = tag.getBoolean("off");
            return data;
        }

        @Override
        public CompoundTag save(CompoundTag tag) {
            tag.putBoolean("off", off);
            return tag;
        }
    }

    static ListTag strings(CompoundTag tag, String key) { return tag.getList(key, Tag.TAG_STRING); }

    public static String string(ListTag list, int i) { return list.getString(i); }

    public static java.util.Set<String> keys(CompoundTag tag) { return tag.getAllKeys(); }

    /**
     * This version can't attach fallback text to a translation key.
     * Send the rendered English text to vanilla clients.
     */
    public static final boolean FALLBACK = false;

    public static net.minecraft.network.chat.MutableComponent withEnglish(String key, Object... args) {
        return RoadGame.literal(WorldPreview.english(key, args));
    }

    public static Block blockById(String id) {
        var location = ResourceLocation.tryParse(id);
        return location == null ? Blocks.AIR : Registry.BLOCK.getOptional(location).orElse(Blocks.AIR);
    }

    public static boolean traderSpawning(ServerLevel level) {
        return level.getGameRules().getBoolean(net.minecraft.world.level.GameRules.RULE_DO_TRADER_SPAWNING);
    }

    /** Match the vanilla trader's two-day despawn timer. */
    public static boolean spawnTrader(ServerLevel level, net.minecraft.core.BlockPos at, net.minecraft.core.BlockPos wander) {
        var trader = TraderTypes.WANDERING_TRADER.spawn(level, (CompoundTag) null, (Component) null, (Player) null, at,
                net.minecraft.world.entity.MobSpawnType.EVENT, false, false);
        if (trader == null) return false;
        trader.setDespawnDelay(48000);
        trader.setWanderTarget(wander);
        for (int i = 0; i < 2; i++) {
            var llama = TraderTypes.TRADER_LLAMA.spawn(level, (CompoundTag) null, (Component) null, (Player) null, at,
                    net.minecraft.world.entity.MobSpawnType.EVENT, false, false);
            if (llama != null) llama.setLeashedTo(trader, true);
        }
        return true;
    }

    public static RoadMaps.Made roadMap(ServerLevel level, int x, int z, int scale, Component name) {
        int id = level.getFreeMapId();
        var data = net.minecraft.world.level.saveddata.maps.MapItemSavedData
                .createFresh(x, z, (byte) scale, false, false, level.dimension()).locked();
        level.setMapData(net.minecraft.world.item.MapItem.makeKey(id), data);
        var stack = new ItemStack(net.minecraft.world.item.Items.FILLED_MAP);
        stack.getOrCreateTag().putInt("map", id);
        stack.setHoverName(name);
        return new RoadMaps.Made(stack, data);
    }

    /** Flag the edited pixels for players already holding the map. */
    public static void mapPainted(net.minecraft.world.level.saveddata.maps.MapItemSavedData data) {
        // Touch opposite corners to invalidate the full map for each player holding it.
        for (int[] corner : new int[][]{{0, 0}, {127, 127}}) {
            int i = corner[0] + corner[1] * 128;
            byte colour = data.colors[i];
            data.setColor(corner[0], corner[1], (byte) (colour ^ 1));
            data.setColor(corner[0], corner[1], colour);
        }
        data.setDirty();
    }

    public static net.minecraft.world.item.trading.MerchantOffer mapOffer(int emeralds, ItemStack map, int uses, int xp) {
        return new net.minecraft.world.item.trading.MerchantOffer(
                new ItemStack(net.minecraft.world.item.Items.EMERALD, emeralds), map, uses, xp, 0.2f);
    }
}
