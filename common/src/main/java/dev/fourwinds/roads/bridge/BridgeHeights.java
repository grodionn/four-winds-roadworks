package dev.fourwinds.roads.bridge;

import static dev.fourwinds.roads.RoadLayout.clamp;

/** Vertical limits for a river crossing. All heights here are whole block Y coordinates. */
final class BridgeHeights {
    private static final int TIMBER_MAX_DISTANCE = 16;
    private static final int TIMBER_MAX_RISE = 5;
    private static final int TIMBER_CLEARANCE = 2;
    private static final int STONE_CLEARANCE = 3;

    private BridgeHeights() {}

    static int bankGrade(int leftY, int rightY) {
        // With banks at 64 and 65 the planned deck starts at 65. Keep Java's rounding below zero too.
        return (leftY + rightY + 1) / 2;
    }

    static boolean canUseTimber(int roadWidth, int bankDistance, int grade, int waterY, boolean nearJunction) {
        return !nearJunction && roadWidth < 5 && bankDistance <= TIMBER_MAX_DISTANCE
                && grade <= waterY + TIMBER_MAX_RISE;
    }

    /**
     * Measure the low shore at the waterline. The high bank includes eight more rows on either side. A hill
     * behind one bank shouldn't force a high approach across a floodplain.
     */
    static int deck(int grade, int waterY, boolean timber, int lowerShore, int highestBank) {
        int minimum = waterY + (timber ? TIMBER_CLEARANCE : STONE_CLEARANCE);
        boolean floodplain = lowerShore >= waterY && lowerShore <= waterY + 2;
        if (floodplain && grade <= waterY + 6) {
            return Math.max(minimum, Math.min(grade, lowerShore + 1));
        }
        if (highestBank <= waterY + 3) {
            return Math.max(minimum, Math.min(grade, highestBank + 1));
        }
        // High banks leave room for a deeper stone arch.
        return Math.max(grade, timber ? minimum : minimum + 1);
    }

    static int aboveShips(int waterY, int clearance) {
        // The deck and its supporting course take two rows of blocks above the open air.
        return waterY + clearance + 2;
    }

    static int reachable(int desiredY, int endY, int rowsToEnd, int flatRows) {
        // After the level landing, a ramp can climb one slab per row.
        int availableRows = Math.max(0, rowsToEnd - flatRows);
        int rise = availableRows / 2;
        return clamp(desiredY, endY - rise, endY + rise);
    }
}
