package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/** Client calls whose names differ between 26.x releases. */
final class ClientVersion {
    private ClientVersion() {}

    static int editorButton(int button) { return button; }
    static int editorKey(int key) { return key; }
    static int editorModifiers(int mods) { return mods; }

    /** A line of the text on the front of a sign. */
    static Component line(SignBlockEntity sign, int line) { return sign.getFrontText().getMessage(line, false); }
    /** Turns the pose about the vertical axis. */
    static void turn(PoseStack pose, float degrees) { pose.mulPose(Axis.YP.rotationDegrees(degrees)); }
}
