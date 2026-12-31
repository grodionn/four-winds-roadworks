package dev.fourwinds.roads.route;

import java.util.ArrayList;
import java.util.List;
import static dev.fourwinds.roads.RoadLayout.*;

public final class RouteLine {
    private RouteLine() {}

    // Skip intermediate grid points while a straight segment costs about the same. Keep the detour when the
    // shortcut would cross expensive terrain.
    static List<Point> pull(List<Point> line, SearchGround land) {
        var out = new ArrayList<Point>();
        int i = 0;
        out.add(line.get(0));
        while (i < line.size() - 1) {
            int best = i + 1;
            double along = 0;
            for (int j = i + 1; j < line.size() && j <= i + 24; j++) {
                along += RouteCost.stretch(line.get(j - 1), line.get(j), land);
                if (j > i + 1 && RouteCost.stretch(line.get(i), line.get(j), land) <= along * 1.04 + 2) best = j;
            }
            out.add(line.get(best));
            i = best;
        }
        return out;
    }

    static List<Point> meander(List<Point> line, long salt, SearchGround land) {
        var out = new ArrayList<Point>();
        out.add(line.get(0));
        for (int i = 1; i < line.size(); i++) {
            Point p = line.get(i - 1), q = line.get(i);
            double length = Math.hypot(q.x() - p.x(), q.z() - p.z());
            int bends = length >= 112 ? (int) (length / 96) : 0;
            for (int k = 1; k <= bends; k++) {
                double f = k / (double) (bends + 1);
                int amplitude = (int) Math.min(14, length / 12);
                int off = roll(salt, p.x() + k, q.z() - k, 2 * amplitude + 1) - amplitude;
                double nx = -(q.z() - p.z()) / length, nz = (q.x() - p.x()) / length;
                var straight = new Point((int) Math.round(p.x() + (q.x() - p.x()) * f),
                        (int) Math.round(p.z() + (q.z() - p.z()) * f));
                var bent = new Point((int) Math.round(straight.x() + nx * off),
                        (int) Math.round(straight.z() + nz * off));
                Point prev = out.get(out.size() - 1);
                if (RouteCost.stretch(prev, bent, land) <= RouteCost.stretch(prev, straight, land) * 1.1 + 4)
                    out.add(bent);
            }
            out.add(q);
        }
        return out;
    }

    // Round each bend by cutting a quarter of the way along both arms, up to twelve blocks.
    public static List<Point> round(List<Point> line) {
        if (line.size() < 3) return line;
        var out = new ArrayList<Point>();
        out.add(line.get(0));
        for (int i = 1; i < line.size() - 1; i++) {
            Point p = line.get(i - 1), v = line.get(i), q = line.get(i + 1);
            out.add(toward(v, p));
            out.add(toward(v, q));
        }
        out.add(line.get(line.size() - 1));
        return out;
    }

    private static Point toward(Point v, Point to) {
        double length = Math.hypot(to.x() - v.x(), to.z() - v.z());
        if (length < 1) return v;
        double cut = Math.min(length / 4, 12) / length;
        return new Point((int) Math.round(v.x() + (to.x() - v.x()) * cut),
                (int) Math.round(v.z() + (to.z() - v.z()) * cut));
    }

    /** The line as a chain of blocks, each one step (straight or diagonal) from the last. */
    public static List<Point> raster(List<Point> line) {
        var chain = new ArrayList<Point>();
        chain.add(line.get(0));
        for (int i = 1; i < line.size(); i++) {
            Point p = line.get(i - 1), q = line.get(i);
            int dx = q.x() - p.x(), dz = q.z() - p.z(), steps = Math.max(Math.abs(dx), Math.abs(dz));
            for (int k = 1; k <= steps; k++) {
                var next = new Point(p.x() + (int) Math.round(dx * k / (double) steps),
                        p.z() + (int) Math.round(dz * k / (double) steps));
                if (!next.equals(chain.get(chain.size() - 1))) chain.add(next);
            }
        }
        return chain;
    }

    /** Remove short loops where a replacement segment doubles back before rejoining the original line. */
    public static List<Point> untangle(List<Point> chain) {
        var out = new ArrayList<Point>(chain.size());
        for (Point p : chain) {
            for (int j = Math.max(0, out.size() - SPUR); j < out.size() - 1; j++) {
                Point q = out.get(j);
                if (Math.abs(p.x() - q.x()) > 1 || Math.abs(p.z() - q.z()) > 1) continue;
                out.subList(j + 1, out.size()).clear();
                break;
            }
            if (out.isEmpty() || !p.equals(out.get(out.size() - 1))) out.add(p);
        }
        return out;
    }

    private static final int SPUR = 16;

    // Unit normal to the local direction of travel. Negative selects the left side.
    static double[] normal(List<Point> chain, int k, int side) {
        Point p = chain.get(Math.max(0, k - 4)), q = chain.get(Math.min(chain.size() - 1, k + 4));
        double dx = q.x() - p.x(), dz = q.z() - p.z(), length = Math.max(1e-9, Math.hypot(dx, dz));
        return new double[]{-dz / length * side, dx / length * side};
    }

    static int overWater(List<Point> line, SearchGround land) {
        int count = 0;
        for (Point p : line)
            if (land.water(p.x(), p.z())) count++;
        return count;
    }
}
