package dev.fourwinds.roads.config;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Record the settings epoch when a cell is first explored, even if it contains no road.
 * A site spanning several cells uses the oldest of their first visits.
 * Changing a setting midway through generation must never leave half an inn.
 */
final class SettingsLedger {
    static final int CELL = 256;
    private static final int SHIFT = 8;
    // No box spans more squares than this each way. A bigger one is a mistake, and gets the oldest value.
    private static final int MAX_CELLS = 16;

    record Change(int epoch, String value) {}

    interface Store {
        void explored(int cellX, int cellZ, int epoch);

        void changed(int epoch, String key, String value);
    }

    private final ConcurrentHashMap<Long, Integer> explored = new ConcurrentHashMap<>();
    // Each list is replaced, never changed in place, so a reader holding one sees a consistent history.
    private final ConcurrentHashMap<String, List<Change>> history = new ConcurrentHashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private final Store store;
    private volatile int epoch;

    SettingsLedger(Store store) { this.store = store; }

    private static long key(int cellX, int cellZ) { return (long) cellX << 32 | cellZ & 0xffffffffL; }

    void loadExplored(int cellX, int cellZ, int at) {
        explored.merge(key(cellX, cellZ), at, Math::min);
        if (at > epoch) epoch = at;
    }

    /** Accept changes in any order. A duplicate epoch replaces the earlier value. */
    void loadChange(int at, String setting, String value) {
        history.compute(setting, (k, list) -> {
            var out = new ArrayList<Change>(list == null ? List.of() : list);
            out.removeIf(c -> c.epoch() == at);
            int i = 0;
            while (i < out.size() && out.get(i).epoch() < at)
                i++;
            out.add(i, new Change(at, value));
            return List.copyOf(out);
        });
        if (at > epoch) epoch = at;
    }

    boolean explore(int blockX, int blockZ) {
        int cx = blockX >> SHIFT, cz = blockZ >> SHIFT;
        long k = key(cx, cz);
        if (explored.containsKey(k)) return false;
        int at;
        // Multiple workers may mark cells together. A settings change takes the write lock so no cell can
        // switch epochs between reading the counter and recording it.
        lock.readLock().lock();
        try {
            at = epoch;
            if (explored.putIfAbsent(k, at) != null) return false;
        } finally {
            lock.readLock().unlock();
        }
        store.explored(cx, cz, at);
        return true;
    }

    boolean anyExplored() { return !explored.isEmpty(); }

    int exploredCount() { return explored.size(); }

    boolean explored(int blockX, int blockZ) { return explored.containsKey(key(blockX >> SHIFT, blockZ >> SHIFT)); }

    boolean begin(String setting, String value) {
        lock.writeLock().lock();
        try {
            if (history.containsKey(setting)) return false;
            history.put(setting, List.of(new Change(0, value)));
            store.changed(0, setting, value);
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Return the new epoch, or -1 if the value didn't change. */
    int change(String setting, String value) {
        lock.writeLock().lock();
        try {
            var list = history.get(setting);
            if (list != null && !list.isEmpty() && list.get(list.size() - 1).value().equals(value)) return -1;
            int at = ++epoch;
            var out = new ArrayList<Change>(list == null ? List.of() : list);
            out.add(new Change(at, value));
            history.put(setting, List.copyOf(out));
            store.changed(at, setting, value);
            return at;
        } finally {
            lock.writeLock().unlock();
        }
    }

    String latest(String setting) {
        var list = history.get(setting);
        return list == null || list.isEmpty() ? null : list.get(list.size() - 1).value();
    }

    List<Change> history(String setting) {
        var list = history.get(setting);
        return list == null ? List.of() : list;
    }

    int epoch() { return epoch; }

    String valueAt(String setting, int minX, int minZ, int maxX, int maxZ) {
        // Read the immutable history first. Any cell marked before a change in that history must already be
        // visible when we inspect the footprint.
        var list = history.get(setting);
        if (list == null || list.isEmpty()) return null;
        if (list.size() == 1) return list.get(0).value();
        int x0 = minX >> SHIFT, z0 = minZ >> SHIFT, x1 = maxX >> SHIFT, z1 = maxZ >> SHIFT;
        int oldest = Integer.MAX_VALUE;
        if (x1 - x0 > MAX_CELLS || z1 - z0 > MAX_CELLS)
            oldest = 0;
        else
            for (int x = x0; x <= x1; x++)
                for (int z = z0; z <= z1; z++) {
                    Integer at = explored.get(key(x, z));
                    if (at != null && at < oldest) oldest = at;
                }
        for (int i = list.size() - 1; i > 0; i--)
            if (list.get(i).epoch() <= oldest) return list.get(i).value();
        return list.get(0).value();
    }

    Map<String, List<Change>> histories() { return Map.copyOf(history); }

    /**
     * Follow successive key renames. Keep an explicitly saved value under the new name when both names exist.
     */
    static java.util.Set<String> rename(Map<String, String> read, Map<String, String> renamed) {
        var filled = new java.util.HashSet<String>();
        for (int pass = 0; pass < renamed.size(); pass++) {
            boolean more = false;
            for (var e : renamed.entrySet())
                if (read.containsKey(e.getKey()) && !read.containsKey(e.getValue())) {
                    read.put(e.getValue(), read.get(e.getKey()));
                    filled.add(e.getValue());
                    more = true;
                }
            if (!more) break;
        }
        return filled;
    }
}
