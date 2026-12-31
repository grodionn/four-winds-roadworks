package dev.fourwinds.roads.preview;

/** Scheduling state only. The planner and the screen share their wake monitor for writes. */
final class PreviewMotion {
    static final long QUIET = 200_000_000L;
    private double left, top, width, height;
    private boolean seen;
    private volatile boolean dragging;
    private volatile long resume;

    boolean seen() { return seen; }

    boolean update(double x, double z, double w, double h, boolean drag, long now) {
        if (seen && x == left && z == top && w == width && h == height && drag == dragging) return false;
        // A first, still frame can start work immediately. A lost release must never stall the plan.
        if (seen || drag) resume = now + QUIET;
        seen = true;
        left = x;
        top = z;
        width = w;
        height = h;
        dragging = drag;
        return true;
    }

    void prioritize() { resume = 0; }

    long remaining(long now) { return remaining(now, 2); }

    long remaining(long now, int mode) {
        long until = resume;
        if (until == 0) return 0;
        // Do not start heavy work mid-drag. A faster budget can resume sooner on release.
        long quiet = dragging || mode < 3 ? QUIET : mode == 3 ? 110_000_000L : 55_000_000L;
        return Math.max(0, until - now - (QUIET - quiet));
    }
}
