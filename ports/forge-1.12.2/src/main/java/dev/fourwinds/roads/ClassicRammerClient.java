package dev.fourwinds.roads;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.inventory.Slot;
import net.minecraft.item.Item;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.ModelRegistryEvent;
import net.minecraftforge.client.model.ModelLoader;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.relauncher.Side;
import org.lwjgl.input.Mouse;

/**
 * The client's part of the rammers on Forge 1.12.2: the item models, and the paving pack's right-clicks in an
 * inventory screen, which Forge has no hook for on the server: the click is kept from the screen and sent to the
 * server, which fills or empties the pack ({@link ClassicPack#click}) and sends the slots back.
 */
@Mod.EventBusSubscriber(modid = ClassicRoadMod.ID, value = Side.CLIENT)
public final class ClassicRammerClient {
    private ClassicRammerClient() {}

    @SubscribeEvent public static void models(ModelRegistryEvent event) {
        for (Item item : ClassicTools.tabItems())
            ModelLoader.setCustomModelResourceLocation(item, 0, new ModelResourceLocation(item.getRegistryName(), "inventory"));
    }

    @SubscribeEvent public static void click(GuiScreenEvent.MouseInputEvent.Pre event) {
        if (!(event.getGui() instanceof GuiContainer) || event.getGui() instanceof GuiContainerCreative) return;
        if (!Mouse.getEventButtonState() || Mouse.getEventButton() != 1) return;
        GuiContainer gui = (GuiContainer)event.getGui();
        Slot slot = gui.getSlotUnderMouse();
        Minecraft mc = Minecraft.getMinecraft();
        if (slot == null || mc.player == null || !ClassicPack.claims(mc.player.inventory.getItemStack(), slot.getStack())) return;
        event.setCanceled(true);
        ClassicTools.channel.sendToServer(new ClassicTools.PackClick(gui.inventorySlots.windowId, slot.slotNumber));
    }
}
