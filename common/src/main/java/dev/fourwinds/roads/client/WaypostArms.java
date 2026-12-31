package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.entity.SignBlockEntity;

final class WaypostArms {
    static final String KEY = "sign.fourwindsroadworks.arm";
    private static final Map<SignBlockEntity, WaypostArms> POSTS = new WeakHashMap<>();
    private final Component[] lines = new Component[4];
    final Component[] names, distances;
    final Direction[] shade;
    final float[] yaw, heights;

    static WaypostArms read(SignBlockEntity sign) {
        var known = POSTS.get(sign);
        if (known != null && known.unchanged(sign)) return known;
        var post = new WaypostArms(sign);
        POSTS.put(sign, post);
        return post;
    }

    private boolean unchanged(SignBlockEntity sign) {
        for (int i = 0; i < 4; i++)
            if (lines[i] != WaypostAccess.line(sign, i)) return false;
        return true;
    }

    // Early 0.8.0 signs stored a made-up name alone for a crossing, or after the village label.
    // Read those saves without rewriting their block entities or touching player lettering.
    static Component title(Component text) {
        String key = RoadGame.translationKey(text);
        if (key.startsWith("sign.fourwindsroadworks.place."))
            return RoadGame.translated("sign.fourwindsroadworks.crossing");
        if (key.equals("sign.fourwindsroadworks.village") && !text.getSiblings().isEmpty())
            for (var part : text.getSiblings())
                if (RoadGame.translationKey(part).startsWith("sign.fourwindsroadworks.place."))
                    return RoadGame.translated(key);
        return text;
    }

    private record Board(Component name, Component distance, int step) {}

    private static Board board(Component line) {
        if (!KEY.equals(RoadGame.translationKey(line))) return null;
        Object[] args = RoadGame.translationArgs(line);
        if (args.length != 3 || !(args[0] instanceof Component name)) return null;
        try {
            int step = Integer.parseInt(args[2].toString());
            // Existing signs store a string. A new village board includes the localised biome name.
            Component distance = args[1] instanceof Component text ? text : RoadGame.literal(args[1].toString());
            return step >= 0 && step < 16 ? new Board(name, distance, step) : null;
        } catch (NumberFormatException ignored) {
            // A command can leave a sign with an incomplete direction.
            return null;
        }
    }

    /** Keep this check stateless. On 26.x mesh builders can call it from worker threads. */
    static boolean any(SignBlockEntity sign) {
        for (int i = 0; i < 4; i++) {
            var line = WaypostAccess.line(sign, i);
            if (board(line) != null) return true;
            for (var extra : line.getSiblings())
                if (board(extra) != null) return true;
        }
        return false;
    }

    private static void read(Component line, List<Board> boards) {
        var board = boards.size() < 16 ? board(line) : null;
        if (board != null) boards.add(board);
    }

    private WaypostArms(SignBlockEntity sign) {
        var boards = new ArrayList<Board>();
        for (int i = 0; i < 4; i++) {
            var line = lines[i] = WaypostAccess.line(sign, i);
            read(line, boards);
            for (var extra : line.getSiblings())
                read(extra, boards);
        }
        int count = boards.size();
        names = new Component[count];
        distances = new Component[count];
        yaw = new float[count];
        heights = new float[count];
        shade = new Direction[count];
        for (int i = 0; i < count; i++) {
            var board = boards.get(i);
            names[i] = title(board.name());
            distances[i] = board.distance();
            yaw[i] = board.step() * 22.5f;
            shade[i] = Direction.fromYRot(yaw[i]);
            // Give close turns separate levels. Opposite arms can share a collar on the post.
            float best = -1;
            for (float h : new float[]{19.5f, 12.5f, 5.5f}) {
                float gap = 180;
                for (int j = 0; j < i; j++)
                    if (heights[j] == h) {
                        float angle = Math.abs(yaw[i] - yaw[j]);
                        gap = Math.min(gap, Math.min(angle, 360 - angle));
                    }
                if (gap > best) {
                    best = gap;
                    heights[i] = h;
                }
                if (gap >= 112.5f) break;
            }
        }
    }
}
