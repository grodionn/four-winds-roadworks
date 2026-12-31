package dev.fourwinds.roads.rammer;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;

/**
 * The glint override doubles as the active flag. Configure repair and enchanting on the item properties.
 * {@link RoadLaying} handles placement and durability.
 */
final class RammerItem extends Item {
    final RoadGrade grade;

    RammerItem(RoadGrade grade, Properties properties) {
        super(properties.repairable(ToolApi.itemTag("rammer_repair/" + grade.key())).enchantable(10));
        this.grade = grade;
    }

    static boolean working(ItemStack stack) {
        return stack.getItem() instanceof RammerItem && Boolean.TRUE.equals(stack.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
    }

    static RammerMode mode(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return RammerMode.FREE;
        var tag = data.copyTag();
        return RammerMode.read(tag.getString(RammerMode.TAG).orElse(""), tag.contains(RammerMode.LEGACY));
    }

    static void cooldown(ServerPlayer player, ItemStack stack) {
        player.getCooldowns().addCooldown(stack, 7);
    }

    static void switchMode(ServerPlayer player, ItemStack stack, RammerMode mode) {
        cooldown(player, stack);
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            tag.remove(RammerMode.LEGACY);
            if (mode == RammerMode.FREE) tag.remove(RammerMode.TAG);
            else tag.putString(RammerMode.TAG, mode.id);
        });
    }

    @Override public InteractionResult useOn(UseOnContext context) { return RammerMode.useOn(context); }

    static void setWorking(ItemStack stack, boolean working) {
        if (working) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        else stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
    }

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server && !RammerMode.use(server, stack)) {
            return InteractionResult.FAIL;
        }
        return InteractionResult.SUCCESS;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines,
                                          TooltipFlag flag) {
        lines.accept(RammerMode.label(stack));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer." + grade.key()).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer.paving",
                Component.translatable(RoadTools.material(grade).getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft"))
                .withStyle(ChatFormatting.GRAY));
        // F3+H already adds vanilla's durability line.
        if (!flag.isAdvanced()) lines.accept(Component.translatable("item.durability", stack.getMaxDamage() - stack.getDamageValue(),
                stack.getMaxDamage()).withStyle(ChatFormatting.GRAY));
        lines.accept(RammerMode.action(stack));
        lines.accept(RammerMode.hint());
        if (flag.isAdvanced()) lines.accept(Component.translatable("item.fourwindsroadworks.rammer.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
