package dev.fourwinds.roads;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.SlotAccess;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemUtils;
import net.minecraft.world.item.TooltipFlag;

/**
 * A pack for paving: it holds up to {@link #CAPACITY} blocks of paving and nothing else, and a rammer takes its paving
 * from a pack in the player's inventory when there is none loose. It is filled and emptied like a bundle: right-click
 * the pack with paving, or paving with the pack, to put it in; right-click with an empty hand to take a stack out.
 *
 * <p>It makes nothing out of nothing. What it holds is kept on the pack's own item as an item and a count, and only
 * plain paving goes in (nothing named, enchanted or otherwise changed), so nothing is lost on the way in or out. Every
 * move takes from one side exactly what it gives to the other, on the server, as vanilla's bundle does; a pack never
 * goes into a pack, and has no screen of its own that could be left open. A pack burnt in lava or blown up drops what
 * it held.
 */
final class PavingPack extends Item {
    /** Blocks of paving one pack holds, all kinds together: nine stacks. */
    static final int CAPACITY = 9 * 64;
    /** What a pack holds: {@code fourwindsroadworks:paving_pack}, the three pavings by default. */
    static final TagKey<Item> HOLDS = ItemTags.create(FourWinds.id("paving_pack"));

    /** One kind of paving in a pack and how many. */
    record Stored(Holder<Item> item, int count) {
        static final Codec<Stored> CODEC = RecordCodecBuilder.create(i -> i.group(
                BuiltInRegistries.ITEM.holderByNameCodec().fieldOf("id").forGetter(Stored::item),
                ExtraCodecs.POSITIVE_INT.fieldOf("count").forGetter(Stored::count)).apply(i, Stored::new));
        static final StreamCodec<RegistryFriendlyByteBuf,Stored> STREAM = StreamCodec.composite(
                ByteBufCodecs.holderRegistry(Registries.ITEM), Stored::item, ByteBufCodecs.VAR_INT, Stored::count, Stored::new);
    }

    /** What a pack holds, the kind put in last at the end. Never empty of count: an emptied kind is dropped. */
    record Contents(List<Stored> stored) {
        static final Contents EMPTY = new Contents(List.of());
        static final Codec<Contents> CODEC = Stored.CODEC.listOf().xmap(Contents::new, Contents::stored);
        static final StreamCodec<RegistryFriendlyByteBuf,Contents> STREAM =
                Stored.STREAM.apply(ByteBufCodecs.list()).map(Contents::new, Contents::stored);

        Contents { stored = List.copyOf(stored); }

        int total() {
            int sum = 0;
            for (Stored s : stored) sum += s.count();
            return sum;
        }

        Contents add(Holder<Item> item, int count) {
            var list = new ArrayList<Stored>(stored.size() + 1);
            for (Stored s : stored) if (s.item().value() != item.value()) list.add(s); else count += s.count();
            list.add(new Stored(item, count));
            return new Contents(list);
        }

        Contents remove(int index, int count) {
            var list = new ArrayList<>(stored);
            Stored s = list.get(index);
            if (s.count() > count) list.set(index, new Stored(s.item(), s.count() - count));
            else list.remove(index);
            return new Contents(list);
        }
    }

    PavingPack(Properties properties) { super(properties.stacksTo(1)); }

    static Contents contents(ItemStack pack) { return pack.getOrDefault(RoadTools.PACK_CONTENTS.get(), Contents.EMPTY); }

    /** Goes into a pack: plain paving, as it comes from the crafting table. */
    static boolean fits(ItemStack stack) {
        return !stack.isEmpty() && stack.is(HOLDS) && !(stack.getItem() instanceof PavingPack) && stack.getComponentsPatch().isEmpty();
    }

    /** Puts as much of {@code stack} in as there is room for, taking it from the stack; how much went in. */
    private static int insert(ItemStack pack, ItemStack stack) {
        if (!fits(stack)) return 0;
        Contents contents = contents(pack);
        int moved = Math.min(stack.getCount(), CAPACITY - contents.total());
        if (moved <= 0) return 0;
        pack.set(RoadTools.PACK_CONTENTS.get(), contents.add(stack.getItemHolder(), moved));
        stack.shrink(moved);
        return moved;
    }

    /** Takes out one stack of the kind put in last, or nothing. */
    private static Optional<ItemStack> removeOne(ItemStack pack) {
        Contents contents = contents(pack);
        if (contents.stored().isEmpty()) return Optional.empty();
        int last = contents.stored().size() - 1;
        Stored s = contents.stored().get(last);
        var stack = new ItemStack(s.item(), Math.min(s.count(), s.item().value().getDefaultMaxStackSize()));
        pack.set(RoadTools.PACK_CONTENTS.get(), contents.remove(last, stack.getCount()));
        return Optional.of(stack);
    }

    // The pack carried on the cursor, right-clicked on a slot.
    @Override public boolean overrideStackedOnOther(ItemStack pack, Slot slot, ClickAction action, Player player) {
        if (action != ClickAction.SECONDARY || pack.getCount() != 1) return false;
        ItemStack other = slot.getItem();
        if (other.isEmpty()) {
            removeOne(pack).ifPresent(out -> {
                ItemStack left = slot.safeInsert(out);
                if (!left.isEmpty()) pack.set(RoadTools.PACK_CONTENTS.get(), contents(pack).add(left.getItemHolder(), left.getCount()));
                player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
            });
        } else if (fits(other)) {
            int room = CAPACITY - contents(pack).total();
            if (room > 0) {
                ItemStack taken = slot.safeTake(other.getCount(), room, player);
                insert(pack, taken);
                if (!taken.isEmpty()) slot.safeInsert(taken);   // never happens: what was taken fitted
                player.playSound(SoundEvents.BUNDLE_INSERT, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
            }
        }
        return true;
    }

    // Something carried on the cursor, right-clicked on the pack in its slot.
    @Override public boolean overrideOtherStackedOnMe(ItemStack pack, ItemStack other, Slot slot, ClickAction action,
                                                     Player player, SlotAccess access) {
        if (action != ClickAction.SECONDARY || pack.getCount() != 1 || !slot.allowModification(player)) return false;
        if (other.isEmpty()) {
            removeOne(pack).ifPresent(out -> {
                access.set(out);
                player.playSound(SoundEvents.BUNDLE_REMOVE_ONE, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
            });
            return true;
        }
        if (!fits(other)) return false;
        if (insert(pack, other) > 0)
            player.playSound(SoundEvents.BUNDLE_INSERT, 0.8f, 0.8f + player.level().getRandom().nextFloat() * 0.4f);
        return true;
    }

    @Override public void onDestroyed(ItemEntity entity) {
        Contents contents = contents(entity.getItem());
        if (contents.stored().isEmpty()) return;
        entity.getItem().remove(RoadTools.PACK_CONTENTS.get());
        var stacks = new ArrayList<ItemStack>();
        for (Stored s : contents.stored()) {
            int max = s.item().value().getDefaultMaxStackSize();
            for (int left = s.count(); left > 0; left -= max) stacks.add(new ItemStack(s.item(), Math.min(left, max)));
        }
        ItemUtils.onContainerDestroyed(entity, stacks);
    }

    @Override public boolean isBarVisible(ItemStack pack) { return contents(pack).total() > 0; }

    @Override public int getBarWidth(ItemStack pack) { return Math.min(13, Mth.ceil(13f * contents(pack).total() / CAPACITY)); }

    @Override public int getBarColor(ItemStack pack) { return 0x9c7a48; }

    @Override public void appendHoverText(ItemStack pack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        Contents contents = contents(pack);
        for (Stored s : contents.stored())
            lines.add(Component.translatable("item.fourwindsroadworks.paving_pack.holds", s.count(),
                    Component.translatable(s.item().value().getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.paving_pack.fullness", contents.total(), CAPACITY)
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.paving_pack.use").withStyle(ChatFormatting.DARK_GRAY));
    }

    /** Somewhere in the player's inventory there is paving of this tag, loose or in a pack. */
    static boolean has(Player player, TagKey<Item> paving) { return take(player, paving, true); }

    /** Takes one paving of this tag from the player: loose first, then from a pack. Whether there was one. */
    static boolean take(Player player, TagKey<Item> paving, boolean simulate) {
        var inventory = player.getInventory();
        for (var list : List.of(inventory.items, inventory.offhand)) {
            for (ItemStack s : list) {
                if (!s.isEmpty() && s.is(paving) && !(s.getItem() instanceof PavingPack)) {
                    if (!simulate) s.shrink(1);
                    return true;
                }
            }
        }
        for (var list : List.of(inventory.items, inventory.offhand)) {
            for (ItemStack s : list) {
                if (!(s.getItem() instanceof PavingPack)) continue;
                var stored = contents(s).stored();
                for (int i = stored.size() - 1; i >= 0; i--) {
                    if (!stored.get(i).item().is(paving)) continue;
                    if (!simulate) s.set(RoadTools.PACK_CONTENTS.get(), contents(s).remove(i, 1));
                    return true;
                }
            }
        }
        return false;
    }
}
