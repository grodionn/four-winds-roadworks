package dev.fourwinds.roads.roadside;

import dev.fourwinds.roads.gen.RoadMargins;
import dev.fourwinds.roads.terrain.Column;
import java.util.HashSet;

public final class RoadsideCheck {
    private RoadsideCheck() {}

    public static void check() {
        checkTrees();
        checkMargins();
    }

    private static void checkMargins() {
        long seed = 4371712517692686236L;
        int colours = 0;
        for (int side : new int[]{-1, 1})
            for (int cell = -160; cell <= 160; cell++) {
                int occupied = 0, groups = 0, last = -1;
                for (int at = 0; at < 24; at++) {
                    int hue = RoadMargins.leaves(seed, cell, at, side);
                    if (at % 8 == 0 || at % 8 == 7) assert hue < 0 : "missing grass between bushes";
                    if (hue >= 0) {
                        assert hue < 100;
                        // The three choices of RoadsideDecor.leaves in temperate country.
                        colours |= hue < 34 ? 1 : hue < 74 ? 2 : 4;
                        occupied++;
                        if (last < 0)
                            groups++;
                        else
                            assert last == hue : "one bush split into different species";
                    }
                    last = hue;
                }
                assert groups == 3 && occupied >= 6 && occupied <= 12 : "solid field hedge";
            }
        assert colours == 7 : "one of the three leaf colours is missing";
        // A neighbouring road can replace any of these columns with the same dry stone at y.
        // The original drop, stream and steep cut must still rule out lowering this piece of turf.
        for (int y : new int[]{-17, 0, 69}) {
            assert !RoadMargins.stableSide(y, Column.pack(y - 1, false)) : "fill hid a drop";
            assert !RoadMargins.stableSide(y, Column.pack(y, true)) : "fill hid a stream";
            assert !RoadMargins.stableSide(y, Column.pack(y + 1, true)) : "upper bank was wet";
            assert !RoadMargins.stableSide(y, Column.pack(y + 2, false)) : "cut hid a steep bank";
            assert RoadMargins.stableSide(y, Column.pack(y, false))
                    && RoadMargins.stableSide(y, Column.pack(y + 1, false));
        }
        // The reported meadow and grove cross negative chunk boundaries. Approach from either end.
        for (int side : new int[]{-1, 1}) {
            int straight = 0, longest = 0, run = 0;
            boolean[] shape = new boolean[512];
            for (int row = -1856; row < -1344; row++) {
                boolean worn = RoadMargins.worn(seed, row, side);
                shape[row + 1856] = worn;
                straight = worn ? 0 : straight + 1;
                run = worn ? run + 1 : 0;
                longest = Math.max(longest, run);
                assert straight <= 13 : "unbroken bank";
            }
            assert longest == 4;
            for (int chunk = -85; chunk >= -116; chunk--)
                for (int r = 15; r >= 0; r--) {
                    int row = 16 * chunk + r;
                    assert shape[row + 1856] == RoadMargins.worn(seed, row, side) : "changed at chunk border";
                }
        }
    }

    // The reach bound keeps the entire crown in one chunk.
    // Verify leaf distances against the real trunk so the canopy won't decay.
    private static void checkTrees() {
        for (var wood : RoadsideFlora.Wood.values())
            for (boolean young : new boolean[]{false, true})
                for (int pick = 0; pick < 6; pick++)
                    for (long salt = 0; salt < 40; salt++) {
                        int height = RoadsideTrees.height(wood, young, pick), reach = young ? 1 : 2, top = height;
                        var seen = new HashSet<Long>();
                        int[] leaves = {0};
                        RoadsideTrees.grow(wood, young, height, salt * 0x9e3779b97f4a7c15L, (dx, dy, dz, distance) -> {
                            assert seen.add(((long) dx << 40) ^ ((long) dy << 20) ^ dz)
                                    : wood + " twice at " + dx + "," + dy + "," + dz;
                            assert Math.abs(dx) <= reach && Math.abs(dz) <= reach : wood + " reaches " + dx + "," + dz;
                            if (distance == 0) {
                                assert dx == 0 && dz == 0 && dy >= 1 && dy <= top
                                        : wood + " trunk at " + dx + "," + dy + "," + dz;
                                return;
                            }
                            leaves[0]++;
                            assert !(dx == 0 && dz == 0 && dy <= top) : wood + " leaf in the trunk at " + dy;
                            assert dy >= 2 : wood + " leaf at head height " + dy;
                            int real = Math.abs(dx) + Math.abs(dz) + Math.max(0, dy - top);
                            assert distance == real && distance <= 6
                                    : wood + " leaf distance " + distance + " for " + real;
                        });
                        assert leaves[0] >= 4 : wood + " has a bare crown";
                    }
    }
}
