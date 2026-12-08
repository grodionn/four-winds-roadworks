package dev.fourwinds.roads.mixin;

import com.mojang.blaze3d.platform.GlStateManager;
import dev.fourwinds.roads.FabricPack;
import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.render.BufferBuilder;
import net.minecraft.client.render.Tessellator;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A paving pack that holds paving shows how full it is, in the bar a worn tool shows, in its own colour. */
@Mixin(ItemRenderer.class)
abstract class RammerPackBarMixin {
    @Shadow private void renderGuiQuad(BufferBuilder buffer, int x, int y, int width, int height, int red, int green, int blue, int alpha) {}

    @Inject(method = "renderGuiItemOverlay(Lnet/minecraft/client/font/TextRenderer;Lnet/minecraft/item/ItemStack;IILjava/lang/String;)V", at = @At("TAIL"))
    private void fourwinds$packBar(TextRenderer font, ItemStack stack, int x, int y, String label, CallbackInfo ci) {
        if (stack.isEmpty() || !(stack.getItem() instanceof FabricPack)) return;
        double full = FabricPack.fullness(stack);
        if (full <= 0) return;
        GlStateManager.disableLighting();
        GlStateManager.disableDepthTest();
        GlStateManager.disableTexture();
        GlStateManager.disableAlphaTest();
        GlStateManager.disableBlend();
        BufferBuilder buffer = Tessellator.getInstance().getBuffer();
        int width = (int)Math.round(full * 13.0), colour = FabricPack.BAR_COLOUR;
        renderGuiQuad(buffer, x + 2, y + 13, 13, 2, 0, 0, 0, 255);
        renderGuiQuad(buffer, x + 2, y + 13, width, 1, colour >> 16 & 255, colour >> 8 & 255, colour & 255, 255);
        GlStateManager.enableBlend();
        GlStateManager.enableAlphaTest();
        GlStateManager.enableTexture();
        GlStateManager.enableLighting();
        GlStateManager.enableDepthTest();
    }
}
