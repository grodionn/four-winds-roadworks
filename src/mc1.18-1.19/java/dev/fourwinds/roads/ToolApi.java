package dev.fourwinds.roads;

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
 * The rammers' calls into Minecraft 1.18.2 and 1.19.2 that differ between versions.
 *
 * <p>These versions have no data components: what a paving pack holds is kept in the item's NBT under
 * {@link #PACK} (a list of {@code {id, count}}, the kind put in last at the end), and a working rammer carries
 * {@link #WORKING} and glints by {@link RammerItem#isFoil}.
 */
final class ToolApi {
    static final ResourceKey<? extends Registry<Item>> ITEM = Registry.ITEM_REGISTRY;
    /** Registries besides blocks and items that {@link #register} adds to, for a loader that registers directly. */
    static final List<ResourceKey<? extends Registry<?>>> EXTRA = List.of();
    /** The item NBT key of what a paving pack holds. */
    static final String PACK = FourWinds.ID + ":paving_pack";
    /** The item NBT key that marks a rammer at work. */
    static final String WORKING = FourWinds.ID + ":working";
    /** The creative tab, made by the loader before the items are; every item of ours is in it. */
    static CreativeModeTab tab;

    private ToolApi() {}

    static TagKey<Item> itemTag(String path) { return TagKey.create(Registry.ITEM_REGISTRY, FourWinds.id(path)); }

    /** This version's own registrations: none. */
    static void register(ResourceKey<?> registry, BiConsumer<String,Object> sink) {}

    // A road block stays where it was laid: a piston would part it from the ground kept with the chunk
    // (LaidRoadBlock#getPistonPushReaction). The material gives the map colour.
    static BlockBehaviour.Properties roadProperties(boolean stoneColour, float strength, boolean paved, String name) {
        var properties = BlockBehaviour.Properties.of(stoneColour ? Material.STONE : Material.DIRT)
                .strength(strength).sound(paved ? SoundType.STONE : SoundType.GRAVEL);
        return paved ? properties.requiresCorrectToolForDrops() : properties;
    }

    static Item.Properties itemProperties(String name) { return new Item.Properties().tab(tab); }
    static Item.Properties rammerProperties(String name, int durability) { return new Item.Properties().tab(tab).durability(durability); }

    /** The creative tab's items, in order, for a tab that lists them itself. */
    static void fillTab(NonNullList<ItemStack> out) {
        for (Item item : RoadTools.tabItems()) out.add(new ItemStack(item));
    }

    // ---- the pack --------------------------------------------------------------------------------------------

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

    /** Nothing named, enchanted or otherwise changed. */
    static boolean plain(ItemStack stack) { return !stack.hasTag(); }

    static int maxStack(Item item) { return item.getMaxStackSize(); }

    // ---- the rammer ------------------------------------------------------------------------------------------

    static boolean working(ItemStack stack) { return stack.getTag() != null && stack.getTag().getBoolean(WORKING); }

    static void setWorking(ItemStack stack, boolean working) {
        if (working) stack.getOrCreateTag().putBoolean(WORKING, true); else stack.removeTagKey(WORKING);
    }

    // ---- the player and the server ---------------------------------------------------------------------------

    static NonNullList<ItemStack> mainItems(Player player) { return player.getInventory().items; }
    static NonNullList<ItemStack> offhand(Player player) { return player.getInventory().offhand; }
    static boolean infinite(Player player) { return player.getAbilities().instabuild; }
    static String name(Player player) { return player.getGameProfile().getName(); }
    static void overlay(ServerPlayer player, Component text) { player.displayClientMessage(text, true); }
    static void drop(ServerPlayer player, ItemStack stack) { player.drop(stack, false); }
    static Level level(Entity entity) { return entity.level; }

    /** Wears the tool as any tool wears: Unbreaking counts, creative mode does not wear, a broken one is counted in the statistics. */
    static void wear(ItemStack stack, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        stack.hurtAndBreak(amount, player, p -> broken.run());
    }

    /** The mean time of the last 100 ticks, in milliseconds, as 1.21.1 works it out. */
    static double tickMillis(MinecraftServer server) {
        long sum = 0;
        for (long t : server.tickTimes) sum += t;
        return sum / (double)Math.min(100, Math.max(server.getTickCount(), 1)) / 1e6;
    }

    static boolean operator(CommandSourceStack source) { return source.hasPermission(2); }

    static void reply(CommandSourceStack source, Component text, boolean broadcast) { source.sendSuccess(text, broadcast); }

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
        return location == null ? Blocks.AIR : Registry.BLOCK.getOptional(location).orElse(Blocks.AIR);
    }
}
