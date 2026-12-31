package dev.fourwinds.roads.network;

import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/** Decide whether a village needs one more road. Never follow another village's proposed connection. */
public final class VillageLinks {
    private static final int MAX_CROSSROADS = 2;
    private static final int ATTEMPTS = 3;

    private VillageLinks() {}

    public static Optional<Hub> choose(Hub village, Function<Hub, List<Hub>> neighbours,
            BiPredicate<Hub, Hub> connected, Predicate<Hub> buildable) {
        if (reachesVillage(village, neighbours, connected)) return Optional.empty();
        int tries = 0;
        // The neighbour list is sorted by distance, then by place key to settle ties across chunks.
        for (var other : neighbours.apply(village)) {
            if (other.kind() != Kind.VILLAGE || other.key() == village.key()) continue;
            if (buildable.test(other)) return Optional.of(other);
            if (++tries == ATTEMPTS) break;
        }
        return Optional.empty();
    }

    private record Stop(Hub hub, int crossings) {}

    private static boolean reachesVillage(Hub village, Function<Hub, List<Hub>> neighbours,
            BiPredicate<Hub, Hub> connected) {
        var visited = new HashSet<Long>();
        var open = new ArrayDeque<Stop>();
        visited.add(village.key());
        open.add(new Stop(village, 0));
        while (!open.isEmpty()) {
            var stop = open.removeFirst();
            var near = neighbours.apply(stop.hub());
            for (var other : near) {
                if (other.kind() == Kind.VILLAGE && other.key() != village.key()
                        && connected.test(stop.hub(), other)) return true;
            }
            if (stop.crossings() == MAX_CROSSROADS) continue;
            for (var other : near) {
                if (other.kind() != Kind.WAYPOINT || visited.contains(other.key())) continue;
                if (!connected.test(stop.hub(), other)) continue;
                visited.add(other.key());
                open.addLast(new Stop(other, stop.crossings() + 1));
            }
        }
        return false;
    }
}
