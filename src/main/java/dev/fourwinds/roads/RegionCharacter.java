package dev.fourwinds.roads;

import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.field;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * The habits of the road builders of one area of the crossroads grid ({@link #SIZE} blocks square, the squares
 * {@code Places} puts one crossroads in), so the roads of one area look alike and the manner changes at its border.
 * Half the areas keep exactly today's look ({@link #classic}); in the rest each habit is rolled on its own, still
 * favouring today's choice, so andesite kerbs, oak-and-spruce fences and cobble walls stay the most common.
 *
 * <p>The habits are for the temperate look; a road whose {@link RoadStyle} has its own materials (acacia in a savanna)
 * uses those instead. Stone still goes through the local palette: a wall is built with
 * {@code terrain.materials.construction(terrain.quarry(p))} as today, which turns it into the local rock in
 * TerraFirmaCraft. In a TerraFirmaCraft world ({@link #tfc}) only habits whose blocks it substitutes are chosen:
 * andesite kerbs (local smooth rock), oak or spruce fences, spruce or dark oak (chestnut) timber.
 *
 * <p>The record holds plain values; the block methods are only called in game. Immutable.
 *
 * @param ax          the area's column in the grid, {@code floorDiv(x, SIZE)} of a point well inside it
 * @param az          the area's row
 * @param classic     every habit is today's
 * @param fence       the wood of most fences ({@link #fence(int)})
 * @param otherFence  the wood of the remaining third of fence runs
 * @param wall        dry-stone wall type
 * @param kerb        kerb and edge stone of paved rows
 * @param timber      wood of gates, boards, roofs and posts of new roadside buildings
 * @param tfc         the area lies in a TerraFirmaCraft world
 */
record RegionCharacter(int ax,int az,boolean classic,Wood fence,Wood otherFence,Wall wall,Kerb kerb,Wood timber,boolean tfc) {
    /** The side of an area, the crossroads grid of {@code Places}. */
    static final int SIZE=640;
    /** How far the area borders wander from the straight grid lines. */
    static final int WARP=40;
    private static final long WARP_X=0x3a5e1d0f7c2b9e41L, WARP_Z=0x6b2f90d3e85a1c17L, HABITS=0x0b5e55edb0d1e5L;

    enum Wood {
        OAK, SPRUCE, BIRCH, DARK_OAK;

        Block fence() { return switch (this) { case OAK -> Blocks.OAK_FENCE; case SPRUCE -> Blocks.SPRUCE_FENCE; case BIRCH -> Blocks.BIRCH_FENCE; case DARK_OAK -> Blocks.DARK_OAK_FENCE; }; }
        Block planks() { return switch (this) { case OAK -> Blocks.OAK_PLANKS; case SPRUCE -> Blocks.SPRUCE_PLANKS; case BIRCH -> Blocks.BIRCH_PLANKS; case DARK_OAK -> Blocks.DARK_OAK_PLANKS; }; }
        Block slab() { return switch (this) { case OAK -> Blocks.OAK_SLAB; case SPRUCE -> Blocks.SPRUCE_SLAB; case BIRCH -> Blocks.BIRCH_SLAB; case DARK_OAK -> Blocks.DARK_OAK_SLAB; }; }
        Block stairs() { return switch (this) { case OAK -> Blocks.OAK_STAIRS; case SPRUCE -> Blocks.SPRUCE_STAIRS; case BIRCH -> Blocks.BIRCH_STAIRS; case DARK_OAK -> Blocks.DARK_OAK_STAIRS; }; }
        Block log() { return switch (this) { case OAK -> Blocks.OAK_LOG; case SPRUCE -> Blocks.SPRUCE_LOG; case BIRCH -> Blocks.BIRCH_LOG; case DARK_OAK -> Blocks.DARK_OAK_LOG; }; }
        Block strippedLog() { return switch (this) { case OAK -> Blocks.STRIPPED_OAK_LOG; case SPRUCE -> Blocks.STRIPPED_SPRUCE_LOG; case BIRCH -> Blocks.STRIPPED_BIRCH_LOG; case DARK_OAK -> Blocks.STRIPPED_DARK_OAK_LOG; }; }
        Block sign() { return switch (this) { case OAK -> Blocks.OAK_SIGN; case SPRUCE -> Blocks.SPRUCE_SIGN; case BIRCH -> Blocks.BIRCH_SIGN; case DARK_OAK -> Blocks.DARK_OAK_SIGN; }; }
    }

    /** A dry-stone wall: the share of mossy blocks, as a percentage. */
    enum Wall {
        /** Today's wall: cobble with about a third mossy. */
        COBBLE(35),
        /** An old, damp country: mostly mossy cobble. */
        MOSSY(65),
        /** Squared stone: stone brick walls with the odd mossy block. */
        STONE_BRICK(15);

        final int mossy;
        Wall(int mossy) { this.mossy=mossy; }
    }

    enum Kerb {
        ANDESITE, TUFF, DIORITE, COBBLED_DEEPSLATE, GRANITE;

        /** The rough kerb of a paved row. */
        Block block() { return switch (this) { case ANDESITE -> Blocks.ANDESITE; case TUFF -> Blocks.TUFF; case DIORITE -> Blocks.DIORITE;
            case COBBLED_DEEPSLATE -> Blocks.COBBLED_DEEPSLATE; case GRANITE -> Blocks.GRANITE; }; }

        /** The smooth kerb of dressed stone beside a bridge. Polished tuff only exists from 1.21 on. */
        Block dressed() {
            return switch (this) {
                case ANDESITE -> Blocks.POLISHED_ANDESITE;
                case TUFF -> BlockIds.or("minecraft:polished_tuff",Blocks.TUFF);
                case DIORITE -> Blocks.POLISHED_DIORITE;
                case COBBLED_DEEPSLATE -> Blocks.POLISHED_DEEPSLATE;
                case GRANITE -> Blocks.POLISHED_GRANITE;
            };
        }
    }

    /** Today's habits, which half of all areas keep. */
    static RegionCharacter classic(int ax,int az,boolean tfc) {
        return new RegionCharacter(ax,az,true,Wood.OAK,Wood.SPRUCE,Wall.COBBLE,Kerb.ANDESITE,Wood.SPRUCE,tfc);
    }

    /** The habits of one area, from the seed alone. */
    static RegionCharacter of(long seed,int ax,int az,boolean tfc) {
        long salt=seed^HABITS;
        if (roll(salt,ax,az,100)<50) return classic(ax,az,tfc);
        int f=roll(salt+1,ax,az,100),w=roll(salt+2,ax,az,100),k=roll(salt+3,ax,az,100),t=roll(salt+4,ax,az,100);
        Wood fence,other;
        if (tfc) {
            fence=f<80?(f<40?Wood.OAK:Wood.SPRUCE):Wood.OAK;
            other=f<40?Wood.SPRUCE:Wood.OAK;
        } else if (f<30) { fence=Wood.OAK; other=Wood.SPRUCE; }
        else if (f<55) { fence=Wood.SPRUCE; other=Wood.OAK; }
        else if (f<75) { fence=Wood.BIRCH; other=Wood.OAK; }
        else if (f<85) { fence=Wood.DARK_OAK; other=Wood.SPRUCE; }
        else { fence=Wood.OAK; other=Wood.OAK; }
        Wall wall=w<40?Wall.COBBLE:w<75?Wall.MOSSY:Wall.STONE_BRICK;
        Kerb kerb=tfc || k<40?Kerb.ANDESITE:k<55?Kerb.TUFF:k<70?Kerb.DIORITE:k<85?Kerb.COBBLED_DEEPSLATE:Kerb.GRANITE;
        Wood timber=tfc?(t<60?Wood.SPRUCE:Wood.DARK_OAK):t<45?Wood.SPRUCE:t<70?Wood.OAK:t<90?Wood.DARK_OAK:Wood.BIRCH;
        boolean same=fence==Wood.OAK && other==Wood.SPRUCE && wall==Wall.COBBLE && kerb==Kerb.ANDESITE && timber==Wood.SPRUCE;
        return new RegionCharacter(ax,az,same,fence,other,wall,kerb,timber,tfc);
    }

    // ---- the grid ---------------------------------------------------------------------------------------

    /**
     * The area a point lies in, packed in a long (see {@link #areaX}, {@link #areaZ}). The borders follow the crossroads
     * grid, wandering up to {@link #WARP} blocks either side of its lines, so they are not ruled straight.
     */
    static long areaKey(long seed,int x,int z) {
        int wx=x+warp(seed^WARP_X,x,z),wz=z+warp(seed^WARP_Z,x,z);
        return pack(Math.floorDiv(wx,SIZE),Math.floorDiv(wz,SIZE));
    }

    static long pack(int ax,int az) { return ((long)ax<<32)|(az&0xffffffffL); }
    static int areaX(long key) { return (int)(key>>32); }
    static int areaZ(long key) { return (int)key; }

    private static int warp(long salt,int x,int z) { return (field(salt,x,z,160,160)-50)*WARP/50; }

    // ---- for packages ------------------------------------------------------------------------------------

    /** A short name for logs and dumps: the area's grid column and row. */
    String id() { return ax+","+az; }

    /**
     * The fence block of one fence run. Pass the roll {@code RoadsideFurniture} already makes for the wood of a run,
     * {@code roll(salt+23,cell,side,3)}: 0 gives the other wood, 1 and 2 the preferred one, which in a classic area is
     * exactly today's oak and spruce.
     */
    Block fence(int pickOfThree) { return (pickOfThree==0?otherFence:fence).fence(); }

    /** A wall block, given a roll 0..99 per block ({@code roll(seed+31,x,z,100)} today). */
    Block wall(int roll100) {
        boolean mossy=roll100<wall.mossy;
        if (wall==Wall.STONE_BRICK) return mossy && !tfc?Blocks.MOSSY_STONE_BRICK_WALL:Blocks.STONE_BRICK_WALL;
        return mossy?Blocks.MOSSY_COBBLESTONE_WALL:Blocks.COBBLESTONE_WALL;
    }
}
