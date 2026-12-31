package dev.fourwinds.roads.preview;

/** Draw the preview roads over the shaded terrain. Each pixel is blended once, even at bends and junctions. */
public final class PreviewRoads {
    enum Style {
        STREET(0xC69D63, 0), TRACK(0xDAB787, 0.66), LANE(0xDEC09A, 0.95),
        TRUNK(0xC68C53, 1.28), OWN(0xE28140, 1.45), SELECTED(0xB4F1E7, 2.1);

        final int color;
        final double minimumWidth;

        Style(int color, double minimumWidth) {
            this.color = color;
            this.minimumWidth = minimumWidth;
        }
    }

    private static final Style[] STYLES = Style.values();
    private final int[] ground;
    private final int width, height;
    private final double left, top, perBlock, scale;
    // Five bits for coverage and three for the style. Prefer the centre of a road to the edge of another.
    private final byte[] mask;
    // An incomplete map can contain a million pixels but just one short road.
    // Each bit covers 32 consecutive entries of the flat overlay, across row boundaries.
    private final java.util.BitSet touched = new java.util.BitSet();

    PreviewRoads(int[] ground, int width, double left, double top, double perBlock, double scale) {
        this(ground, width, left, top, perBlock, scale, new byte[ground.length]);
    }

    PreviewRoads(int[] ground, int width, double left, double top, double perBlock, double scale, byte[] mask) {
        this.ground = ground;
        this.width = width;
        height = ground.length / width;
        this.left = left;
        this.top = top;
        this.perBlock = perBlock;
        this.scale = scale;
        this.mask = mask;
        java.util.Arrays.fill(mask, (byte) 0);
    }

    void street(int row, int from, int to, boolean edge) {
        for (int x = from; x < to; x++)
            cover(row * width + x, edge ? 8 : 30, Style.STREET);
    }

    private void cover(int i, int strength, Style style) {
        int old = mask[i] & 255;
        if (old == 0) touched.set(i >>> 5);
        int next = (strength << 3) | style.ordinal();
        int priority = Style.SELECTED.ordinal();
        if ((old & 7) == priority && style != Style.SELECTED) return;
        if (next > old || (style == Style.SELECTED && (old & 7) != priority)) mask[i] = (byte) next;
    }

    static double radius(double perBlock, double scale, int blocks, Style style) {
        return Math.max(style.minimumWidth * scale * 0.5, blocks * perBlock * 0.38);
    }

    // Hit the same smoothed segments that the preview paints, even at maximum zoom.
    public static double distanceSquared(float[] points, double x, double z) {
        double best = Double.POSITIVE_INFINITY;
        for (int i = 2; i < points.length; i += 2) {
            double dx = points[i] - points[i - 2], dz = points[i + 1] - points[i - 1];
            double u = x - points[i - 2], v = z - points[i - 1], len = dx * dx + dz * dz;
            double t = len == 0 ? 0 : Math.max(0, Math.min(1, (u * dx + v * dz) / len));
            u -= t * dx;
            v -= t * dz;
            best = Math.min(best, u * u + v * v);
        }
        return best;
    }

    // Distance to the nearest point of each short segment gives a smooth, round join without stamping discs.
    void line(float[] points, int blocks, Style style) {
        double radius = radius(perBlock, scale, blocks, style);
        double feather = Math.max(1.15, scale * 0.53);
        double reach = radius + feather * 0.8;
        double dash = style == Style.TRACK ? Math.max(2.1 * scale, 3 * radius) : 0;
        double walked = 0;
        for (int k = 2; k < points.length; k += 2) {
            double x = (points[k - 2] - left) * perBlock, z = (points[k - 1] - top) * perBlock;
            // A straight stretch has the same round ends as the union of all its short
            // segments. Keep every track segment so the dash phase remains bit-for-bit stable.
            if (dash == 0 && k + 2 < points.length) {
                int axis = points[k - 1] == points[k + 1] ? 0 : points[k - 2] == points[k] ? 1 : -1;
                if (axis >= 0) {
                    float direction = points[k + axis] - points[k - 2 + axis];
                    while (k + 2 < points.length && points[k + 1 - axis] == points[k + 3 - axis]
                            && direction * (points[k + 2 + axis] - points[k + axis]) > 0)
                        k += 2;
                }
            }
            double u = (points[k] - left) * perBlock, v = (points[k + 1] - top) * perBlock;
            double dx = u - x, dz = v - z, length2 = dx * dx + dz * dz;
            double length = dash == 0 ? 0 : Math.sqrt(length2);
            // Only centres inside this box can be covered. Test cheap end caps before division.
            int x0 = Math.max(0, (int) Math.ceil(Math.min(x, u) - reach - 0.5));
            int z0 = Math.max(0, (int) Math.ceil(Math.min(z, v) - reach - 0.5));
            int x1 = Math.min(width, (int) Math.floor(Math.max(x, u) + reach + 0.5));
            int z1 = Math.min(height, (int) Math.floor(Math.max(z, v) + reach + 0.5));
            if (x0 < x1)
                for (int j = z0; j < z1; j++)
                    for (int i = x0; i < x1; i++) {
                        double a = i + 0.5 - x, b = j + 0.5 - z;
                        double dot = a * dx + b * dz;
                        double t = dot <= 0 ? 0 : dot >= length2 ? 1 : dot / length2;
                        a -= dx * t;
                        b -= dz * t;
                        double d2 = a * a + b * b;
                        if (d2 >= reach * reach) continue;
                        if (dash > 0 && (walked + t * length) % (dash * 1.7) > dash) continue;
                        int strength = (int) Math.round(31 * Math.min(1, (reach - Math.sqrt(d2)) / (feather * 1.1)));
                        if (strength > 0) cover(j * width + i, strength, style);
                    }
            walked += length;
        }
    }

    void paint() {
        double grain = Math.min(1, Math.max(0, (perBlock - 0.9) / 2));
        for (int start = touched.nextSetBit(0); start >= 0;) {
            int end = touched.nextClearBit(start);
            blend(start << 5, Math.min(mask.length, end << 5), grain);
            start = touched.nextSetBit(end);
        }
    }

    private void blend(int start, int end, double grain) {
        for (int i = start; i < end; i++) {
            int pixel = mask[i] & 255;
            if (pixel == 0) continue;
            Style style = STYLES[pixel & 7];
            int strength = pixel >>> 3;
            int color = style.color;
            if (grain > 0) {
                // Sample at world block coordinates so the texture follows the map as it is dragged.
                int x = (int) Math.floor(left + (i % width + 0.5) / perBlock);
                int z = (int) Math.floor(top + (i / width + 0.5) / perBlock);
                int hash = (x * 0x1f1f1f1f ^ z * 0x7f4a7c15) * 0x45d9f3b;
                color += 0x010101 * (int) ((hash >> 28) * grain * 1.6);
            }
            boolean selected = style == Style.SELECTED;
            int edge = selected ? 0x235C60 : 0x65462F;
            int ink = PreviewTerrain.mix(edge, color, (strength - 10) / 21.0);
            double opacity = selected ? 0.94 : style == Style.STREET ? 0.66 : 0.81;
            ground[i] = PreviewTerrain.mix(ground[i], ink, opacity * Math.min(1, strength / 13.0));
        }
    }
}
