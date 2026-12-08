package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricTools;
import net.minecraft.client.render.item.ItemModels;
import net.minecraft.client.render.item.ItemRenderer;
import net.minecraft.client.util.ModelIdentifier;
import net.minecraft.item.Item;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The rammers' item models, and the paving pack's fullness bar under it. */
@Mixin(ItemRenderer.class)
abstract class RammerModelMixin {
    @Shadow @Final private ItemModels models;

    @Inject(method = "initModels", at = @At("TAIL"))
    private void fourwinds$rammerModels(CallbackInfo ci) {
        for (Item item : FabricTools.tabItems()) models.putModel(item, 0, new ModelIdentifier(Item.REGISTRY.getIdentifier(item), "inventory"));
    }
}
