package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.FourWinds;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The active flag lives in the stack's NBT and drives the glint. {@link RoadLaying} handles server-side
 * placement and durability.
 */
final class RammerItem extends Item {
    final RoadGrade grade;
    private final TagKey<Item> repair;
    private static final String WORKING = FourWinds.ID + ":working";

    RammerItem(RoadGrade grade, Properties properties) {
        super(properties);
        this.grade = grade;
        this.repair = ToolApi.itemTag("rammer_repair/" + grade.key());
    }

    @Override public boolean isValidRepairItem(ItemStack stack, ItemStack material) { return material.is(repair); }

    @Override public int getEnchantmentValue() { return 10; }

    static boolean working(ItemStack stack) {
        return stack.getItem() instanceof RammerItem && stack.hasTag() && stack.getTag().getBoolean(WORKING);
    }

    @Override public boolean isFoil(ItemStack stack) { return working(stack) || super.isFoil(stack); }

    static RammerMode mode(ItemStack stack) {
        var tag = stack.getTag();
        return tag == null ? RammerMode.FREE : RammerMode.read(tag.getString(RammerMode.TAG), tag.getBoolean(RammerMode.LEGACY));
    }

    static void cooldown(ServerPlayer player, ItemStack stack) {
        player.getCooldowns().addCooldown(stack.getItem(), 7);
    }

    static void switchMode(ServerPlayer player, ItemStack stack, RammerMode mode) {
        cooldown(player, stack);
        stack.removeTagKey(RammerMode.LEGACY);
        if (mode == RammerMode.FREE) stack.removeTagKey(RammerMode.TAG);
        else stack.getOrCreateTag().putString(RammerMode.TAG, mode.id);
    }

    @Override public InteractionResult useOn(UseOnContext context) { return RammerMode.useOn(context); }

    static void setWorking(ItemStack stack, boolean working) {
        if (working) stack.getOrCreateTag().putBoolean(WORKING, true);
        else stack.removeTagKey(WORKING);
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server && !RammerMode.use(server, stack)) {
            return InteractionResultHolder.fail(stack);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        lines.add(RammerMode.label(stack));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer." + grade.key()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer.paving",
                Component.translatable(RoadTools.material(grade).getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft"))
                .withStyle(ChatFormatting.GRAY));
        // F3+H already adds vanilla's durability line.
        if (!flag.isAdvanced()) lines.add(Component.translatable("item.durability", stack.getMaxDamage() - stack.getDamageValue(),
                stack.getMaxDamage()).withStyle(ChatFormatting.GRAY));
        lines.add(RammerMode.action(stack));
        lines.add(RammerMode.hint());
        if (flag.isAdvanced()) lines.add(Component.translatable("item.fourwindsroadworks.rammer.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
