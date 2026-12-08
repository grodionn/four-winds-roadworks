package dev.fourwinds.roads.mixin.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.Tesselator;
import dev.fourwinds.roads.RammerHooks;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** How full a paving pack is, drawn as the durability bar is: 1.16.5 has no item bar of its own. */
@Mixin(ItemRenderer.class)
abstract class PackBarMixin {
    @Shadow protected abstract void fillRect(BufferBuilder builder, int x, int y, int width, int height, int red, int green, int blue, int alpha);

    @Inject(method = "renderGuiItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V",
            at = @At("TAIL"))
    private void fourwinds$packBar(Font font, ItemStack stack, int x, int y, String text, CallbackInfo ci) {
        int width = RammerHooks.packBar(stack);
        if (width < 0) return;
        int colour = RammerHooks.packBarColour();
        RenderSystem.disableDepthTest();
        RenderSystem.disableTexture();
        RenderSystem.disableAlphaTest();
        RenderSystem.disableBlend();
        BufferBuilder builder = Tesselator.getInstance().getBuilder();
        fillRect(builder, x + 2, y + 13, 13, 2, 0, 0, 0, 255);
        fillRect(builder, x + 2, y + 13, width, 1, colour >> 16 & 255, colour >> 8 & 255, colour & 255, 255);
        RenderSystem.enableBlend();
        RenderSystem.enableAlphaTest();
        RenderSystem.enableTexture();
        RenderSystem.enableDepthTest();
    }
}
