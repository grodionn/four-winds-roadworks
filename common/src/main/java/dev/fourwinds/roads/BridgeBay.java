package dev.fourwinds.roads;

/** Two consecutive supports, measured along the road. Banks are supports too. */
public final class BridgeBay {
    // Ravine surveys use this span when neither bank is in view.
    public static final int ENDLESS = 60;
    private final int left;
    private final int right;

    public BridgeBay(int left, int right) {
        this.left = left;
        this.right = right;
    }

    public int left() { return left; }

    public int right() { return right; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof BridgeBay)) return false;
        BridgeBay rhs = (BridgeBay) other;
        return left == rhs.left
                && right == rhs.right;
    }

    @Override
    public int hashCode() {
        int hash = left;
        hash = 31 * hash + right;
        return hash;
    }

    public static BridgeBay at(int t, int leftBank, int rightBank, boolean whole, boolean timber, int phase) {
        int pitch = timber ? 7 : 11;
        if (whole) {
            int length = rightBank - leftBank;
            int count = Math.max(1, (length + pitch / 2) / pitch);
            int left = leftBank;
            for (int i = 1; i <= count; i++) {
                int right = leftBank + (length * i + count / 2) / count;
                if (t <= right) return new BridgeBay(left, right);
                left = right;
            }
        }
        // Keep full-sized openings at both shores of wide channels.
        int left = t - Math.floorMod(t - phase, pitch), right = left + pitch;
        if (left < leftBank + 5) left = leftBank;
        if (right > rightBank - 5) right = rightBank;
        if (left > rightBank - 5) left -= pitch;
        if (right < leftBank + 5) right += pitch;
        return new BridgeBay(left, right);
    }

    /** One even slope over {@code n} rows in half blocks, level for two rows at either end. */
    public static int[] slope(int n, int rise) {
        int[] half = new int[n];
        for (int i = 0; i < n; i++)
            half[i] = Math.round(2f * rise * RoadLayout.clamp(i - 1, 0, n - 3) / (n - 3));
        return half;
    }

    /**
     * Keep rows {@code a} through {@code b} at least {@code lift} half blocks high. Lower that minimum by one
     * half block per row outside the interval.
     */
    public static int[] lifted(int[] slope, int lift, int a, int b) {
        int[] half = slope.clone();
        for (int i = 0; i < half.length; i++)
            half[i] = Math.max(half[i], lift - Math.max(0, Math.max(a - i, i - b)));
        return half;
    }

    /**
     * Match both landings in half blocks. The first and last two rows stay level. Return null if the span is
     * too short to connect them at one half block per row.
     */
    public static int[] meeting(int[] half, int left, int right) {
        int[] met = half.clone();
        int n = half.length;
        for (int i = 0; i < n; i++) {
            int a = Math.max(0, i - 1), b = Math.max(0, n - 2 - i), low = Math.max(left - a, right - b),
                    high = Math.min(left + a, right + b);
            if (low > high) return null;
            met[i] = RoadLayout.clamp(half[i], low, high);
        }
        return met;
    }

    /** One of the even bays between two banks, each about {@code pitch} rows long. */
    public static BridgeBay even(int t, int leftBank, int rightBank, int pitch) {
        int length = rightBank - leftBank, count = Math.max(1, (length + pitch / 2) / pitch), left = leftBank;
        for (int i = 1; i < count; i++) {
            int right = leftBank + (length * i + count / 2) / count;
            if (t <= right) return new BridgeBay(left, right);
            left = right;
        }
        return new BridgeBay(left, rightBank);
    }

    /** No far bank within the survey range. */
    public boolean endless() {
        return right - left >= ENDLESS;
    }

    public boolean support(int t) { return t == left || t == right; }

    public boolean masonryPier(int t) { return support(t) || t == left + 1; }

    public boolean bevel(int t) {
        int towardCrown = Integer.compare(right - t + 1, t - left);
        return soffit(t) > soffit(t + towardCrown);
    }

    public int soffit(int t) {
        int width = right - left;
        if (width <= 4) return 1;
        // Map the span to the upper half of a unit circle.
        // Subtract the arc height from 1 to measure depth below the crown.
        double x = RoadLayout.clamp((2.0 * t - left - right - 1) / (width - 3), -1, 1);
        double crown = Math.sqrt(Math.max(0, 1 - x * x));
        double rise = width <= 16 ? Math.min(6, (width - 2) * .50) : Math.min(10, (width - 2) * .44);
        return 1 + (int) Math.round((1 - crown) * rise);
    }
}
