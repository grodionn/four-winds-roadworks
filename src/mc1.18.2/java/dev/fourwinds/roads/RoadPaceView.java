package dev.fourwinds.roads;

import net.minecraft.client.Minecraft;

/** Client only: the player's "FOV Effects" setting, which 1.18.2 keeps as a plain field. */
public final class RoadPaceView {
    private RoadPaceView() {}

    public static float effectScale() { return Minecraft.getInstance().options.fovEffectScale; }
}
