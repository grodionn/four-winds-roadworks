package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.WaypostRenderer;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;

@Mixin(AbstractSignRenderer.class)
abstract class SignBoundsMixin<S extends SignRenderState> implements BlockEntityRenderer<SignBlockEntity, S> {
    // In 26.4 NeoForge computes the bounds in a default method. Only wayposts stick out of that box.
    @Override
    public AABB getRenderBoundingBox(SignBlockEntity sign) {
        if (!WaypostRenderer.isWaypost(sign)) return BlockEntityRenderer.super.getRenderBoundingBox(sign);
        var p = sign.getBlockPos();
        return new AABB(p.getX() - 1, p.getY(), p.getZ() - 1, p.getX() + 2, p.getY() + 2, p.getZ() + 2);
    }
}
