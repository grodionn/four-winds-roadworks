package dev.fourwinds.roads.travel;

import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.context.UseOnContext;

public final class SignpostItem extends Item {
    private static final String TARGET = "fourwindsroadworks_target";

    public SignpostItem(Properties properties) { super(properties); }

    @Override public InteractionResult useOn(UseOnContext context) { return PlayerSignposts.useOn(context); }

    static String name(ItemStack stack) { return stack.has(DataComponents.CUSTOM_NAME) ? stack.getHoverName().getString() : null; }

    static BlockPos target(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : data.copyTag().getLong(TARGET).map(BlockPos::of).orElse(null);
    }

    static void aim(ItemStack stack, BlockPos at) {
        CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> {
            if (at != null) tag.putLong(TARGET, at.asLong());
            else tag.remove(TARGET);
        });
    }

    @Override public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines,
                                          TooltipFlag flag) {
        BlockPos at = target(stack);
        if (at != null) lines.accept(Component.translatable("item.fourwindsroadworks.signpost.aimed", at.getX(), at.getZ()).withStyle(ChatFormatting.GRAY));
        for (String part : new String[] {"name", "turn", "aim"})
            lines.accept(Component.translatable("item.fourwindsroadworks.signpost." + part).withStyle(ChatFormatting.DARK_GRAY));
    }
}
