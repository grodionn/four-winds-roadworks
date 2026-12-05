package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The drawings of the roadside sites: what stands where, in the site's own frame. {@code u} runs along the road (or
 * along the site's long side), {@code v} away from the road, {@code h} up from the site's level ({@code h=0} is the
 * floor course, which replaces the ground). Each part names what it is, not which block: the builder picks the wood,
 * the stone and the colours. Plain Java, so the checks can read every drawing without the game.
 */
final class SiteDrawing {
    private SiteDrawing() {}

    /** A direction in the site's frame. */
    enum Facing { NONE, U_POS, U_NEG, V_POS, V_NEG }

    enum Piece {
        // ---- stone ----
        /** Rough stone course or block: cobble, sandstone. */
        STONE,
        /** Squared stone: stone bricks, cut sandstone. */
        DRESSED,
        /** A stone wall block: the rim of a well, the posts of a shrine, the cap of a cairn. */
        STONE_WALL,
        STONE_SLAB,
        /** Stone stairs, facing their tall side. */
        STONE_STAIRS,
        /** Squared stone stairs, facing their tall side: the little roof of a shrine. */
        DRESSED_STAIRS,
        DRESSED_SLAB,
        /** The masonry stack of a chimney. */
        CHIMNEY,
        // ---- timber ----
        /** Floor boards, laid on the floor course. */
        FLOOR,
        PLANKS,
        /** An upright log: a corner post. */
        POST,
        /** A log lying along u (facing U_POS) or along v (facing V_POS). */
        BEAM,
        FENCE,
        /** Roof stairs, facing their tall side, toward the ridge. */
        ROOF,
        ROOF_SLAB,
        /** A bench seat: timber stairs facing their back rest. */
        SEAT,
        WINDOW,
        DOOR_LOW, DOOR_HIGH,
        // ---- furnishings ----
        BED_FOOT, BED_HEAD,
        TABLE, BARREL, LANTERN, HANGING_LANTERN, CAMPFIRE, HAY, CANDLE,
        /** Cloth of an awning. */
        CLOTH,
        // ---- ground ----
        /** Trodden earth under a lean-to. */
        STABLE_FLOOR,
        /** Gravel and stones round a campfire. */
        HEARTH,
        WATER,
        /** A wall sign, facing the way its text is read from. */
        SIGN,
        // ---- yard: placed on the natural ground of its own column, h=1 standing on it ----
        PATH, YARD_FENCE, FLOWER, DOORSTEP,
        /**
         * The path's last steps across the verge to the road, laid only where grass grows: where the road's own
         * surface begins they are not needed. Not part of the site's footprint.
         */
        LEAD
    }

    record Part(int u,int v,int h,Piece piece,Facing facing) {
        Part(int u,int v,int h,Piece piece) { this(u,v,h,piece,Facing.NONE); }
        /** True for a part placed on the natural ground of its own column rather than at the site's level. */
        boolean yard() { return piece==Piece.PATH || piece==Piece.YARD_FENCE || piece==Piece.FLOWER || piece==Piece.DOORSTEP || piece==Piece.LEAD; }
        /**
         * True for a part that lies flat on the ground: a path, its lead to the road or a flower. Only these may lie in
         * the next chunk, so a chunk never builds a step or a rail for a building its neighbour had to skip.
         */
        boolean loose() { return piece==Piece.PATH || piece==Piece.FLOWER || piece==Piece.LEAD; }
    }

    /** Pieces that take fire or burn. An open flame may not stand next to any of them. */
    static boolean flammable(Piece piece) {
        return switch (piece) {
            case FLOOR, PLANKS, POST, BEAM, FENCE, ROOF, ROOF_SLAB, SEAT, DOOR_LOW, DOOR_HIGH, BED_FOOT, BED_HEAD, TABLE,
                 BARREL, HAY, CLOTH, SIGN, YARD_FENCE -> true;
            default -> false;
        };
    }

    /** Pieces that fill their whole block, so a pane, a rim or the inside of a room can rest against them. */
    static boolean full(Piece piece) {
        return switch (piece) {
            case STONE, DRESSED, CHIMNEY, FLOOR, PLANKS, POST, BEAM, TABLE, BARREL, HAY, CLOTH, STABLE_FLOOR, HEARTH -> true;
            default -> false;
        };
    }

    // ---- the inn ---------------------------------------------------------------------------------------

    /** The house's front wall stands this many rows from the road side of the site. */
    static final int INN_MIN_SETBACK=2, INN_MAX_SETBACK=11;
    /** The roof line of the inn, by row away from the road, from the porch eave to the back eave. */
    private static final int[] INN_ROOF={3,4,5,6,6,5,4,3};

    /** The height of the inn's roof above row v, or -1 outside it. {@code a} is the row of the front wall. */
    static int innRoof(int a,int v) {
        int i=v-(a-1);
        return i<0 || i>=INN_ROOF.length?-1:INN_ROOF[i];
    }

    /**
     * A small timber-framed inn: a stone footing, corner posts and a beam round the top of planked walls, a door
     * facing the road under a porch, a pitched roof with a chimney that carries a campfire, a bed, a crafting table,
     * barrels and a lantern inside, and a lean-to stable with hay at its side. The front wall stands at row
     * {@code a}; the stable lies toward negative u, the gable overhang toward positive u. Hitching rail and path in
     * the yard at row 0.
     */
    static List<Part> inn(int a) {
        var out=new ArrayList<Part>();
        int back=a+5;
        // Floor course: stone under the walls and the porch, boards inside.
        for (int u=-3;u<=3;u++) for (int v=a-1;v<=back;v++) {
            boolean wall=Math.abs(u)==3 || v==a || v==back;
            boolean chimney=u==2 && v==back-1;
            out.add(new Part(u,v,0,v==a-1 || wall || chimney?Piece.STONE:Piece.FLOOR));
        }
        // Walls: corner posts, a beam round the top, planks between, windows and the door.
        for (int u=-3;u<=3;u++) for (int v=a;v<=back;v++) {
            boolean side=Math.abs(u)==3,frontBack=v==a || v==back;
            if (!side && !frontBack) continue;
            if (side && frontBack) {
                for (int h=1;h<=3;h++) out.add(new Part(u,v,h,Piece.POST));
                continue;
            }
            out.add(new Part(u,v,3,Piece.BEAM,frontBack?Facing.U_POS:Facing.V_POS));
            if (v==a && u==0) {
                out.add(new Part(u,v,1,Piece.DOOR_LOW,Facing.V_POS));
                out.add(new Part(u,v,2,Piece.DOOR_HIGH,Facing.V_POS));
                continue;
            }
            boolean window=v==a && Math.abs(u)==2 || v==back && u==0 || u==3 && v==a+2;
            out.add(new Part(u,v,1,Piece.PLANKS));
            out.add(new Part(u,v,2,window?Piece.WINDOW:Piece.PLANKS));
        }
        // Gables under the roof at both ends.
        for (int u=-3;u<=3;u+=6) for (int v=a+1;v<=back-1;v++)
            for (int h=4;h<innRoof(a,v);h++) out.add(new Part(u,v,h,Piece.PLANKS));
        // The roof, with an overhang over the porch, the back and the gable away from the stable.
        for (int u=-3;u<=4;u++) for (int v=a-1;v<=back+1;v++) {
            int h=innRoof(a,v);
            if (u==2 && v==back-1) continue;
            out.add(new Part(u,v,h,Piece.ROOF,v<=a+2?Facing.V_POS:Facing.V_NEG));
        }
        // The chimney rises through the back slope; its campfire stands clear of the roof.
        for (int h=1;h<=innRoof(a,back-1)+1;h++) out.add(new Part(2,back-1,h,Piece.CHIMNEY));
        out.add(new Part(2,back-1,innRoof(a,back-1)+2,Piece.CAMPFIRE));
        // Inside: a bed in the far corner, a crafting table by the door, barrels by the hearth, a lantern.
        out.add(new Part(-2,a+3,1,Piece.BED_FOOT,Facing.V_POS));
        out.add(new Part(-2,a+4,1,Piece.BED_HEAD,Facing.V_POS));
        out.add(new Part(-2,a+1,1,Piece.TABLE));
        out.add(new Part(0,a+4,1,Piece.BARREL));
        out.add(new Part(1,a+4,1,Piece.BARREL));
        out.add(new Part(0,a+4,2,Piece.LANTERN));
        // The porch: two posts under the eave and a lantern by the door.
        for (int u=-3;u<=3;u+=6) for (int h=1;h<=2;h++) out.add(new Part(u,a-1,h,Piece.FENCE));
        out.add(new Part(1,a-1,2,Piece.HANGING_LANTERN));
        // The lean-to stable against the gable at negative u.
        for (int u=-6;u<=-4;u++) for (int v=a;v<=a+4;v++) {
            out.add(new Part(u,v,0,Piece.STABLE_FLOOR));
            out.add(new Part(u,v,3,u==-4?Piece.ROOF:Piece.ROOF_SLAB,u==-4?Facing.U_POS:Facing.NONE));
        }
        for (int v=a;v<=a+4;v++) {
            boolean corner=v==a || v==a+4;
            out.add(new Part(-6,v,1,Piece.FENCE));
            if (corner) out.add(new Part(-6,v,2,Piece.FENCE));
        }
        out.add(new Part(-5,a+4,1,Piece.HAY));
        out.add(new Part(-4,a+4,1,Piece.HAY));
        out.add(new Part(-4,a+4,2,Piece.HAY));
        out.add(new Part(-4,a+3,1,Piece.HAY));
        // The yard: a hitching rail by the road in front of the stable, and a path to the door.
        out.add(new Part(-5,0,1,Piece.YARD_FENCE));
        out.add(new Part(-4,0,1,Piece.YARD_FENCE));
        for (int v=0;v<a-2;v++) out.add(new Part(0,v,0,Piece.PATH));
        for (int v=-3;v<0;v++) out.add(new Part(0,v,0,Piece.LEAD));
        out.add(new Part(0,a-2,0,Piece.DOORSTEP,Facing.V_POS));
        return out;
    }

    // ---- wells and troughs -------------------------------------------------------------------------------

    /**
     * A well: a 3x3 stone ring round one water source, a rim of wall blocks, four posts and a roof. With
     * {@code stoneRoof} (a desert well) the posts and roof are stone; otherwise a timber roof on fence posts. With
     * {@code trough} a stone trough with two water sources stands beside it, one row apart. The ring occupies u 0..2.
     */
    static List<Part> well(boolean stoneRoof,boolean trough) {
        var out=new ArrayList<Part>();
        for (int u=0;u<=2;u++) for (int v=0;v<=2;v++) {
            boolean middle=u==1 && v==1,corner=u!=1 && v!=1;
            out.add(new Part(u,v,0,middle?Piece.WATER:Piece.STONE));
            if (!middle) out.add(new Part(u,v,1,Piece.STONE_WALL));
            if (corner) out.add(new Part(u,v,2,stoneRoof?Piece.STONE_WALL:Piece.FENCE));
            if (stoneRoof) out.add(new Part(u,v,3,Piece.STONE_SLAB));
            else out.add(new Part(u,v,3,u==1?Piece.PLANKS:Piece.ROOF,u==0?Facing.U_POS:u==2?Facing.U_NEG:Facing.NONE));
            if (!stoneRoof && u==1) out.add(new Part(u,v,4,Piece.ROOF_SLAB));
        }
        if (trough) {
            for (int u=4;u<=7;u++) for (int v=0;v<=2;v++) {
                boolean water=v==1 && (u==5 || u==6);
                out.add(new Part(u,v,0,Piece.STONE));
                out.add(new Part(u,v,1,water?Piece.WATER:Piece.DRESSED));
            }
        }
        return out;
    }

    /** The cells of a well's water, which must have stone under them. */
    static boolean wellWater(Part part) { return part.piece()==Piece.WATER; }

    // ---- the small sites ---------------------------------------------------------------------------------

    /**
     * A wayside shrine facing the road: a squared stone base, two wall-block posts either side of a niche with a
     * candle in it, a back wall, a small pitched roof, and flowers in front. Three cells wide, u -1..1.
     */
    static List<Part> shrine(boolean flowersLeft,boolean flowersRight) {
        var out=new ArrayList<Part>();
        for (int u=-1;u<=1;u++) for (int v=1;v<=2;v++) {
            out.add(new Part(u,v,0,Piece.DRESSED));
            boolean niche=u==0 && v==1;
            for (int h=1;h<=2;h++) {
                if (niche) { if (h==1) out.add(new Part(u,v,h,Piece.DRESSED)); continue; }
                out.add(new Part(u,v,h,v==1?Piece.STONE_WALL:Piece.DRESSED));
            }
            out.add(new Part(u,v,3,u==0?Piece.DRESSED:Piece.DRESSED_STAIRS,u<0?Facing.U_POS:u>0?Facing.U_NEG:Facing.NONE));
            if (u==0) out.add(new Part(u,v,4,Piece.DRESSED_SLAB));
        }
        out.add(new Part(0,1,2,Piece.CANDLE));
        if (flowersLeft) out.add(new Part(-1,0,1,Piece.FLOWER));
        if (flowersRight) out.add(new Part(1,0,1,Piece.FLOWER));
        return out;
    }

    /** A rough cairn of field stones, three high, with a bench of two seats beside it looking over the road. */
    static List<Part> cairn() {
        var out=new ArrayList<Part>();
        out.add(new Part(0,0,0,Piece.STONE));
        out.add(new Part(0,1,0,Piece.STONE));
        out.add(new Part(1,0,0,Piece.STONE));
        out.add(new Part(1,1,0,Piece.STONE));
        out.add(new Part(0,0,1,Piece.STONE));
        out.add(new Part(0,1,1,Piece.STONE));
        out.add(new Part(1,0,1,Piece.STONE_STAIRS,Facing.U_NEG));
        out.add(new Part(1,1,1,Piece.STONE_SLAB));
        out.add(new Part(0,0,2,Piece.STONE));
        out.add(new Part(0,1,2,Piece.STONE_STAIRS,Facing.V_NEG));
        out.add(new Part(0,0,3,Piece.STONE_WALL));
        for (int u=3;u<=4;u++) {
            out.add(new Part(u,0,0,Piece.STONE));
            out.add(new Part(u,0,1,Piece.SEAT,Facing.V_POS));
        }
        return out;
    }

    /**
     * A caravan camp: a cloth awning on four posts over barrels, a campfire on a hearth of gravel and stones well
     * clear of the cloth, and a log to sit on. Fits the footprint of a roadside shelter, u -3..3, v 0..5.
     */
    static List<Part> camp() {
        var out=new ArrayList<Part>();
        for (int u=-3;u<=0;u++) for (int v=3;v<=5;v++) {
            boolean post=(u==-3 || u==0) && (v==3 || v==5);
            if (post) for (int h=1;h<=2;h++) out.add(new Part(u,v,h,Piece.FENCE));
            out.add(new Part(u,v,3,Piece.CLOTH));
        }
        out.add(new Part(-2,5,1,Piece.BARREL));
        out.add(new Part(-1,5,1,Piece.BARREL));
        out.add(new Part(-2,4,1,Piece.BARREL));
        for (int u=1;u<=3;u++) for (int v=2;v<=4;v++) out.add(new Part(u,v,0,u==2 && v==3?Piece.STONE:Piece.HEARTH));
        out.add(new Part(2,3,1,Piece.CAMPFIRE));
        out.add(new Part(2,5,1,Piece.BEAM,Facing.U_POS));
        out.add(new Part(2,5,0,Piece.HEARTH));
        return out;
    }

    /**
     * A notice board beside the road: two upright posts, a board of planks between them under a slab, and two notices
     * on its face toward the road, at v=-1. u -2..2.
     */
    static List<Part> board() {
        var out=new ArrayList<Part>();
        for (int u=-2;u<=2;u++) {
            boolean post=Math.abs(u)==2;
            for (int h=1;h<=3;h++) if (post || h>=2) out.add(new Part(u,0,h,post?Piece.POST:Piece.PLANKS));
            out.add(new Part(u,0,4,Piece.ROOF_SLAB));
        }
        out.add(new Part(-1,-1,3,Piece.SIGN,Facing.V_NEG));
        out.add(new Part(1,-1,2,Piece.SIGN,Facing.V_NEG));
        return out;
    }

    // ---- reading a drawing -------------------------------------------------------------------------------

    static long key(int u,int v,int h) { return ((long)(u&0xffff)<<32)|((long)(v&0xffff)<<16)|(h&0xffff); }

    /** The drawing by position. Throws when two parts share a block. */
    static Map<Long,Part> byPosition(List<Part> parts) {
        var map=new HashMap<Long,Part>();
        for (var p:parts) if (map.put(key(p.u(),p.v(),p.h()),p)!=null)
            throw new IllegalStateException("Two parts at "+p.u()+","+p.v()+","+p.h());
        return map;
    }

    /** The lowest and highest u and v the parts cover: {uMin,uMax,vMin,vMax}. */
    static int[] bounds(List<Part> parts) {
        int[] b={Integer.MAX_VALUE,Integer.MIN_VALUE,Integer.MAX_VALUE,Integer.MIN_VALUE};
        for (var p:parts) {
            b[0]=Math.min(b[0],p.u()); b[1]=Math.max(b[1],p.u());
            b[2]=Math.min(b[2],p.v()); b[3]=Math.max(b[3],p.v());
        }
        return b;
    }
}
