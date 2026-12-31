package dev.fourwinds.roads.client;

import java.util.ArrayList;
import java.util.List;

public final class MapScaleCheck {
    private MapScaleCheck() {}

    private static void checkMapUpdates() {
        var map = new MapPixels(7, 4);
        int[] frame = new int[7 * 4];
        assert map.update(frame) : "the first frame needs an upload even if it is blank";
        bounds(map, 0, 0, 7, 4);
        assert !map.update(frame.clone()) : "unchanged pixels triggered an upload";

        // Draw and erase a road using the same frame buffer as the caller.
        frame[1 * 7 + 5] = 0xff336600;
        frame[3 * 7 + 1] = 0xff336600;
        assert map.update(frame) : "missed changes on separate rows";
        bounds(map, 1, 1, 6, 4);
        frame[1 * 7 + 5] = 0;
        assert map.update(frame) : "erased road would stay visible";
        bounds(map, 5, 1, 6, 2);
        assert !map.update(frame) : "erased pixel was not remembered";
        frame[0] = 1;
        frame[frame.length - 1] = 1;
        assert map.update(frame) : "missed opposite corners";
        bounds(map, 0, 0, 7, 4);
    }

    private static void bounds(MapPixels map, int left, int top, int right, int bottom) {
        assert map.left == left && map.top == top && map.right == right && map.bottom == bottom
                : "upload bounds " + map.left + "," + map.top + " to " + map.right + "," + map.bottom;
    }

    public static void check() {
        checkMapUpdates();
        assert MapScale.border(960, 2) == 64;
        assert MapScale.border(480, 16) == 16;
        assert MapScale.border(240, 1) == 20;
        assert MapScale.covered(63, -19, 64, 20);
        assert MapScale.covered(-63, 19, 64, 20);
        assert !MapScale.covered(63.5, 0, 64, 20);
        assert !MapScale.covered(0, -20, 64, 20);
        assert !MapScale.covered(0, 0, 0, 0);
        // Just west of x = 0, truncating the world coordinate would pick the wrong block.
        assert MapScale.block(-0.1, 2, 0) == -1;
        assert MapScale.block(-256, 0.5, 512) == 0;
        assert MapScale.interval(0.5, 75) == 64;
        var labelled = new ArrayList<Long>();
        MapScale.ticks(-256, 2, 0, 256, 128, (pixel, block, major) -> {
            assert block == 2 * pixel - 256;
            if (major) labelled.add(block);
        });
        assert labelled.equals(List.of(-256L, -128L, 0L, 128L));
        MapScale.ticks(4.5, 0.5, 5, 5, 16, (p, b, m) -> { throw new AssertionError("empty ruler"); });
    }
}
