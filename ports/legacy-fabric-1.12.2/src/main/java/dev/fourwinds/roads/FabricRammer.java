package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.client.TooltipContext;
import net.minecraft.client.resource.language.I18n;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.text.TranslatableText;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Formatting;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

/**
 * A rammer: used, it starts or stops laying road where its holder walks (see {@link RoadLaying}). It wears with the
 * road it lays, is mended at an anvil with the material it was made of, and takes Unbreaking and Mending.
 */
public final class FabricRammer extends Item {
    private static final String WORKING = FabricTools.ID + ":working";
    final RoadGrade grade;

    FabricRammer(RoadGrade grade) {
        this.grade = grade;
        setMaxCount(1);
        setMaxDamage(grade.durability());
        setHandheld();
    }

    @Override public int getEnchantability() { return 10; }

    @Override public boolean canRepair(ItemStack stack, ItemStack material) { return FabricTools.repairs(grade, material); }

    static boolean working(ItemStack stack) {
        return stack.getItem() instanceof FabricRammer && stack.hasNbt() && stack.getNbt().getBoolean(WORKING);
    }

    @Override public boolean hasEnchantmentGlint(ItemStack stack) { return working(stack) || super.hasEnchantmentGlint(stack); }

    @Override public TypedActionResult<ItemStack> method_13649(World world, PlayerEntity player, Hand hand) {
        ItemStack stack = player.getStackInHand(hand);
        if (player instanceof ServerPlayerEntity) {
            if (!RoadLaying.enabled()) {
                player.sendMessage(new TranslatableText("message.fourwindsroadworks.rammer.disabled"), true);
                return new TypedActionResult<>(ActionResult.FAIL, stack);
            }
            boolean start = !working(stack);
            if (start) {
                if (!stack.hasNbt()) stack.setNbt(new NbtCompound());
                stack.getNbt().putBoolean(WORKING, true);
            } else {
                stack.getNbt().remove(WORKING);
                if (stack.getNbt().isEmpty()) stack.setNbt(null);
            }
            player.sendMessage(new TranslatableText(start ? "message.fourwindsroadworks.rammer.on" : "message.fourwindsroadworks.rammer.off"), true);
        }
        return new TypedActionResult<>(ActionResult.SUCCESS, stack);
    }

    @Override public void appendTooltips(ItemStack stack, World world, List<String> lines, TooltipContext flag) {
        String grey = Formatting.GRAY.toString();
        lines.add(grey + I18n.translate("item.fourwindsroadworks.rammer." + grade.key()));
        lines.add(grey + I18n.translate("item.fourwindsroadworks.rammer.paving",
                I18n.translate(FabricTools.material(grade).getTranslationKey() + ".name")));
        lines.add(grey + I18n.translate("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft")));
        // The advanced tooltip (F3+H) shows the durability itself.
        if (!flag.isAdvanced()) lines.add(grey + I18n.translate("item.durability", stack.getMaxDamage() - stack.getDamage(), stack.getMaxDamage()));
        lines.add(Formatting.DARK_GRAY + I18n.translate("item.fourwindsroadworks.rammer.use"));
    }
}
