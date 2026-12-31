package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.fourwinds.roads.RoadGame;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import org.joml.Quaternionf;

/**
 * On 26.x the chunk mesh draws the static post in {@link #collect}. The sign renderer draws the moving arms,
 * plaque and labels in {@link #submit}.
 */
public final class WaypostRenderer {
    private static final String PREFIX = "sign.fourwindsroadworks.";
    private static final int INK = 0xff241b12, GILT = 0xfff0d292;
    // Arm centres in sixteenths of a block. Match the vertical offsets in the waypost models.
    private static final Direction[] BEARINGS = {Direction.EAST, Direction.WEST, Direction.NORTH, Direction.SOUTH};
    private static final float[] HEIGHTS = {19.5f, 19.5f, 12.5f, 12.5f};
    private static final float FINGER = 12.5f;
    private static final int[] NO_TINT = {};

    public record Waypost(boolean fork, boolean crossing, Direction toward, float yaw, Component title,
            Component bearing, Component distance) {}

    public record Drawn(Waypost waypost, WaypostArms arms, float[] sway) {}

    // Keep the fork post facing east. Each arm has its own bearing.
    private static final Waypost FORK = new Waypost(true, false, Direction.EAST, Direction.EAST.toYRot(), null, null,
            null);

    public interface Timber { BlockStateModelPart part(WaypostPart part, int quarter); }

    public static volatile Timber timber;

    private WaypostRenderer() {}

    private static String key(Component text) { return RoadGame.translationKey(text); }

    private static Component line(SignBlockEntity sign, int i) { return ClientVersion.line(sign, i); }

    public static boolean isWaypost(SignBlockEntity sign) { return of(sign) != null; }

    public static Waypost of(SignBlockEntity sign) {
        if (!(sign.getBlockState().getBlock() instanceof StandingSignBlock)) return null;
        Component title = WaypostArms.title(line(sign, 0));
        String name = key(title);
        if (!name.startsWith(PREFIX)) return null;
        // Chunk meshes are built on worker threads. Defer reading the arms until render-state extraction.
        if (name.equals(WaypostArms.KEY)) return WaypostArms.any(sign) ? FORK : null;
        if (name.equals(PREFIX + "player")) {
            // Player signposts use the sign's sixteen rotation steps.
            float yaw = sign.getBlockState().getValue(StandingSignBlock.ROTATION) * 22.5f;
            Direction toward = Direction.fromYRot(yaw);
            return new Waypost(false, false, toward, yaw, title, RoadGame.translated(PREFIX + toward.getName()),
                    line(sign, 2));
        }
        // Extra bearings on line three identify a crossroads. A distance there points towards one.
        boolean crossing = name.equals(PREFIX + "crossing") && !key(line(sign, 2)).equals(PREFIX + "distance");
        Direction toward = crossing ? Direction.EAST : bearing(line(sign, 1));
        if (toward == null || !toward.getAxis().isHorizontal()) return null;
        return new Waypost(false, crossing, toward, toward.toYRot(), title,
                RoadGame.translated(PREFIX + toward.getName()), line(sign, 2));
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

    /** Quarter turns from east, the model's original direction. */
    static int quarter(Direction toward) {
        return switch (toward) {
            case SOUTH -> 1;
            case WEST -> 2;
            case NORTH -> 3;
            default -> 0;
        };
    }

    public static BlockStateModelPart part(BlockGetter level, BlockPos pos) {
        var models = timber;
        if (models == null || !(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) return null;
        var waypost = of(sign);
        return waypost == null ? null
                : models.part(
                        waypost.fork() || waypost.crossing() ? WaypostPart.CROSSROADS_POST : WaypostPart.VILLAGE_POST,
                        quarter(waypost.toward()));
    }

    /** Return false to keep the vanilla sign in the chunk mesh. */
    public static boolean collect(BlockGetter level, BlockPos pos, List<BlockStateModelPart> parts) {
        var part = part(level, pos);
        if (part == null) return false;
        parts.add(part);
        return true;
    }

    public static Drawn extract(SignBlockEntity sign, float partial) {
        var waypost = of(sign);
        if (waypost == null) return null;
        if (waypost.fork()) {
            var arms = WaypostArms.read(sign);
            return new Drawn(waypost, arms,
                    WaypostMotion.frame(sign, arms.shade, arms.heights, arms.yaw, partial).clone());
        }
        boolean crossing = waypost.crossing();
        return new Drawn(waypost, null,
                WaypostMotion.frame(sign, crossing ? BEARINGS : new Direction[]{waypost.toward()},
                        crossing ? HEIGHTS : null, partial).clone());
    }

    /** The pose starts at the corner of the sign block. */
    public static void submit(Drawn drawn, PoseStack pose, SubmitNodeCollector out, int light) {
        var waypost = drawn.waypost();
        float[] sway = drawn.sway();
        if (waypost.fork()) {
            var arms = drawn.arms();
            for (int i = 0; i < arms.yaw.length; i++) {
                pose.pushPose();
                turn(pose, arms.yaw[i]);
                pose.translate(0, (arms.heights[i] - FINGER) / 16, 0);
                swayArm(pose, sway, i, FINGER);
                moving(WaypostPart.CROSSROADS_ARM, pose, out, light);
                lettering(pose, out, light, arms.names[i], 19.2f, FINGER + 1.12f, 0.015f, 0.80f, INK);
                lettering(pose, out, light, arms.distances[i], 19.2f, FINGER - 1.15f, 0.013f, 0.76f, INK);
                pose.popPose();
            }
            return;
        }
        pose.pushPose();
        turn(pose, waypost.yaw());
        if (waypost.crossing()) {
            for (int i = 0; i < BEARINGS.length; i++) {
                pose.pushPose();
                turn(pose, BEARINGS[i].toYRot());
                // The shared arm model sits at the lower pair's height. Offset the upper pair at render time.
                pose.translate(0, (HEIGHTS[i] - FINGER) / 16, 0);
                swayArm(pose, sway, i, FINGER);
                moving(WaypostPart.CROSSROADS_ARM, pose, out, light);
                lettering(pose, out, light, RoadGame.translated(PREFIX + BEARINGS[i].getName()), 19.2f, FINGER, 0.0205f,
                        0.8f, INK);
                pose.popPose();
            }
        } else {
            swayArm(pose, sway, 0, 19);
            moving(WaypostPart.VILLAGE_ARM, pose, out, light);
            lettering(pose, out, light, waypost.title(), 20f, 19f, 0.0225f, 0.92f, INK);
            pose.rotateAround(new Quaternionf().rotateZ(sway[WaypostMotion.ROCK]).rotateX(-sway[WaypostMotion.SWING])
                    .rotateY(sway[WaypostMotion.TWIST]), WaypostSway.PLAQUE, WaypostSway.HINGE, 0.5f);
            moving(WaypostPart.VILLAGE_PLAQUE, pose, out, light);
            lettering(pose, out, light, waypost.bearing(), 20.5f, 10.4f, 0.015f, 0.75f, GILT);
            lettering(pose, out, light, waypost.distance(), 20.5f, 8f, 0.0125f, 0.75f, GILT);
        }
        pose.popPose();
    }

    private static void moving(WaypostPart part, PoseStack pose, SubmitNodeCollector out, int light) {
        var models = timber;
        var model = models == null ? null : models.part(part, 0);
        if (model != null)
            out.submitBlockModel(pose, RenderTypes.entitySolid(TextureAtlas.LOCATION_BLOCKS), List.of(model), NO_TINT,
                    light, OverlayTexture.NO_OVERLAY, 0);
    }

    private static void swayArm(PoseStack pose, float[] sway, int arm, float height) {
        int at = arm * WaypostMotion.SIZE;
        pose.rotateAround(
                new Quaternionf().rotateY(sway[at + WaypostMotion.YAW]).rotateZ(sway[at + WaypostMotion.PITCH]),
                0.5f, height / 16, 0.5f);
    }

    /** The model points east. Minecraft yaw starts at south and increases towards west. */
    private static void turn(PoseStack pose, float yaw) {
        pose.translate(0.5f, 0, 0.5f);
        ClientVersion.turn(pose, 270 - yaw);
        pose.translate(-0.5f, 0, -0.5f);
    }

    private static void lettering(PoseStack pose, SubmitNodeCollector out, int light, Component label,
            float x, float y, float maxScale, float width, int colour) {
        Font font = Minecraft.getInstance().font;
        var text = label.getVisualOrderText();
        int pixels = font.width(text);
        if (pixels == 0) return;
        float scale = Math.min(maxScale, width / pixels);
        pose.pushPose();
        pose.translate(x / 16f, y / 16f, 0.5f);
        for (int face = 0; face < 2; face++) {
            pose.pushPose();
            if (face == 1) ClientVersion.turn(pose, 180);
            pose.translate(0, 0, 1 / 16f + 0.006f);
            pose.scale(scale, -scale, scale);
            out.submitText(pose, -pixels / 2f, -3.7f, text, false, Font.DisplayMode.NORMAL, light, colour, 0, 0);
            pose.popPose();
        }
        pose.popPose();
    }
}
