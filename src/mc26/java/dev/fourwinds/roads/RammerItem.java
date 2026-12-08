package dev.fourwinds.roads;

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
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.level.Level;

/**
 * A rammer: used once, it starts laying its grade of road where the player who carries it in either hand walks; used
 * again, it stops. A rammer at work glints. The road itself is laid by {@link RoadLaying} on the server.
 *
 * <p>It wears by one for each block of road (and, with earthworks, each block dug or banked), except in creative mode,
 * as every tool does. Its durability is shown under its name. It is mended on an anvil with what it was made of
 * ({@code fourwindsroadworks:rammer_repair/<grade>}) and takes Unbreaking and Mending; since 1.21.2 both are the
 * item's components ({@code repairable}, {@code enchantable}) rather than methods of the item.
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

    @Override public InteractionResult use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player instanceof ServerPlayer server) {
            if (!RoadLaying.enabled()) {
                ToolApi.overlay(server, Component.translatable("message.fourwindsroadworks.rammer.disabled"));
                return InteractionResult.FAIL;
            }
            boolean start = !working(stack);
            if (start) stack.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            else stack.remove(DataComponents.ENCHANTMENT_GLINT_OVERRIDE);
            ToolApi.overlay(server, Component.translatable(start ? "message.fourwindsroadworks.rammer.on"
                    : "message.fourwindsroadworks.rammer.off"));
        }
        return InteractionResult.SUCCESS;
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines,
                                          TooltipFlag flag) {
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer." + grade.key()).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer.paving",
                Component.translatable(RoadTools.material(grade).getDescriptionId())).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft"))
                .withStyle(ChatFormatting.GRAY));
        // The advanced tooltip (F3+H) shows the durability itself.
        if (!flag.isAdvanced()) lines.accept(Component.translatable("item.durability", stack.getMaxDamage() - stack.getDamageValue(),
                stack.getMaxDamage()).withStyle(ChatFormatting.GRAY));
        lines.accept(Component.translatable("item.fourwindsroadworks.rammer.use").withStyle(ChatFormatting.DARK_GRAY));
    }
}
