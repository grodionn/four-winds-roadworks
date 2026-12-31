package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.gen.RoadStyle;

/**
 * A {@link BuildSketch} uses local coordinates. The road runs along {@code u} (0 to w − 1). The front row is
 * {@code v = 0} and the back row is {@code v = d − 1}.
 */
enum WaysideKind {
    WATCHTOWER(11, 11, "TEMPERATE DEEP_FOREST SNOWY CHERRY"),
    OLD_TOWER(10, 10, "TEMPERATE DEEP_FOREST SNOWY JUNGLE WETLAND"),
    A_FRAME(11, 11, "SNOWY DEEP_FOREST TEMPERATE"), WOODYARD(11, 8, "TEMPERATE DEEP_FOREST SNOWY"),
    CHARCOAL(9, 9, "DEEP_FOREST TEMPERATE"),
    STALL(8, 7, "TEMPERATE SAVANNA CHERRY DESERT"), FIELD(12, 11, "TEMPERATE SAVANNA"),
    BARN(11, 11, "TEMPERATE SAVANNA"),
    BEEHIVES(10, 7, "TEMPERATE CHERRY"), STONE_CIRCLE(12, 12, "TEMPERATE DEEP_FOREST SNOWY"),
    OLD_ARCH(11, 5, "TEMPERATE DEEP_FOREST WETLAND JUNGLE"),
    SWING_TREE(11, 11, "TEMPERATE DEEP_FOREST CHERRY"), CART(11, 7, "TEMPERATE DEEP_FOREST SAVANNA BADLANDS"),
    LOG_LAMP(5, 5, "TEMPERATE DEEP_FOREST SNOWY WETLAND"),
    BEACON(7, 7, "TEMPERATE SNOWY SAVANNA DESERT BADLANDS"),
    ROCK_GARDEN(10, 9, "TEMPERATE DEEP_FOREST SNOWY CHERRY WETLAND"), ORCHARD(12, 11, "TEMPERATE CHERRY"),
    SPRING_HOUSE(9, 9, "TEMPERATE DEEP_FOREST CHERRY"), PERGOLA(10, 7, "TEMPERATE CHERRY"),
    PUMPKINS(11, 9, "TEMPERATE DEEP_FOREST"),
    MEMORIAL(7, 7, "TEMPERATE SNOWY DEEP_FOREST CHERRY"), TERRACE(11, 10, "TEMPERATE DEEP_FOREST CHERRY"),
    HUNTER_BLIND(8, 8, "DEEP_FOREST TEMPERATE WETLAND"),
    TENT(11, 10, "DESERT SAVANNA BADLANDS"), OBELISK(7, 7, "DESERT BADLANDS"), CLAY_OVEN(9, 8, "DESERT SAVANNA"),
    OASIS(13, 12, "DESERT"),
    AWNING(10, 8, "DESERT SAVANNA"), BURIED_HALL(11, 11, "DESERT BADLANDS"), SAND_TOWER(9, 9, "DESERT BADLANDS"),
    POTTERY(9, 7, "DESERT BADLANDS SAVANNA"),
    MINE(11, 10, "BADLANDS"), ORE_TRACK(11, 6, "BADLANDS"), WINDLASS(8, 8, "BADLANDS DESERT"),
    LOOKOUT(9, 9, "SAVANNA BADLANDS JUNGLE"), GRANARY(9, 9, "SAVANNA DESERT"), KRAAL(12, 11, "SAVANNA TEMPERATE"),
    TOTEM(7, 6, "JUNGLE"), ALTAR(11, 11, "JUNGLE"), PALM_HUT(11, 11, "JUNGLE SAVANNA"), MELONS(10, 9, "JUNGLE"),
    STILT_HUT(11, 11, "WETLAND"), LANTERN_TREE(9, 9, "WETLAND DEEP_FOREST"), PEAT(10, 9, "WETLAND"),
    REED_BED(10, 9, "WETLAND"),
    SNOW_HUT(11, 11, "SNOWY"), SLED(9, 6, "SNOWY"), WOOD_SHELTER(10, 8, "SNOWY DEEP_FOREST"), ICE_STONES(8, 8, "SNOWY"),
    CHERRY_GATE(10, 5, "CHERRY"), TEA_HOUSE(11, 11, "CHERRY"), STONE_LANTERNS(8, 8, "CHERRY");

    final int w, d;
    private final String countries;

    // Pad both ends so a style name can only match a whole word.
    WaysideKind(int w, int d, String countries) {
        this.w = w;
        this.d = d;
        this.countries = " " + countries + " ";
    }

    private static final WaysideKind[][] BY_STYLE = new WaysideKind[RoadStyle.values().length][];
    static {
        for (var style : RoadStyle.values()) {
            var out = new java.util.ArrayList<WaysideKind>();
            for (var kind : values())
                if (kind.countries.contains(" " + style.name() + " ")) out.add(kind);
            BY_STYLE[style.ordinal()] = out.toArray(new WaysideKind[0]);
        }
    }

    /** Declaration order affects which structures the same seed will pick. */
    static WaysideKind[] of(RoadStyle style) {
        return BY_STYLE[style.ordinal()];
    }

    /** Ancient roads only get sites that can survive without upkeep. */
    boolean kept() {
        return switch (this) {
            case OLD_TOWER, STONE_CIRCLE, OLD_ARCH, ROCK_GARDEN, OBELISK, BURIED_HALL, ALTAR, TOTEM, ICE_STONES,
                    LANTERN_TREE, REED_BED ->
                false;
            default -> true;
        };
    }

    /** These need a nearby village. */
    boolean farm() {
        return switch (this) {
            case FIELD, BARN, BEEHIVES, ORCHARD, PUMPKINS, STALL, KRAAL, GRANARY, MELONS, POTTERY -> true;
            default -> false;
        };
    }

    WaysideSpots.Taste taste() {
        return switch (this) {
            case STALL, AWNING, CART, SLED, LOG_LAMP -> WaysideSpots.Taste.ROADSIDE;
            case WATCHTOWER, OLD_TOWER, SAND_TOWER, LOOKOUT, BEACON, STONE_CIRCLE, MEMORIAL, OBELISK, ICE_STONES, TOTEM,
                    OLD_ARCH, ALTAR ->
                WaysideSpots.Taste.RISE;
            case STILT_HUT, REED_BED, TEA_HOUSE, PALM_HUT, SPRING_HOUSE, TERRACE, PEAT, LANTERN_TREE ->
                WaysideSpots.Taste.WATER;
            case MINE, BURIED_HALL, ORE_TRACK, ROCK_GARDEN, WINDLASS, WOOD_SHELTER, SNOW_HUT, A_FRAME ->
                WaysideSpots.Taste.ROCK;
            default -> WaysideSpots.Taste.GLADE;
        };
    }

    /** Give landmarks a lower spawn chance. */
    boolean tall() {
        return this == WATCHTOWER || this == OLD_TOWER || this == SAND_TOWER || this == LOOKOUT;
    }

    boolean fells() { return this != REED_BED; }

    /** The sketch clips blocks outside this footprint. */
    void draw(BuildSketch s) {
        s.size(w, d);
        switch (this) {
            case WATCHTOWER -> WaysideHomes.watchtower(s);
            case OLD_TOWER -> WaysideHomes.oldTower(s);
            case SAND_TOWER -> WaysideHomes.sandTower(s);
            case HUNTER_BLIND -> WaysideHomes.lookout(s, true);
            case LOOKOUT -> WaysideHomes.lookout(s, false);
            case A_FRAME -> WaysideHomes.aFrame(s);
            case BARN -> WaysideHomes.barn(s);
            case GRANARY -> WaysideHomes.granary(s);
            case PALM_HUT -> WaysideHomes.stiltHut(s, true);
            case STILT_HUT -> WaysideHomes.stiltHut(s, false);
            case SNOW_HUT -> WaysideHomes.snowHut(s);
            case TEA_HOUSE -> WaysideHomes.teaHouse(s);
            case WOODYARD -> WaysideYards.woodyard(s);
            case CHARCOAL -> WaysideYards.charcoal(s);
            case WOOD_SHELTER -> WaysideYards.woodShelter(s);
            case STALL -> WaysideYards.stall(s);
            case AWNING -> WaysideYards.awning(s);
            case CART -> WaysideYards.cart(s);
            case POTTERY -> WaysideYards.pottery(s);
            case CLAY_OVEN -> WaysideYards.clayOven(s);
            case TENT -> WaysideYards.tent(s);
            case SLED -> WaysideYards.sled(s);
            case FIELD -> WaysideYards.field(s);
            case PUMPKINS -> WaysideYards.pumpkins(s);
            case MELONS -> WaysideYards.melons(s);
            case ORCHARD -> WaysideYards.orchard(s);
            case BEEHIVES -> WaysideYards.beehives(s);
            case PERGOLA -> WaysideYards.pergola(s);
            case KRAAL -> WaysideYards.kraal(s);
            case OASIS -> WaysideYards.oasis(s);
            case REED_BED -> WaysideYards.reedBed(s);
            case PEAT -> WaysideYards.peat(s);
            case MINE -> WaysideYards.mine(s);
            case ORE_TRACK -> WaysideYards.oreTrack(s);
            case WINDLASS -> WaysideYards.windlass(s);
            case STONE_CIRCLE -> WaysideStones.stoneCircle(s);
            case OLD_ARCH -> WaysideStones.oldArch(s);
            case OBELISK -> WaysideStones.obelisk(s);
            case BURIED_HALL -> WaysideStones.buriedHall(s);
            case ALTAR -> WaysideStones.altar(s);
            case TOTEM -> WaysideStones.totem(s);
            case ICE_STONES -> WaysideStones.iceStones(s);
            case ROCK_GARDEN -> WaysideStones.rockGarden(s);
            case LOG_LAMP -> WaysideStones.logLamp(s);
            case BEACON -> WaysideStones.beacon(s);
            case SPRING_HOUSE -> WaysideStones.springHouse(s);
            case MEMORIAL -> WaysideStones.memorial(s);
            case TERRACE -> WaysideStones.terrace(s);
            case SWING_TREE -> WaysideStones.swingTree(s);
            case LANTERN_TREE -> WaysideStones.lanternTree(s);
            case CHERRY_GATE -> WaysideStones.cherryGate(s);
            case STONE_LANTERNS -> WaysideStones.stoneLanterns(s);
        }
    }
}
