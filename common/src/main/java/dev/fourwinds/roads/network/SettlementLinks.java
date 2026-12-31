package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Which places would share a road on a flat map? The planner later checks the actual terrain. */
public final class SettlementLinks {
    public static final int CROSSROADS_REACH = 900;
    private static final int BASE_TRACK_REACH = 560;

    final int villageReach;
    public final int trackReach;
    final int extraLinks;

    public SettlementLinks(int crossroadsShare, int extraLinks) {
        // Fewer crossroads leave larger gaps. Villages can reach 900–1500 blocks and tracks 560–860.
        int missingPercent = 100 - crossroadsShare;
        villageReach = CROSSROADS_REACH + missingPercent * 6;
        trackReach = BASE_TRACK_REACH + missingPercent * 3;
        this.extraLinks = extraLinks;
    }

    // A cheap outer bound for scanning many pairs. The exact reach also depends on the kinds of places.
    public boolean withinMaxReach(Hub a, Hub b) {
        return distanceSquared(a, b) <= (long) villageReach * villageReach;
    }

    public long reachSquared(Hub a, Hub b) {
        boolean twoVillages = a.kind() == Kind.VILLAGE && b.kind() == Kind.VILLAGE;
        long reach = twoVillages ? villageReach : CROSSROADS_REACH;
        return reach * reach;
    }

    List<Hub> nearby(Places places, Hub start) {
        var neighbours = new ArrayList<Hub>();
        for (Hub other : places.hubs(start.center(), villageReach)) {
            if (!other.settlement() || other.key() == start.key()) continue;
            if (villageReach == CROSSROADS_REACH || distanceSquared(start, other) <= reachSquared(start, other)) {
                neighbours.add(other);
            }
        }
        neighbours.sort(Comparator.comparingLong((Hub other) -> distanceSquared(start, other))
                .thenComparingLong(Hub::key));
        return neighbours;
    }

    /** A landmark's track must be strictly shorter than its reach. Break ties by the place key. */
    static Hub nearest(Places places, Hub landmark, int reach) {
        Hub best = null;
        long bestSquared = (long) reach * reach;
        for (Hub candidate : places.hubs(landmark.center(), reach)) {
            if (!candidate.settlement()) continue;
            long squared = distanceSquared(candidate, landmark);
            boolean winsTie = squared == bestSquared && best != null && candidate.key() < best.key();
            if (squared < bestSquared || winsTie) {
                best = candidate;
                bestSquared = squared;
            }
        }
        return best;
    }

    boolean natural(Places places, Hub a, Hub b) {
        long spanSquared = distanceSquared(a, b);
        if (spanSquared > reachSquared(a, b)) return false;
        for (Hub other : places.hubs(midpoint(a, b), searchRadius(spanSquared))) {
            if (!other.settlement() || other.key() == a.key() || other.key() == b.key()) continue;
            if (blocks(a, b, other, extraLinks, spanSquared)) return false;
        }
        return true;
    }

    static long distanceSquared(Hub a, Hub b) {
        return a.center().distanceSquared(b.center());
    }

    public static Point midpoint(Hub a, Hub b) {
        // Keep integer division towards zero, including west and north of the origin.
        return new Point((a.center().x() + b.center().x()) / 2, (a.center().z() + b.center().z()) / 2);
    }

    public static int searchRadius(long spanSquared) {
        // The furthest possible blocker forms an equilateral triangle with the ends.
        // Its height is sqrt(3)/2 of the span. Round up to 0.87 and allow for the integer midpoint.
        return (int) Math.ceil(Math.sqrt(spanSquared) * 0.87) + 2;
    }

    public static boolean blocks(Hub a, Hub b, Hub other, int extraLinks, long spanSquared) {
        // Normally a third place must be closer to BOTH ends than they are to one another.
        // A place exactly on a circle leaves the direct road open.
        if (extraLinks <= 0) {
            return distanceSquared(a, other) < spanSquared && distanceSquared(b, other) < spanSquared;
        }

        // As extraLinks rises from 0 to 100, the two circles shrink and slide towards one another.
        // At 100 they coincide, with AB as the diameter. Fewer places can block the direct link.
        double beta = 2 - extraLinks / 100.0;
        double radiusSquared = beta * beta * spanSquared / 4;
        double fraction = beta / 2;
        return insideCircle(other.center(), a.center(), b.center(), fraction, radiusSquared)
                && insideCircle(other.center(), b.center(), a.center(), fraction, radiusSquared);
    }

    private static boolean insideCircle(Point site, Point from, Point to, double fraction, double radiusSquared) {
        double centerX = (1 - fraction) * from.x() + fraction * to.x();
        double centerZ = (1 - fraction) * from.z() + fraction * to.z();
        double dx = site.x() - centerX;
        double dz = site.z() - centerZ;
        return dx * dx + dz * dz < radiusSquared;
    }
}
