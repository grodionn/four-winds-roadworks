package dev.fourwinds.roads;

import net.minecraft.client.Minecraft;

/** Client only: the player's "FOV Effects" setting, an option value from 1.19 on. */
public final class RoadPaceView {
    private RoadPaceView() {}

    public static float effectScale() { return Minecraft.getInstance().options.fovEffectScale().get().floatValue(); }
}
