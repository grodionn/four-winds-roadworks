package dev.fourwinds.roads.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import java.util.Arrays;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.block.dispatch.BlockStateModelPart;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.SignBlockEntity;

/**
 * Wayposts on Minecraft 26.x. A waypost is a standing sign whose text names a crossroads, a village or a pixie
 * village. The chunk mesh draws its timber in place of the sign board (see {@link #collect}), and the sign's
 * renderer letters the arms (see {@link #submit}).
 */
public final class WaypostRenderer {
    private static final String PREFIX = "sign.fourwindsroadworks.";
    private static final int INK = 0xff241b12;

    /** What a waypost shows: which timber model, which way it points, and the words on its arms. */
    public record Waypost(boolean tfc, boolean crossing, Direction toward, Component title, Component bearing, Component distance) {}

    private record Arm(Direction direction, float height, Component label) {}
    // Upper and lower mortises in the Blockbench model, in sixteenths of a block.
    private static final List<Arm> ARMS = Arrays.asList(
            new Arm(Direction.EAST, 20.5f, RoadGame.translated(PREFIX + "east")),
            new Arm(Direction.WEST, 19.5f, RoadGame.translated(PREFIX + "west")),
            new Arm(Direction.NORTH, 12.5f, RoadGame.translated(PREFIX + "north")),
            new Arm(Direction.SOUTH, 13.5f, RoadGame.translated(PREFIX + "south")));

    /** The timber of each kind of waypost, turned to each quarter; filled in by the loader when models load. */
    public interface Timber { BlockStateModelPart part(boolean tfc, boolean crossing, int quarter); }
    public static volatile Timber timber;

    private WaypostRenderer() {}

    private static String key(Component text) { return RoadGame.translationKey(text); }

    private static Component line(SignBlockEntity sign, int i) { return sign.getText(net.minecraft.world.level.block.entity.SignTextSlot.FRONT).getMessages(false).get(i); }

    public static boolean isWaypost(SignBlockEntity sign) { return of(sign) != null; }

    /** The waypost a sign stands for, or null for an ordinary sign. */
    public static Waypost of(SignBlockEntity sign) {
        if (!(sign.getBlockState().getBlock() instanceof StandingSignBlock)) return null;
        Component title = line(sign, 0);
        String name = key(title);
        if (!name.equals(PREFIX + "crossing") && !name.equals(PREFIX + "village") && !name.equals(PREFIX + "pixies")) return null;
        boolean crossing = name.equals(PREFIX + "crossing");
        Direction toward = crossing ? Direction.EAST : bearing(line(sign, 1));
        if (toward == null || !toward.getAxis().isHorizontal()) return null;
        boolean tfc = RoadApi.blockId(sign.getBlockState().getBlock()).getNamespace().equals("tfc");
        return new Waypost(tfc, crossing, toward, title, RoadGame.translated(PREFIX + toward.getName()), line(sign, 2));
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

    /** Quarter turns from east, the way the timber model faces before it is turned. */
    static int quarter(Direction toward) {
        return switch (toward) {
            case SOUTH -> 1;
            case WEST -> 2;
            case NORTH -> 3;
            default -> 0;
        };
    }

    /** The waypost timber to draw at this block in place of a sign board, or null to draw the block as usual. */
    public static BlockStateModelPart part(BlockGetter level, BlockPos pos) {
        var models = timber;
        if (models == null || !(level.getBlockEntity(pos) instanceof SignBlockEntity sign)) return null;
        var waypost = of(sign);
        return waypost == null ? null : models.part(waypost.tfc(), waypost.crossing(), quarter(waypost.toward()));
    }

    /** Puts the waypost's timber into a chunk mesh in place of the sign board. False when the block draws as usual. */
    public static boolean collect(BlockGetter level, BlockPos pos, List<BlockStateModelPart> parts) {
        var part = part(level, pos);
        if (part == null) return false;
        parts.add(part);
        return true;
    }

    /** Letters the arms. The pose stands at the sign block's corner. */
    public static void submit(Waypost waypost, PoseStack pose, SubmitNodeCollector out, int light) {
        pose.pushPose();
        turn(pose, waypost.toward());
        if (waypost.crossing()) {
            for (Arm arm : ARMS) {
                pose.pushPose();
                turn(pose, arm.direction());
                lettering(pose, out, light, arm.label(), 18.5f, arm.height(), 0.01953125f, 0.88f);
                pose.popPose();
            }
        } else {
            lettering(pose, out, light, waypost.title(), 18.75f, 20.85f, 0.015625f, 0.96f);
            lettering(pose, out, light, waypost.bearing(), 18.75f, 17.9f, 0.01171875f, 0.9f);
            lettering(pose, out, light, waypost.distance(), 19.5f, 10f, 0.015625f, 0.82f);
        }
        pose.popPose();
    }

    private static void turn(PoseStack pose, Direction bearing) {
        pose.translate(0.5f, 0, 0.5f);
        pose.rotateDegrees(Axis.YP, 270 - bearing.toYRot());
        pose.translate(-0.5f, 0, -0.5f);
    }

    private static void lettering(PoseStack pose, SubmitNodeCollector out, int light, Component label,
            float x, float y, float maxScale, float width) {
        Font font = Minecraft.getInstance().font;
        var text = label.getVisualOrderText();
        int pixels = font.width(text);
        if (pixels == 0) return;
        float scale = Math.min(maxScale, width / pixels);
        pose.pushPose();
        pose.translate(x / 16f, y / 16f, 11 / 16f);
        for (int face = 0; face < 2; face++) {
            pose.pushPose();
            if (face == 1) pose.rotateDegrees(Axis.YP, 180);
            pose.translate(0, 0, 1 / 16f + 0.002f);
            pose.scale(scale, -scale, scale);
            out.submitText(pose, -pixels / 2f, -3.7f, text, false, Font.DisplayMode.NORMAL, light, INK, 0, 0);
            pose.popPose();
        }
        pose.popPose();
    }
}
