package dev.fourwinds.roads.mixin.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.fourwinds.roads.client.WaypostRenderer;
import dev.fourwinds.roads.client.WaypostState;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.AbstractSignRenderer;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import net.minecraft.client.renderer.feature.ModelFeatureRenderer;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

// A waypost's moving parts and their lettering replace the sign's four lines; its post is part of the chunk mesh.
@Mixin(AbstractSignRenderer.class)
abstract class SignRendererMixin {
    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void fourwinds$findWaypost(SignBlockEntity sign, SignRenderState state, float partialTicks, Vec3 camera,
            ModelFeatureRenderer.CrumblingOverlay breakProgress, CallbackInfo ci) {
        ((WaypostState)state).fourwinds$setWaypost(WaypostRenderer.extract(sign, partialTicks));
    }

    @Inject(method = "submit", at = @At("HEAD"), cancellable = true)
    private void fourwinds$letterWaypost(SignRenderState state, PoseStack pose, SubmitNodeCollector out, CameraRenderState camera,
            CallbackInfo ci) {
        var waypost = ((WaypostState)state).fourwinds$waypost();
        if (waypost == null) return;
        WaypostRenderer.submit(waypost, pose, out, state.lightCoords);
        ci.cancel();
    }
}
