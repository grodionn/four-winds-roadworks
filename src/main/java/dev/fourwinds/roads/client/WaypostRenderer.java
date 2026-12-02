package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.fourwinds.roads.RoadGame;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;

public final class WaypostRenderer {
    private static final String PREFIX = "sign.fourwindsroadworks.";
    // Baked models may put quads in a directional list or in the final, unculled list.
    private static final Direction[] QUAD_SIDES = Arrays.copyOf(Direction.values(), Direction.values().length + 1);
    // Ink on the oak arms, gilding on the painted plaque.
    private static final int INK = 0xff241b12, GILT = 0xfff0d292;
    private static final float DEGREES = (float)(180 / Math.PI);
    // The middle of each arm of a crossroads in tools/draw_waypost.py, in sixteenths of a block.
    private static final Direction[] BEARINGS = {Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH};
    private static final float[] HEIGHTS = {19.5f, 19.5f, 12.5f, 12.5f};
    private static final float FINGER = 12.5f;

    private static String key(Component text) {
        return RoadGame.translationKey(text);
    }

    public static boolean isWaypost(SignBlockEntity sign) {
        if (!(sign.getBlockState().getBlock() instanceof StandingSignBlock)) return false;
        // The first line names a crossroads, a village or a landmark.
        return key(WaypostAccess.line(sign, 0)).startsWith(PREFIX);
    }

    // Saved signs encode the bearing as a translation either before or after a literal arrow.
    private static Direction bearing(Component line) {
        String key = key(line);
        if (key.startsWith(PREFIX)) return Direction.byName(key.substring(PREFIX.length()));
        for (Component part : line.getSiblings()) {
            Direction dir = bearing(part);
            if (dir != null) return dir;
        }
        return null;
    }

    public static boolean render(SignBlockEntity sign, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        if (!isWaypost(sign) || sign.getLevel() == null) return false;
        Component title = WaypostAccess.line(sign, 0);
        // Where four roads meet, the third line gives two more bearings. With a distance there, the sign points to a crossroads.
        boolean crossing = key(title).equals(PREFIX + "crossing") && !key(WaypostAccess.line(sign, 2)).equals(PREFIX + "distance");
        Direction toward = crossing ? Direction.EAST : bearing(WaypostAccess.line(sign, 1));
        if (toward == null || !toward.getAxis().isHorizontal()) return false;
        pose.pushPose();
        turn(pose, toward);
        float[] sway = WaypostMotion.frame(sign, crossing ? BEARINGS : new Direction[] {toward}, crossing ? HEIGHTS : null,
                WaypostVertex.partial());
        if (crossing) {
            renderTimber(sign, WaypostPart.CROSSROADS_POST, toward, pose, buffers, light, overlay);
            for (int i = 0; i < BEARINGS.length; i++) {
                pose.pushPose();
                turn(pose, BEARINGS[i]);
                // Every arm is the same part, made for the lower pair.
                pose.translate(0, (HEIGHTS[i] - FINGER) / 16, 0);
                swayArm(pose, sway, i, FINGER);
                renderTimber(sign, WaypostPart.CROSSROADS_ARM, BEARINGS[i], pose, buffers, light, overlay);
                lettering(pose, buffers, light, RoadGame.translated(PREFIX + BEARINGS[i].getName()), 19.2f, FINGER, 0.0205f, 0.8f, INK);
                pose.popPose();
            }
        } else {
            renderTimber(sign, WaypostPart.VILLAGE_POST, toward, pose, buffers, light, overlay);
            swayArm(pose, sway, 0, 19);
            renderTimber(sign, WaypostPart.VILLAGE_ARM, toward, pose, buffers, light, overlay);
            lettering(pose, buffers, light, title, 20f, 19f, 0.0225f, 0.92f, INK);
            swayPlaque(pose, sway);
            renderTimber(sign, WaypostPart.VILLAGE_PLAQUE, toward, pose, buffers, light, overlay);
            lettering(pose, buffers, light, RoadGame.translated(PREFIX + toward.getName()),
                    20.5f, 10.4f, 0.015f, 0.75f, GILT);
            lettering(pose, buffers, light, WaypostAccess.line(sign, 2), 20.5f, 8f, 0.0125f, 0.75f, GILT);
        }
        pose.popPose();
        return true;
    }

    private static void swayArm(PoseStack pose, float[] sway, int arm, float height) {
        float yaw = sway[arm * WaypostMotion.SIZE + WaypostMotion.YAW], pitch = sway[arm * WaypostMotion.SIZE + WaypostMotion.PITCH];
        if (yaw == 0 && pitch == 0) return;
        pose.translate(0.5, height / 16, 0.5);
        WaypostAccess.rotate(pose, yaw * DEGREES);
        WaypostAccess.rotateZ(pose, pitch * DEGREES);
        pose.translate(-0.5, -height / 16, -0.5);
    }

    private static void swayPlaque(PoseStack pose, float[] sway) {
        pose.translate(WaypostSway.PLAQUE, WaypostSway.HINGE, 0.5);
        WaypostAccess.rotateZ(pose, sway[WaypostMotion.ROCK] * DEGREES);
        WaypostAccess.rotateX(pose, -sway[WaypostMotion.SWING] * DEGREES);
        WaypostAccess.rotate(pose, sway[WaypostMotion.TWIST] * DEGREES);
        pose.translate(-WaypostSway.PLAQUE, -WaypostSway.HINGE, -0.5);
    }

    private static void renderTimber(SignBlockEntity sign, WaypostPart part, Direction toward, PoseStack pose,
            MultiBufferSource buffers, int light, int overlay) {
        BakedModel model = WaypostModels.get(part);
        Rotation yaw;
        switch (toward) {
            case NORTH: yaw = Rotation.COUNTERCLOCKWISE_90; break;
            case WEST: yaw = Rotation.CLOCKWISE_180; break;
            case SOUTH: yaw = Rotation.CLOCKWISE_90; break;
            default: yaw = Rotation.NONE;
        }
        VertexConsumer vertices = buffers.getBuffer(RenderType.solid());
        long seed = sign.getBlockPos().asLong();
        Function<Direction, List<BakedQuad>> faces = WaypostAccess.faces(model, sign.getBlockState(), seed);
        for (Direction side : QUAD_SIDES) {
            for (BakedQuad quad : faces.apply(side)) {
                float shade = sign.getLevel().getShade(yaw.rotate(quad.getDirection()), quad.isShade());
                WaypostVertex.emit(vertices, pose.last(), quad, shade, light, overlay);
            }
        }
    }

    private static void turn(PoseStack pose, Direction bearing) {
        pose.translate(0.5, 0, 0.5);
        WaypostAccess.rotate(pose, 270 - bearing.toYRot());
        pose.translate(-0.5, 0, -0.5);
    }

    private static void lettering(PoseStack pose, MultiBufferSource buffers, int light, Component label,
            float x, float y, float maxScale, float width, int colour) {
        Font font = Minecraft.getInstance().font;
        int pixels = font.width(label);
        if (pixels == 0) return;
        float scale = Math.min(maxScale, width / pixels);
        pose.pushPose();
        pose.translate(x / 16f, y / 16f, 0.5f);
        for (int face = 0; face < 2; face++) {
            pose.pushPose();
            if (face == 1) WaypostAccess.rotate(pose, 180);
            pose.translate(0, 0, 1 / 16f + 0.006f);
            pose.scale(scale, -scale, scale);
            WaypostAccess.draw(font, label, -pixels / 2f, pose, buffers, light, colour);
            pose.popPose();
        }
        pose.popPose();
    }
}
