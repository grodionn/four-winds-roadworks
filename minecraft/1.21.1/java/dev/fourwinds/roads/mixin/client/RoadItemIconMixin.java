package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.RoadGame;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Slot art only. The post keeps its 3D model in hand, and map rendering in the world is unchanged. */
@Mixin(GuiGraphics.class)
abstract class RoadItemIconMixin {
    @Unique
    private static final ResourceLocation fourwinds$post = ResourceLocation.fromNamespaceAndPath("fourwindsroadworks",
            "signpost");
    @Unique
    private static final ResourceLocation fourwinds$postIcon = fourwinds$post.withPath("textures/gui/signpost.png");
    @Unique
    private static final ResourceLocation fourwinds$mapIcon = fourwinds$post.withPath("textures/gui/road_map.png");

    @Inject(method = "renderItem(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;IIII)V", at = @At("HEAD"), cancellable = true)
    private void fourwinds$slot(LivingEntity owner, Level level, ItemStack stack, int x, int y, int seed, int depth,
            CallbackInfo ci) {
        if (stack.isEmpty()) return;
        ResourceLocation icon;
        if (stack.is(Items.FILLED_MAP)) {
            var name = stack.get(DataComponents.ITEM_NAME);
            if (name == null || !"item.fourwindsroadworks.road_map".equals(RoadGame.translationKey(name))) return;
            icon = fourwinds$mapIcon;
        } else if (fourwinds$post.equals(BuiltInRegistries.ITEM.getKey(stack.getItem())))
            icon = fourwinds$postIcon;
        else
            return;
        GuiGraphics g = (GuiGraphics) (Object) this;
        g.pose().pushPose();
        g.pose().translate(0, 0, 150 + depth);
        g.blit(icon, x, y, 0, 0, 16, 16, 16, 16);
        g.pose().popPose();
        ci.cancel();
    }
}
