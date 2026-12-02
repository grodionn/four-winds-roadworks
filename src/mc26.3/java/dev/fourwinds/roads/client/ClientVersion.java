package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;

/** Client calls whose names differ between 26.x releases. */
final class ClientVersion {
    private ClientVersion() {}

    /** A line of the text on the front of a sign. */
    static Component line(SignBlockEntity sign, int line) { return sign.getText(SignTextSlot.FRONT).getMessages(false).get(line); }
    /** Turns the pose about the vertical axis. */
    static void turn(PoseStack pose, float degrees) { pose.rotateDegrees(Axis.YP, degrees); }
}
