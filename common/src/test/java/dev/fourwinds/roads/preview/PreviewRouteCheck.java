package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.network.RoadNetworkCheck;
import dev.fourwinds.roads.route.RoutePlannerCheck;
import java.util.Random;
import static dev.fourwinds.roads.RoadLayout.Point;

/** The accelerated queries must give the same answers with any visit order. */
public final class PreviewRouteCheck {
    public static void check() {
        RoadNetworkCheck.checkRescue();
        var random = new Random(7019823);
        for (int i = 0; i < 4096; i++) {
            int x = random.nextInt(60000000) - 30000000, z = random.nextInt(60000000) - 30000000;
            int dx = random.nextInt(2049) - 1024, dz = random.nextInt(2049) - 1024;
            var p = new Point(x + dx, z + dz);
            var q = new Point(x + Math.max(-256, Math.min(256, dx)), z + Math.max(-256, Math.min(256, dz)));
            long distance = p.distanceSquared(q);
            assert p.distanceSquaredToSquare(x, z, 256) == distance;
        }
        assert new Point(248, -301).distanceSquaredToSquare(-8, -45, 256) == 0;
        assert new Point(249, -301).distanceSquaredToSquare(-8, -45, 256) == 1;
        RoutePlannerCheck.checkCorridor(random);
    }
}
