package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.bridge.BridgeLook;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.field;
import static dev.fourwinds.roads.RoadLayout.roll;

/**
 * Choose materials from the world seed and crossroads cell so neighbouring chunks agree.
 * Half of the cells take the classic palette immediately.
 * The remaining rolls can still reproduce it. Biome-specific materials override these defaults.
 * For TerraFirmaCraft, restrict choices to blocks with a local substitution.
 */
public record RegionCharacter(int ax, int az, boolean classic, Wood fence, Wood otherFence, Wall wall, Kerb kerb, Wood timber,
        boolean tfc) {
    static final int SIZE = 640;
    /** How far the area borders wander from the straight grid lines. */
    static final int WARP = 40;
    private static final long WARP_X = 0x3a5e1d0f7c2b9e41L, WARP_Z = 0x6b2f90d3e85a1c17L, HABITS = 0x0b5e55edb0d1e5L;

    public enum Wood {
        OAK, SPRUCE, BIRCH, DARK_OAK;

        public Block fence() {
            return switch (this) {
                case OAK -> Blocks.OAK_FENCE;
                case SPRUCE -> Blocks.SPRUCE_FENCE;
                case BIRCH -> Blocks.BIRCH_FENCE;
                case DARK_OAK -> Blocks.DARK_OAK_FENCE;
            };
        }

        public Block planks() {
            return switch (this) {
                case OAK -> Blocks.OAK_PLANKS;
                case SPRUCE -> Blocks.SPRUCE_PLANKS;
                case BIRCH -> Blocks.BIRCH_PLANKS;
                case DARK_OAK -> Blocks.DARK_OAK_PLANKS;
            };
        }

        public Block slab() {
            return switch (this) {
                case OAK -> Blocks.OAK_SLAB;
                case SPRUCE -> Blocks.SPRUCE_SLAB;
                case BIRCH -> Blocks.BIRCH_SLAB;
                case DARK_OAK -> Blocks.DARK_OAK_SLAB;
            };
        }

        public Block stairs() {
            return switch (this) {
                case OAK -> Blocks.OAK_STAIRS;
                case SPRUCE -> Blocks.SPRUCE_STAIRS;
                case BIRCH -> Blocks.BIRCH_STAIRS;
                case DARK_OAK -> Blocks.DARK_OAK_STAIRS;
            };
        }

        Block log() {
            return switch (this) {
                case OAK -> Blocks.OAK_LOG;
                case SPRUCE -> Blocks.SPRUCE_LOG;
                case BIRCH -> Blocks.BIRCH_LOG;
                case DARK_OAK -> Blocks.DARK_OAK_LOG;
            };
        }

        public Block strippedLog() {
            return switch (this) {
                case OAK -> Blocks.STRIPPED_OAK_LOG;
                case SPRUCE -> Blocks.STRIPPED_SPRUCE_LOG;
                case BIRCH -> Blocks.STRIPPED_BIRCH_LOG;
                case DARK_OAK -> Blocks.STRIPPED_DARK_OAK_LOG;
            };
        }

        public Block sign() {
            return switch (this) {
                case OAK -> Blocks.OAK_SIGN;
                case SPRUCE -> Blocks.SPRUCE_SIGN;
                case BIRCH -> Blocks.BIRCH_SIGN;
                case DARK_OAK -> Blocks.DARK_OAK_SIGN;
            };
        }
    }

    /** A dry-stone wall: the share of mossy blocks, as a percentage. */
    public enum Wall {
        COBBLE(35),
        MOSSY(65),
        STONE_BRICK(15);

        final int mossy;

        Wall(int mossy) { this.mossy = mossy; }
    }

    public enum Kerb {
        ANDESITE, TUFF, DIORITE, COBBLED_DEEPSLATE, GRANITE;

        private Kerb plain() { return (this == DIORITE || this == GRANITE) && BridgeLook.on() ? ANDESITE : this; }

        public Block block() {
            return switch (plain()) {
                case ANDESITE -> Blocks.ANDESITE;
                case TUFF -> RoadCompat.TUFF;
                case DIORITE -> Blocks.DIORITE;
                case COBBLED_DEEPSLATE -> RoadCompat.COBBLED_DEEPSLATE;
                case GRANITE -> Blocks.GRANITE;
            };
        }

        /** The smooth kerb of dressed stone beside a bridge. Polished tuff only exists from 1.21 on. */
        public Block dressed() {
            return switch (plain()) {
                case ANDESITE -> Blocks.POLISHED_ANDESITE;
                case TUFF -> BlockIds.or("minecraft:polished_tuff", RoadCompat.TUFF);
                case DIORITE -> Blocks.POLISHED_DIORITE;
                case COBBLED_DEEPSLATE -> RoadCompat.POLISHED_DEEPSLATE;
                case GRANITE -> Blocks.POLISHED_GRANITE;
            };
        }
    }

    static RegionCharacter classic(int ax, int az, boolean tfc) {
        return new RegionCharacter(ax, az, true, Wood.OAK, Wood.SPRUCE, Wall.COBBLE, Kerb.ANDESITE, Wood.SPRUCE, tfc);
    }

    static RegionCharacter of(long seed, int ax, int az, boolean tfc) {
        long salt = seed ^ HABITS;
        if (roll(salt, ax, az, 100) < 50) return classic(ax, az, tfc);
        int f = roll(salt + 1, ax, az, 100), w = roll(salt + 2, ax, az, 100), k = roll(salt + 3, ax, az, 100),
                t = roll(salt + 4, ax, az, 100);
        Wood fence, other;
        if (tfc) {
            fence = f < 80 ? (f < 40 ? Wood.OAK : Wood.SPRUCE) : Wood.OAK;
            other = f < 40 ? Wood.SPRUCE : Wood.OAK;
        } else if (f < 30) {
            fence = Wood.OAK;
            other = Wood.SPRUCE;
        } else if (f < 55) {
            fence = Wood.SPRUCE;
            other = Wood.OAK;
        } else if (f < 75) {
            fence = Wood.BIRCH;
            other = Wood.OAK;
        } else if (f < 85) {
            fence = Wood.DARK_OAK;
            other = Wood.SPRUCE;
        } else {
            fence = Wood.OAK;
            other = Wood.OAK;
        }
        Wall wall = w < 40 ? Wall.COBBLE : w < 75 ? Wall.MOSSY : Wall.STONE_BRICK;
        Kerb kerb = tfc || k < 40 ? Kerb.ANDESITE
                : k < 55 ? Kerb.TUFF : k < 70 ? Kerb.DIORITE : k < 85 ? Kerb.COBBLED_DEEPSLATE : Kerb.GRANITE;
        Wood timber = tfc ? (t < 60 ? Wood.SPRUCE : Wood.DARK_OAK)
                : t < 45 ? Wood.SPRUCE : t < 70 ? Wood.OAK : t < 90 ? Wood.DARK_OAK : Wood.BIRCH;
        boolean same = fence == Wood.OAK && other == Wood.SPRUCE && wall == Wall.COBBLE && kerb == Kerb.ANDESITE
                && timber == Wood.SPRUCE;
        return new RegionCharacter(ax, az, same, fence, other, wall, kerb, timber, tfc);
    }

    /** Warp the grid before dividing into cells so material changes don't follow straight lines. */
    static long areaKey(long seed, int x, int z) {
        int wx = x + warp(seed ^ WARP_X, x, z), wz = z + warp(seed ^ WARP_Z, x, z);
        return pack(Math.floorDiv(wx, SIZE), Math.floorDiv(wz, SIZE));
    }

    static long pack(int ax, int az) { return ((long) ax << 32) | (az & 0xffffffffL); }

    static int areaX(long key) { return (int) (key >> 32); }

    static int areaZ(long key) { return (int) key; }

    private static int warp(long salt, int x, int z) { return (field(salt, x, z, 160, 160) - 50) * WARP / 50; }

    String id() { return ax + "," + az; }

    /**
     * Reuse the fence run's existing roll. Zero selects the secondary wood. One and two select the main wood.
     */
    public Block fence(int pickOfThree) { return (pickOfThree == 0 ? otherFence : fence).fence(); }

    /** Use a separate roll from 0 to 99 for each block. */
    public Block wall(int roll100) {
        boolean mossy = roll100 < wall.mossy;
        if (wall == Wall.STONE_BRICK) return mossy && !tfc ? Blocks.MOSSY_STONE_BRICK_WALL : Blocks.STONE_BRICK_WALL;
        return mossy ? Blocks.MOSSY_COBBLESTONE_WALL : Blocks.COBBLESTONE_WALL;
    }
}
