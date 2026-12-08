package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.NonNullList;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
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
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.level.saveddata.SavedData;

/** The rammers' calls into Minecraft 1.20.1 that differ between versions. */
final class ToolApi {
    static final ResourceKey<? extends net.minecraft.core.Registry<Item>> ITEM = Registries.ITEM;
    /** Registries besides blocks and items that {@link #register} adds to: none, as 1.20.1 has no data components. */
    static final List<ResourceKey<? extends net.minecraft.core.Registry<?>>> EXTRA = List.of();

    /**
     * What a {@link PavingPack} holds, in the stack's tag: a list of {@code {id: "<item>", count: <n>}}, the kind put
     * in last at the end. 1.21.1 keeps the same in the data component {@code fourwindsroadworks:paving_pack}.
     */
    private static final String PACK_CONTENTS = FourWinds.ID + ":paving_pack";

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registries.ITEM, FourWinds.id(path)); }

    /** This version's own registrations: none. */
    static void register(ResourceKey<?> registry, BiConsumer<String,Object> sink) {}

    // A road block stays where it was laid: a piston would part it from the ground kept with the chunk.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of().mapColor(stoneColour ? MapColor.STONE : MapColor.DIRT)
                .strength(strength).sound(paved ? SoundType.STONE : SoundType.GRAVEL).pushReaction(PushReaction.BLOCK);
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) { return new Item.Properties(); }
    static Item.Properties rammerProperties(String name, int durability) { return new Item.Properties().durability(durability); }

    // ---- the pack --------------------------------------------------------------------------------------------

    static Paving.Contents contents(ItemStack pack) {
        CompoundTag tag = pack.getTag();
        if (tag == null || !tag.contains(PACK_CONTENTS, Tag.TAG_LIST)) return Paving.Contents.EMPTY;
        ListTag list = tag.getList(PACK_CONTENTS, Tag.TAG_COMPOUND);
        var stored = new ArrayList<Paving.Stored>(list.size());
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            var id = ResourceLocation.tryParse(entry.getString("id"));
            Item item = id == null ? Items.AIR : BuiltInRegistries.ITEM.get(id);
            int count = entry.getInt("count");
            // An item whose mod was removed, or a count below one, is not read.
            if (item != Items.AIR && count > 0) stored.add(new Paving.Stored(item, count));
        }
        return new Paving.Contents(stored);
    }

    static void setContents(ItemStack pack, Paving.Contents contents) {
        if (contents.stored().isEmpty()) {
            pack.removeTagKey(PACK_CONTENTS);
            return;
        }
        var list = new ListTag();
        for (Paving.Stored s : contents.stored()) {
            var entry = new CompoundTag();
            entry.putString("id", BuiltInRegistries.ITEM.getKey(s.item()).toString());
            entry.putInt("count", s.count());
            list.add(entry);
        }
        pack.getOrCreateTag().put(PACK_CONTENTS, list);
    }

    /** Nothing named, enchanted or otherwise changed. */
    static boolean plain(ItemStack stack) { return !stack.hasTag(); }

    static int maxStack(Item item) { return item.getMaxStackSize(); }

    // ---- the player and the server ---------------------------------------------------------------------------

    static NonNullList<ItemStack> mainItems(Player player) { return player.getInventory().items; }
    static NonNullList<ItemStack> offhand(Player player) { return player.getInventory().offhand; }
    static boolean infinite(Player player) { return player.getAbilities().instabuild; }
    static String name(Player player) { return player.getGameProfile().getName(); }
    static void overlay(ServerPlayer player, Component text) { player.displayClientMessage(text, true); }
    static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false); }

    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        stack.hurtAndBreak(amount, player, p -> broken.run());
    }

    /** The mean of the last 100 ticks, in milliseconds, as on the other versions. */
    static double tickMillis(MinecraftServer server) {
        long sum = 0;
        for (long t : server.tickTimes) sum += t;
        return sum / (double)Math.min(100, Math.max(server.getTickCount(), 1)) / 1e6;
    }

    static net.minecraft.world.level.Level level(net.minecraft.world.entity.Entity entity) { return entity.level(); }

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
        return server.overworld().getDataStorage().computeIfAbsent(SwitchData::read, SwitchData::new, RammerSwitch.NAME);
    }

    private static final class SwitchData extends SavedData {
        boolean off;

        static SwitchData read(CompoundTag tag) {
            var data = new SwitchData();
            data.off = tag.getBoolean("off");
            return data;
        }

        @Override public CompoundTag save(CompoundTag tag) {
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
