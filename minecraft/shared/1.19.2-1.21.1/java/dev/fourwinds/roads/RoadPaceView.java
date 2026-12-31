package dev.fourwinds.roads;

import net.minecraft.client.Minecraft;

public final class RoadPaceView {
    private RoadPaceView() {}

    public static float effectScale() { return Minecraft.getInstance().options.fovEffectScale().get().floatValue(); }
}
