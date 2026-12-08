package dev.fourwinds.roads;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.nio.file.Files;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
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
import net.minecraft.world.flag.FeatureFlagSet;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRuleCategory;
import net.minecraft.world.level.gamerules.GameRuleType;
import net.minecraft.world.level.gamerules.GameRuleTypeVisitor;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.level.storage.LevelResource;

/** The rammers' calls into Minecraft 26.x that differ between versions. */
final class ToolApi {
    static final ResourceKey<? extends net.minecraft.core.Registry<Item>> ITEM = Registries.ITEM;
    /** Registries besides blocks and items that {@link #register} adds to, for a loader that registers directly. */
    static final List<ResourceKey<? extends net.minecraft.core.Registry<?>>> EXTRA = List.of(Registries.DATA_COMPONENT_TYPE,
            Registries.GAME_RULE);

    /**
     * What a {@link PavingPack} holds, as the data component {@code fourwindsroadworks:paving_pack}: a list of item ids
     * and counts. An entry whose item is gone (its mod was removed) is left out and the rest is kept, as on 1.20.1.
     */
    private static final Codec<Paving.Stored> STORED = RecordCodecBuilder.create(i -> i.group(
            Codec.STRING.fieldOf("id").forGetter(s -> BuiltInRegistries.ITEM.getKey(s.item()).toString()),
            ExtraCodecs.POSITIVE_INT.fieldOf("count").forGetter(Paving.Stored::count)).apply(i, ToolApi::stored));
    private static final String PACK_KEY = FourWinds.ID + ":paving_pack";
    private static final StreamCodec<RegistryFriendlyByteBuf,Paving.Stored> STORED_STREAM = StreamCodec.composite(
            ByteBufCodecs.registry(Registries.ITEM), Paving.Stored::item, ByteBufCodecs.VAR_INT, Paving.Stored::count, Paving.Stored::new);
    static final DataComponentType<Paving.Contents> PACK_CONTENTS = DataComponentType.<Paving.Contents>builder()
            .persistent(STORED.listOf().xmap(ToolApi::known, Paving.Contents::stored))
            .networkSynchronized(STORED_STREAM.apply(ByteBufCodecs.list()).map(Paving.Contents::new, Paving.Contents::stored))
            .cacheEncoding().build();

    /**
     * The mod's game rules by their 1.21.1 name. Since 26.1 a game rule is a registry entry named by an identifier,
     * which cannot hold capitals: {@code generateFourWindsRoads} is {@code fourwindsroadworks:generate_four_winds_roads}.
     */
    private static final Map<String,GameRule<Boolean>> RULES = new LinkedHashMap<>();

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registries.ITEM, FourWinds.id(path)); }

    /** This version's own registrations: the pack's data component and the game rules. */
    static void register(ResourceKey<?> registry, BiConsumer<String,Object> sink) {
        if (registry.equals(Registries.DATA_COMPONENT_TYPE)) sink.accept("paving_pack", PACK_CONTENTS);
        if (registry.equals(Registries.GAME_RULE)) RULES.forEach((name, rule) -> sink.accept(ruleId(name), rule));
    }

    // ---- game rules ------------------------------------------------------------------------------------------

    /** A true-or-false game rule under Miscellaneous, made when the mod is constructed and registered with the rest. */
    static void gameRule(String name, boolean value) {
        RULES.put(name, new GameRule<>(GameRuleCategory.MISC, GameRuleType.BOOL, BoolArgumentType.bool(),
                GameRuleTypeVisitor::visitBoolean, Codec.BOOL, on -> on ? 1 : 0, value, FeatureFlagSet.of()));
    }

    static boolean gameRuleOn(ServerLevel level, String name) { return level.getGameRules().get(RULES.get(name)); }

    /** {@code generateFourWindsRoads} as an identifier's path: {@code generate_four_winds_roads}. */
    static String ruleId(String name) { return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT); }

    // ---- blocks and items ------------------------------------------------------------------------------------

    // A road block stays where it was laid: a piston would part it from the ground kept with the chunk.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of().mapColor(stoneColour ? MapColor.STONE : MapColor.DIRT)
                .strength(strength).sound(paved ? SoundType.STONE : SoundType.GRAVEL).pushReaction(RoadVersion.IMMOVABLE)
                .setId(ResourceKey.create(Registries.BLOCK, FourWinds.id(name)));
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) {
        return new Item.Properties().setId(ResourceKey.create(Registries.ITEM, FourWinds.id(name)));
    }

    static Item.Properties rammerProperties(String name, int durability) { return itemProperties(name).durability(durability); }

    // ---- the pack --------------------------------------------------------------------------------------------

    private static Paving.Stored stored(String id, int count) {
        var location = Identifier.tryParse(id);
        Item item = location == null ? Items.AIR : BuiltInRegistries.ITEM.getValue(location);
        return new Paving.Stored(item, count);   // air when the item is gone, left out by known()
    }

    private static Paving.Contents known(List<Paving.Stored> stored) {
        return new Paving.Contents(stored.stream().filter(s -> s.item() != Items.AIR).toList());
    }

    static Paving.Contents contents(ItemStack pack) {
        var contents = pack.get(PACK_CONTENTS);
        if (contents != null) return contents;
        // A pack from a 1.20.1 world: the game moved its tag into custom data on the way to 1.21.1.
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

    // Vanilla custom data has no contains(key) since 26.1 (NeoForge adds one back): a copy of the tag is asked.
    private static boolean holdsOldContents(CustomData custom) { return custom != null && custom.copyTag().contains(PACK_KEY); }

    static void setContents(ItemStack pack, Paving.Contents contents) {
        var custom = pack.get(DataComponents.CUSTOM_DATA);
        if (holdsOldContents(custom)) CustomData.update(DataComponents.CUSTOM_DATA, pack, tag -> tag.remove(PACK_KEY));
        if (contents.stored().isEmpty()) pack.remove(PACK_CONTENTS); else pack.set(PACK_CONTENTS, contents);
    }

    /** Nothing named, enchanted or otherwise changed. */
    static boolean plain(ItemStack stack) { return stack.getComponentsPatch().isEmpty(); }

    static int maxStack(Item item) { return item.getDefaultMaxStackSize(); }

    // ---- the player and the server ---------------------------------------------------------------------------

    static List<ItemStack> mainItems(Player player) { return player.getInventory().getNonEquipmentItems(); }
    /** The off hand: the stack itself, so that taking from it takes from the hand. */
    static List<ItemStack> offhand(Player player) { return List.of(player.getOffhandItem()); }
    static boolean infinite(Player player) { return player.hasInfiniteMaterials(); }
    static String name(Player player) { return player.getGameProfile().name(); }

    /** A line over the hotbar. */
    static void overlay(ServerPlayer player, Component text) { player.sendOverlayMessage(text); }
    static net.minecraft.world.level.Level level(net.minecraft.world.entity.Entity entity) { return entity.level(); }

    /** Drops a stack at the player's feet, as when it does not fit the inventory. */
    static void drop(ServerPlayer player, ItemStack stack) { RoadVersion.drop(player, stack); }

    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        // A worn-out rammer counts as broken in the player's statistics, as any tool does (and as on 1.20.1).
        // Since 26.3 the break callback is given the stack, before that the item: the item is taken here for both.
        Item item = stack.getItem();
        stack.hurtAndBreak(amount, level, player, gone -> {
            player.awardStat(Stats.ITEM_BROKEN.get(item));
            broken.run();
        });
    }

    static double tickMillis(MinecraftServer server) { return server.getAverageTickTimeNanos() / 1e6; }

    static boolean operator(CommandSourceStack source) { return Commands.hasPermission(Commands.LEVEL_GAMEMASTERS).test(source); }

    static void reply(CommandSourceStack source, Component text, boolean broadcast) { source.sendSuccess(() -> text, broadcast); }

    // ---- saved data and chunk data ---------------------------------------------------------------------------

    /**
     * Whether an operator turned the rammers off in this world. Since 26.1 saved data is named by an identifier and
     * kept in a folder of its namespace: {@code data/fourwindsroadworks/rammers.dat}. A world from 1.21.1 still has
     * its switch in {@code data/fourwindsroadworks_rammers.dat}, which is read once when there is no new one.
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
        // Saved data of a mod has no fixes of its own; command storage has none that touch these fields.
        static final SavedDataType<SwitchData> TYPE = new SavedDataType<>(FourWinds.id("rammers"), () -> new SwitchData(false),
                CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);
        boolean off;

        SwitchData(boolean off) { this.off = off; }
    }

    static ListTag strings(CompoundTag tag, String key) { return tag.getListOrEmpty(key); }
    static String string(ListTag list, int i) { return list.getStringOr(i, ""); }

    static Block blockById(String id) {
        var location = Identifier.tryParse(id);
        return location == null ? Blocks.AIR : BuiltInRegistries.BLOCK.getOptional(location).orElse(Blocks.AIR);
    }
}
