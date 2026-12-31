import java.lang.reflect.Array;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Map;

/** Exercise the motion code on the client thread without placing blocks or changing the save. */
final class WaypostCheck extends EditorCheck {
    private static final int SIGNS = 32;

    private static String text(Object value) throws Exception {
        return (String) type("net.minecraft.network.chat.Component").getMethod("getString").invoke(value);
    }

    static void checkTitles() throws Exception {
        var words = type("dev.fourwinds.roads.RoadGame");
        var board = type("dev.fourwinds.roads.client.WaypostArms");
        var post = type("dev.fourwinds.roads.travel.Signpost");
        String prefix = "sign.fourwindsroadworks.";
        Object village = call(words, "translated", prefix + "village", new Object[0]);
        Object crossing = call(words, "translated", prefix + "crossing", new Object[0]);
        Object old = call(words, "translated", prefix + "place.10", new Object[0]);
        check(text(call(board, "title", old)).equals(text(crossing)), "old fork kept its name");
        var component = type("net.minecraft.network.chat.Component");
        Object label = call(words, "translated", prefix + "village", new Object[0]);
        var append = label.getClass().getMethod("append", component);
        append.invoke(label, call(words, "literal", " "));
        append.invoke(label, old);
        check(text(call(board, "title", label)).equals(text(village)), "old village kept its name");
        Object player = call(words, "translated", prefix + "player", new Object[]{"Test"});
        check(call(board, "title", player) == player, "player title changed");
        for (String kind : new String[]{"village", "tavern", "structure"}) {
            Object missing = call(post, "title", kind, "structure.example.missing");
            Object expected = call(words, "translated", prefix + kind, new Object[0]);
            check(text(missing).equals(text(expected)), "wrong fallback for " + kind);
        }
        // A known translation stands in for the entry a structure mod supplies.
        Object named = call(post, "title", "village", prefix + "tavern");
        check(text(named).equals(text(call(words, "translated", prefix + "tavern", new Object[0]))),
                "translation ignored");
        say("PASS destination titles " + text(village) + " / " + text(crossing) + " / " + text(named));
    }

    private static void checkFork(Object sign, Class<?> motion) throws Exception {
        checkTitles();
        var words = type("dev.fourwinds.roads.RoadGame");
        var boards = type("dev.fourwinds.roads.client.WaypostArms");
        Object text = call(sign, "getFrontText");
        int[] notches = {1, 3, 9};
        for (int i = 0; i < notches.length; i++) {
            String[] types = {"village", "crossing", "tavern"};
            Object name = call(words, "translated", "sign.fourwindsroadworks." + types[i], new Object[0]);
            Object line = call(words, "translated", "sign.fourwindsroadworks.arm",
                    new Object[]{name, "≈" + (110 + i), Integer.toString(notches[i])});
            text = call(text, "setMessage", i, line);
        }
        set(sign, "frontText", text);
        Object fork = call(boards, "read", sign);
        check(fork == call(boards, "read", sign), "decoded unchanged sign twice");
        var angles = (float[]) field(fork, "yaw");
        var levels = (float[]) field(fork, "heights");
        check(Arrays.equals(angles, new float[]{22.5f, 67.5f, 202.5f}), "wrong fork angles");
        check(levels[0] != levels[1] && levels[0] == levels[2], "nearby arms overlap");
        float[] values = (float[]) call(motion, "frame", sign, field(fork, "shade"), levels, angles, 0.5f);
        check(values.length == 15, "wrong arm count");
        var moving = motion.getDeclaredField("MOVING");
        moving.setAccessible(true);
        Object state = ((Map<?, ?>) moving.get(null)).get(sign);
        check(Math.abs(((double[]) field(state, "east"))[0] + Math.sin(Math.PI / 8)) < 1e-6,
                "motion rounded a diagonal arm to a cardinal direction");
        set(sign, "frontText", call(text, "setMessage", 1, call(words, "literal", "")));
        Object changed = call(boards, "read", sign);
        check(changed != fork && ((float[]) field(changed, "yaw")).length == 2, "kept old text after update");
    }

    static void run(Object game) throws Exception {
        Object level = field(game, "level");
        Class<?> motion = type("dev.fourwinds.roads.client.WaypostMotion");
        Class<?> sign = type("net.minecraft.world.level.block.entity.SignBlockEntity");
        Class<?> pos = type("net.minecraft.core.BlockPos");
        Class<?> direction = type("net.minecraft.core.Direction");
        var makePos = pos.getConstructor(int.class, int.class, int.class);
        var makeSign = sign.getConstructor(pos, type("net.minecraft.world.level.block.state.BlockState"));
        Object arms = Array.newInstance(direction, 4);
        for (int i = 0; i < 4; i++)
            Array.set(arms, i, direction.getField(new String[]{"EAST", "WEST", "NORTH", "SOUTH"}[i]).get(null));
        float[] heights = {19.5f, 19.5f, 12.5f, 12.5f};
        Method frame = motion.getDeclaredMethod("frame", sign, arms.getClass(), float[].class, float.class);
        frame.setAccessible(true);
        var moving = motion.getDeclaredField("MOVING");
        moving.setAccessible(true);
        Object[] signs = render(() -> {
            Object state = call(type("net.minecraft.world.level.block.Blocks").getField("OAK_SIGN").get(null),
                    "defaultBlockState");
            Object origin = call(field(game, "player"), "blockPosition");
            int x = (int) call(origin, "getX"), y = (int) call(origin, "getY"), z = (int) call(origin, "getZ");
            Object[] group = new Object[SIGNS];
            for (int i = 0; i < SIGNS; i++) {
                // Two grids, one inside and one outside the entity lookup radius.
                var at = makePos.newInstance(x + (i < 16 ? 0 : 64) + (i % 4) * 2, y, z + (i % 16 / 4) * 2);
                group[i] = makeSign.newInstance(at, state);
                call(group[i], "setLevel", level);
            }
            checkFork(group[0], motion);
            return group;
        });
        float[][] buffers = new float[SIGNS][];
        long[] ticks = {Long.MIN_VALUE, 0};
        until("waypost motion on 20 distinct ticks", () -> render(() -> {
            long tick = (long) call(level, "getGameTime");
            if (tick == ticks[0]) return false;
            ticks[0] = tick;
            var motions = (Map<?, ?>) moving.get(null);
            for (int i = 0; i < SIGNS; i++) {
                Object post = signs[i];
                float[] values = (float[]) frame.invoke(null, post, arms, heights, 0.5f);
                check(values.length == 20 && (buffers[i] == null || values == buffers[i]), "lost motion buffer");
                buffers[i] = values;
                for (float v : values)
                    check(Float.isFinite(v), "invalid arm angle");
                var snapshot = values.clone();
                var state = motions.get(post);
                check(state != null && (long) field(state, "time") == tick, "motion did not reach current tick");
                Object second = frame.invoke(null, post, arms, heights, 0.5f);
                check(second == values && Arrays.equals(values, snapshot), "same tick changed arm angles");
            }
            return ++ticks[1] >= 20;
        }));
        say("PASS wayposts 16 near 16 distant 20 ticks 1280 frame calls");
    }
}
