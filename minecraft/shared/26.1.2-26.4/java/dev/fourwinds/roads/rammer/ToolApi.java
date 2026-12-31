package dev.fourwinds.roads.rammer;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadVersion;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.travel.RoadMaps;
import dev.fourwinds.roads.travel.TraderTypes;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;

public final class ToolApi {
    static final ResourceKey<? extends net.minecraft.core.Registry<Item>> ITEM = Registries.ITEM;
    static final List<ResourceKey<? extends net.minecraft.core.Registry<?>>> EXTRA = List.of(
            Registries.DATA_COMPONENT_TYPE,
            Registries.GAME_RULE);

    /**
     * Store ids on disk so removing a mod invalidates only its own entries.
     * Use the item registry for network transfers.
     */
    private static final Codec<Paving.Stored> STORED = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("id").forGetter(s -> BuiltInRegistries.ITEM.getKey(s.item()).toString()),
            ExtraCodecs.POSITIVE_INT.fieldOf("count").forGetter(Paving.Stored::count)).apply(i, ToolApi::stored));
    private static final String PACK_KEY = FourWinds.ID + ":paving_pack";
    private static final StreamCodec<RegistryFriendlyByteBuf, Paving.Stored> STORED_STREAM = StreamCodec.composite(
            ByteBufCodecs.registry(Registries.ITEM), Paving.Stored::item, ByteBufCodecs.VAR_INT, Paving.Stored::count,
            Paving.Stored::new);
    static final DataComponentType<Paving.Contents> PACK_CONTENTS = DataComponentType.<Paving.Contents>builder()
            .persistent(STORED.listOf().xmap(ToolApi::known, Paving.Contents::stored))
            .networkSynchronized(
                    STORED_STREAM.apply(ByteBufCodecs.list()).map(Paving.Contents::new, Paving.Contents::stored))
            .cacheEncoding().build();

    /**
     * The shared code still uses names like {@code generateFourWindsRoads}. Registry paths must be lowercase,
     * so register it as {@code fourwindsroadworks:generate_four_winds_roads}.
     */
    private static final Map<String, GameRule<Boolean>> RULES = new LinkedHashMap<>();

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registries.ITEM, FourWinds.id(path)); }

    static void register(ResourceKey<?> registry, BiConsumer<String, Object> sink) {
        if (registry.equals(Registries.DATA_COMPONENT_TYPE) && !PlainServer.ON)
            sink.accept("paving_pack", PACK_CONTENTS);
        if (registry.equals(Registries.GAME_RULE)) RULES.forEach((name, rule) -> sink.accept(ruleId(name), rule));
    }

    static void gameRule(String name, boolean value) {
        RULES.put(name, ToolVersion.rule(value));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().get(RULES.get(name)); }

    static String ruleId(String name) { return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT); }

    // Moving the block with a piston would leave its original ground behind in the chunk data.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of().mapColor(stoneColour ? MapColor.STONE : MapColor.DIRT)
                .strength(strength).sound(ToolVersion.sound(paved))
                .pushReaction(RoadVersion.IMMOVABLE)
                .setId(ResourceKey.create(Registries.BLOCK, FourWinds.id(name)));
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, FourWinds.id(name)));
    }

    static Item.Properties rammerProperties(String name, int durability) {
        return itemProperties(name).durability(durability);
    }

    private static Paving.Stored stored(String id, int count) {
        var location = Identifier.tryParse(id);
        Item item = location == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(location);
        return new Paving.Stored(item, count); // Missing items become air. known() filters them out.
    }

    private static Paving.Contents known(List<Paving.Stored> stored) {
        return new Paving.Contents(stored.stream().filter(s -> s.item() != Items.AIR).toList());
    }

    static Paving.Contents contents(ItemStack pack) {
        var contents = pack.get(PACK_CONTENTS);
        if (contents != null) return contents;
        // Older packs from 1.20.1 keep their NBT in custom data after the upgrade.
        var custom = pack.get(DataComponents.CUSTOM_DATA);
        if (!holdsOldContents(custom)) return Paving.Contents.EMPTY;
        ListTag list = custom.copyTag().getListOrEmpty(PACK_KEY);
        var out = new java.util.ArrayList<Paving.Stored>();
        for (int i = 0; i < list.size(); i++) {
            var entry = list.getCompoundOrEmpty(i);
            int count = entry.getIntOr("count", 0);
            if (count > 0) out.add(stored(entry.getStringOr("id", ""), count));
        }
        return known(out);
    }

    // Read a copy of the tag. Only NeoForge still exposes contains(key) on custom data.
    private static boolean holdsOldContents(CustomData custom) {
        return custom != null && custom.copyTag().contains(PACK_KEY);
    }

    static void setContents(ItemStack pack, Paving.Contents contents) {
        var custom = pack.get(DataComponents.CUSTOM_DATA);
        if (holdsOldContents(custom)) CustomData.update(DataComponents.CUSTOM_DATA, pack, tag -> tag.remove(PACK_KEY));
        if (contents.stored().isEmpty())
            pack.remove(PACK_CONTENTS);
        else
            pack.set(PACK_CONTENTS, contents);
    }

    /** Only accept plain stacks. The pack stores item ids and counts, so it couldn't restore custom data. */
    static boolean plain(ItemStack stack) {
        return stack.getComponentsPatch().isEmpty();
    }

    static int maxStack(Item item) { return item.getDefaultMaxStackSize(); }

    static List<ItemStack> mainItems(Player player) { return player.getInventory().getNonEquipmentItems(); }

    /** Return the live stack so taking paving also updates the off hand. */
    static List<ItemStack> offhand(Player player) {
        return List.of(player.getOffhandItem());
    }

    static boolean infinite(Player player) { return player.hasInfiniteMaterials(); }

    static String name(Player player) { return player.getGameProfile().name(); }

    public static void overlay(ServerPlayer player, Component text) { player.sendOverlayMessage(text); }

    public static net.minecraft.world.level.Level level(net.minecraft.world.entity.Entity entity) { return entity.level(); }

    static void drop(ServerPlayer player, ItemStack stack) { RoadVersion.drop(player, stack); }

    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        // Report breakage for the player's item statistics.
        // The break callback receives an item up to 26.2 and a stack in 26.3.
        // Report the same item in either case.
        Item item = stack.getItem();
        stack.hurtAndBreak(amount, level, player, gone -> {
            player.awardStat(Stats.ITEM_BROKEN.get(item));
            broken.run();
        });
    }

    static double tickMillis(MinecraftServer server) { return server.getAverageTickTimeNanos() / 1e6; }

    public static boolean operator(CommandSourceStack source) { return ToolVersion.operator(source); }

    public static void reply(CommandSourceStack source, Component text, boolean broadcast) {
        source.sendSuccess(() -> text, broadcast);
    }

    public static Component hover(net.minecraft.network.chat.MutableComponent text, Component more) {
        return text.withStyle(style -> style.withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(more)));
    }

    public static void fail(CommandSourceStack source, Component text) { source.sendFailure(text); }

    public static Component click(net.minecraft.network.chat.MutableComponent text, String command, boolean run,
            Component hover) {
        return net.minecraft.network.chat.ComponentUtils.wrapInSquareBrackets(text).withStyle(style -> style
                .withColor(net.minecraft.ChatFormatting.GREEN)
                .withClickEvent(run ? new net.minecraft.network.chat.ClickEvent.RunCommand(command)
                        : new net.minecraft.network.chat.ClickEvent.SuggestCommand(command))
                .withHoverEvent(new net.minecraft.network.chat.HoverEvent.ShowText(hover)));
    }

    /**
     * Check the namespaced save first. If it's missing, carry over a disabled
     * switch from {@code data/fourwindsroadworks_rammers.dat} in a 1.21.1 world.
     */
    static boolean loadSwitch(MinecraftServer server) {
        var data = server.getDataStorage().get(SwitchData.TYPE);
        if (data != null) return data.off;
        boolean off = legacySwitch(server);
        if (off) saveSwitch(server, true);
        return off;
    }

    static void saveSwitch(MinecraftServer server, boolean off) {
        var data = server.getDataStorage().computeIfAbsent(SwitchData.TYPE);
        data.off = off;
        data.setDirty();
    }

    private static boolean legacySwitch(MinecraftServer server) {
        var file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(RammerSwitch.NAME + ".dat");
        if (!Files.isRegularFile(file)) return false;
        try {
            CompoundTag tag = NbtIo.readCompressed(file, NbtAccounter.unlimitedHeap());
            return RoadGame.boolOf(RoadGame.compoundOf(tag, "data"), "off");
        } catch (Exception e) {
            RammerLog.line("could not read the old switch " + file + ": " + e);
            return false;
        }
    }

    private static final class SwitchData extends SavedData {
        static final Codec<SwitchData> CODEC = RecordCodecBuilder.create(i -> i.group(
                Codec.BOOL.optionalFieldOf("off", false).forGetter(d -> d.off)).apply(i, SwitchData::new));
        // Command-storage fixes leave the mod's fields alone.
        static final SavedDataType<SwitchData> TYPE = new SavedDataType<>(FourWinds.id("rammers"),
                () -> new SwitchData(false),
                CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
        boolean off;

        SwitchData(boolean off) { this.off = off; }
    }

    static ListTag strings(CompoundTag tag, String key) { return tag.getListOrEmpty(key); }

    public static String string(ListTag list, int i) { return list.getStringOr(i, ""); }

    public static java.util.Set<String> keys(CompoundTag tag) { return tag.keySet(); }

    /** Include an English fallback for clients without the mod's translations. */
    public static final boolean FALLBACK = true;

    public static net.minecraft.network.chat.MutableComponent withEnglish(String key, Object... args) {
        return Component.translatableWithFallback(key, WorldPreview.raw(key), args);
    }

    public static Block blockById(String id) {
        var location = Identifier.tryParse(id);
        return location == null ? Blocks.AIR : BuiltInRegistries.BLOCK.getOptional(location).orElse(Blocks.AIR);
    }

    public static boolean traderSpawning(ServerLevel level) {
        return level.getGameRules().get(net.minecraft.world.level.gamerules.GameRules.SPAWN_WANDERING_TRADERS);
    }

    /** Match the vanilla trader's two-day despawn timer. */
    public static boolean spawnTrader(ServerLevel level, net.minecraft.core.BlockPos at, net.minecraft.core.BlockPos wander) {
        var trader = TraderTypes.WANDERING_TRADER.spawn(level, at, net.minecraft.world.entity.EntitySpawnReason.EVENT);
        if (trader == null) return false;
        trader.setDespawnDelay(48000);
        trader.setWanderTarget(wander);
        for (int i = 0; i < 2; i++) {
            var llama = TraderTypes.TRADER_LLAMA.spawn(level, at, net.minecraft.world.entity.EntitySpawnReason.EVENT);
            if (llama != null) llama.setLeashedTo(trader, true);
        }
        return true;
    }

    public static RoadMaps.Made roadMap(ServerLevel level, int x, int z, int scale, Component name) {
        var id = level.getFreeMapId();
        var data = net.minecraft.world.level.saveddata.maps.MapItemSavedData
                .createFresh(x, z, (byte) scale, false, false, level.dimension()).locked();
        level.setMapData(id, data);
        var stack = new ItemStack(net.minecraft.world.item.Items.FILLED_MAP);
        stack.set(net.minecraft.core.component.DataComponents.MAP_ID, id);
        stack.set(net.minecraft.core.component.DataComponents.ITEM_NAME, name);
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
                new net.minecraft.world.item.trading.ItemCost(net.minecraft.world.item.Items.EMERALD, emeralds), map,
                uses, xp, 0.2f);
    }
}
