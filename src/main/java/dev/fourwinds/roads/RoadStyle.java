package dev.fourwinds.roads;

/**
 * The family of country a stretch of road runs through, which decides how it is dressed. Each family but
 * {@link #TEMPERATE} has a biome tag {@code fourwindsroadworks:road_style/<name>}; a biome in none of them is
 * temperate. A biome in several takes the first family in {@link #PRIORITY}. Ask {@link RouteCharacter} for the
 * family of a road row: it is sampled once per road from the generator's biome source and smoothed, so a family
 * always covers a run of at least {@link StyleRuns#MIN_STYLE_RUN} blocks.
 *
 * <p>Plain Java: no game class is touched, so the build-time checks can use it.
 */
enum RoadStyle {
    /** Everything else: plains, forests, meadows, hills. Today's look. */
    TEMPERATE,
    /** Swamp, mangrove swamp, bogs and marshes. */
    WETLAND,
    /** Snowy plains, snowy taiga, groves, snowy slopes, ice spikes. */
    SNOWY,
    /** Desert. */
    DESERT,
    /** Savanna, savanna plateau, windswept savanna, and modded steppes. */
    SAVANNA,
    /** Badlands in all their forms: red sand and terracotta country. */
    BADLANDS,
    /** Dark forest, old-growth pine and spruce taiga, pale garden, redwoods. */
    DEEP_FOREST,
    /** Jungle, sparse jungle, bamboo jungle. */
    JUNGLE,
    /** Cherry grove and modded sakura groves. */
    CHERRY;

    /** The order biome tags are tried in. A snowy cherry grove is snowy, a mangrove swamp is a wetland. */
    static final RoadStyle[] PRIORITY={SNOWY,WETLAND,BADLANDS,DESERT,SAVANNA,JUNGLE,CHERRY,DEEP_FOREST};

    private static final RoadStyle[] ALL=values();

    /** The path of this family's biome tag in the mod's namespace, or null for {@link #TEMPERATE}. */
    String tagPath() { return this==TEMPERATE?null:"road_style/"+name().toLowerCase(java.util.Locale.ROOT); }

    static RoadStyle of(int ordinal) { return ALL[ordinal]; }
}
