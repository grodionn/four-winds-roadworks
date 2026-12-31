import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** A second, unstarted Session shares the running level, never the first preview's maps. */
final class Eviction extends EditorCheck {
    private final Object copy, network, visibleTile;
    private final Map<Long, Object> ground, plans;
    private final Map<Long, int[]> colours;
    private final Map<String, Object> found;
    private final int limit, sea;
    private final long retained, victim;
    private final Set<String> shared;
    private final Set<String> privateRoads;

    private static Set<String> signatures(Object tile) throws Exception {
        Set<String> out = new TreeSet<>();
        for (Object route : (List<?>) field(tile, "routes")) {
            out.add((String) call(type("dev.fourwinds.roads.preview.WorldPreview"), "signature", route));
        }
        return out;
    }

    private record Pair(long retained, long victim, Set<String> shared, Set<String> privateRoads) {}

    private static Pair choose(Map<Long, Object> tiles) throws Exception {
        // Include a road shared by two tiles and another owned only by the eviction candidate.
        List<Long> keys = new ArrayList<>(tiles.keySet());
        Collections.sort(keys);
        for (long key : keys) {
            int x = (int) (key >> 32), z = (int) key;
            for (long other : keys) {
                if (Math.abs(x - (int) (other >> 32)) + Math.abs(z - (int) other) != 1) continue;
                var roads = signatures(tiles.get(other));
                var common = new TreeSet<>(roads);
                common.retainAll(signatures(tiles.get(key)));
                roads.removeAll(common);
                if (!common.isEmpty() && !roads.isEmpty()) return new Pair(key, other, common, roads);
            }
        }
        throw new AssertionError("No adjacent real tiles with both shared and exclusive roads on this map");
    }

    @SuppressWarnings("unchecked")
    private Eviction(Object session) throws Exception {
        var pair = choose((Map<Long, Object>) field(session, "plannedTiles"));
        retained = pair.retained();
        victim = pair.victim();
        shared = pair.shared();
        privateRoads = pair.privateRoads();
        Constructor<?> ctor = session.getClass().getDeclaredConstructor(type("net.minecraft.server.MinecraftServer"));
        ctor.setAccessible(true);
        copy = ctor.newInstance(field(session, "server"));
        limit = (int) field(copy, "KEEP_TILES");
        sea = (int) call(field(copy, "level"), "getSeaLevel");
        network = field(field(session, "drawn"), "network");
        ground = (Map<Long, Object>) field(copy, "groundTiles");
        colours = (Map<Long, int[]>) field(copy, "colourTiles");
        plans = (Map<Long, Object>) field(copy, "plannedTiles");
        found = (Map<String, Object>) field(copy, "found");
        set(copy, "wanted", Set.of(retained, victim));
        read(retained);
        read(victim);
        visibleTile = plans.get(retained);
        check(found.keySet().containsAll(shared) && found.keySet().containsAll(privateRoads),
                "missing reference roads");
    }

    private void read(long key) throws Exception {
        var ctor = type("dev.fourwinds.roads.network.RoadNetwork$PreviewBatch").getDeclaredConstructor(network.getClass());
        ctor.setAccessible(true);
        Object batch = ctor.newInstance(network);
        check((boolean) call(copy, "awaitsNoise", key, 4) && (boolean) call(copy, "awaitsNoise", key, 16),
                "new or evicted tile skipped");
        for (char task : new char[]{'g', 'f'})
            call(copy, "job", 0, network, batch, task, key);
        check(!(boolean) call(copy, "awaitsNoise", key, 4) && !(boolean) call(copy, "awaitsNoise", key, 8)
                && (boolean) call(copy, "awaitsNoise", key, 16), "expected only the road search grid");
        call(copy, "job", 0, network, batch, 'r', key);
        check(!(boolean) call(copy, "awaitsNoise", key, 4) && !(boolean) call(copy, "awaitsNoise", key, 16),
                "finished tile still requests noise");
        call(copy, "colour", key, sea, 0, null);
        check(ground.containsKey(key) && plans.containsKey(key) && colours.containsKey(key), "tile read failed");
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private void exercise(boolean terrain) throws Exception {
        Object original = ground.get(victim);
        int[] cells = ((int[]) field(original, "cells")).clone();
        int[] pixels = colours.get(victim).clone();
        var roads = signatures(plans.get(victim));
        var visibleTerrain = ground.get(retained);
        int[] visibleColour = colours.get(retained);
        // A deliberately distant visible entry must survive even if sorted ahead of the victim.
        long guard = key(-16000, -16000);
        set(copy, "wanted", Set.of(retained, guard));
        int tileSize = (int) field(network, "TILE");
        set(copy, "lookX", 15000 * tileSize);
        set(copy, "lookZ", 15000 * tileSize);
        var ctor = visibleTile.getClass().getDeclaredConstructor(List.class, List.class);
        ctor.setAccessible(true);
        Object empty = ctor.newInstance(List.of(), List.of());
        ground.put(guard, visibleTerrain);
        colours.put(guard, visibleColour);
        plans.put(guard, empty);
        Map<Long, Object> full = terrain ? ground : plans;
        Map<Long, Object> small = terrain ? plans : ground;
        // Reuse immutable samples for the filler keys. Only the eviction boundary needs real tile data.
        Object filler = terrain ? visibleTerrain : empty;
        for (int i = 0; full.size() < limit; i++)
            full.put(key(15000 + i % 50, 15000 + i / 50), filler);
        call(copy, "letGo");
        check(full.size() == limit && small.size() == 3 && plans.containsKey(victim) && ground.containsKey(victim),
                "early eviction at threshold");
        full.put(key(14999, 14999), filler);
        int before = full.size();
        check(before == limit + 1, "test did not cross eviction threshold");
        call(copy, "letGo");
        check(full.size() == limit * 9 / 10 && small.size() == 2,
                "unexpected cache sizes " + full.size() + "/" + small.size());
        check(ground.get(retained) == visibleTerrain && colours.get(retained) == visibleColour
                && plans.get(retained) == visibleTile,
                "visible entries changed");
        check(ground.containsKey(guard) && plans.containsKey(guard) && colours.containsKey(guard),
                "visible guard evicted");
        check(!ground.containsKey(victim) && !plans.containsKey(victim) && !colours.containsKey(victim),
                "victim retained");
        check(found.keySet().equals(signatures(visibleTile)) && found.keySet().containsAll(shared)
                && Collections.disjoint(found.keySet(), privateRoads), "shared or exclusive road retention");
        int after = full.size();

        set(copy, "wanted", Set.of(retained, victim));
        read(victim);
        check(ground.get(victim) != original && Arrays.equals(cells, (int[]) field(ground.get(victim), "cells")),
                "ground changed after return");
        check(Arrays.equals(pixels, colours.get(victim)) && signatures(plans.get(victim)).equals(roads)
                && found.keySet().containsAll(privateRoads), "render or routes changed after return");
        say("PASS " + (terrain ? "groundTiles" : "plannedTiles") + " boundary=" + limit + " before=" + before
                + " after=" + after +
                " kept=" + retained + " evicted=" + victim + " shared=" + shared.size() + " exclusive="
                + privateRoads.size() +
                " rebuiltCells=" + cells.length + " rebuiltPixels=" + pixels.length);
    }

    static void run(Object session) throws Exception {
        for (boolean terrain : new boolean[]{true, false}) {
            Eviction fixture = new Eviction(session);
            try {
                fixture.exercise(terrain);
            } finally {
                call(fixture.copy, "close");
            }
        }
    }
}
