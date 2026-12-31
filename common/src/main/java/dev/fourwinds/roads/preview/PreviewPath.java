package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.terrain.Column;
import java.util.Arrays;
import java.util.function.IntBinaryOperator;

/**
 * Fast preview between clicks. Each row scores 33 offsets using only the previous row. The final search can
 * leave this strip and accounts for structures and junctions.
 */
public final class PreviewPath {
    public static final int LANES = 33, CENTRE = LANES / 2, MAX = 64, SIZE = LANES * (MAX + 1);
    private static final int INF = 1 << 28, UNKNOWN = Integer.MIN_VALUE;
    public final int steps, spacing;
    public final int[] terrain;
    private final int x0, z0, dx, dz;
    private int[] path;
    private int known;

    public PreviewPath(int x0, int z0, int x1, int z1, IntBinaryOperator column) {
        this.x0 = x0;
        this.z0 = z0;
        dx = x1 - x0;
        dz = z1 - z0;
        double length = Math.hypot(dx, dz);
        steps = Math.max(4, Math.min(MAX, (int) Math.ceil(length / 8)));
        spacing = Math.max(1, (int) Math.round(length / steps));
        terrain = new int[LANES * (steps + 1)];
        for (int i = 0; i <= steps; i++) {
            // From the centre, one lateral step per row in either direction.
            int width = Math.min(CENTRE, Math.min(i, steps - i));
            for (int lane = CENTRE - width; lane <= CENTRE + width; lane++) {
                int c = column.applyAsInt(x(i, lane), z(i, lane));
                terrain[i * LANES + lane] = c;
                if (c != UNKNOWN) known++;
            }
        }
    }

    private int x(int i, int lane) { return x0 + (int) Math.round((dx * i - dz * (lane - CENTRE)) / (double) steps); }

    private int z(int i, int lane) { return z0 + (int) Math.round((dz * i + dx * (lane - CENTRE)) / (double) steps); }

    public int x(int i) { return x(i, path[i]); }

    public int z(int i) { return z(i, path[i]); }

    public boolean ready() { return path != null; }

    public boolean sampled() { return known > 0; }

    public boolean connects(int x, int z, int u, int v) { return x == x0 && z == z0 && u == x0 + dx && v == z0 + dz; }

    public boolean sameTerrain(PreviewPath next) { return Arrays.equals(terrain, next.terrain); }

    // Same integer arithmetic and tie order as path.comp. Bound the cost even for modded heights.
    private int cost(int a, int b, int lane, boolean diagonal) {
        int score = (diagonal ? spacing * 5 : 0) + Math.abs(lane - CENTRE);
        if (b == UNKNOWN) return score + spacing * 12;
        if (Column.wet(b)) return score + spacing * 80 + (a != UNKNOWN && Column.wet(a) ? 0 : 1800);
        if (a == UNKNOWN) return score;
        int rise = Math.min(128, Math.abs(Column.top(a) - Column.top(b)));
        return score + Math.min(100000, 600 * rise * rise / spacing + 1000 * Math.max(0, 4 * rise - spacing));
    }

    public void solve() {
        if (ready()) return;
        int[] parent = new int[terrain.length], last = new int[LANES], next = new int[LANES];
        Arrays.fill(last, INF);
        last[CENTRE] = 0;
        for (int i = 1; i <= steps; i++) {
            Arrays.fill(next, INF);
            int width = Math.min(CENTRE, Math.min(i, steps - i));
            for (int j = CENTRE - width; j <= CENTRE + width; j++) {
                int at = i * LANES + j;
                for (int k = 0; k < 3; k++) {
                    int p = j + (k == 0 ? 0 : k == 1 ? -1 : 1);
                    if (p < 0 || p >= LANES || last[p] == INF) continue;
                    int value = last[p] + cost(terrain[(i - 1) * LANES + p], terrain[at], j, p != j);
                    if (value < next[j]) {
                        next[j] = value;
                        parent[at] = p;
                    }
                }
            }
            int[] old = last;
            last = next;
            next = old;
        }
        path = trace(parent);
    }

    private int[] trace(int[] parents) {
        int[] lanes = new int[steps + 1];
        lanes[steps] = CENTRE;
        for (int i = steps; i > 0; i--) {
            int j = lanes[i], p = parents[i * LANES + j];
            if (p < 0 || p >= LANES || Math.abs(p - j) > 1 || Math.abs(p - CENTRE) > i - 1)
                throw new IllegalArgumentException("Invalid preview path");
            lanes[i - 1] = p;
        }
        return lanes;
    }

    public void complete(int[] parents, boolean verify) {
        int[] candidate = trace(parents);
        if (verify) {
            solve();
            if (!Arrays.equals(path, candidate)) throw new IllegalArgumentException("Preview paths differ");
        }
        path = candidate;
    }
}
