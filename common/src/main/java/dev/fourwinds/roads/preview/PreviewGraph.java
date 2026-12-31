package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.SettlementLinks;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.concurrent.atomic.LongAdder;

/**
 * The client can test links against settlements already surveyed. Keep results with their network so a replan
 * can't reuse decisions made with different nodes or density.
 */
public final class PreviewGraph {
    public static final int LIMIT = 128;
    private static final boolean CHECK = Boolean.getBoolean("fourwinds.preview.check");
    private final ArrayBlockingQueue<Batch> requests = new ArrayBlockingQueue<>(4);
    private final LongAdder hits = new LongAdder(), errors = new LongAdder();
    private volatile boolean enabled;

    public void enable() { enabled = true; }

    public void close() {
        enabled = false;
        requests.clear();
    }

    public Batch next() { return enabled ? requests.poll() : null; }

    public long hits() { return hits.sum(); }

    public long errors() { return errors.sum(); }

    // Each network owns its own ring. Even late results after a replan can only enter the old ring.
    public final class Window {
        private final AtomicReferenceArray<Batch> recent = new AtomicReferenceArray<>(6);
        private int cursor;

        public void offer(Point center, int radius, List<Hub> hubs, int extra) {
            if (!enabled || requests.remainingCapacity() == 0 || radius > 4096 || extra < 0 || extra > 100) return;
            var batch = new Batch(this, center, radius, extra);
            for (var h : hubs)
                if (h.settlement()) {
                    if (batch.count() == LIMIT || batch.index.put(h.key(), batch.count()) != null) return;
                    batch.sites[batch.count() - 1] = h;
                }
            if (batch.count() >= 2) requests.offer(batch);
        }

        public Boolean linked(Hub a, Hub b, long ab) {
            if (!enabled) return null;
            for (int i = 0; i < recent.length(); i++) {
                var batch = recent.get(i);
                if (batch == null) continue;
                Boolean result = batch.lookup(a, b, ab);
                if (result != null) {
                    hits.increment();
                    return result;
                }
            }
            return null;
        }

        public boolean verify(boolean answer, java.util.function.BooleanSupplier original) {
            if (!CHECK) return answer;
            boolean expected = original.getAsBoolean();
            if (answer != expected) {
                errors.increment();
                close();
            }
            return expected;
        }
    }

    public static final class Batch {
        private final Window owner;
        private final Point center;
        private final int radius, extra;
        private final Hub[] sites = new Hub[LIMIT];
        private final Map<Long, Integer> index = new HashMap<>();
        private int[] matrix;

        private Batch(Window owner, Point center, int radius, int extra) {
            this.owner = owner;
            this.center = center;
            this.radius = radius;
            this.extra = extra;
        }

        public int count() { return index.size(); }

        public int extra() { return extra; }

        public int[] positions() {
            int[] result = new int[count() * 2];
            for (int i = 0; i < count(); i++) {
                result[i * 2] = sites[i].center().x() - center.x();
                result[i * 2 + 1] = sites[i].center().z() - center.z();
            }
            return result;
        }

        // A blocker is sufficient even on a partial lens. Absence is conclusive only if
        // the whole disc that natural() would query is inside the surveyed area.
        Boolean lookup(Hub a, Hub b, long ab) {
            Integer i = index.get(a.key()), j = index.get(b.key());
            if (i == null || j == null || i.equals(j) || !sites[i].equals(a) || !sites[j].equals(b)) return null;
            int result = matrix[i * count() + j];
            if (result == 0) return false;
            if (result != 1) return null;
            int left = radius - SettlementLinks.searchRadius(ab);
            if (left < 0 || center.distanceSquared(SettlementLinks.midpoint(a, b)) > (long) left * left) return null;
            return true;
        }

        // Check a full dispatch on first use, then one pair per batch. QA additionally
        // checks every consumed answer against the original, unbounded world query.
        public void publish(int[] result, boolean first) {
            int n = count();
            if (result.length != n * n) throw new IllegalStateException("Incomplete road graph");
            boolean checked = false;
            for (int i = 0; i < n; i++)
                for (int j = i + 1; j < n; j++) {
                    int answer = result[i * n + j];
                    if (answer < 0) continue;
                    if (answer > 1 || answer != result[j * n + i])
                        throw new IllegalStateException("Invalid road graph");
                    if (checked && !first && !CHECK) continue;
                    Hub a = sites[i], b = sites[j];
                    long ab = a.center().distanceSquared(b.center());
                    boolean linked = true;
                    for (int k = 0; k < n; k++)
                        if (k != i && k != j && SettlementLinks.blocks(a, b, sites[k], extra, ab)) {
                            linked = false;
                            break;
                        }
                    if (linked != (answer == 1)) throw new IllegalStateException("GPU road graph mismatch");
                    checked = true;
                }
            matrix = result;
            owner.recent.set(owner.cursor++ % owner.recent.length(), this);
        }
    }
}
