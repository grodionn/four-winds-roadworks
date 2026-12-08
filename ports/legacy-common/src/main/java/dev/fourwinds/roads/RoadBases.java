package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * What Four Winds Roadworks keeps with a chunk on Minecraft 1.16.5 and 1.12.2: the ground under every block of road a
 * rammer laid (as {@code fourwindsroadworks:road_ground} does on the newer versions), and the floor of the roads this
 * mod generated in the chunk, which a rammer leaves as it is (the newer versions know their road tiles).
 *
 * <p>Kept with the chunk and not in the block state, so any block of any mod can be ground. An entry goes when its
 * road block is replaced by anything that is not road; it is held to the end of the tick, for a player's break, which
 * asks for the drops after the block is gone. A road block with no entry drops nothing; a ground whose mod was
 * removed reads as nothing and drops nothing.
 *
 * <p>Saved in the chunk's data as {@code fourwindsroadworks:road_ground}: a palette of ground ids, and for each road
 * block its key in the chunk and its index in the palette; and {@code fourwindsroadworks:road_floor}, the keys of the
 * generated floor. {@code G} is the version's ground.
 */
public final class RoadBases<G> {
    /** Entries of road blocks removed in this tick, by dimension and position, for drops asked after the block is gone. */
    private static final Map<String,Object> REMOVED = new HashMap<>();

    private final Map<Integer,G> grounds = new HashMap<>();
    private final java.util.Set<Integer> floor = new java.util.HashSet<>();

    // Height, z and x in the chunk.
    static int key(int x, int y, int z) { return y << 8 | (z & 15) << 4 | x & 15; }

    private static String removedKey(String dimension, int x, int y, int z) { return dimension + ' ' + x + ' ' + y + ' ' + z; }

    G ground(int x, int y, int z) { return grounds.get(key(x, y, z)); }

    void put(int x, int y, int z, G ground) { grounds.put(key(x, y, z), ground); }

    /** A road block was replaced by something else: its entry goes, kept to the end of the tick. Whether there was one. */
    boolean removed(String dimension, int x, int y, int z) {
        G ground = grounds.remove(key(x, y, z));
        if (ground == null) return false;
        REMOVED.put(removedKey(dimension, x, y, z), ground);
        return true;
    }

    /** The ground of a road block removed in this tick, or null. */
    @SuppressWarnings("unchecked")
    static <G> G recentlyRemoved(String dimension, int x, int y, int z) {
        return REMOVED.isEmpty() ? null : (G)REMOVED.get(removedKey(dimension, x, y, z));
    }

    static void endOfTick() { if (!REMOVED.isEmpty()) REMOVED.clear(); }

    void floor(int x, int y, int z) { floor.add(key(x, y, z)); }

    boolean isFloor(int x, int y, int z) { return !floor.isEmpty() && floor.contains(key(x, y, z)); }

    boolean isEmpty() { return grounds.isEmpty() && floor.isEmpty(); }

    // ---- saving: the version writes these into its own tags ---------------------------------------------------

    /** The saved form: a palette of ground ids, the keys of the road blocks and their indexes in the palette. */
    static final class Saved {
        final List<String> palette;
        final int[] keys, grounds, floor;

        Saved(List<String> palette, int[] keys, int[] grounds, int[] floor) {
            this.palette = palette;
            this.keys = keys;
            this.grounds = grounds;
            this.floor = floor;
        }
    }

    Saved save(Function<G,String> id) {
        Map<G,Integer> index = new LinkedHashMap<>();
        List<String> names = new ArrayList<>();
        int[] keys = new int[grounds.size()], ids = new int[keys.length];
        int i = 0;
        for (Map.Entry<Integer,G> e : grounds.entrySet()) {
            keys[i] = e.getKey();
            ids[i++] = index.computeIfAbsent(e.getValue(), b -> {
                names.add(id.apply(b));
                return names.size() - 1;
            });
        }
        int[] floors = new int[floor.size()];
        i = 0;
        for (int k : floor) floors[i++] = k;
        return new Saved(names, keys, ids, floors);
    }

    /** Reads the saved form; a ground {@code byId} cannot find (its mod was removed) is null and drops nothing. */
    static <G> RoadBases<G> load(Saved saved, Function<String,G> byId) {
        RoadBases<G> out = new RoadBases<>();
        List<G> palette = new ArrayList<>();
        for (String name : saved.palette) palette.add(byId.apply(name));
        for (int i = 0; i < Math.min(saved.keys.length, saved.grounds.length); i++) {
            int p = saved.grounds[i];
            if (p >= 0 && p < palette.size() && palette.get(p) != null) out.grounds.put(saved.keys[i], palette.get(p));
        }
        for (int k : saved.floor) out.floor.add(k);
        return out;
    }
}
