package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.saveddata.SavedData;

/** The rammers' calls into Minecraft 1.21.1 that differ between versions. */
final class ToolApi {
    static final ResourceKey<? extends net.minecraft.core.Registry<Item>> ITEM = Registries.ITEM;
    /** Registries besides blocks and items that {@link #register} adds to, for a loader that registers directly. */
    static final List<ResourceKey<? extends net.minecraft.core.Registry<?>>> EXTRA = List.of(Registries.DATA_COMPONENT_TYPE);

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

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registries.ITEM, FourWinds.id(path)); }

    /** This version's own registrations: the pack's data component. */
    static void register(ResourceKey<?> registry, BiConsumer<String,Object> sink) {
        if (registry.equals(Registries.DATA_COMPONENT_TYPE)) sink.accept("paving_pack", PACK_CONTENTS);
    }

    // A road block stays where it was laid: a piston would part it from the ground kept with the chunk.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of().mapColor(stoneColour ? MapColor.STONE : MapColor.DIRT)
                .strength(strength).sound(paved ? SoundType.STONE : SoundType.GRAVEL).pushReaction(PushReaction.BLOCK);
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) { return new Item.Properties(); }
    static Item.Properties rammerProperties(String name, int durability) { return new Item.Properties().durability(durability); }

    // ---- the pack --------------------------------------------------------------------------------------------

    private static Paving.Stored stored(String id, int count) {
        var location = ResourceLocation.tryParse(id);
        Item item = location == null ? Items.AIR : BuiltInRegistries.ITEM.get(location);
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
        if (custom == null || !custom.contains(PACK_KEY)) return Paving.Contents.EMPTY;
        ListTag list = custom.copyTag().getList(PACK_KEY, Tag.TAG_COMPOUND);
        var out = new java.util.ArrayList<Paving.Stored>();
        for (int i = 0; i < list.size(); i++) {
            var entry = list.getCompound(i);
            int count = entry.getInt("count");
            if (count > 0) out.add(stored(entry.getString("id"), count));
        }
        return known(out);
    }

    static void setContents(ItemStack pack, Paving.Contents contents) {
        var custom = pack.get(DataComponents.CUSTOM_DATA);
        if (custom != null && custom.contains(PACK_KEY)) CustomData.update(DataComponents.CUSTOM_DATA, pack, tag -> tag.remove(PACK_KEY));
        if (contents.stored().isEmpty()) pack.remove(PACK_CONTENTS); else pack.set(PACK_CONTENTS, contents);
    }

    /** Nothing named, enchanted or otherwise changed. */
    static boolean plain(ItemStack stack) { return stack.getComponentsPatch().isEmpty(); }

    static int maxStack(Item item) { return item.getDefaultMaxStackSize(); }

    // ---- the player and the server ---------------------------------------------------------------------------

    static NonNullList<ItemStack> mainItems(Player player) { return player.getInventory().items; }
    static NonNullList<ItemStack> offhand(Player player) { return player.getInventory().offhand; }
    static boolean infinite(Player player) { return player.hasInfiniteMaterials(); }
    static String name(Player player) { return player.getGameProfile().getName(); }
    static Level level(Entity entity) { return entity.level(); }

    /** A line over the hotbar. */
    static void overlay(ServerPlayer player, Component text) { player.displayClientMessage(text, true); }

    /** Drops a stack at the player's feet, as when it does not fit the inventory. */
    static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false); }

    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        // A worn-out rammer counts as broken in the player's statistics, as any tool does (and as on 1.20.1).
        stack.hurtAndBreak(amount, level, player, item -> {
            player.awardStat(Stats.ITEM_BROKEN.get(item));
            broken.run();
        });
    }

    static double tickMillis(MinecraftServer server) { return server.getAverageTickTimeNanos() / 1e6; }

    static boolean operator(CommandSourceStack source) { return source.hasPermission(2); }

    static void reply(CommandSourceStack source, Component text, boolean broadcast) { source.sendSuccess(() -> text, broadcast); }

    // ---- saved data and chunk data ---------------------------------------------------------------------------

    /** Whether an operator turned the rammers off in this world. */
    static boolean loadSwitch(MinecraftServer server) { return switchData(server).off; }

    static void saveSwitch(MinecraftServer server, boolean off) {
        var data = switchData(server);
        data.off = off;
        data.setDirty();
    }

    private static SwitchData switchData(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(SwitchData::new, SwitchData::read, null),
                RammerSwitch.NAME);
    }

    private static final class SwitchData extends SavedData {
        boolean off;

        static SwitchData read(CompoundTag tag, HolderLookup.Provider registries) {
            var data = new SwitchData();
            data.off = tag.getBoolean("off");
            return data;
        }

        @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
            tag.putBoolean("off", off);
            return tag;
        }
    }

    static ListTag strings(CompoundTag tag, String key) { return tag.getList(key, Tag.TAG_STRING); }
    static String string(ListTag list, int i) { return list.getString(i); }

    static Block blockById(String id) {
        var location = ResourceLocation.tryParse(id);
        return location == null ? Blocks.AIR : BuiltInRegistries.BLOCK.getOptional(location).orElse(Blocks.AIR);
    }
}
