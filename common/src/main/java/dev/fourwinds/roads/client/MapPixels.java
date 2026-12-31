package dev.fourwinds.roads.client;

import java.util.Arrays;

final class MapPixels {
    final int width, height;
    private final int[] shown;
    private boolean empty = true;
    /** The dirty rectangle excludes the right and bottom edges. */
    int left, top, right, bottom;

    MapPixels(int width, int height) {
        this.width = width;
        this.height = height;
        shown = new int[width * height];
    }

    // Compare the final composite so that roads, selection and erased pixels are covered too.
    // A progress-only publication needs no upload.
    boolean update(int[] next) {
        left = 0;
        top = 0;
        right = width;
        bottom = height;
        if (!empty) {
            int first = Arrays.mismatch(shown, next);
            if (first < 0) return false;
            top = first / width;
            left = width;
            right = 0;
            int last = top;
            for (int z = top; z < height; z++) {
                int start = z * width, end = start + width;
                int x = Arrays.mismatch(shown, start, end, next, start, end);
                if (x < 0) continue;
                last = z;
                left = Math.min(left, x);
                int i = end - 1;
                while (i >= start + right && shown[i] == next[i])
                    i--;
                right = Math.max(right, i - start + 1);
            }
            bottom = last + 1;
        }
        empty = false;
        for (int z = top; z < bottom; z++)
            System.arraycopy(next, z * width + left, shown, z * width + left, right - left);
        return true;
    }
}
