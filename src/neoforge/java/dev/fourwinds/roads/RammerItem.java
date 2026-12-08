package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * A rammer: used once, it starts laying its grade of road where the player who carries it in either hand walks; used
 * again, it stops. A rammer at work glints. The road itself is laid by {@link RoadLaying} on the server.
 *
 * <p>It wears by one for each block of road (and, with earthworks, each block dug or banked), except in creative mode,
 * as every tool does. Its durability is shown under its name. It is mended on an anvil with what it was made of
 * ({@code fourwindsroadworks:rammer_repair/<grade>}) and takes Unbreaking and Mending.
 */
final class RammerItem extends Item {
    final RoadGrade grade;
    private final TagKey<Item> repair;

    RammerItem(RoadGrade grade, Properties properties) {
        super(properties);
        this.grade = grade;
        this.repair = ItemTags.create(FourWinds.id("rammer_repair/" + grade.key()));
    }

    @Override public boolean isValidRepairItem(ItemStack stack, ItemStack material) { return material.is(repair); }

    @Override public int getEnchantmentValue() { return 10; }

    static boolean working(ItemStack stack) {
        return stack.getItem() instanceof RammerItem && Boolean.TRUE.equals(stack.get(DataComponents.ENCHANTMENT_GLINT_OVERRIDE));
    }

    @Override public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server) {
            if (!RoadLaying.enabled()) {
                server.displayClientMessage(Component.translatable("message.fourwindsroadworks.rammer.disabled"), true);
                return InteractionResultHolder.fail(stack);
            }
            boolean start = !working(stack);
            if (start) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            else stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            server.displayClientMessage(Component.translatable(start ? "message.fourwindsroadworks.rammer.on"
                    : "message.fourwindsroadworks.rammer.off"), true);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("item.fourwindsroadworks.rammer." + grade.key()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer.paving",
                Component.translatable(RoadTools.material(grade).getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft"))
                .withStyle(ChatFormatting.GRAY));
        // The advanced tooltip (F3+H) shows the durability itself.
        if (!flag.isAdvanced()) lines.add(Component.translatable("item.durability", stack.getMaxDamage() - stack.getDamageValue(),
                stack.getMaxDamage()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("item.fourwindsroadworks.rammer.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
