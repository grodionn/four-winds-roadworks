package dev.fourwinds.roads;

import java.util.List;
import javax.annotation.Nullable;
import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumHand;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * A rammer: used, it starts or stops laying road where its holder walks (see {@link RoadLaying}). It wears with the
 * road it lays, is mended at an anvil with the material it was made of, and takes Unbreaking and Mending.
 */
final class ClassicRammer extends Item {
    private static final String WORKING = ClassicRoadMod.ID + ":working";
    final RoadGrade grade;

    ClassicRammer(RoadGrade grade) {
        this.grade = grade;
        setMaxStackSize(1);
        setMaxDamage(grade.durability());
        setFull3D();
    }

    @Override public int getItemEnchantability() { return 10; }

    @Override public boolean getIsRepairable(ItemStack stack, ItemStack material) { return ClassicTools.repairs(grade, material); }

    static boolean working(ItemStack stack) {
        return stack.getItem() instanceof ClassicRammer && stack.hasTagCompound() && stack.getTagCompound().getBoolean(WORKING);
    }

    @Override public boolean hasEffect(ItemStack stack) { return working(stack) || super.hasEffect(stack); }

    @Override public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (player instanceof EntityPlayerMP) {
            if (!RoadLaying.enabled()) {
                player.sendStatusMessage(new TextComponentTranslation("message.fourwindsroadworks.rammer.disabled"), true);
                return new ActionResult<>(EnumActionResult.FAIL, stack);
            }
            boolean start = !working(stack);
            if (start) {
                if (!stack.hasTagCompound()) stack.setTagCompound(new net.minecraft.nbt.NBTTagCompound());
                stack.getTagCompound().setBoolean(WORKING, true);
            } else {
                stack.getTagCompound().removeTag(WORKING);
                if (stack.getTagCompound().isEmpty()) stack.setTagCompound(null);
            }
            player.sendStatusMessage(new TextComponentTranslation(start ? "message.fourwindsroadworks.rammer.on"
                    : "message.fourwindsroadworks.rammer.off"), true);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, stack);
    }

    @SideOnly(Side.CLIENT)
    @Override public void addInformation(ItemStack stack, @Nullable World world, List<String> lines, ITooltipFlag flag) {
        String grey = TextFormatting.GRAY.toString();
        lines.add(grey + I18n.format("item.fourwindsroadworks.rammer." + grade.key()));
        lines.add(grey + I18n.format("item.fourwindsroadworks.rammer.paving",
                I18n.format(ClassicTools.material(grade).getTranslationKey() + ".name")));
        lines.add(grey + I18n.format("item.fourwindsroadworks.rammer.ground." + (grade.rock ? "rock" : "soft")));
        // The advanced tooltip (F3+H) shows the durability itself.
        if (!flag.isAdvanced()) lines.add(grey + I18n.format("item.durability", stack.getMaxDamage() - stack.getItemDamage(), stack.getMaxDamage()));
        lines.add(TextFormatting.DARK_GRAY + I18n.format("item.fourwindsroadworks.rammer.use"));
    }
}
