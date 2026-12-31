package dev.fourwinds.roads.config;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * New worlds copy {@code config/fourwindsroadworks.properties}. Existing worlds read
 * {@code data/fourwindsroadworks/settings.properties} through {@link WorldSettings}.
 * Register keys before writing the template. If a new default would change older worlds,
 * use {@link Key#withLegacy}. For a site that spans chunks, pass its full footprint to {@link Key#at}.
 * Tests can replace the template with {@code -Dfourwinds.configFile=path} or override one key
 * with {@code -Dfourwinds.config.key=value}.
 */
public final class RoadConfig {
    static final String FILE = "fourwindsroadworks.properties";
    private static final List<Key<?>> KEYS = new ArrayList<>();
    private static final Set<String> WARNED = ConcurrentHashMap.newKeySet();
    private static volatile Map<String, String> raw;
    private static volatile ConcurrentHashMap<Key<?>, Object> values = new ConcurrentHashMap<>();
    private static volatile Path file;

    /** Map old names to new ones. A value already stored under the new name wins. */
    static final Map<String, String> RENAMED = Map.of();

    private RoadConfig() {}

    public enum Kind {
        // Can change without rebuilding terrain.
        NOW,
        // Once any part of a site has been explored, the entire site keeps its original setting.
        PLACES,
        // Changing the network after exploration could leave roads disconnected at chunk borders.
        WORLD
    }

    enum Tier { BASIC, ADVANCED }

    public static final Kind NOW = Kind.NOW, PLACES = Kind.PLACES, WORLD = Kind.WORLD;
    public static final Tier BASIC = Tier.BASIC, ADVANCED = Tier.ADVANCED;

    public static final Flag ROADS = flag("roads", WORLD, BASIC, true,
            "Set to false to stop generating roads, signposts and roadside buildings. Rammers still work. "
                    + "Existing roads stay in place and may end at the edge of explored land. Confirm the change with "
                    + "/fourwinds config in an explored world. When creating a world you can also set the "
                    + "generateFourWindsRoads game rule (fourwindsroadworks:generate_four_winds_roads in 26.x).")
            .markStoppable();

    static final Flag STYLES = flag("styles", WORLD, BASIC, true,
            "Vary paving and roadside details with the terrain and the type of road. Set to false to keep "
                    + "the road styles from 0.3.1.");

    public static final Flag ROADS_AND_ROOFS = flag("roadsAndRoofs", WORLD, ADVANCED, true,
            "Use local stone from the Roads and Roofs addon for TerraFirmaCraft roads, steps and stone "
                    + "bridge decks. Keep the addon installed once a world uses its blocks.")
            .withLegacy(false);
    public static final Text ROAD_PATTERN = text("roadPattern", PLACES, ADVANCED, "", null,
            "Replace a block in a road pattern, for example desert/road/sandstone=bricks. Separate entries "
                    + "with commas. Use all for any region or road type. The Pattern tab can write these entries for "
                    + "you.");
    public static final Flag VERGE_DETAILS = flag("vergeDetails", PLACES, ADVANCED, false,
            "Add moss, leaves and low plants along the verge and use lighter timber for framed shelters. "
                    + "Requires styles and has no effect in TerraFirmaCraft.");

    public static final Flag VILLAGE_GATES = flag("villageGates", PLACES, BASIC, true,
            "Build timber gates at village entrances. Lamps, avenues and signposts have separate settings.");
    public static final Flag ROAD_SIGNPOSTS = flag("roadSignposts", PLACES, BASIC, true,
            "Place direction signs at junctions and village exits. Players can still put up their own "
                    + "signs.");
    public static final Flag AVENUES = flag("avenues", PLACES, BASIC, true,
            "Line the road into a village with trees and place lamps by the gate.");
    public static final Flag VERGE_PLANTS = flag("vergePlants", PLACES, BASIC, true,
            "Grow local flowers, ferns, grasses or dead bushes along country roads.");

    public static final Flag ROAD_LIGHTS = flag("roadLights", PLACES, BASIC, true,
            "Light some roads, junctions and bridge approaches outside TerraFirmaCraft. Whole regions can "
                    + "remain unlit even at maximum density.");
    public static final Decimal ROAD_LIGHT_DENSITY = decimal("roadLightDensity", PLACES, BASIC, 1.0, 0, 2,
            "Use 1 for normal density, 0.5 for roughly half as many lights or 2 for most available spots. "
                    + "Zero also turns off lights at junctions and bridges.");
    public static final Flag LIGHTS_ON_TRACKS = flag("roadLightsOnTracks", PLACES, ADVANCED, false,
            "Put torches at the ends of bridges on tracks. Requires roadLightsAtBridges.");
    public static final Flag LIGHTS_ON_LANES = flag("roadLightsOnLanes", PLACES, ADVANCED, true,
            "Light lanes, the roads between tracks and trunk roads in size.");
    public static final Flag LIGHTS_ON_HIGHWAYS = flag("roadLightsOnHighways", PLACES, ADVANCED, true,
            "Light trunk roads and imperial highways.");
    public static final Flag LIGHTS_AT_BRIDGES = flag("roadLightsAtBridges", PLACES, ADVANCED, true,
            "Put lights at the ends of some bridges and viaducts.");
    public static final Flag LIGHTS_AT_CROSSROADS = flag("roadLightsAtCrossroads", PLACES, ADVANCED, true,
            "Light junctions where lanes or trunk roads meet.");

    public static final Flag INNS = flag("roadsideInns", PLACES, BASIC, true,
            "Build inns with stables and wells on long roads. In deserts a caravan camp takes the place of "
                    + "the inn.");
    public static final Flag CROSSROADS_WELLS = flag("crossroadsWells", PLACES, BASIC, true,
            "Build a well and a stone trough at roughly one in three crossroads.");
    public static final Flag NOTICE_BOARDS = flag("noticeBoards", PLACES, BASIC, true,
            "Put notice boards at most junctions with at least three roads.");
    public static final Flag SHRINES = flag("waysideShrines", PLACES, BASIC, true,
            "Place small stone shrines with candles along some long roads.");
    public static final Flag PASS_CAIRNS = flag("passCairns", PLACES, BASIC, true,
            "Mark mountain passes with a cairn and a bench.");
    public static final Flag CARAVAN_CAMPS = flag("caravanCamps", PLACES, BASIC, true,
            "Use awnings, barrels and a campfire for roadside shelters in deserts and savannas.");
    public static final Flag OUTPOST_WARNINGS = flag("outpostWarnings", PLACES, BASIC, true,
            "Warn travellers on roads leading to pillager outposts.");

    // The tier still determines the route and the bridge design. Set only the ordinary carriageway here.
    static final Whole TRACK_WIDTH = whole("trackWidth", 3, 3, 5,
            "Track width on land, in blocks.");
    static final Whole LANE_WIDTH = whole("laneWidth", 4, 3, 5,
            "Lane width on land, in blocks.");
    static final Whole TRUNK_WIDTH = whole("trunkWidth", 5, 3, 5,
            "Trunk road width on land, in blocks.");
    static final Text TRACK_BLOCK = surface("trackBlock", "track");
    static final Text LANE_BLOCK = surface("laneBlock", "lane");
    static final Text TRUNK_BLOCK = surface("trunkBlock", "trunk road");

    private static Text surface(String name, String road) {
        return new Text(name, WORLD, ADVANCED, "auto", null,
                "Flat " + road + " surface. Use auto for local materials or a solid block ID such as minecraft:bricks. "
                        + "Steps, bridges and foundations keep their own materials.") {
            @Override
            public List<String> choices() {
                return List.of("auto", "dirt", "coarse_dirt", "cobblestone", "stone_bricks", "bricks", "oak_planks");
            }
        };
    }

    static final Text WATER_CROSSINGS = text("waterCrossings", "bridges", Set.of("bridges", "buoys", "none"),
            "Choose bridges to build a bridge or ford, buoys to mark a water crossing, or none to stop at "
                    + "the banks. Viaducts over dry land keep their usual design.");
    public static final Whole BRIDGE_CLEARANCE = whole("bridgeClearance", 0, 0, 16,
            "Request this many blocks of air under bridges over rivers at least eight blocks wide. If the "
                    + "banks have too little room for ramps, the bridge keeps its usual height. Set to 0 for the "
                    + "usual height everywhere.")
            .withLegacy(0);
    public static final Flag BRIDGE_LANDMARKS = flag("bridgeLandmarks", WORLD, ADVANCED, true,
            "When abridged:bridge is a destination, connect roads to the ends of its deck.").withLegacy(false);

    public static final Flag NEW_BUILDINGS = flag("newBuildings", WORLD, ADVANCED, true,
            "Use timber frames and wider roofs on covered bridges. Update roadside buildings, stone "
                    + "bridges, trestles and fords. Set to false for the 0.6.1 designs.")
            .withLegacy(false);

    public static final Flag NEW_LOOKS = flag("newLooks", WORLD, ADVANCED, true,
            "Vary bridge shapes, blend paving at biome borders and replace some roadside fences with "
                    + "plants, boulders, benches and lamps.")
            .withLegacy(false);

    public static final Flag WAYSIDE_BUILDS = flag("waysideBuilds", WORLD, ADVANCED, true,
            "Add towers, huts, camps, ruins and other small sites near roads. A footpath leads to most of "
                    + "them.")
            .withLegacy(false);
    public static final Flag WILD_SCENES = flag("wildScenes", WORLD, ADVANCED, true,
            "Place occasional mossy rocks, fallen trees, springs and stone spires away from roads.").withLegacy(false);

    public static final Flag SWITCHBACKS = flag("switchbacks", WORLD, BASIC, true,
            "Try a narrow zigzag path when a steep slope cuts off a village or landmark.");
    public static final Flag ONWARD_ROADS = flag("onwardRoads", WORLD, BASIC, true,
            "Try to connect isolated villages, landmarks and dead ends to the nearest reachable road or "
                    + "settlement.");
    public static final Flag TIDY_JUNCTIONS = flag("tidyJunctions", WORLD, ADVANCED, true,
            "Join nearby approaches before they cross again beside a waypoint.").withLegacy(false);
    public static final Flag MERGE_ROADS = flag("mergeRoads", WORLD, ADVANCED, true,
            "Let roads share an approach to a village or crossroads and fork on dry land.").withLegacy(false);
    public static final Flag NATURAL_ROUTES = flag("naturalRoutes", WORLD, ADVANCED, true,
            "Look for gentle detours around ponds and cliffs. Use village streets and share nearby bridges "
                    + "where possible.")
            .withLegacy(false);
    public static final Flag GENTLE_CLIMBS = flag("gentleClimbs", WORLD, ADVANCED, true,
            "Smooth short dips and rises. Spread climbs over slabs and add bends or level landings on long "
                    + "slopes.")
            .withLegacy(false);
    public static final Flag SCENIC_ROUTES = flag("scenicRoutes", WORLD, ADVANCED, true,
            "Let some roads take a longer route along a riverbank or mountainside.").withLegacy(false);
    public static final Flag LANDFORM_DETOURS = flag("landformDetours", WORLD, ADVANCED, true,
            "Route roads around waterfalls from Where Water Falls and add viewpoints near the largest "
                    + "falls.")
            .withLegacy(false);
    public static final Decimal FORGOTTEN_ROADS = decimal("forgottenRoads", WORLD, BASIC, 0.35, 0, 1,
            "Fraction of eligible ruins with an overgrown road from a nearby village or crossroads. Set to "
                    + "0 to disable these roads.");
    public static final Flag MOD_PLACES = flag("modPlaces", WORLD, BASIC, true,
            "Connect eligible structures from other mods using the fourwindsroadworks:mods/ tags. Deep "
                    + "underground and seabed structures are skipped. Set to false to keep the 0.4.0 rules.");

    /**
     * Read both density settings through {@link SettingsPresets#density} for the choices on the Basic screen.
     */
    public static final Whole CROSSROADS_SHARE = whole("crossroadsShare", WORLD, ADVANCED, 100, 0, 100,
            "Percentage of 640-block squares that get a crossroads when no village is nearby. Lower values "
                    + "favour direct routes between villages. The crossroads near spawn stays.");
    public static final Whole EXTRA_LINKS = whole("extraLinks", WORLD, ADVANCED, 65, 0, 100,
            "At 0, skip a link if another junction or village is closer to both ends. Higher values allow "
                    + "more direct links past nearby places and take longer to plan.")
            .withLegacy(0);
    public static final Flag VILLAGE_LINKS = flag("villageLinks", WORLD, ADVANCED, true,
            "Try a direct road if a village cannot reach another village by nearby roads.").withLegacy(false);
    public static final Whole IMPERIAL_SHARE = whole("imperialShare", WORLD, ADVANCED, 22, 0, 60,
            "Percentage of grid rows and columns that get wide, stone-paved imperial highways.");
    public static final Flag PLACES_WHITELIST = flag("placesWhitelist", WORLD, BASIC, false,
            "Limit destinations to placesAllowed. An empty list leaves only crossroads. Turn this off to "
                    + "use placesOff again.");
    public static final Text PLACES_ALLOWED = text("placesAllowed", WORLD, BASIC, "", null,
            "With placesWhitelist enabled, list structure IDs, #tags or mod IDs separated by commas. For "
                    + "example, #minecraft:village,minecraft:igloo. Register new destinations with placesExtra.");
    public static final Text PLACES_OFF = text("placesOff", WORLD, BASIC, "", null,
            "Exclude destinations by structure ID, #tag or mod ID. Separate entries with commas, for "
                    + "example minecraft:igloo,#minecraft:village,yungsbetterdungeons.");
    public static final Text PLACES_EXTRA = text("placesExtra", WORLD, BASIC, "", null,
            "Add destinations by structure ID or #tag, separated by commas. Use village=<id> for a network "
                    + "stop or landmark=<id> for a track from the nearest village or crossroads. A bare ID counts as "
                    + "a landmark. Missing structures are skipped and logged.");

    public static final Flag PREVIEW_NEW_WORLDS = flag("previewNewWorlds", NOW, BASIC, true,
            "Show the road plan before generating a singleplayer world. You can edit roads and settings "
                    + "until you click Create World.");
    public static final Flag PREVIEW_ON_SERVER = flag("previewOnServer", NOW, ADVANCED, false,
            "On a dedicated server, save fourwinds-preview.png in the new world folder and wait for "
                    + "/fourwinds preview create in the console. You can change settings while the server waits.");

    public static final Decimal ROAD_SPEED = decimal("roadSpeedBonus", NOW, BASIC, 0.15, 0, 1,
            "Walking and riding speed bonus on roads recorded by Roadworks since 0.4.0. Roads and Roofs "
                    + "blocks use their own speed bonus. Use 0.15 for 15% faster travel or 0 to disable the bonus. "
                    + "The server applies it even to players without the mod.");

    public static final Flag ROAD_ADVANCEMENTS = flag("roadAdvancements", NOW, BASIC, true,
            "Award Adventure advancements after travelling 100, 2,000 and 10,000 blocks on roads recorded "
                    + "by Roadworks since 0.4.0.");

    public static final Flag ROAD_TRADERS = flag("roadTraders", NOW, BASIC, true,
            "Let additional wandering traders appear near players on the road. The wandering trader game "
                    + "rule still applies.");
    public static final Decimal ROAD_TRADER_BOOST = decimal("roadTraderBoost", NOW, ADVANCED, 2.0, 1, 5,
            "Set to 1 for the usual trader rate or 2 for roughly twice as many traders near roads.");

    public static final Flag ROAD_MAPS = flag("roadMaps", NOW, BASIC, true,
            "Offer locked maps of the planned network around the seller. Maps include unexplored roads "
                    + "without loading those chunks.");
    public static final Whole ROAD_MAP_SCALE = whole("roadMapScale", NOW, ADVANCED, 3, 1, 4,
            "Map width in blocks at each scale. Scale 1 covers 256, 2 covers 512, 3 covers 1,024 and 4 "
                    + "covers 2,048. Larger maps take longer to draw the first time.");
    public static final Whole ROAD_MAP_PRICE = whole("roadMapPrice", NOW, ADVANCED, 8, 1, 64,
            "Price of a road map in emeralds.");
    public static final Flag ROAD_MAP_FROM_TRADER = flag("roadMapFromTrader", NOW, ADVANCED, true,
            "Let wandering traders sell road maps.");
    public static final Flag ROAD_MAP_FROM_CARTOGRAPHER = flag("roadMapFromCartographer", NOW, ADVANCED, true,
            "Let cartographers sell road maps.");
    public static final Whole ROAD_MAP_CARTOGRAPHER_LEVEL = whole("roadMapCartographerLevel", NOW, ADVANCED, 2, 1, 5,
            "Minimum cartographer level for selling maps. Use 1 for novice, 2 for apprentice, 3 for "
                    + "journeyman, 4 for expert or 5 for master.");

    public static final Flag PLAYER_SIGNPOSTS = flag("playerSignposts", NOW, BASIC, true,
            "Craft a signpost with a sign and a stick. Name it on an anvil and add a trailing number for "
                    + "distance. Sneak and use it on a target to aim it. Right-click to rotate. Disabling this leaves "
                    + "placed signs in position and locks their direction.");

    static final Flag LOCATE_FOR_EVERYONE = flag("locateForEveryone", NOW, ADVANCED, false,
            "Let all players use /fourwinds locate to find a road, crossroads or village, even in "
                    + "unexplored terrain. Set to false to restrict the command to operators.");

    public static boolean styles() { return STYLES.get(); }

    public abstract static class Key<T> {
        public final String name, comment;
        final T fallback;
        public final Kind kind;
        final Tier tier;
        private T legacy;
        private boolean stoppable;
        // Cache past values too. A single site can query its settings from several chunks.
        private final Map<String, Object> parsed = new ConcurrentHashMap<>();

        Key(String name, Kind kind, Tier tier, T fallback, String comment) {
            this.name = name;
            this.kind = java.util.Objects.requireNonNull(kind, name);
            this.tier = java.util.Objects.requireNonNull(tier, name);
            this.fallback = java.util.Objects.requireNonNull(fallback, name);
            this.legacy = fallback;
            this.comment = comment;
            synchronized (KEYS) {
                for (var key : KEYS)
                    if (key.name.equals(name)) throw new IllegalStateException("Two config keys named " + name);
                KEYS.add(this);
            }
        }

        /**
         * Read the current world setting, or the template at the title screen.
         * For an existing site, use {@link #at} to get the value from when it was first explored.
         */
        @SuppressWarnings("unchecked")
        public T get() {
            var world = WorldSettings.current();
            if (world != null) return (T) world.values.computeIfAbsent(this, k -> RoadConfig.resolve(k, world));
            ensureLoaded();
            return (T) values.computeIfAbsent(this, RoadConfig::resolve);
        }

        /**
         * Pass the whole site, even when placing a single block. Otherwise two chunks can use different
         * settings for the same building.
         */
        @SuppressWarnings("unchecked")
        public T at(int minX, int minZ, int maxX, int maxZ) {
            var world = WorldSettings.current();
            if (kind != Kind.PLACES || world == null || System.getProperty("fourwinds.config." + name) != null)
                return get();
            String text = world.textAt(name, minX, minZ, maxX, maxZ);
            if (text == null) return get();
            Object v = parsed.computeIfAbsent(text, t -> {
                Object p = parse(t);
                return p == null ? fallback : p;
            });
            return (T) v;
        }

        public T near(int x, int z, int reach) { return at(x - reach, z - reach, x + reach, z + reach); }

        /** If false, callers can skip calculating the bounding box and use {@link #get}. */
        public boolean varies() {
            var world = WorldSettings.current();
            return kind == Kind.PLACES && world != null && world.ledger.history(name).size() > 1
                    && System.getProperty("fourwinds.config." + name) == null;
        }

        T legacy() { return legacy; }

        @SuppressWarnings("unchecked")
        <K extends Key<T>> K withLegacy(T value) {
            legacy = java.util.Objects.requireNonNull(value, name);
            return (K) this;
        }

        /** Only the roads switch can override the network lock, and only after confirmation. */
        boolean stoppable() {
            return stoppable;
        }

        @SuppressWarnings("unchecked")
        <K extends Key<T>> K markStoppable() {
            stoppable = true;
            return (K) this;
        }

        abstract T parse(String text);

        String hint() { return ""; }

        public String format(T value) { return String.valueOf(value); }

        List<String> choices() { return List.of(); }

        String canonical(String text) {
            T v = text == null ? null : parse(text);
            return v == null ? null : format(v);
        }
    }

    public static final class Flag extends Key<Boolean> {
        Flag(String name, Kind kind, Tier tier, boolean fallback, String comment) {
            super(name, kind, tier, fallback, comment);
        }

        @Override
        Boolean parse(String text) {
            String t = text.trim().toLowerCase(Locale.ROOT);
            return switch (t) {
                case "true", "yes", "on", "1" -> true;
                case "false", "no", "off", "0" -> false;
                default -> null;
            };
        }

        @Override
        String hint() { return "true or false"; }
    }

    public static final class Whole extends Key<Integer> {
        final int min, max;

        Whole(String name, Kind kind, Tier tier, int fallback, int min, int max, String comment) {
            super(name, kind, tier, fallback, comment);
            this.min = min;
            this.max = max;
        }

        @Override
        Integer parse(String text) {
            try {
                int v = Integer.parseInt(text.trim());
                return v < min || v > max ? null : v;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        String hint() { return "a whole number from " + min + " to " + max; }
    }

    public static final class Decimal extends Key<Double> {
        final double min, max;

        Decimal(String name, Kind kind, Tier tier, double fallback, double min, double max, String comment) {
            super(name, kind, tier, fallback, comment);
            this.min = min;
            this.max = max;
        }

        @Override
        Double parse(String text) {
            try {
                double v = Double.parseDouble(text.trim());
                return Double.isNaN(v) || v < min || v > max ? null : v;
            } catch (NumberFormatException e) {
                return null;
            }
        }

        @Override
        String hint() { return "a number from " + min + " to " + max; }
    }

    public static class Text extends Key<String> {
        private final Set<String> allowed;

        Text(String name, Kind kind, Tier tier, String fallback, Set<String> allowed, String comment) {
            super(name, kind, tier, fallback, comment);
            this.allowed = allowed;
        }

        @Override
        String parse(String text) {
            String t = text.trim();
            return allowed == null || allowed.contains(t) ? t : null;
        }

        @Override
        String hint() {
            return allowed == null ? "" : "one of " + String.join(", ", allowed.stream().sorted().toList());
        }

        @Override
        List<String> choices() { return allowed == null ? List.of() : allowed.stream().sorted().toList(); }
    }

    public static Flag flag(String name, Kind kind, Tier tier, boolean fallback, String comment) {
        return new Flag(name, kind, tier, fallback, comment);
    }

    public static Whole whole(String name, Kind kind, Tier tier, int fallback, int min, int max, String comment) {
        return new Whole(name, kind, tier, fallback, min, max, comment);
    }

    static Decimal decimal(String name, Kind kind, Tier tier, double fallback, double min, double max, String comment) {
        return new Decimal(name, kind, tier, fallback, min, max, comment);
    }

    static Text text(String name, Kind kind, Tier tier, String fallback, Set<String> allowed, String comment) {
        return new Text(name, kind, tier, fallback, allowed, comment);
    }

    // Default unclassified keys to WORLD and ADVANCED.
    // This keeps a new key from moving roads in an explored world.
    static Flag flag(String name, boolean fallback, String comment) {
        return flag(name, WORLD, ADVANCED, fallback, comment);
    }

    static Whole whole(String name, int fallback, int min, int max, String comment) {
        return whole(name, WORLD, ADVANCED, fallback, min, max, comment);
    }

    static Decimal decimal(String name, double fallback, double min, double max, String comment) {
        return decimal(name, WORLD, ADVANCED, fallback, min, max, comment);
    }

    static Text text(String name, String fallback, Set<String> allowed, String comment) {
        return text(name, WORLD, ADVANCED, fallback, allowed, comment);
    }

    private static void ensureLoaded() {
        if (raw == null) synchronized (RoadConfig.class) {
            if (raw == null) load();
        }
    }

    static synchronized void load() {
        Map<String, String> read = new HashMap<>();
        try {
            var path = path();
            file = path;
            if (Files.isRegularFile(path)) {
                String text = Files.readString(path, StandardCharsets.UTF_8);
                read.putAll(properties(text));
                var moved = migrate(read);
                String updated = newDefaults(text, read);
                if (!updated.equals(text)) {
                    Files.writeString(path, updated, StandardCharsets.UTF_8);
                    text = updated;
                }
                var missing = new ArrayList<Key<?>>();
                for (var key : keys())
                    if (!read.containsKey(key.name) || moved.contains(key.name)) missing.add(key);
                if (!text.contains(HEADER)) {
                    // Back up old templates before replacing their header. They predate per-world settings.
                    Files.copy(path, path.resolveSibling(path.getFileName() + ".old"),
                            StandardCopyOption.REPLACE_EXISTING);
                    var all = header();
                    var known = new java.util.HashSet<String>(RENAMED.keySet());
                    for (var key : keys()) {
                        entry(all, key, read.get(key.name));
                        known.add(key.name);
                    }
                    for (var e : new java.util.TreeMap<>(read).entrySet())
                        if (!known.contains(e.getKey()))
                            all.append(System.lineSeparator())
                                    .append("# Not a setting of this version; kept as it was.")
                                    .append(System.lineSeparator())
                                    .append(escape(e.getKey())).append('=').append(escape(e.getValue()))
                                    .append(System.lineSeparator());
                    var next = path.resolveSibling(path.getFileName() + ".new");
                    Files.writeString(next, all, StandardCharsets.UTF_8);
                    Files.move(next, path, StandardCopyOption.REPLACE_EXISTING);
                    LOG.info(
                            "{} now holds the settings new worlds start with; each world keeps its own copy (the old file is {}.old)",
                            path.toAbsolutePath(), path.getFileName());
                } else if (!missing.isEmpty()) {
                    var more = new StringBuilder(text.isEmpty() || text.endsWith("\n") ? "" : System.lineSeparator());
                    for (var key : missing)
                        entry(more, key, moved.contains(key.name) ? read.get(key.name) : null);
                    Files.writeString(path, more, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
                }
            } else {
                Files.createDirectories(path.toAbsolutePath().getParent());
                var all = header();
                for (var key : keys())
                    entry(all, key, null);
                Files.writeString(path, all, StandardCharsets.UTF_8);
                LOG.info("Wrote the default settings to {}", path.toAbsolutePath());
            }
        } catch (IOException | RuntimeException e) {
            warnOnce("io", "Could not read or write the Four Winds Roadworks settings; the defaults apply. " + e);
        }
        raw = Map.copyOf(read);
        var parsed = new ConcurrentHashMap<Key<?>, Object>();
        for (var key : keys())
            parsed.put(key, resolve(key));
        values = parsed;
    }

    // Migrate a template default only when both the value and the preceding generated comment match. Leave
    // existing worlds alone.
    private static final Map<String, String> OLD_DEFAULTS = Map.of("extraLinks", "0");

    static String newDefaults(String text, Map<String, String> read) {
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        var lines = new ArrayList<>(List.of(text.split("\r?\n", -1)));
        boolean changed = false;
        for (var e : OLD_DEFAULTS.entrySet()) {
            Key<?> key = null;
            for (var k : keys())
                if (k.name.equals(e.getKey())) key = k;
            if (key == null) continue;
            String now = String.valueOf(key.fallback), was = e.getValue();
            for (int i = 1; i < lines.size(); i++) {
                if (!lines.get(i).trim().equals(key.name + "=" + was)) continue;
                String comment = lines.get(i - 1);
                if (!comment.startsWith("#") || !comment.contains("Default " + was + ";")) continue;
                lines.set(i - 1, comment.replace("Default " + was + ";", "Default " + now + ";"));
                lines.set(i, key.name + "=" + now);
                read.put(key.name, now);
                changed = true;
                LOG.info("{} was at its old default {}; new worlds now start with the new default {}", key.name, was,
                        now);
            }
        }
        return changed ? String.join(nl, lines) : text;
    }

    // This prefix identifies templates created after per-world settings were introduced.
    private static final String HEADER = "# Four Winds Roadworks: the settings a new world starts with.";

    private static StringBuilder header() {
        String nl = System.lineSeparator();
        return new StringBuilder().append(HEADER).append(nl)
                .append("# For an existing world, use /fourwinds config or edit").append(nl)
                .append("# <world>/data/fourwindsroadworks/settings.properties while the world is closed.").append(nl)
                .append("# Invalid values are logged and fall back to their defaults.").append(nl);
    }

    public static Map<String, String> properties(String text) throws IOException {
        var properties = new Properties();
        try (Reader in = new StringReader(text)) {
            properties.load(in);
        }
        var out = new HashMap<String, String>();
        for (String name : properties.stringPropertyNames())
            out.put(name, properties.getProperty(name));
        return out;
    }

    static Set<String> migrate(Map<String, String> read) { return migrate(read, RENAMED); }

    static Set<String> migrate(Map<String, String> read, Map<String, String> renamed) {
        return SettingsLedger.rename(read, renamed);
    }

    private static Object resolve(Key<?> key) {
        Object v = read(key);
        return v != null ? v : key.fallback;
    }

    private static Object read(Key<?> key) {
        var known = raw;
        String text = System.getProperty("fourwinds.config." + key.name);
        if (text == null && known != null) text = known.get(key.name);
        if (text == null) return null;
        Object v = key.parse(text);
        if (v == null)
            warnOnce(key.name + "=" + text, "The setting " + key.name + "=" + text + " in " + FILE + " is not "
                    + (key.hint().isEmpty() ? "valid" : key.hint()) + "; using " + key.fallback + ".");
        return v;
    }

    // A system property takes precedence over the world's saved value, then the default.
    private static Object resolve(Key<?> key, WorldSettings world) {
        String text = System.getProperty("fourwinds.config." + key.name);
        if (text == null) text = world.text(key.name);
        if (text == null) return resolve(key);
        Object v = key.parse(text);
        if (v != null) return v;
        warnOnce("world " + key.name + "=" + text, "The setting " + key.name + "=" + text + " of this world is not "
                + (key.hint().isEmpty() ? "valid" : key.hint()) + "; using " + key.fallback + ".");
        return key.fallback;
    }

    /** Leave temporary system property overrides out of the copy saved with a new world. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static String template(Key key) {
        ensureLoaded();
        var known = raw;
        String text = known == null ? null : known.get(key.name);
        Object v = text == null ? null : key.parse(text);
        return key.format(v != null ? v : key.fallback);
    }

    private static List<Key<?>> keys() {
        synchronized (KEYS) {
            return List.copyOf(KEYS);
        }
    }

    public static List<Key<?>> all() { return keys(); }

    static Key<?> named(String name) {
        for (var key : keys())
            if (key.name.equals(name)) return key;
        String renamed = RENAMED.get(name);
        return renamed == null ? null : named(renamed);
    }

    static boolean live(Key<?> key) { return key.kind == Kind.NOW; }

    public enum Outcome {
        NOW,
        NEW_PLACES,
        PLANNED_AGAIN,
        STOPPED,
        TEMPLATE,
        FIXED,
        CONFIRM,
        UNCHANGED,
        INVALID,
        FAILED;

        boolean done() {
            return this == NOW || this == NEW_PLACES || this == PLANNED_AGAIN || this == STOPPED || this == TEMPLATE;
        }
    }

    /**
     * With no open world, write to the template.
     * In an explored world, only the master switch accepts confirmation.
     */
    @SuppressWarnings("rawtypes")
    static Outcome set(Key key, String text, boolean confirmed) {
        var world = WorldSettings.current();
        if (world != null) return world.set(key, text, confirmed);
        return setTemplate(key, text) ? Outcome.TEMPLATE : key.parse(text) == null ? Outcome.INVALID : Outcome.FAILED;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static synchronized boolean setTemplate(Key key, String text) {
        Object value = key.parse(text);
        if (value == null) return false;
        String formatted = key.format(value);
        try {
            var path = file();
            var lines = new ArrayList<String>(
                    Files.isRegularFile(path) ? Files.readAllLines(path, StandardCharsets.UTF_8) : List.of());
            if (!replaceLine(lines, key.name, key.name + "=" + escape(formatted)))
                lines.add(key.name + "=" + escape(formatted));
            Files.write(path, lines, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            warnOnce("set " + key.name, "Could not write " + key.name + " to the Four Winds Roadworks settings: " + e);
            return false;
        }
        var known = new HashMap<String, String>(raw == null ? Map.of() : raw);
        known.put(key.name, formatted);
        raw = Map.copyOf(known);
        values.put(key, value);
        return true;
    }

    static boolean replaceLine(List<String> lines, String name, String line) {
        boolean replaced = false;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).trim();
            if (l.startsWith(name + "=") || l.startsWith(name + " =") || l.startsWith(name + ":")) {
                lines.set(i, line);
                replaced = true;
            }
        }
        return replaced;
    }

    /** Double backslashes before saving so {@link Properties#load} reads the original value. */
    static String escape(String value) {
        var out = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c == '\\')
                out.append("\\\\");
            else if (c == '\n')
                out.append("\\n");
            else
                out.append(c);
        }
        return out.toString();
    }

    static String when(Kind kind) {
        return switch (kind) {
            case NOW -> "Takes effect at once.";
            case PLACES -> "Applies to unexplored sites.";
            case WORLD -> "Set the layout before exploring.";
        };
    }

    /**
     * Keep the default immediately above the value. The migration in {@link #newDefaults} uses that line to
     * recognise untouched defaults.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    static void entry(StringBuilder out, Key key, String value) {
        String nl = System.lineSeparator();
        out.append(nl);
        for (String line : wrap(key.comment, 100))
            out.append("# ").append(line).append(nl);
        out.append("# ").append(when(key.kind));
        if (!key.hint().isEmpty())
            out.append(" Default ").append(key.format(key.fallback)).append("; ").append(key.hint()).append('.');
        out.append(nl);
        out.append(key.name).append('=').append(escape(value != null ? value : key.format(key.fallback))).append(nl);
    }

    private static List<String> wrap(String text, int width) {
        var lines = new ArrayList<String>();
        var line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > width) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lines.add(line.toString());
        return lines;
    }

    public static void warnOnce(String what, String message) {
        if (WARNED.add(what)) LOG.warn(message);
    }

    static void info(String message) { LOG.info(message); }

    public static Path file() {
        ensureLoaded();
        return file;
    }

    public static Path path() {
        String forced = System.getProperty("fourwinds.configFile");
        if (forced != null && !forced.isBlank()) return Path.of(forced);
        return configFolder().resolve(FILE);
    }

    // Local to the game profile, never included in a world or a settings preset.
    public static Path previewCpuFile() { return configFolder().resolve("fourwindsroadworks").resolve("preview-cpu.txt"); }

    static Path presetFolder() { return configFolder().resolve("fourwindsroadworks").resolve("presets"); }

    public static Path planFolder() {
        String forced = System.getProperty("fourwinds.plans");
        if (forced != null && !forced.isBlank()) return Path.of(forced);
        return configFolder().resolve("fourwindsroadworks").resolve("plans");
    }

    public static Path gameFolder() {
        Path parent = configFolder().toAbsolutePath().getParent();
        return parent == null ? Path.of("").toAbsolutePath() : parent;
    }

    // A launcher can set a game directory different from the working directory.
    // Ask the loader for its config path first.
    private static Path configFolder() {
        var loader = RoadConfig.class.getClassLoader();
        try {
            Class<?> fabric = Class.forName("net.fabricmc.loader.api.FabricLoader", false, loader);
            Object instance = fabric.getMethod("getInstance").invoke(null);
            return (Path) fabric.getMethod("getConfigDir").invoke(instance);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        for (String name : new String[]{"net.neoforged.fml.loading.FMLPaths",
                "net.minecraftforge.fml.loading.FMLPaths"}) {
            try {
                Class<?> paths = Class.forName(name, false, loader);
                Object configDir = null;
                for (Object constant : paths.getEnumConstants())
                    if (((Enum<?>) constant).name().equals("CONFIGDIR")) configDir = constant;
                if (configDir == null) continue;
                Method get = paths.getMethod("get");
                return (Path) get.invoke(configDir);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        }
        return Path.of("config");
    }
}
