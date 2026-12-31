package dev.fourwinds.roads.gen;

/**
 * Match {@code fourwindsroadworks:road_style/} tags in priority order. Untagged biomes use {@link #TEMPERATE}.
 * For a road row use {@link RouteCharacter}, which smooths short changes across biome boundaries.
 */
public enum RoadStyle {
    TEMPERATE,
    WETLAND,
    SNOWY,
    DESERT,
    SAVANNA,
    BADLANDS,
    DEEP_FOREST,
    JUNGLE,
    CHERRY;

    /** The order biome tags are tried in. A snowy cherry grove is snowy, a mangrove swamp is a wetland. */
    static final RoadStyle[] PRIORITY = {SNOWY, WETLAND, BADLANDS, DESERT, SAVANNA, JUNGLE, CHERRY, DEEP_FOREST};

    private static final RoadStyle[] ALL = values();

    String tagPath() { return this == TEMPERATE ? null : "road_style/" + name().toLowerCase(java.util.Locale.ROOT); }

    static RoadStyle of(int ordinal) { return ALL[ordinal]; }
}
