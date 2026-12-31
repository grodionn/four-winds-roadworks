package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;

final class PreviewPathCheck {
    private PreviewPathCheck() {}

    static void check() {
        int land = Column.pack(64, false), wet = Column.pack(62, true);
        for (int direction : new int[]{-1, 1}) {
            var path = new PreviewPath(-100, 0, -100 + direction * 160, 0,
                    (x, z) -> Math.abs(x + 100 - direction * 80) < 18 && Math.abs(z) < 22 ? wet : land);
            path.solve();
            assert path.x(0) == -100 && path.z(0) == 0;
            assert path.x(path.steps) == -100 + direction * 160 && path.z(path.steps) == 0;
            assert Math.abs(path.z(path.steps / 2)) >= 22;
        }
        var hill = new PreviewPath(0, 0, 0, -160,
                (x, z) -> Math.abs(z + 80) < 18 && Math.abs(x) < 20 ? Column.pack(100, false) : land);
        hill.solve();
        assert Math.abs(hill.x(hill.steps / 2)) >= 20;
        var flat = new PreviewPath(-3200, -100, 0, -100, (x, z) -> land);
        flat.solve();
        assert flat.steps == PreviewPath.MAX && flat.sampled();
        for (int i = 0; i <= flat.steps; i++)
            assert flat.z(i) == -100;
        var empty = new PreviewPath(-7, -9, 7, 9, (x, z) -> Integer.MIN_VALUE);
        assert !empty.sampled();
        try {
            empty.complete(new int[empty.terrain.length], false);
            throw new AssertionError("malformed GPU path accepted");
        } catch (IllegalArgumentException expected) {}
        // A rejected GPU result must leave the CPU solver usable.
        empty.solve();
        assert empty.x(0) == -7 && empty.z(empty.steps) == 9;
        int[] straight = new int[flat.terrain.length];
        java.util.Arrays.fill(straight, PreviewPath.CENTRE);
        flat.complete(straight, true);
    }
}
