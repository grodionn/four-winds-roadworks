package dev.fourwinds.roads.terrain;

public final class ForestClearanceCheck {
    public static void check() {
        for (int h = 1; h <= 6; h++) {
            assert ForestClearance.aboveRider(h, false) == (h >= 4);
            assert ForestClearance.aboveRider(h, true) == (h >= 5);
        }
        // Both vanilla caps have 45 blocks. A red cap has four separate side panels.
        for (boolean red : new boolean[]{false, true}) {
            int count = 0;
            for (int x = -4; x <= 4; x++)
                for (int z = -4; z <= 4; z++)
                    for (int h = -1; h <= 4; h++)
                        if (ForestClearance.cap(red, x, h, z)) count++;
            assert count == 45 : count;
        }
        assert ForestClearance.cap(true, -2, 3, 1);
        assert !ForestClearance.cap(true, 2, 3, 2);
        assert !ForestClearance.cap(true, 0, 1, 0);
        assert ForestClearance.cap(false, -3, 0, -2);
        assert !ForestClearance.cap(false, 3, 0, 3);
    }
}
