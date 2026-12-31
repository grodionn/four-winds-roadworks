package dev.fourwinds.roads.client;

/** North is up. Screen coordinates increase east (+X) and south (+Z). */
final class MapScale {
    private MapScale() {}

    // At most one terrain tile in world space. Keep the spare area small on high-DPI screens.
    static int border(int pixels, double scale) {
        return Math.max(0, Math.min(Math.min(64, pixels / 12), (int) (256 / scale)));
    }

    static boolean covered(double dx, double dy, int padX, int padY) {
        return Math.abs(dx) <= padX - 1 && Math.abs(dy) <= padY - 1;
    }

    static int block(double origin, double scale, double pixel) {
        return (int) Math.floor(origin + pixel * scale);
    }

    static int interval(double scale, int minimumPixels) {
        int step = 4;
        while (step < scale * minimumPixels && step < (1 << 28))
            step *= 2;
        return step;
    }

    interface Tick { void at(int pixel, long block, boolean labelled); }

    static void ticks(double origin, double scale, int low, int high, int interval, Tick draw) {
        if (!(scale > 0) || !Double.isFinite(scale) || !Double.isFinite(origin) || high <= low) return;
        int minor = Math.max(1, interval / 4);
        long start = (long) Math.ceil((origin + low * scale) / minor) * minor;
        long end = (long) Math.floor(origin + high * scale);
        for (long block = start; block <= end; block += minor) {
            int pixel = (int) Math.round((block - origin) / scale);
            if (pixel >= low && pixel < high) draw.at(pixel, block, block % interval == 0);
        }
    }
}
