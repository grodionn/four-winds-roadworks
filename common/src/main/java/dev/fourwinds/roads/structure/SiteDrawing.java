package dev.fourwinds.roads.structure;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Local coordinates run along the road (u), away from it (v) and up from the floor (h). The floor at h=0
 * replaces the ground. {@link RoadSites} resolves each piece to a block in the local palette.
 */
final class SiteDrawing {
    private SiteDrawing() {}

    // Stairs face uphill. Signs face the reader.
    enum Facing { NONE, U_POS, U_NEG, V_POS, V_NEG }

    enum Piece {
        STONE,
        DRESSED,
        STONE_WALL,
        STONE_SLAB,
        STONE_STAIRS,
        DRESSED_STAIRS,
        DRESSED_SLAB,
        CHIMNEY,
        FLOOR,
        PLANKS,
        POST,
        // Use U_POS or V_POS to choose the log axis.
        BEAM,
        FENCE,
        ROOF,
        ROOF_FIELD,
        ROOF_SLAB,
        SEAT,
        WINDOW,
        DOOR_LOW, DOOR_HIGH,
        BED_FOOT, BED_HEAD,
        TABLE, BARREL, LANTERN, HANGING_LANTERN, CAMPFIRE, HAY, CANDLE,
        CLOTH,
        STABLE_FLOOR,
        HEARTH,
        WATER,
        SIGN,
        ROOF_UNDER,
        ROOF_PLANKS,
        SILL,
        // Open the trapdoor against the wall beside the window.
        SHUTTER,
        CHAIN,
        POT,
        BUCKET,
        TROUGH,
        CLOTH_STRIPE,
        // Yard pieces use the ground under their own column.
        // A height of one puts a piece directly on that ground.
        PATH, YARD_FENCE, FLOWER, DOORSTEP, BUSH,
        /** Extend the path over grass only. The lead can reach beyond the plot. */
        LEAD
    }

    record Part(int u, int v, int h, Piece piece, Facing facing) {
        Part(int u, int v, int h, Piece piece) { this(u, v, h, piece, Facing.NONE); }

        boolean yard() {
            return piece == Piece.PATH || piece == Piece.YARD_FENCE || piece == Piece.FLOWER || piece == Piece.DOORSTEP
                    || piece == Piece.LEAD || piece == Piece.BUSH;
        }

        /**
         * Only low details may cross a chunk border. If the building fails its final check, the neighbour
         * mustn't leave a detached rail or doorstep.
         */
        boolean loose() { return piece == Piece.PATH || piece == Piece.FLOWER || piece == Piece.LEAD; }
    }

    /** Pieces that take fire or burn. An open flame may not stand next to any of them. */
    static boolean flammable(Piece piece) {
        return switch (piece) {
            case FLOOR, PLANKS, POST, BEAM, FENCE, ROOF, ROOF_FIELD, ROOF_SLAB, SEAT, DOOR_LOW, DOOR_HIGH, BED_FOOT,
                    BED_HEAD, TABLE,
                    BARREL, HAY, CLOTH, SIGN, YARD_FENCE, ROOF_UNDER, ROOF_PLANKS, SILL, SHUTTER, CLOTH_STRIPE ->
                true;
            default -> false;
        };
    }

    static boolean full(Piece piece) {
        return switch (piece) {
            case STONE, DRESSED, CHIMNEY, FLOOR, PLANKS, POST, BEAM, TABLE, BARREL, HAY, CLOTH, STABLE_FLOOR, HEARTH,
                    ROOF_PLANKS, CLOTH_STRIPE ->
                true;
            default -> false;
        };
    }

    static final int INN_MIN_SETBACK = 2, INN_MAX_SETBACK = 11;
    /** The roof line of the inn, by row away from the road, from the porch eave to the back eave. */
    private static final int[] INN_ROOF = {3, 4, 5, 6, 6, 5, 4, 3};

    static int innRoof(int a, int v) {
        int i = v - (a - 1);
        return i < 0 || i >= INN_ROOF.length ? -1 : INN_ROOF[i];
    }

    /** The front wall is at v=a. The stable is on the negative u side, and the path starts at v=0. */
    static List<Part> inn(int a) {
        var out = new ArrayList<Part>();
        int back = a + 5;
        for (int u = -3; u <= 3; u++)
            for (int v = a - 1; v <= back; v++) {
                boolean wall = Math.abs(u) == 3 || v == a || v == back;
                boolean chimney = u == 2 && v == back - 1;
                out.add(new Part(u, v, 0, v == a - 1 || wall || chimney ? Piece.STONE : Piece.FLOOR));
            }
        for (int u = -3; u <= 3; u++)
            for (int v = a; v <= back; v++) {
                boolean side = Math.abs(u) == 3, frontBack = v == a || v == back;
                if (!side && !frontBack) continue;
                if (side && frontBack) {
                    for (int h = 1; h <= 3; h++)
                        out.add(new Part(u, v, h, Piece.POST));
                    continue;
                }
                out.add(new Part(u, v, 3, Piece.BEAM, frontBack ? Facing.U_POS : Facing.V_POS));
                if (v == a && u == 0) {
                    out.add(new Part(u, v, 1, Piece.DOOR_LOW, Facing.V_POS));
                    out.add(new Part(u, v, 2, Piece.DOOR_HIGH, Facing.V_POS));
                    continue;
                }
                boolean window = v == a && Math.abs(u) == 2 || v == back && u == 0 || u == 3 && v == a + 2;
                out.add(new Part(u, v, 1, Piece.PLANKS));
                out.add(new Part(u, v, 2, window ? Piece.WINDOW : Piece.PLANKS));
            }
        for (int u = -3; u <= 3; u += 6)
            for (int v = a + 1; v <= back - 1; v++)
                for (int h = 4; h < innRoof(a, v); h++)
                    out.add(new Part(u, v, h, Piece.PLANKS));
        for (int u = -3; u <= 4; u++)
            for (int v = a - 1; v <= back + 1; v++) {
                int h = innRoof(a, v);
                if (u == 2 && v == back - 1) continue;
                out.add(new Part(u, v, h, Piece.ROOF, v <= a + 2 ? Facing.V_POS : Facing.V_NEG));
            }
        // Keep the campfire above the rear slope of the roof.
        for (int h = 1; h <= innRoof(a, back - 1) + 1; h++)
            out.add(new Part(2, back - 1, h, Piece.CHIMNEY));
        out.add(new Part(2, back - 1, innRoof(a, back - 1) + 2, Piece.CAMPFIRE));
        out.add(new Part(-2, a + 3, 1, Piece.BED_FOOT, Facing.V_POS));
        out.add(new Part(-2, a + 4, 1, Piece.BED_HEAD, Facing.V_POS));
        out.add(new Part(-2, a + 1, 1, Piece.TABLE));
        out.add(new Part(0, a + 4, 1, Piece.BARREL));
        out.add(new Part(1, a + 4, 1, Piece.BARREL));
        out.add(new Part(0, a + 4, 2, Piece.LANTERN));
        for (int u = -3; u <= 3; u += 6)
            for (int h = 1; h <= 2; h++)
                out.add(new Part(u, a - 1, h, Piece.FENCE));
        out.add(new Part(1, a - 1, 2, Piece.HANGING_LANTERN));
        for (int u = -6; u <= -4; u++)
            for (int v = a; v <= a + 4; v++) {
                out.add(new Part(u, v, 0, Piece.STABLE_FLOOR));
                out.add(new Part(u, v, 3, u == -4 ? Piece.ROOF : Piece.ROOF_SLAB,
                        u == -4 ? Facing.U_POS : Facing.NONE));
            }
        for (int v = a; v <= a + 4; v++) {
            boolean corner = v == a || v == a + 4;
            out.add(new Part(-6, v, 1, Piece.FENCE));
            if (corner) out.add(new Part(-6, v, 2, Piece.FENCE));
        }
        out.add(new Part(-5, a + 4, 1, Piece.HAY));
        out.add(new Part(-4, a + 4, 1, Piece.HAY));
        out.add(new Part(-4, a + 4, 2, Piece.HAY));
        out.add(new Part(-4, a + 3, 1, Piece.HAY));
        out.add(new Part(-5, 0, 1, Piece.YARD_FENCE));
        out.add(new Part(-4, 0, 1, Piece.YARD_FENCE));
        for (int v = 0; v < a - 2; v++)
            out.add(new Part(0, v, 0, Piece.PATH));
        for (int v = -3; v < 0; v++)
            out.add(new Part(0, v, 0, Piece.LEAD));
        out.add(new Part(0, a - 2, 0, Piece.DOORSTEP, Facing.V_POS));
        return out;
    }

    /**
     * Last write wins at a position.
     * Draw a solid wall first, then replace individual blocks with doors and windows.
     */
    private static final class Sketch {
        private final Map<Long, Part> parts = new java.util.LinkedHashMap<>();

        void put(int u, int v, int h, Piece piece) { put(u, v, h, piece, Facing.NONE); }

        void put(int u, int v, int h, Piece piece, Facing facing) {
            parts.put(key(u, v, h), new Part(u, v, h, piece, facing));
        }

        void remove(int u, int v, int h) { parts.remove(key(u, v, h)); }

        List<Part> list() { return new ArrayList<>(parts.values()); }
    }

    /**
     * The house spans u=-3..3 and v=a..a+4. Allow one extra block on every side for the roof.
     * Bit 0 of {@code shape} changes the stable length. Bit 1 adds a cross gable and moves the flower pot.
     */
    static List<Part> innFramed(int a, int shape) {
        var s = new Sketch();
        int b = a + 4;
        boolean longStable = (shape & 1) == 0, potLeft = (shape & 2) != 0;
        for (int u = -4; u <= 4; u++)
            for (int v = a - 1; v <= b + 1; v++) {
                boolean inside = Math.abs(u) <= 2 && v > a && v < b;
                if (u == -4 && v >= a && v <= b) continue;
                boolean pier = Math.abs(u) == 4 || Math.abs(u) == 3 && (v == a || v == b);
                s.put(u, v, 0, inside ? Piece.FLOOR : pier ? Piece.DRESSED : Piece.STONE);
            }
        for (int u = -3; u <= 3; u++)
            for (int v = a; v <= b; v++) {
                boolean side = Math.abs(u) == 3, frontBack = v == a || v == b;
                if (!side && !frontBack) continue;
                boolean post = side && frontBack || frontBack && Math.abs(u) == (v == a ? 1 : 0) || side && v == a + 2;
                s.put(u, v, 1, Piece.DRESSED);
                for (int h = 2; h <= 3; h++)
                    s.put(u, v, h, post ? Piece.POST : Piece.PLANKS);
                s.put(u, v, 4, post && side && frontBack ? Piece.POST : Piece.BEAM,
                        frontBack ? Facing.U_POS : Facing.V_POS);
            }
        s.put(4, a, 4, Piece.BEAM, Facing.U_POS);
        s.put(4, b, 4, Piece.BEAM, Facing.U_POS);
        s.put(0, a, 1, Piece.DOOR_LOW, Facing.V_POS);
        s.put(0, a, 2, Piece.DOOR_HIGH, Facing.V_POS);
        for (int h = 2; h <= 3; h++) {
            s.put(-2, a, h, Piece.WINDOW);
            s.put(2, a, h, Piece.WINDOW);
            s.put(-2, b, h, Piece.WINDOW);
            s.put(3, a + 3, h, Piece.WINDOW);
        }
        s.put(0, a - 1, 3, Piece.ROOF_UNDER, Facing.V_POS);
        s.put(-2, a - 1, 1, Piece.SILL, Facing.V_POS);
        s.put(2, a - 1, 1, Piece.SILL, Facing.V_POS);
        s.put(-2, b + 1, 1, Piece.SILL, Facing.V_NEG);
        s.put(4, a + 3, 1, Piece.SILL, Facing.U_NEG);
        s.put(potLeft ? -2 : 2, a - 1, 2, Piece.POT);
        for (int h = 2; h <= 3; h++) {
            s.put(-3, a - 1, h, Piece.SHUTTER, Facing.V_NEG);
            s.put(3, a - 1, h, Piece.SHUTTER, Facing.V_NEG);
            s.put(4, a + 2, h, Piece.SHUTTER, Facing.U_POS);
            if (potLeft) s.put(4, a + 4, h, Piece.SHUTTER, Facing.U_POS);
            s.put(-1, b + 1, h, Piece.SHUTTER, Facing.V_POS);
        }
        for (int u = -4; u <= 4; u++) {
            Piece slope = Math.abs(u) == 4 ? Piece.ROOF : Piece.ROOF_FIELD;
            s.put(u, a - 1, 5, Piece.ROOF_SLAB);
            s.put(u, a, 5, slope, Facing.V_POS);
            s.put(u, a + 1, 6, slope, Facing.V_POS);
            s.put(u, a + 2, 6, Piece.ROOF_PLANKS);
            s.put(u, a + 2, 7, Piece.ROOF_SLAB);
            s.put(u, a + 3, 6, slope, Facing.V_NEG);
            s.put(u, b, 5, slope, Facing.V_NEG);
            s.put(u, b + 1, 5, Piece.ROOF_SLAB);
            if (u != 0) s.put(u, a - 1, 4, Piece.ROOF_UNDER, Facing.V_POS);
            s.put(u, b + 1, 4, Piece.ROOF_UNDER, Facing.V_NEG);
            if (Math.abs(u) == 4) {
                // The verge has an underside too, so its steps show no gaps from the gable.
                s.put(u, a + 1, 5, Piece.ROOF_UNDER, Facing.V_NEG);
                s.put(u, a + 3, 5, Piece.ROOF_UNDER, Facing.V_POS);
            }
        }
        s.put(0, a - 1, 4, Piece.ROOF_PLANKS);
        for (int u = -3; u <= 3; u += 6) {
            for (int v = a + 1; v <= a + 3; v++)
                s.put(u, v, 5, Piece.PLANKS);
            s.put(u, a + 2, 5, Piece.WINDOW);
        }
        // A cross gable runs into the main slope. On the long stable it sits over the door, on the short one
        // over the window away from the stable. Keep the lintel and the room's enclosing roof below it.
        int centre = longStable ? 0 : 2;
        if (potLeft) {
            for (int v = a - 1; v <= a + 1; v++)
                for (int u = centre - 1; u <= centre + 1; u++) {
                    if (v != a + 1) s.put(u, v, 5, u == centre ? Piece.WINDOW : v == a ? Piece.PLANKS : Piece.POST);
                    if (u == centre) {
                        s.put(u, v, 6, Piece.BEAM, Facing.V_POS);
                        s.put(u, v, 7, Piece.ROOF_SLAB);
                    } else
                        s.put(u, v, 6, Piece.ROOF, u < centre ? Facing.U_POS : Facing.U_NEG);
                }
        } else {
            for (int u = -1; u <= 1; u += 2)
                s.put(u, a - 1, 5, Piece.ROOF, u < 0 ? Facing.U_POS : Facing.U_NEG);
            for (int v = a - 1; v <= a; v++) {
                s.put(0, v, 5, Piece.ROOF_PLANKS);
                s.put(0, v, 6, Piece.ROOF_SLAB);
            }
        }
        s.put(1, b + 1, 1, Piece.BEAM, Facing.U_POS);
        s.put(2, b + 1, 1, Piece.BEAM, Facing.U_POS);
        s.put(2, b + 1, 2, Piece.ROOF_SLAB);
        // Recess the fire into the flue. Its four inward-facing lips meet at
        // the ridge, with the air column above left open for smoke.
        for (int h = 1; h <= 7; h++)
            s.put(1, a + 3, h, h == 7 ? Piece.DRESSED : Piece.CHIMNEY);
        s.put(1, a + 3, 8, Piece.CAMPFIRE);
        s.put(1, a + 2, 8, Piece.DRESSED_STAIRS, Facing.V_POS);
        s.put(1, a + 4, 8, Piece.DRESSED_STAIRS, Facing.V_NEG);
        s.put(0, a + 3, 8, Piece.DRESSED_STAIRS, Facing.U_POS);
        s.put(2, a + 3, 8, Piece.DRESSED_STAIRS, Facing.U_NEG);
        s.put(-2, a + 2, 1, Piece.BED_FOOT, Facing.V_POS);
        s.put(-2, a + 3, 1, Piece.BED_HEAD, Facing.V_POS);
        s.put(-2, a + 1, 1, Piece.TABLE);
        s.put(2, a + 3, 1, Piece.BARREL);
        s.put(2, a + 2, 1, Piece.BARREL);
        s.put(2, a + 3, 2, Piece.LANTERN);
        for (int u = -4; u <= 4; u += 8)
            for (int h = 1; h <= 3; h++)
                s.put(u, a - 1, h, Piece.POST);
        for (int u = -1; u <= 1; u += 2) {
            s.put(u, a - 1, 3, Piece.CHAIN);
            s.put(u, a - 1, 2, Piece.HANGING_LANTERN);
        }
        int from = longStable ? a : a + 2;
        for (int v = from; v <= b; v++) {
            for (int u = -6; u <= -4; u++)
                s.put(u, v, 0, Piece.STABLE_FLOOR);
            s.put(-4, v, 4, Piece.ROOF, Facing.U_POS);
            s.put(-5, v, 3, Piece.ROOF, Facing.U_POS);
            s.put(-6, v, 3, Piece.ROOF_SLAB);
            boolean corner = v == from || v == b;
            s.put(-6, v, 1, corner ? Piece.POST : Piece.FENCE);
            if (corner) s.put(-6, v, 2, Piece.POST);
            if (longStable) {
                s.put(-5, v, 3, Piece.BEAM, Facing.V_POS);
                s.put(-5, v, 4, Piece.ROOF_SLAB);
                s.put(-6, v, 3, Piece.ROOF, Facing.U_POS);
            }
        }
        s.put(-4, from, 3, Piece.SILL, Facing.U_POS);
        s.put(-5, b, 1, Piece.HAY);
        s.put(-4, b, 1, Piece.HAY);
        s.put(-4, b, 2, Piece.HAY);
        s.put(-4, b - 1, 1, Piece.HAY);
        s.put(-5, 0, 1, Piece.YARD_FENCE);
        s.put(-4, 0, 1, Piece.YARD_FENCE);
        for (int v = 0; v < a - 2; v++)
            s.put(0, v, 0, Piece.PATH);
        for (int v = -3; v < 0; v++)
            s.put(0, v, 0, Piece.LEAD);
        for (int u = -1; u <= 1; u++)
            s.put(u, a - 2, 0, Piece.DOORSTEP, Facing.V_POS);
        return s.list();
    }

    /** The well ring spans u=0..2. Leave one row clear between the well and the optional trough. */
    static List<Part> well(boolean stoneRoof, boolean trough) {
        var out = new ArrayList<Part>();
        for (int u = 0; u <= 2; u++)
            for (int v = 0; v <= 2; v++) {
                boolean middle = u == 1 && v == 1, corner = u != 1 && v != 1;
                out.add(new Part(u, v, 0, middle ? Piece.WATER : Piece.STONE));
                if (!middle) out.add(new Part(u, v, 1, Piece.STONE_WALL));
                if (corner) out.add(new Part(u, v, 2, stoneRoof ? Piece.STONE_WALL : Piece.FENCE));
                if (stoneRoof)
                    out.add(new Part(u, v, 3, Piece.STONE_SLAB));
                else
                    out.add(new Part(u, v, 3, u == 1 ? Piece.PLANKS : Piece.ROOF,
                            u == 0 ? Facing.U_POS : u == 2 ? Facing.U_NEG : Facing.NONE));
                if (!stoneRoof && u == 1) out.add(new Part(u, v, 4, Piece.ROOF_SLAB));
            }
        if (trough) {
            for (int u = 4; u <= 7; u++)
                for (int v = 0; v <= 2; v++) {
                    boolean water = v == 1 && (u == 5 || u == 6);
                    out.add(new Part(u, v, 0, Piece.STONE));
                    out.add(new Part(u, v, 1, water ? Piece.WATER : Piece.DRESSED));
                }
        }
        return out;
    }

    /** The crossroads version needs a yard for the troughs and path. An inn can use the smaller well alone. */
    static List<Part> wellFramed(boolean stoneRoof, boolean yard) {
        return yard ? wellRound(stoneRoof) : wellSmall(stoneRoof, true);
    }

    /** Omit the paving where there's too little level ground for the full layout. */
    static List<Part> wellTight(boolean stoneRoof) {
        return wellSmall(stoneRoof, false);
    }

    private static List<Part> wellRound(boolean stoneRoof) {
        var s = new Sketch();
        for (int u = -1; u <= 3; u++)
            for (int v = -1; v <= 3; v++) {
                int a = Math.abs(u - 1), b = Math.abs(v - 1);
                if (Math.max(a, b) < 2) {
                    s.put(u, v, 0, Piece.WATER);
                    continue;
                }
                s.put(u, v, 0, a == 2 && b == 2 ? Piece.HEARTH : Piece.STONE);
                if (a == 2 && b == 2) continue;
                if (a == 1 || b == 1)
                    s.put(u, v, 1, Piece.STONE_STAIRS,
                            a == 2 ? (u < 1 ? Facing.U_POS : Facing.U_NEG) : v < 1 ? Facing.V_POS : Facing.V_NEG);
                else
                    s.put(u, v, 1, v < 1 ? Piece.STONE_SLAB : Piece.DRESSED);
            }
        if (stoneRoof) {
            for (int u = 0; u <= 2; u += 2)
                for (int v = -1; v <= 3; v += 4) {
                    s.put(u, v, 1, Piece.DRESSED);
                    s.put(u, v, 2, Piece.STONE_WALL);
                    s.put(u, v, 3, Piece.STONE_WALL);
                }
            for (int u = -1; u <= 3; u++)
                for (int v = -1; v <= 3; v++) {
                    int a = Math.abs(u - 1), b = Math.abs(v - 1);
                    if (a == 2 && b == 2) continue;
                    s.put(u, v, 4, Math.max(a, b) == 2 ? Piece.DRESSED_SLAB : Piece.DRESSED);
                    if (a + b == 1) s.put(u, v, 5, Piece.DRESSED_SLAB);
                }
            s.put(1, 1, 5, Piece.DRESSED);
            s.put(1, 1, 6, Piece.DRESSED_SLAB);
            s.put(3, 1, 2, Piece.LANTERN);
        } else {
            for (int u = -1; u <= 3; u += 4)
                for (int h = 2; h <= 3; h++)
                    s.put(u, 1, h, Piece.POST);
            s.put(0, 1, 3, Piece.SILL, Facing.U_NEG);
            s.put(2, 1, 3, Piece.SILL, Facing.U_POS);
            for (int u = -2; u <= 4; u++) {
                boolean end = u == -2 || u == 4;
                var tiles = end ? Piece.ROOF : Piece.ROOF_FIELD;
                s.put(u, 1, 4, Piece.BEAM, Facing.U_POS);
                s.put(u, -1, 4, tiles, Facing.V_POS);
                s.put(u, 3, 4, tiles, Facing.V_NEG);
                if (end) {
                    s.put(u, 0, 4, Piece.ROOF_UNDER, Facing.V_NEG);
                    s.put(u, 2, 4, Piece.ROOF_UNDER, Facing.V_POS);
                }
                s.put(u, 0, 5, tiles, Facing.V_POS);
                s.put(u, 2, 5, tiles, Facing.V_NEG);
                s.put(u, 1, 5, Piece.ROOF_PLANKS);
                s.put(u, 1, 6, Piece.ROOF_SLAB);
            }
            s.put(-2, 1, 3, Piece.HANGING_LANTERN);
        }
        s.put(1, 1, 3, Piece.CHAIN);
        s.put(1, 1, 2, Piece.BUCKET);
        for (int v = 0; v <= 2; v++) {
            s.put(4, v, 0, Piece.HEARTH);
            s.put(5, v, 0, Piece.HEARTH);
        }
        s.put(5, 0, 1, Piece.TROUGH);
        s.put(5, 1, 1, Piece.TROUGH);
        s.put(5, 2, 1, Piece.BARREL);
        s.put(5, 2, 2, Piece.POT);
        for (int u = 0; u <= 2; u++)
            s.put(u, -2, 0, Piece.PATH);
        s.put(3, -2, 0, Piece.PATH);
        s.put(4, -1, 0, Piece.PATH);
        s.put(1, -3, 0, Piece.PATH);
        s.put(2, -3, 0, Piece.PATH);
        for (int v = -8; v <= -4; v++)
            s.put(1, v, 0, Piece.LEAD);
        s.put(-2, 3, 1, Piece.BUSH);
        s.put(-2, 2, 1, Piece.BUSH);
        s.put(4, 3, 1, Piece.BUSH);
        s.put(-2, -1, 1, Piece.FLOWER);
        s.put(-1, 4, 1, Piece.FLOWER);
        s.put(1, 4, 1, Piece.FLOWER);
        s.put(2, 4, 1, Piece.FLOWER);
        return s.list();
    }

    private static List<Part> wellSmall(boolean stoneRoof, boolean paved) {
        var s = new Sketch();
        for (int u = 0; u <= 2; u++)
            for (int v = 0; v <= 2; v++) {
                boolean middle = u == 1 && v == 1, corner = u != 1 && v != 1;
                s.put(u, v, 0, middle ? Piece.WATER : Piece.STONE);
                if (middle) continue;
                s.put(u, v, 1, corner ? Piece.STONE_WALL : u == 1 && v == 0 ? Piece.STONE_SLAB : Piece.DRESSED);
            }
        if (paved)
            for (int u = -1; u <= 3; u++)
                for (int v = 0; v <= 3; v++)
                    if (u < 0 || u > 2 || v > 2) s.put(u, v, 0, Piece.HEARTH);
        if (stoneRoof) {
            for (int u = 0; u <= 2; u += 2)
                for (int v = 0; v <= 2; v += 2)
                    for (int h = 2; h <= 3; h++)
                        s.put(u, v, h, Piece.STONE_WALL);
            for (int u = -1; u <= 3; u++)
                for (int v = -1; v <= 3; v++) {
                    int d = Math.max(Math.abs(u - 1), Math.abs(v - 1));
                    if (d == 2 && u != 1 && v != 1) continue;
                    s.put(u, v, 4, d == 2 ? Piece.DRESSED_SLAB : Piece.DRESSED);
                }
            s.put(1, 1, 5, Piece.DRESSED_SLAB);
        } else {
            for (int u = 0; u <= 2; u += 2)
                for (int h = 2; h <= 3; h++)
                    s.put(u, 1, h, Piece.FENCE);
            for (int u = -1; u <= 3; u++) {
                var tiles = u == -1 || u == 3 ? Piece.ROOF : Piece.ROOF_FIELD;
                s.put(u, 0, 4, tiles, Facing.V_POS);
                s.put(u, 1, 4, Piece.BEAM, Facing.U_POS);
                s.put(u, 1, 5, Piece.ROOF_SLAB);
                s.put(u, 2, 4, tiles, Facing.V_NEG);
            }
            s.put(-1, 1, 3, Piece.HANGING_LANTERN);
        }
        s.put(1, 1, 3, Piece.CHAIN);
        s.put(1, 1, 2, Piece.BUCKET);
        if (paved) {
            s.put(3, 2, 1, Piece.BARREL);
            s.put(3, 2, 2, Piece.POT);
        }
        return s.list();
    }

    /** The cells of a well's water, which must have stone under them. */
    static boolean wellWater(Part part) {
        return part.piece() == Piece.WATER;
    }

    static List<Part> shrine(boolean flowersLeft, boolean flowersRight) {
        var out = new ArrayList<Part>();
        for (int u = -1; u <= 1; u++)
            for (int v = 1; v <= 2; v++) {
                out.add(new Part(u, v, 0, Piece.DRESSED));
                boolean niche = u == 0 && v == 1;
                for (int h = 1; h <= 2; h++) {
                    if (niche) {
                        if (h == 1) out.add(new Part(u, v, h, Piece.DRESSED));
                        continue;
                    }
                    out.add(new Part(u, v, h, v == 1 ? Piece.STONE_WALL : Piece.DRESSED));
                }
                out.add(new Part(u, v, 3, u == 0 ? Piece.DRESSED : Piece.DRESSED_STAIRS,
                        u < 0 ? Facing.U_POS : u > 0 ? Facing.U_NEG : Facing.NONE));
                if (u == 0) out.add(new Part(u, v, 4, Piece.DRESSED_SLAB));
            }
        out.add(new Part(0, 1, 2, Piece.CANDLE));
        if (flowersLeft) out.add(new Part(-1, 0, 1, Piece.FLOWER));
        if (flowersRight) out.add(new Part(1, 0, 1, Piece.FLOWER));
        return out;
    }

    static List<Part> shrineFramed(boolean flowersLeft, boolean flowersRight) {
        var s = new Sketch();
        for (int u = -1; u <= 1; u++) {
            s.put(u, 0, 0, Piece.DRESSED_STAIRS, Facing.V_POS);
            for (int v = 1; v <= 2; v++)
                s.put(u, v, 0, Piece.DRESSED);
            s.put(u, 2, 1, Piece.DRESSED);
            s.put(u, 2, 2, Piece.DRESSED);
            s.put(u, 2, 3, Piece.DRESSED);
        }
        for (int u = -1; u <= 1; u += 2)
            for (int h = 1; h <= 3; h++)
                s.put(u, 1, h, Piece.STONE_WALL);
        s.put(0, 1, 1, Piece.DRESSED);
        s.put(0, 1, 2, Piece.CANDLE);
        // Leave the front of the altar open. A narrow gable follows the line of the niche.
        for (int v = 0; v <= 3; v++) {
            for (int u = -1; u <= 1; u += 2) {
                s.put(u, v, 4, Piece.DRESSED_STAIRS, u < 0 ? Facing.U_POS : Facing.U_NEG);
                if (v == 1 || v == 2) s.put(2 * u, v, 4, Piece.STONE_SLAB);
            }
            s.put(0, v, 4, Piece.DRESSED);
            s.put(0, v, 5, Piece.DRESSED_SLAB);
        }
        s.put(0, 2, 3, Piece.STONE);
        s.put(0, 0, 0, Piece.DRESSED);
        if (flowersLeft) s.put(-2, 1, 1, Piece.FLOWER);
        if (flowersRight) s.put(2, 1, 1, Piece.FLOWER);
        return s.list();
    }

    static List<Part> cairnFramed(int shape) {
        var s = new Sketch();
        int gap = shape & 3;
        int[][] corners = {{-1, -1}, {1, -1}, {1, 1}, {-1, 1}};
        for (int u = -1; u <= 1; u++)
            for (int v = -1; v <= 1; v++) {
                boolean corner = u != 0 && v != 0;
                if (corner && u == corners[gap][0] && v == corners[gap][1]) continue;
                s.put(u, v, 0, (u + v + shape) % 3 == 0 ? Piece.DRESSED : Piece.STONE);
            }
        s.put(0, 0, 1, Piece.STONE);
        s.put(-1, 0, 1, Piece.STONE_STAIRS, Facing.U_POS);
        s.put(1, 0, 1, Piece.STONE_STAIRS, Facing.U_NEG);
        s.put(0, -1, 1, Piece.STONE_STAIRS, Facing.V_POS);
        s.put(0, 1, 1, (shape & 4) != 0 ? Piece.STONE : Piece.STONE_STAIRS, Facing.V_NEG);
        Facing lean = new Facing[]{Facing.U_NEG, Facing.V_POS, Facing.U_POS, Facing.V_NEG}[gap];
        int[] l = {-1, 0};
        if (lean == Facing.V_POS)
            l = new int[]{0, 1};
        else if (lean == Facing.U_POS)
            l = new int[]{1, 0};
        else if (lean == Facing.V_NEG) l = new int[]{0, -1};
        s.put(l[0], l[1], 1, Piece.STONE);
        s.put(0, 0, 2, Piece.DRESSED);
        s.put(l[0], l[1], 2, Piece.STONE_SLAB);
        if ((shape & 8) != 0) {
            s.put(0, 0, 3, Piece.STONE_WALL);
            s.put(0, 0, 4, Piece.DRESSED_SLAB);
        } else
            s.put(0, 0, 3, Piece.STONE_SLAB);
        if ((shape & 4) != 0) s.put(-l[0], -l[1], 1, Piece.STONE_SLAB);
        for (int u = 3; u <= 4; u++) {
            s.put(u, 0, 0, Piece.STONE);
            s.put(u, 0, 1, Piece.SEAT, Facing.V_POS);
        }
        return s.list();
    }

    static List<Part> cairn() {
        var out = new ArrayList<Part>();
        out.add(new Part(0, 0, 0, Piece.STONE));
        out.add(new Part(0, 1, 0, Piece.STONE));
        out.add(new Part(1, 0, 0, Piece.STONE));
        out.add(new Part(1, 1, 0, Piece.STONE));
        out.add(new Part(0, 0, 1, Piece.STONE));
        out.add(new Part(0, 1, 1, Piece.STONE));
        out.add(new Part(1, 0, 1, Piece.STONE_STAIRS, Facing.U_NEG));
        out.add(new Part(1, 1, 1, Piece.STONE_SLAB));
        out.add(new Part(0, 0, 2, Piece.STONE));
        out.add(new Part(0, 1, 2, Piece.STONE_STAIRS, Facing.V_NEG));
        out.add(new Part(0, 0, 3, Piece.STONE_WALL));
        for (int u = 3; u <= 4; u++) {
            out.add(new Part(u, 0, 0, Piece.STONE));
            out.add(new Part(u, 0, 1, Piece.SEAT, Facing.V_POS));
        }
        return out;
    }

    /** Keep the fire clear of the awning. Both camps must fit the shelter plot at u=-3..3, v=0..5. */
    static List<Part> camp() {
        var out = new ArrayList<Part>();
        for (int u = -3; u <= 0; u++)
            for (int v = 3; v <= 5; v++) {
                boolean post = (u == -3 || u == 0) && (v == 3 || v == 5);
                if (post)
                    for (int h = 1; h <= 2; h++)
                        out.add(new Part(u, v, h, Piece.FENCE));
                out.add(new Part(u, v, 3, Piece.CLOTH));
            }
        out.add(new Part(-2, 5, 1, Piece.BARREL));
        out.add(new Part(-1, 5, 1, Piece.BARREL));
        out.add(new Part(-2, 4, 1, Piece.BARREL));
        for (int u = 1; u <= 3; u++)
            for (int v = 2; v <= 4; v++)
                out.add(new Part(u, v, 0, u == 2 && v == 3 ? Piece.STONE : Piece.HEARTH));
        out.add(new Part(2, 3, 1, Piece.CAMPFIRE));
        out.add(new Part(2, 5, 1, Piece.BEAM, Facing.U_POS));
        out.add(new Part(2, 5, 0, Piece.HEARTH));
        return out;
    }

    /** Keep the same hearth and seat as the older camp. The open side of the awning faces the fire. */
    static List<Part> campFramed() {
        var s = new Sketch();
        for (int u = -3; u <= 0; u++) {
            Piece cloth = u == -3 || u == 0 ? Piece.CLOTH_STRIPE : Piece.CLOTH;
            for (int v = 1; v <= 5; v++)
                s.put(u, v, v == 1 || v == 5 ? 3 : 4, cloth);
            if (u > -3 && u < 0) s.put(u, 5, 2, cloth);
            for (int v = 2; v <= 4; v += 2)
                s.put(u, v, 3, Piece.BEAM, Facing.U_POS);
        }
        s.put(-3, 3, 2, Piece.CLOTH);
        s.put(-3, 4, 2, Piece.CLOTH);
        s.put(-3, 3, 3, Piece.CLOTH);
        for (int u = -3; u <= 0; u += 3) {
            s.put(u, 2, 1, Piece.POST);
            s.put(u, 2, 2, Piece.FENCE);
            s.put(u, 5, 1, Piece.POST);
            s.put(u, 5, 2, Piece.FENCE);
        }
        s.put(0, 1, 2, Piece.HANGING_LANTERN);
        s.put(-1, 4, 1, Piece.BED_FOOT, Facing.U_NEG);
        s.put(-2, 4, 1, Piece.BED_HEAD, Facing.U_NEG);
        s.put(-3, 1, 1, Piece.HAY);
        s.put(-3, 1, 2, Piece.BARREL);
        s.put(-2, 1, 1, Piece.BARREL);
        for (int u = 1; u <= 3; u++)
            for (int v = 2; v <= 4; v++)
                s.put(u, v, 0, u == 2 && v == 3 ? Piece.STONE : Piece.HEARTH);
        s.put(2, 3, 1, Piece.CAMPFIRE);
        s.put(2, 5, 1, Piece.BEAM, Facing.U_POS);
        s.put(2, 5, 0, Piece.HEARTH);
        return s.list();
    }

    /** The roof extends a block beyond the original board on both sides. */
    static List<Part> boardFramed() {
        var s = new Sketch();
        for (int u = -2; u <= 2; u++) {
            boolean post = Math.abs(u) == 2;
            for (int h = 1; h <= 3; h++)
                if (post || h >= 2) s.put(u, 0, h, post ? (h == 1 ? Piece.DRESSED : Piece.POST) : Piece.PLANKS);
            s.put(u, 0, 4, Piece.BEAM, Facing.U_POS);
        }
        for (int u = -3; u <= 3; u++) {
            s.put(u, -1, 4, Piece.ROOF, Facing.V_POS);
            s.put(u, 1, 4, Piece.ROOF, Facing.V_NEG);
            s.put(u, 0, 5, Piece.ROOF_SLAB);
        }
        s.put(-3, 0, 4, Piece.BEAM, Facing.U_POS);
        s.put(3, 0, 4, Piece.BEAM, Facing.U_POS);
        for (int side = -1; side <= 1; side += 2) {
            s.put(3 * side, 0, 3, Piece.ROOF_UNDER, side < 0 ? Facing.U_POS : Facing.U_NEG);
            s.put(2 * side, 1, 1, Piece.STONE_STAIRS, Facing.V_NEG);
        }
        s.put(0, -1, 3, Piece.HANGING_LANTERN);
        s.put(-1, -1, 3, Piece.SIGN, Facing.V_NEG);
        s.put(1, -1, 2, Piece.SIGN, Facing.V_NEG);
        return s.list();
    }

    static List<Part> board() {
        var out = new ArrayList<Part>();
        for (int u = -2; u <= 2; u++) {
            boolean post = Math.abs(u) == 2;
            for (int h = 1; h <= 3; h++)
                if (post || h >= 2) out.add(new Part(u, 0, h, post ? Piece.POST : Piece.PLANKS));
            out.add(new Part(u, 0, 4, Piece.ROOF_SLAB));
        }
        out.add(new Part(-1, -1, 3, Piece.SIGN, Facing.V_NEG));
        out.add(new Part(1, -1, 2, Piece.SIGN, Facing.V_NEG));
        return out;
    }

    static long key(int u, int v, int h) {
        return ((long) (u & 0xffff) << 32) | ((long) (v & 0xffff) << 16) | (h & 0xffff);
    }

    /** The drawing by position. Throws when two parts share a block. */
    static Map<Long, Part> byPosition(List<Part> parts) {
        var map = new HashMap<Long, Part>();
        for (var p : parts)
            if (map.put(key(p.u(), p.v(), p.h()), p) != null)
                throw new IllegalStateException("Two parts at " + p.u() + "," + p.v() + "," + p.h());
        return map;
    }

    /** Inclusive bounds in the order uMin, uMax, vMin, vMax. */
    static int[] bounds(List<Part> parts) {
        int[] b = {Integer.MAX_VALUE, Integer.MIN_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE};
        for (var p : parts) {
            b[0] = Math.min(b[0], p.u());
            b[1] = Math.max(b[1], p.u());
            b[2] = Math.min(b[2], p.v());
            b[3] = Math.max(b[3], p.v());
        }
        return b;
    }
}
