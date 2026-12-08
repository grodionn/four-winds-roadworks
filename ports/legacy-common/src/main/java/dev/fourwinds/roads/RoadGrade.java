package dev.fourwinds.roads;

import java.util.Locale;

/**
 * The road a rammer lays, from the humblest up: the same grades as on the newer versions
 * ({@code src/main/java/dev/fourwinds/roads/RoadGrade.java}). A rammer of a higher grade turns a lower grade's road
 * into its own as it passes, and leaves a higher grade's road as it is. What may pave a grade is the version's
 * ({@link RammerPlatform#isPaving}).
 */
enum RoadGrade {
    /** A track, 3 blocks wide, of trodden earth: digs or banks up 1 block, climbs at most 1 in 2. */
    TRACK(3, "trodden_earth", 1, 1, 0.5, false, "roadbed"),
    /** A lane, 4 blocks wide, of gravel worn through to the earth: digs or banks up 2 blocks, climbs 1 in 3. */
    LANE(4, "packed_gravel", 2, 2, 1 / 3.0, false, "roadbed"),
    /** A road, 5 blocks wide, of setts with a kerb: digs or banks up 3 blocks, also rock, climbs 1 in 3. */
    ROAD(5, "sett_road", 3, 3, 1 / 3.0, true, "setts"),
    /** A highway, 5 blocks wide, of stone bricks with a kerb: digs or banks up 4 blocks, also rock, climbs 1 in 4. */
    HIGHWAY(5, "brick_road", 4, 4, 0.25, true, "paving_bricks");

    final int width;
    /** The id of the road block this grade lays; its half block is this with {@code _slab}. */
    final String surface;
    /** The most the road may lie below the ground (a cutting) and above it (a bank), in blocks. */
    final int cut, fill;
    /** The steepest climb, in blocks up for each block along. */
    final double slope;
    /** Digs rock as well as soft ground, and lays its road on it. */
    final boolean rock;
    /** The id of the item this grade's road is paved with, one for each block of road. */
    final String material;

    RoadGrade(int width, String surface, int cut, int fill, double slope, boolean rock, String material) {
        this.width = width;
        this.surface = surface;
        this.cut = cut;
        this.fill = fill;
        this.slope = slope;
        this.rock = rock;
        this.material = material;
    }

    String key() { return name().toLowerCase(Locale.ROOT); }

    /** The rammer that lays this grade. */
    String rammer() {
        switch (this) {
            case TRACK: return "wooden_rammer";
            case LANE: return "stone_rammer";
            case ROAD: return "iron_rammer";
            default: return "diamond_rammer";
        }
    }

    /** One durability for each block of road, and one for each block dug out or banked up. */
    int durability() {
        switch (this) {
            case TRACK: return 768;
            case LANE: return 2048;
            case ROAD: return 3072;
            default: return 6144;
        }
    }

    /** How hard a block of this road is to break: a paved road needs a pickaxe, as stone does. */
    float strength() {
        switch (this) {
            case TRACK: case LANE: return 0.8f;
            case ROAD: return 2.0f;
            default: return 1.5f;
        }
    }
}
