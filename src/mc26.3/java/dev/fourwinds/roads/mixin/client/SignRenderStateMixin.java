package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.client.WaypostRenderer;
import dev.fourwinds.roads.client.WaypostState;
import net.minecraft.client.renderer.blockentity.state.SignRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(SignRenderState.class)
abstract class SignRenderStateMixin implements WaypostState {
    @Unique private WaypostRenderer.Waypost fourwinds$waypost;

    @Override public WaypostRenderer.Waypost fourwinds$waypost() { return fourwinds$waypost; }
    @Override public void fourwinds$setWaypost(WaypostRenderer.Waypost waypost) { fourwinds$waypost = waypost; }
}
