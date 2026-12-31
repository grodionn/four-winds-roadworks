package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.terrain.Column;
import static dev.fourwinds.roads.RoadLayout.roll;

/** Short runs along one side of a road. All positions are route rows, even where a diagonal crosses chunks. */
public final class RoadMargins {
    private RoadMargins() {}

    // Three clumps per 24-row field boundary. Each leaves grass at both ends of its eight rows.
    public static int leaves(long salt, int cell, int at, int side) {
        int group = at / 8, patch = cell * 3 + group;
        int length = 2 + roll(salt + 37, patch, side, 3);
        int first = 1 + roll(salt + 41, patch, side, 7 - length);
        if (at % 8 < first || at % 8 >= first + length) return -1;
        return (roll(salt + 43, cell, side, 100) + group * 37) % 100;
    }

    // Use the original hillside on both sides of a chunk boundary. A fill can hide a drop or stream,
    // and the road may have already cut through the steep bank in the next column.
    public static boolean stableSide(int y, int column) {
        return !Column.wet(column) && Column.top(column) >= y && Column.top(column) <= y + 1;
    }

    public static boolean worn(long salt, int t, int side) {
        int row = t + roll(salt + 641, side, 0, 8);
        int patch = Math.floorDiv(row, 8), at = Math.floorMod(row, 8);
        int length = 1 + roll(salt + 643, patch, side, 4);
        int first = roll(salt + 647, patch, side, 8 - length);
        return at >= first && at < first + length;
    }
}
