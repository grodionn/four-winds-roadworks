package dev.fourwinds.roads.preview;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.Point;

/** Only active editor searches have a guide. It lives outside the exact road and map caches. */
public final class PreviewDrafts {
    public interface Dot { void at(int x, int y); }

    private static final ThreadLocal<PreviewDrafts> CURRENT = new ThreadLocal<>();
    private static final int MAX_LINKS = 16, MAX_POINTS = 128, MAX_DOTS = 128, GAP = 5;
    private final List<Trace> active = new ArrayList<>();
    final int id;

    PreviewDrafts(int id) { this.id = id; }

    Runnable track(Runnable task) {
        return () -> {
            var previous = CURRENT.get();
            CURRENT.set(this);
            try {
                task.run();
            } finally {
                if (previous == null)
                    CURRENT.remove();
                else
                    CURRENT.set(previous);
            }
        };
    }

    public static Trace begin(Point a, Point b) {
        var current = CURRENT.get();
        if (current == null) return null;
        synchronized (current.active) {
            if (current.active.size() >= MAX_LINKS) return null;
            var trace = current.new Trace(a, b);
            current.active.add(trace);
            return trace;
        }
    }

    void clear() {
        synchronized (active) {
            active.clear();
        }
    }

    public final class Trace implements AutoCloseable {
        private final List<Point> ends;
        private volatile List<Point> line;

        Trace(Point a, Point b) { line = ends = List.of(a, b); }

        // Show the actual coarse search while the detailed one runs. Discard a rejected corridor.
        public void corridor(List<Point> points) {
            line = points == null || points.size() > MAX_POINTS ? ends : List.copyOf(points);
        }

        private double distance(double x, double z) {
            double dx = (ends.get(0).x() + (double) ends.get(1).x()) / 2 - x;
            double dz = (ends.get(0).z() + (double) ends.get(1).z()) / 2 - z;
            return dx * dx + dz * dz;
        }

        @Override
        public void close() {
            synchronized (active) {
                active.remove(this);
            }
        }
    }

    // Take a small snapshot so no worker waits on the GUI. Spend the draw budget near the centre first.
    void draw(double left, double top, double scale, int width, int height, Dot dot) {
        Trace[] traces;
        synchronized (active) {
            if (active.isEmpty()) return;
            traces = active.toArray(new Trace[0]);
        }
        if (traces.length > 1) Arrays.sort(traces,
                Comparator.comparingDouble(t -> t.distance(left + width / (2 * scale), top + height / (2 * scale))));
        int remaining = MAX_DOTS;
        for (Trace trace : traces) {
            List<Point> line = trace.line;
            double next = 0;
            for (int i = 1; i < line.size(); i++) {
                Point a = line.get(i - 1), b = line.get(i);
                double x = (a.x() - left) * scale, y = (a.z() - top) * scale;
                double dx = (b.x() - a.x()) * scale, dy = (b.z() - a.z()) * scale;
                double length = Math.hypot(dx, dy);
                if (length == 0) continue;
                // Clip before stepping. A long road at close zoom may span many screens.
                double start = 0, end = 1;
                if (dx != 0) {
                    start = Math.max(start, ((dx > 0 ? 0 : width) - x) / dx);
                    end = Math.min(end, ((dx > 0 ? width : 0) - x) / dx);
                }
                if (dy != 0) {
                    start = Math.max(start, ((dy > 0 ? 0 : height) - y) / dy);
                    end = Math.min(end, ((dy > 0 ? height : 0) - y) / dy);
                }
                double first = next + GAP * Math.ceil((start * length - next) / GAP);
                for (double d = first; d < end * length; d += GAP) {
                    int px = (int) Math.floor(x + dx * (d / length)), py = (int) Math.floor(y + dy * (d / length));
                    if (px >= 0 && px < width && py >= 0 && py < height) {
                        dot.at(px, py);
                        if (--remaining == 0) return;
                    }
                }
                next = (next - length % GAP + GAP) % GAP;
            }
        }
    }
}
