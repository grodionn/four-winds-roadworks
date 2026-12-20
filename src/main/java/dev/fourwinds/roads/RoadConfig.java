package dev.fourwinds.roads;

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
import org.slf4j.*; // on demand: 1.16.5 has its own Logger, see ports/README.md

/**
 * The settings. Each world keeps its own in {@code <world>/data/fourwindsroadworks/settings.properties}
 * ({@link WorldSettings}); {@code config/fourwindsroadworks.properties}, the same file on every loader, holds the
 * values a new world starts with. A world made before settings were kept in the world gets a copy of that file the
 * first time it loads, so its roads stay as they were. A missing file is written with every key, its default and a
 * comment; keys a newer version adds are appended. A value that cannot be read is logged once and its default used.
 * Nothing here ever stops the game.
 *
 * <p>Every key has a {@link Kind}, which says when a change in a world takes effect, and a {@link Tier}: the basic keys
 * are the ones any combination of whose values gives a sound world.
 *
 * <p>The config folder is the loader's own: {@code FabricLoader.getConfigDir()}, NeoForge's or Forge's
 * {@code FMLPaths.CONFIGDIR}, found by reflection so no loader is needed to compile; {@code config/} under the working
 * directory if none answers. {@code -Dfourwinds.configFile=<path>} reads another file, and
 * {@code -Dfourwinds.config.<key>=<value>} overrides one key in every world (for QA runs).
 *
 * <p>To add a key, declare it in your package's section below, so it is known before the file is first written:
 * <pre>{@code
 * static final Decimal ROAD_SPEED=decimal("roadSpeedBonus",NOW,BASIC,0.15,0,1,"Extra speed on paved road tiles, 0 turns it off.");
 * ...
 * double bonus=RoadConfig.ROAD_SPEED.get();
 * }</pre>
 * A key of the kind {@link Kind#PLACES} is read with {@link Key#at} and the box of the thing it decides. A key added
 * to a mod that already has worlds out there declares the value that gives the worlds made before it what they had
 * ({@link Key#withLegacy}), when its default would change them.
 */
final class RoadConfig {
    private static final Logger LOG=LoggerFactory.getLogger("Four Winds Roadworks");
    static final String FILE="fourwindsroadworks.properties";
    private static final List<Key<?>> KEYS=new ArrayList<>();
    private static final Set<String> WARNED=ConcurrentHashMap.newKeySet();
    private static volatile Map<String,String> raw;
    private static volatile ConcurrentHashMap<Key<?>,Object> values=new ConcurrentHashMap<>();
    private static volatile Path file;

    /**
     * Keys renamed in a later version, old name first. A file that has the old one and not the new one keeps its value
     * under the new name, so an update never loses a setting.
     */
    static final Map<String,String> RENAMED=Map.of();

    private RoadConfig() {}

    /** When a change made in a world takes effect. */
    enum Kind {
        /** At once: the key changes no block (the speed bonus, traders, maps for sale, the rammers). */
        NOW,
        /**
         * For the places not built yet: something on the land (an inn, a well, a light, the trees of an avenue) is
         * decided once for all of it, and keeps that decision once any of its land is explored ({@link SettingsLedger}).
         */
        PLACES,
        /**
         * When the world is made: the key shapes the road network, so changing it later would move the roads of the
         * land not yet explored away from the ones already built. Fixed once the world has explored land.
         */
        WORLD
    }

    /** Where a key is listed. Any combination of the basic keys' values gives a sound world. */
    enum Tier { BASIC, ADVANCED }

    static final Kind NOW=Kind.NOW, PLACES=Kind.PLACES, WORLD=Kind.WORLD;
    static final Tier BASIC=Tier.BASIC, ADVANCED=Tier.ADVANCED;

    // ---- the keys ---------------------------------------------------------------------------------------

    /** Master switch for the generated roads; see {@link RoadFeature}. */
    static final Flag ROADS=flag("roads",WORLD,BASIC,true,
            "Roads in the world: false builds no road, signpost or roadside stop, for a server that wants only the "
          + "rammers. In a world that has explored land, /fourwinds config asks to confirm: roads already built stay, "
          + "and the roads then end at the edge of the land explored so far. A single player world has the same "
          + "switch as the game rule generateFourWindsRoads (fourwindsroadworks:generate_four_winds_roads on "
          + "Minecraft 26.x), on the Game Rules screen when the world is created.").markStoppable();

    /** Master switch for every look added in 0.4. Off: roads, bridges and stops are built exactly as in 0.3.1. */
    static final Flag STYLES=flag("styles",WORLD,BASIC,true,
            "Road styles: the look of a road follows the country it crosses, the builders' habits of each area and how "
          + "busy it is (imperial highways, corduroy over swamps, winter roads, caravan tracks, forest rides, avenues "
          + "before villages, roadside inns...). false builds every road exactly as Four Winds Roadworks 0.3.1 did, "
          + "so a world started with 0.3 keeps its look.");

    static final Flag ROADS_AND_ROOFS=flag("roadsAndRoofs",WORLD,ADVANCED,false,
            "With road styles in a TerraFirmaCraft world, use Roads and Roofs TFC for flat gravel and stone paving. "
          + "Uses local TFC stone when a matching block is missing. Leave the addon installed in worlds using its blocks.");
    static final Flag VERGE_DETAILS=flag("vergeDetails",PLACES,ADVANCED,false,
            "With styles outside TFC, add moss, leaves and low plants along the verge, and use lighter timber on framed shelters.");

    // ---- roadside: add keys below ----

    static final Flag VILLAGE_GATES=flag("villageGates",PLACES,BASIC,true,
            "Build timber gates at village entrances. Lamps, avenues and direction signs have their own settings.");
    static final Flag ROAD_SIGNPOSTS=flag("roadSignposts",PLACES,BASIC,true,
            "Generate direction signs at road junctions and village exits. Does not affect player-made signposts.");
    static final Flag AVENUES=flag("avenues",PLACES,BASIC,true,
            "Trees planted along both sides of the last stretch of road before a village, and lamps on posts by its gate.");
    static final Flag VERGE_PLANTS=flag("vergePlants",PLACES,BASIC,true,
            "Patches of flowers, ferns, grasses and dead bushes fitting the country on the verges of country roads.");

    static final Flag ROAD_LIGHTS=flag("roadLights",PLACES,BASIC,true,
            "Lanterns along the roads, hung from an arm on a post: a wooden post on a lane, a post of the local stone on a "
          + "trunk road, dressed stone in pairs on an imperial highway. They stand at crossroads, at the ends of bridges "
          + "and now and then on a lonely stretch; some roads and about a third of the areas have none. Only in chunks "
          + "generated from then on. Not in TerraFirmaCraft worlds.");
    static final Decimal ROAD_LIGHT_DENSITY=decimal("roadLightDensity",PLACES,BASIC,1.0,0,2,
            "How many road lights: 1 is the default, 0.5 about half as many, 2 a light at almost every spot. 0 leaves "
          + "only the ones at crossroads and bridges out too.");
    static final Flag LIGHTS_ON_TRACKS=flag("roadLightsOnTracks",PLACES,ADVANCED,false,"A torch on a post at the ends of the bridges of tracks.");
    static final Flag LIGHTS_ON_LANES=flag("roadLightsOnLanes",PLACES,ADVANCED,true,"Lights along lanes, the middle grade of road.");
    static final Flag LIGHTS_ON_HIGHWAYS=flag("roadLightsOnHighways",PLACES,ADVANCED,true,"Lights along trunk roads and imperial highways.");
    static final Flag LIGHTS_AT_BRIDGES=flag("roadLightsAtBridges",PLACES,ADVANCED,true,"A light at the ends of some bridges and viaducts.");
    static final Flag LIGHTS_AT_CROSSROADS=flag("roadLightsAtCrossroads",PLACES,ADVANCED,true,"A light where a road comes up to a crossroads or a trunk road.");

    // ---- stops and sites: add keys below ----
    static final Flag INNS=flag("roadsideInns",PLACES,BASIC,true,
            "Roadside inns halfway along long roads between villages and crossroads: a small timber house with a stable "
          + "and a well. In the desert a caravan camp with a sandstone well stands there instead.");
    static final Flag CROSSROADS_WELLS=flag("crossroadsWells",PLACES,BASIC,true,"A well and a stone trough beside about one crossroads in three.");
    static final Flag NOTICE_BOARDS=flag("noticeBoards",PLACES,BASIC,true,"A notice board at most crossroads where three or more roads meet.");
    static final Flag SHRINES=flag("waysideShrines",PLACES,BASIC,true,"A small stone shrine with a candle on some long, lonely roads.");
    static final Flag PASS_CAIRNS=flag("passCairns",PLACES,BASIC,true,"A cairn and a bench where a road tops a mountain pass.");
    static final Flag CARAVAN_CAMPS=flag("caravanCamps",PLACES,BASIC,true,
            "In deserts and savannas a roadside shelter is a caravan camp: an awning, barrels and a campfire.");
    static final Flag OUTPOST_WARNINGS=flag("outpostWarnings",PLACES,BASIC,true,"A warning sign on the road to a pillager outpost.");

    // ---- bridges: add keys below ----
    static final Flag NEW_BUILDINGS=flag("newBuildings",WORLD,ADVANCED,true,
            "Use timber frames and wider roofs on covered bridges, rebuild roadside buildings and add details to "
          + "stone bridges, trestles and fords. Turn off to keep the 0.6.1 designs.").withLegacy(false);

    // ---- signs: add keys below ----

    // ---- routing: add keys below ----

    static final Flag SWITCHBACKS=flag("switchbacks",WORLD,BASIC,true,
            "Mountain roads: a village or landmark that no road could reach because the only way up is too steep gets a "
          + "narrow road that winds or zigzags up the slope. Other roads are not changed.");
    static final Flag ONWARD_ROADS=flag("onwardRoads",WORLD,BASIC,true,
            "Fewer dead ends: a road that would stop at a crossroads with no other road, and a village or landmark no "
          + "road reached, gets an added road on to the nearest place or road it can reach. Other roads are not changed.");
    static final Flag MERGE_ROADS=flag("mergeRoads",WORLD,ADVANCED,true,
            "Let roads into the same village or crossroads share a stretch and fork on dry land. "
          + "Existing worlds keep the layout they started with.").withLegacy(false);
    static final Decimal FORGOTTEN_ROADS=decimal("forgottenRoads",WORLD,BASIC,0.35,0,1,
            "The share of ruins (trail ruins, ruined portals above ground) that an old overgrown road leads to from the "
          + "nearest village or crossroads. 0 turns forgotten roads off.");
    static final Flag MOD_PLACES=flag("modPlaces",WORLD,BASIC,true,
            "Roads to the villages, taverns, temples, witch huts, outposts and ruins of other structure mods (Dungeons "
          + "and Taverns, YUNG's, Repurposed Structures, Towns and Towers, CTOV, Explorify, Structory and more), "
          + "listed in the fourwindsroadworks:mods/ structure tags. A temple or witch hut that a YUNG's mod switches off "
          + "gets no road, and no road leads to a structure on the sea bed or deep underground. false plans the "
          + "same roads as 0.4.0, so a world started with 0.4.0 and structure mods keeps its roads.");

    // ---- network: add keys below ----

    /** Read through {@link SettingsPresets#density}, the five steps of network density the basic settings show. */
    static final Whole CROSSROADS_SHARE=whole("crossroadsShare",WORLD,ADVANCED,100,0,100,
            "Percent of the squares of open country (640 blocks across) that get a crossroads of their own where no "
          + "village is close by. Fewer crossroads: fewer roads across empty land, and villages joined to each other "
          + "directly. The crossroads by the world spawn always stays.");
    static final Whole EXTRA_LINKS=whole("extraLinks",WORLD,ADVANCED,65,0,100,
            "More roads between neighbours: 0 joins two villages or crossroads only when no third one lies nearer to "
          + "both of them, 100 also when a third one lies off to one side of the way between them. More roads take "
          + "longer to plan.").withLegacy(0);
    static final Whole IMPERIAL_SHARE=whole("imperialShare",WORLD,ADVANCED,22,0,60,
            "Percent of the rows and of the columns of the crossroads grid whose trunk roads are imperial highways: "
          + "wide, paved with dressed stone, lit in pairs.");
    static final Flag PLACES_WHITELIST=flag("placesWhitelist",WORLD,BASIC,false,
            "Only connect structures selected in placesAllowed. An empty whitelist leaves crossroads but no structure "
          + "destinations. The normal exclusion list (placesOff) is kept for when whitelist mode is off.");
    static final Text PLACES_ALLOWED=text("placesAllowed",WORLD,BASIC,"",null,
            "When placesWhitelist=true, select destinations by structure id, #structure_tag or mod id, separated by "
          + "commas. Example: #minecraft:village,minecraft:igloo. Use placesExtra to register additional destinations.");
    static final Text PLACES_OFF=text("placesOff",WORLD,BASIC,"",null,
            "Structures no road leads to, separated by commas: a structure (minecraft:igloo), every structure of a "
          + "mod (yungsbetterdungeons) or a structure tag (#minecraft:village). Empty: every place in the "
          + "fourwindsroadworks: structure tags gets its road.");
    static final Text PLACES_EXTRA=text("placesExtra",WORLD,BASIC,"",null,
            "More places roads lead to, separated by commas, each a structure or a #tag: village=<id> joins it to the "
          + "network like a village, landmark=<id> (or the id alone) gets a track from the nearest village or "
          + "crossroads like a temple. A structure of a mod that is no longer installed is left out, with one line "
          + "in the log.");

    // ---- the preview of a new world: add keys below ----

    /** The map a new world waits on before its first chunk; see {@link WorldPreview}. */
    static final Flag PREVIEW_NEW_WORLDS=flag("previewNewWorlds",NOW,BASIC,true,
            "A map of the roads of a new single player world before any of its land is made. The world waits on that "
          + "map, where the settings can still be changed and roads added or taken out, until Create World. false "
          + "makes new worlds at once, as before.");
    static final Flag PREVIEW_ON_SERVER=flag("previewOnServer",NOW,ADVANCED,false,
            "On the first start of a dedicated server's world: draws the map of its roads to fourwinds-preview.png in "
          + "the world folder and waits for /fourwinds preview create in the server console, where the settings can "
          + "still be changed. false starts the server at once, as before.");

    // ---- gameplay: add keys below ----

    /** Extra speed on the roads, as a share of the speed off them; see {@link RoadPace}. */
    static final Decimal ROAD_SPEED=decimal("roadSpeedBonus",NOW,BASIC,0.15,0,1,
            "Walking on the road, or riding a horse, donkey, mule, camel, pig or strider along it, is this much faster: "
          + "0.15 is 15 % faster, a little less than a Speed I potion. It holds on the tiles this mod laid, from its "
          + "first version that keeps them (0.4.0): an older road, a village street or a path a player made gives "
          + "none. The server decides, so it also works for players without the mod. 0 turns it off.");

    /** The advancements for travelling along the roads; see {@link RoadPace}. */
    static final Flag ROAD_ADVANCEMENTS=flag("roadAdvancements",NOW,BASIC,true,
            "Advancements for the distance walked or ridden along the roads (100, 2,000 and 10,000 blocks), in the "
          + "Adventure tab. They count only the roads this mod built from 0.4.0 on. false stops awarding them.");

    static final Flag ROAD_TRADERS=flag("roadTraders",NOW,BASIC,true,
            "A wandering trader comes along the roads more often: a player who spends the day near a road this mod "
          + "laid now and then meets an extra trader with his llamas on the road. The game's own traders still come. "
          + "Follows the game rule for wandering traders.");
    static final Decimal ROAD_TRADER_BOOST=decimal("roadTraderBoost",NOW,ADVANCED,2.0,1,5,
            "How often traders come along the roads, compared with the game's own: 2 is about twice as often for a "
          + "player near a road, 1 no extra traders at all.");

    static final Flag ROAD_MAPS=flag("roadMaps",NOW,BASIC,true,
            "Road maps for sale: a finished, locked vanilla map of the roads around the seller, drawn from the plan of "
          + "the network, explored or not: trunk roads as thick lines, lanes thin, tracks dotted, crossroads as dots, "
          + "villages as small houses and water hatched. It loads no chunk.");
    static final Whole ROAD_MAP_SCALE=whole("roadMapScale",NOW,ADVANCED,3,1,4,
            "The scale of a road map, as the game's maps: 1 covers 256 blocks across, 2 covers 512, 3 covers 1,024, "
          + "4 covers 2,048. A bigger map takes longer to draw the first time.");
    static final Whole ROAD_MAP_PRICE=whole("roadMapPrice",NOW,ADVANCED,8,1,64,"Emeralds a road map costs.");
    static final Flag ROAD_MAP_FROM_TRADER=flag("roadMapFromTrader",NOW,ADVANCED,true,"The wandering trader sells a road map.");
    static final Flag ROAD_MAP_FROM_CARTOGRAPHER=flag("roadMapFromCartographer",NOW,ADVANCED,true,"Cartographers sell a road map.");
    static final Whole ROAD_MAP_CARTOGRAPHER_LEVEL=whole("roadMapCartographerLevel",NOW,ADVANCED,2,1,5,
            "The level a cartographer must reach to sell a road map: 1 novice, 2 apprentice, 3 journeyman, 4 expert, 5 master.");

    static final Flag PLAYER_SIGNPOSTS=flag("playerSignposts",NOW,BASIC,true,
            "Signposts players set up: crafted from a sign and a stick, named on an anvil (a number at the end of the "
          + "name is the distance), aimed at a block by using one on it while sneaking, turned with a right click. "
          + "false: the item does nothing, and the signposts already up stand as they are and no longer turn.");

    static final Flag LOCATE_FOR_EVERYONE=flag("locateForEveryone",NOW,ADVANCED,false,
            "/fourwinds locate road, crossroads or village finds the nearest one on the planned network, explored or "
          + "not. false: operators only, as the game's own /locate; true: every player may use it.");

    /** True when the new road styles are built. Every look added in 0.4 checks this first. */
    static boolean styles() { return STYLES.get(); }

    // ---- key types --------------------------------------------------------------------------------------

    /** One setting: its name in the file, its default and the comment written above it. */
    abstract static class Key<T> {
        final String name,comment;
        final T fallback;
        final Kind kind;
        final Tier tier;
        private T legacy;
        private boolean stoppable;
        // The values parsed from the texts a key of the kind PLACES has had, so a box costs no parsing.
        private final Map<String,Object> parsed=new ConcurrentHashMap<>();

        Key(String name,Kind kind,Tier tier,T fallback,String comment) {
            this.name=name;
            this.kind=java.util.Objects.requireNonNull(kind,name);
            this.tier=java.util.Objects.requireNonNull(tier,name);
            this.fallback=java.util.Objects.requireNonNull(fallback,name);
            this.legacy=fallback;
            this.comment=comment;
            synchronized (KEYS) {
                for (var key:KEYS) if (key.name.equals(name)) throw new IllegalStateException("Two config keys named "+name);
                KEYS.add(this);
            }
        }

        /**
         * The value of the open world, or of the settings file when no world is open, or the default. Cheap: the value
         * is parsed once per load. A key of the kind {@link Kind#PLACES} gives its newest value here; use {@link #at}
         * for the value of one thing on the land.
         */
        @SuppressWarnings("unchecked")
        T get() {
            var world=WorldSettings.current();
            if (world!=null) return (T)world.values.computeIfAbsent(this,k->RoadConfig.resolve(k,world));
            ensureLoaded();
            return (T)values.computeIfAbsent(this,RoadConfig::resolve);
        }

        /**
         * The value for something on the land that covers this box of blocks. For a key of the kind
         * {@link Kind#PLACES}, the value it was built with if any of its land is explored, otherwise the newest; the
         * same as {@link #get} for every other key.
         */
        @SuppressWarnings("unchecked")
        T at(int minX,int minZ,int maxX,int maxZ) {
            var world=WorldSettings.current();
            if (kind!=Kind.PLACES || world==null || System.getProperty("fourwinds.config."+name)!=null) return get();
            String text=world.textAt(name,minX,minZ,maxX,maxZ);
            if (text==null) return get();
            Object v=parsed.computeIfAbsent(text,t->{ Object p=parse(t); return p==null?fallback:p; });
            return (T)v;
        }

        /** The value for something on the land within {@code reach} blocks of a point. */
        T near(int x,int z,int reach) { return at(x-reach,z-reach,x+reach,z+reach); }

        /**
         * True when the box matters: a key of the kind {@link Kind#PLACES} that has had more than one value in the
         * open world. Otherwise {@link #at} gives {@link #get} for any box, and a caller may skip working one out.
         */
        boolean varies() {
            var world=WorldSettings.current();
            return kind==Kind.PLACES && world!=null && world.ledger.history(name).size()>1
                    && System.getProperty("fourwinds.config."+name)==null;
        }

        /** The value that gives a world made before this key existed what it had. The default unless declared. */
        T legacy() { return legacy; }

        /** Declares the value that keeps the worlds made before this key as they were, when it is not the default. */
        @SuppressWarnings("unchecked")
        <K extends Key<T>> K withLegacy(T value) { legacy=java.util.Objects.requireNonNull(value,name); return (K)this; }

        /**
         * True for the one key of the kind {@link Kind#WORLD} that may still be switched off in an explored world, on
         * purpose: the master switch of the roads.
         */
        boolean stoppable() { return stoppable; }

        @SuppressWarnings("unchecked")
        <K extends Key<T>> K markStoppable() { stoppable=true; return (K)this; }

        /** The value parsed from text, or null when it cannot be read. */
        abstract T parse(String text);
        String hint() { return ""; }
        String format(T value) { return String.valueOf(value); }
        /** The values a player picks from, when there is a short list of them. */
        List<String> choices() { return List.of(); }
        /** The text of a value as the file holds it, or null when the text is not a valid value. */
        String canonical(String text) { T v=text==null?null:parse(text); return v==null?null:format(v); }
    }

    static final class Flag extends Key<Boolean> {
        Flag(String name,Kind kind,Tier tier,boolean fallback,String comment) { super(name,kind,tier,fallback,comment); }
        @Override Boolean parse(String text) {
            String t=text.trim().toLowerCase(Locale.ROOT);
            return switch (t) { case "true", "yes", "on", "1" -> true; case "false", "no", "off", "0" -> false; default -> null; };
        }
        @Override String hint() { return "true or false"; }
    }

    static final class Whole extends Key<Integer> {
        final int min,max;
        Whole(String name,Kind kind,Tier tier,int fallback,int min,int max,String comment) {
            super(name,kind,tier,fallback,comment);
            this.min=min;
            this.max=max;
        }
        @Override Integer parse(String text) {
            try { int v=Integer.parseInt(text.trim()); return v<min || v>max?null:v; }
            catch (NumberFormatException e) { return null; }
        }
        @Override String hint() { return "a whole number from "+min+" to "+max; }
    }

    static final class Decimal extends Key<Double> {
        final double min,max;
        Decimal(String name,Kind kind,Tier tier,double fallback,double min,double max,String comment) {
            super(name,kind,tier,fallback,comment);
            this.min=min;
            this.max=max;
        }
        @Override Double parse(String text) {
            try {
                double v=Double.parseDouble(text.trim());
                return Double.isNaN(v) || v<min || v>max?null:v;
            } catch (NumberFormatException e) { return null; }
        }
        @Override String hint() { return "a number from "+min+" to "+max; }
    }

    static final class Text extends Key<String> {
        private final Set<String> allowed;
        Text(String name,Kind kind,Tier tier,String fallback,Set<String> allowed,String comment) {
            super(name,kind,tier,fallback,comment);
            this.allowed=allowed;
        }
        @Override String parse(String text) {
            String t=text.trim();
            return allowed==null || allowed.contains(t)?t:null;
        }
        @Override String hint() { return allowed==null?"":"one of "+String.join(", ",allowed.stream().sorted().toList()); }
        @Override List<String> choices() { return allowed==null?List.of():allowed.stream().sorted().toList(); }
    }

    static Flag flag(String name,Kind kind,Tier tier,boolean fallback,String comment) { return new Flag(name,kind,tier,fallback,comment); }
    static Whole whole(String name,Kind kind,Tier tier,int fallback,int min,int max,String comment) {
        return new Whole(name,kind,tier,fallback,min,max,comment);
    }
    static Decimal decimal(String name,Kind kind,Tier tier,double fallback,double min,double max,String comment) {
        return new Decimal(name,kind,tier,fallback,min,max,comment);
    }
    /** A text value; {@code allowed} null accepts any text. */
    static Text text(String name,Kind kind,Tier tier,String fallback,Set<String> allowed,String comment) {
        return new Text(name,kind,tier,fallback,allowed,comment);
    }

    // A key declared without a kind shapes the roads until it says otherwise: fixed once a world has explored land,
    // so a key added in a hurry can never break a world. Listed with the advanced keys.
    static Flag flag(String name,boolean fallback,String comment) { return flag(name,WORLD,ADVANCED,fallback,comment); }
    static Whole whole(String name,int fallback,int min,int max,String comment) { return whole(name,WORLD,ADVANCED,fallback,min,max,comment); }
    static Decimal decimal(String name,double fallback,double min,double max,String comment) {
        return decimal(name,WORLD,ADVANCED,fallback,min,max,comment);
    }
    static Text text(String name,String fallback,Set<String> allowed,String comment) { return text(name,WORLD,ADVANCED,fallback,allowed,comment); }

    // ---- loading ----------------------------------------------------------------------------------------

    private static void ensureLoaded() {
        if (raw==null) synchronized (RoadConfig.class) { if (raw==null) load(); }
    }

    /**
     * Reads the file of the values new worlds start with again, writing it or the keys it lacks first. Called when a
     * world opens ({@link WorldSettings#open}).
     */
    static synchronized void load() {
        Map<String,String> read=new HashMap<>();
        try {
            var path=path();
            file=path;
            if (Files.isRegularFile(path)) {
                String text=Files.readString(path,StandardCharsets.UTF_8);
                read.putAll(properties(text));
                var moved=migrate(read);
                String updated=newDefaults(text,read);
                if (!updated.equals(text)) {
                    Files.writeString(path,updated,StandardCharsets.UTF_8);
                    text=updated;
                }
                var missing=new ArrayList<Key<?>>();
                for (var key:keys()) if (!read.containsKey(key.name) || moved.contains(key.name)) missing.add(key);
                if (!text.contains(HEADER)) {
                    // A file from before worlds kept their own settings: its old header says a change applies to the
                    // next world loaded, which is no longer so. Written again with every value kept, the old one
                    // copied beside it.
                    Files.copy(path,path.resolveSibling(path.getFileName()+".old"),StandardCopyOption.REPLACE_EXISTING);
                    var all=header();
                    var known=new java.util.HashSet<String>(RENAMED.keySet());
                    for (var key:keys()) { entry(all,key,read.get(key.name)); known.add(key.name); }
                    for (var e:new java.util.TreeMap<>(read).entrySet()) if (!known.contains(e.getKey()))
                        all.append(System.lineSeparator()).append("# Not a setting of this version; kept as it was.").append(System.lineSeparator())
                                .append(escape(e.getKey())).append('=').append(escape(e.getValue())).append(System.lineSeparator());
                    var next=path.resolveSibling(path.getFileName()+".new");
                    Files.writeString(next,all,StandardCharsets.UTF_8);
                    Files.move(next,path,StandardCopyOption.REPLACE_EXISTING);
                    LOG.info("{} now holds the settings new worlds start with; each world keeps its own copy (the old file is {}.old)",
                            path.toAbsolutePath(),path.getFileName());
                } else if (!missing.isEmpty()) {
                    var more=new StringBuilder(text.isEmpty() || text.endsWith("\n")?"":System.lineSeparator());
                    for (var key:missing) entry(more,key,moved.contains(key.name)?read.get(key.name):null);
                    Files.writeString(path,more,StandardCharsets.UTF_8,StandardOpenOption.APPEND);
                }
            } else {
                Files.createDirectories(path.toAbsolutePath().getParent());
                var all=header();
                for (var key:keys()) entry(all,key,null);
                Files.writeString(path,all,StandardCharsets.UTF_8);
                LOG.info("Wrote the default settings to {}",path.toAbsolutePath());
            }
        } catch (IOException | RuntimeException e) {
            warnOnce("io","Could not read or write the Four Winds Roadworks settings; the defaults apply. "+e);
        }
        raw=Map.copyOf(read);
        var parsed=new ConcurrentHashMap<Key<?>,Object>();
        for (var key:keys()) parsed.put(key,resolve(key));
        values=parsed;
    }

    // Keys whose default changed, with the old default: a file still holding the old default under the comment that
    // named it as the default was never changed by hand, and moves to the new default. A world keeps its own copy,
    // so the change reaches only worlds made after it.
    private static final Map<String,String> OLD_DEFAULTS=Map.of("extraLinks","0");

    static String newDefaults(String text,Map<String,String> read) {
        String nl=text.contains("\r\n")?"\r\n":"\n";
        var lines=new ArrayList<>(List.of(text.split("\r?\n",-1)));
        boolean changed=false;
        for (var e:OLD_DEFAULTS.entrySet()) {
            Key<?> key=null;
            for (var k:keys()) if (k.name.equals(e.getKey())) key=k;
            if (key==null) continue;
            String now=String.valueOf(key.fallback),was=e.getValue();
            for (int i=1;i<lines.size();i++) {
                if (!lines.get(i).trim().equals(key.name+"="+was)) continue;
                String comment=lines.get(i-1);
                if (!comment.startsWith("#") || !comment.contains("Default "+was+";")) continue;
                lines.set(i-1,comment.replace("Default "+was+";","Default "+now+";"));
                lines.set(i,key.name+"="+now);
                read.put(key.name,now);
                changed=true;
                LOG.info("{} was at its old default {}; new worlds now start with the new default {}",key.name,was,now);
            }
        }
        return changed?String.join(nl,lines):text;
    }

    // The first words of the template's header; a file without them is from before worlds kept their own settings.
    private static final String HEADER="# Four Winds Roadworks: the settings a new world starts with.";

    private static StringBuilder header() {
        String nl=System.lineSeparator();
        return new StringBuilder().append(HEADER).append(" Each world keeps its own copy in").append(nl)
                .append("# <world>/data/fourwindsroadworks/settings.properties; change that file, or use /fourwinds config,").append(nl)
                .append("# for a world that exists. A value that cannot be read is logged and its default used.").append(nl);
    }

    /** The keys and values of a properties file. */
    static Map<String,String> properties(String text) throws IOException {
        var properties=new Properties();
        try (Reader in=new StringReader(text)) { properties.load(in); }
        var out=new HashMap<String,String>();
        for (String name:properties.stringPropertyNames()) out.put(name,properties.getProperty(name));
        return out;
    }

    /** Moves the values of renamed keys to their new names ({@link #RENAMED}); returns the new names that were filled. */
    static Set<String> migrate(Map<String,String> read) { return migrate(read,RENAMED); }

    static Set<String> migrate(Map<String,String> read,Map<String,String> renamed) { return SettingsLedger.rename(read,renamed); }

    private static Object resolve(Key<?> key) {
        Object v=read(key);
        return v!=null?v:key.fallback;
    }

    // The value of one key from the file as last read, with -Dfourwinds.config.<key> taking precedence.
    private static Object read(Key<?> key) {
        var known=raw;
        String text=System.getProperty("fourwinds.config."+key.name);
        if (text==null && known!=null) text=known.get(key.name);
        if (text==null) return null;
        Object v=key.parse(text);
        if (v==null) warnOnce(key.name+"="+text,"The setting "+key.name+"="+text+" in "+FILE+" is not "
                +(key.hint().isEmpty()?"valid":key.hint())+"; using "+key.fallback+".");
        return v;
    }

    // The value of one key in a world: -Dfourwinds.config.<key> first, then the world's file, then the default.
    private static Object resolve(Key<?> key,WorldSettings world) {
        String text=System.getProperty("fourwinds.config."+key.name);
        if (text==null) text=world.text(key.name);
        if (text==null) return resolve(key);
        Object v=key.parse(text);
        if (v!=null) return v;
        warnOnce("world "+key.name+"="+text,"The setting "+key.name+"="+text+" of this world is not "
                +(key.hint().isEmpty()?"valid":key.hint())+"; using "+key.fallback+".");
        return key.fallback;
    }

    /**
     * The text a new world copies for a key: the value in the file of new worlds' settings when it can be read,
     * otherwise the default. The -D override of a QA run is not copied: it applies on top of every world.
     */
    @SuppressWarnings({"unchecked","rawtypes"})
    static String template(Key key) {
        ensureLoaded();
        var known=raw;
        String text=known==null?null:known.get(key.name);
        Object v=text==null?null:key.parse(text);
        return key.format(v!=null?v:key.fallback);
    }

    private static List<Key<?>> keys() { synchronized (KEYS) { return List.copyOf(KEYS); } }

    /** Every key, in the order declared. */
    static List<Key<?>> all() { return keys(); }

    /** The key with this name in the file, or null. */
    static Key<?> named(String name) {
        for (var key:keys()) if (key.name.equals(name)) return key;
        String renamed=RENAMED.get(name);
        return renamed==null?null:named(renamed);
    }

    /** Keys whose change takes effect at once: the gameplay and the rammers. */
    static boolean live(Key<?> key) { return key.kind==Kind.NOW; }

    /** What came of setting a key. */
    enum Outcome {
        /** Taken at once. */
        NOW,
        /** Taken for the places of the land not explored yet. */
        NEW_PLACES,
        /** Taken by a world that has explored no land yet: its roads are planned again with it. */
        PLANNED_AGAIN,
        /** Taken by an explored world because it was confirmed: the master switch of the roads. */
        STOPPED,
        /** Written to the file new worlds start with; no world is open. */
        TEMPLATE,
        /** The key shapes the network and the world has explored land, so it is fixed. */
        FIXED,
        /** The world has explored land and the key may only change when confirmed. */
        CONFIRM,
        /** The same value it has already. */
        UNCHANGED,
        /** Not a valid value. */
        INVALID,
        /** The file could not be written. */
        FAILED;

        boolean done() { return this==NOW || this==NEW_PLACES || this==PLANNED_AGAIN || this==STOPPED || this==TEMPLATE; }
    }

    /**
     * Sets one key: in the open world when there is one, following its {@link Kind}, otherwise in the file new worlds
     * start with. {@code confirmed} lets the master switch of the roads change in an explored world.
     */
    @SuppressWarnings("rawtypes")
    static Outcome set(Key key,String text,boolean confirmed) {
        var world=WorldSettings.current();
        if (world!=null) return world.set(key,text,confirmed);
        return setTemplate(key,text)?Outcome.TEMPLATE:key.parse(text)==null?Outcome.INVALID:Outcome.FAILED;
    }

    /**
     * Writes one key to the file new worlds start with, in place of its line. Returns false when the text is not a
     * valid value or the file cannot be written. With no world open, a key of the kind {@link Kind#NOW} takes effect.
     */
    @SuppressWarnings({"unchecked","rawtypes"})
    static synchronized boolean setTemplate(Key key,String text) {
        Object value=key.parse(text);
        if (value==null) return false;
        String formatted=key.format(value);
        try {
            var path=file();
            var lines=new ArrayList<String>(Files.isRegularFile(path)?Files.readAllLines(path,StandardCharsets.UTF_8):List.of());
            if (!replaceLine(lines,key.name,key.name+"="+escape(formatted))) lines.add(key.name+"="+escape(formatted));
            Files.write(path,lines,StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            warnOnce("set "+key.name,"Could not write "+key.name+" to the Four Winds Roadworks settings: "+e);
            return false;
        }
        var known=new HashMap<String,String>(raw==null?Map.of():raw);
        known.put(key.name,formatted);
        raw=Map.copyOf(known);
        values.put(key,value);
        return true;
    }

    /** Replaces the line of a key in the lines of a properties file; false when it has none. */
    static boolean replaceLine(List<String> lines,String name,String line) {
        boolean replaced=false;
        for (int i=0;i<lines.size();i++) {
            String l=lines.get(i).trim();
            if (l.startsWith(name+"=") || l.startsWith(name+" =") || l.startsWith(name+":")) { lines.set(i,line); replaced=true; }
        }
        return replaced;
    }

    /** A value as a properties file holds it: backslashes doubled, as {@link Properties#load} reads them back. */
    static String escape(String value) {
        var out=new StringBuilder();
        for (int i=0;i<value.length();i++) {
            char c=value.charAt(i);
            if (c=='\\') out.append("\\\\");
            else if (c=='\n') out.append("\\n");
            else out.append(c);
        }
        return out.toString();
    }

    /** When a change of a key takes effect, as the files say it. */
    static String when(Kind kind) {
        return switch (kind) {
            case NOW -> "Takes effect at once.";
            case PLACES -> "In a world, a change applies to the places on land not explored yet.";
            case WORLD -> "Shapes the road network: in a world it is fixed once land is explored.";
        };
    }

    /** One key with its comment, as the settings files hold it; {@code value} null writes the default. */
    @SuppressWarnings({"unchecked","rawtypes"})
    static void entry(StringBuilder out,Key key,String value) {
        String nl=System.lineSeparator();
        out.append(nl);
        for (String line:wrap(key.comment,100)) out.append("# ").append(line).append(nl);
        out.append("# ").append(when(key.kind));
        if (!key.hint().isEmpty()) out.append(" Default ").append(key.format(key.fallback)).append("; ").append(key.hint()).append('.');
        out.append(nl);
        out.append(key.name).append('=').append(escape(value!=null?value:key.format(key.fallback))).append(nl);
    }

    private static List<String> wrap(String text,int width) {
        var lines=new ArrayList<String>();
        var line=new StringBuilder();
        for (String word:text.split(" ")) {
            if (line.length()>0 && line.length()+1+word.length()>width) { lines.add(line.toString()); line.setLength(0); }
            if (line.length()>0) line.append(' ');
            line.append(word);
        }
        if (line.length()>0) lines.add(line.toString());
        return lines;
    }

    /** Logs a warning the first time only. */
    static void warnOnce(String what,String message) {
        if (WARNED.add(what)) LOG.warn(message);
    }

    /** Logs a change of the settings, with who made it, to the server's log. */
    static void info(String message) { LOG.info(message); }

    /** The file the settings are read from. */
    static Path file() {
        ensureLoaded();
        return file;
    }

    private static Path path() {
        String forced=System.getProperty("fourwinds.configFile");
        if (forced!=null && !forced.isBlank()) return Path.of(forced);
        return configFolder().resolve(FILE);
    }

    // Local to the game profile, never included in a world or a settings preset.
    static Path previewCpuFile() { return configFolder().resolve("fourwindsroadworks").resolve("preview-cpu.txt"); }

    /** {@code config/fourwindsroadworks/presets}: the presets players save, and that a modpack can ship. */
    static Path presetFolder() { return configFolder().resolve("fourwindsroadworks").resolve("presets"); }

    /** {@code config/fourwindsroadworks/plans}: road plans exported from the preview, for a server to make its new world with. */
    static Path planFolder() {
        String forced=System.getProperty("fourwinds.plans");
        if (forced!=null && !forced.isBlank()) return Path.of(forced);
        return configFolder().resolve("fourwindsroadworks").resolve("plans");
    }

    /** The game folder the loader was started with: the parent of its config folder. For the rammers' log. */
    static Path gameFolder() {
        Path parent=configFolder().toAbsolutePath().getParent();
        return parent==null?Path.of("").toAbsolutePath():parent;
    }

    // The loader's config folder. Each loader keeps it under the game directory it was started with, which on a
    // client launched by a launcher need not be the working directory.
    private static Path configFolder() {
        var loader=RoadConfig.class.getClassLoader();
        try {
            Class<?> fabric=Class.forName("net.fabricmc.loader.api.FabricLoader",false,loader);
            Object instance=fabric.getMethod("getInstance").invoke(null);
            return (Path)fabric.getMethod("getConfigDir").invoke(instance);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        for (String name:new String[]{"net.neoforged.fml.loading.FMLPaths","net.minecraftforge.fml.loading.FMLPaths"}) {
            try {
                Class<?> paths=Class.forName(name,false,loader);
                Object configDir=null;
                for (Object constant:paths.getEnumConstants()) if (((Enum<?>)constant).name().equals("CONFIGDIR")) configDir=constant;
                if (configDir==null) continue;
                Method get=paths.getMethod("get");
                return (Path)get.invoke(configDir);
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        }
        return Path.of("config");
    }
}
