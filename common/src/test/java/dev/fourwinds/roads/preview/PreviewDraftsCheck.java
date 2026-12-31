package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.route.RoutePlanner;
import dev.fourwinds.roads.route.RouteStabilityCheck;
import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.Point;

/** A guide lasts only as long as the editor's search. It cannot change a route. */
public final class PreviewDraftsCheck {
    public static void check() {
        var first = new PreviewDrafts(1);
        var second = new PreviewDrafts(2);
        Point a = new Point(-100, 20), b = new Point(100, 20);
        assert PreviewDrafts.begin(a, b) == null;
        first.track(() -> {
            try (var trace = PreviewDrafts.begin(a, b)) {
                var initial = dots(first);
                assert initial.size() == 12 && initial.get(0).equals(new Point(0, 20));
                assert initial.stream().allMatch(p -> p.z() == 20);
                trace.corridor(List.of(a, new Point(0, 45), b));
                assert dots(first).stream().anyMatch(p -> p.z() > 30);
                trace.corridor(null);
                assert dots(first).equals(initial);
                assert dots(second).isEmpty();
                first.clear();
                trace.corridor(List.of(a, b));
                assert dots(first).isEmpty() : "late coarse line after moving";
            }
            try (var far = PreviewDrafts.begin(new Point(20, 5000), new Point(20, -5000));
                    var near = PreviewDrafts.begin(new Point(15, 20), new Point(45, 20))) {
                assert far != null && near != null : "both active drafts should be visible";
                assert dots(first).get(0).equals(new Point(15, 20)) : "draw nearest first";
                int[] count = {0};
                first.draw(0, 0, 10, 1000, 1000, (x, y) -> count[0]++);
                assert count[0] == 128 : "unbounded GUI work";
            }
            assert RouteStabilityCheck.previewFingerprint() == RouteStabilityCheck.ROUTES : "preview moved roads";
            assert dots(first).isEmpty() : "finished or rejected search left a guide";
        }).run();

        var failure = new IllegalStateException("test stop");
        var land = new RoutePlanner.Ground() {
            public int height(int x, int z) {
                assert !dots(second).isEmpty() : "first terrain query preceded the guide";
                throw failure;
            }

            public boolean wet(int x, int z) { return false; }

            public boolean sea(int x, int z) { return false; }
        };
        try {
            second.track(() -> RoutePlanner.plan(a, b, 4, 1, 70, 70, land)).run();
            throw new AssertionError("missing terrain query");
        } catch (IllegalStateException e) {
            assert e == failure;
        }
        assert dots(second).isEmpty() : "failed search left a guide";
        assert PreviewDrafts.begin(a, b) == null : "retained preview on a reused worker";
    }

    private static List<Point> dots(PreviewDrafts drafts) {
        var points = new ArrayList<Point>();
        drafts.draw(0, 0, 1, 60, 60, (x, y) -> {
            assert x >= 0 && x < 60 && y >= 0 && y < 60;
            points.add(new Point(x, y));
        });
        return points;
    }
}
