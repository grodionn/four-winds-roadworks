package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class ClientVersion {
    private ClientVersion() {}

    static int editorButton(int button) { return button; }
    static int editorKey(int key) { return key; }
    static int editorModifiers(int mods) { return mods; }

    static Component line(SignBlockEntity sign, int line) { return sign.getFrontText().getMessage(line, false); }
    static void turn(PoseStack pose, float degrees) { pose.mulPose(Axis.YP.rotationDegrees(degrees)); }
}
