package dev.fourwinds.roads;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@code config/fourwindsroadworks.properties}, the same file on every loader. It is read when the first world
 * loads and again whenever another world loads, so a change applies to the next world opened. A missing file is
 * written with every key, its default and a comment; keys a newer version adds are appended to an existing file.
 * A value that cannot be read is logged once and its default used. Nothing here ever stops the game.
 *
 * <p>The config folder is the loader's own: {@code FabricLoader.getConfigDir()}, NeoForge's or Forge's
 * {@code FMLPaths.CONFIGDIR}, found by reflection so no loader is needed to compile; {@code config/} under the working
 * directory if none answers. {@code -Dfourwinds.configFile=<path>} reads another file, and
 * {@code -Dfourwinds.config.<key>=<value>} overrides one key (for QA runs).
 *
 * <p>To add a key, declare it in your package's section below, so it is known before the file is first written:
 * <pre>{@code
 * static final Decimal ROAD_SPEED=decimal("roadSpeedBonus",0.15,0,1,"Extra speed on paved road tiles, 0 turns it off.");
 * ...
 * double bonus=RoadConfig.ROAD_SPEED.get();
 * }</pre>
 */
final class RoadConfig {
    private static final Logger LOG=LoggerFactory.getLogger("Four Winds Roadworks");
    static final String FILE="fourwindsroadworks.properties";
    private static final List<Key<?>> KEYS=new ArrayList<>();
    private static final Set<String> WARNED=ConcurrentHashMap.newKeySet();
    private static volatile Map<String,String> raw;
    private static volatile ConcurrentHashMap<Key<?>,Object> values=new ConcurrentHashMap<>();
    private static volatile Path file;

    private RoadConfig() {}

    // ---- the keys ---------------------------------------------------------------------------------------

    /** Master switch for the generated roads; see {@link RoadFeature}. */
    static final Flag ROADS=flag("roads",true,
            "Roads in the world: false builds no road, signpost or roadside stop in the chunks generated from then on, "
          + "for a server that wants only the rammers. Roads already built stay. A single player world has the same "
          + "switch as the game rule generateFourWindsRoads (fourwindsroadworks:generate_four_winds_roads on "
          + "Minecraft 26.x), on the Game Rules screen when the world is created.");

    /** Master switch for every look added in 0.4. Off: roads, bridges and stops are built exactly as in 0.3.1. */
    static final Flag STYLES=flag("styles",true,
            "Road styles: the look of a road follows the country it crosses, the builders' habits of each area and how "
          + "busy it is (imperial highways, corduroy over swamps, winter roads, caravan tracks, forest rides, avenues "
          + "before villages, roadside inns...). false builds every road exactly as Four Winds Roadworks 0.3.1 did, "
          + "so a world started with 0.3 keeps its look.");

    // ---- surfaces: add keys below ----

    // ---- roadside: add keys below ----

    static final Flag AVENUES=flag("avenues",true,
            "Trees planted along both sides of the last stretch of road before a village, and lamps on posts by its gate.");
    static final Flag VERGE_PLANTS=flag("vergePlants",true,
            "Patches of flowers, ferns, grasses and dead bushes fitting the country on the verges of country roads.");

    // ---- stops and sites: add keys below ----
    static final Flag INNS=flag("roadsideInns",true,
            "Roadside inns halfway along long roads between villages and crossroads: a small timber house with a stable "
          + "and a well. In the desert a caravan camp with a sandstone well stands there instead.");
    static final Flag CROSSROADS_WELLS=flag("crossroadsWells",true,"A well and a stone trough beside about one crossroads in three.");
    static final Flag NOTICE_BOARDS=flag("noticeBoards",true,"A notice board at most crossroads where three or more roads meet.");
    static final Flag SHRINES=flag("waysideShrines",true,"A small stone shrine with a candle on some long, lonely roads.");
    static final Flag PASS_CAIRNS=flag("passCairns",true,"A cairn and a bench where a road tops a mountain pass.");
    static final Flag CARAVAN_CAMPS=flag("caravanCamps",true,
            "In deserts and savannas a roadside shelter is a caravan camp: an awning, barrels and a campfire.");
    static final Flag OUTPOST_WARNINGS=flag("outpostWarnings",true,"A warning sign on the road to a pillager outpost.");

    // ---- bridges: add keys below ----

    // ---- signs: add keys below ----

    // ---- routing: add keys below ----

    static final Flag SWITCHBACKS=flag("switchbacks",true,
            "Mountain roads: a village or landmark that no road could reach because the only way up is too steep gets a "
          + "narrow road that winds or zigzags up the slope. Other roads are not changed.");
    static final Flag ONWARD_ROADS=flag("onwardRoads",true,
            "Fewer dead ends: a road that would stop at a crossroads with no other road, and a village or landmark no "
          + "road reached, gets an added road on to the nearest place or road it can reach. Other roads are not changed.");
    static final Decimal FORGOTTEN_ROADS=decimal("forgottenRoads",0.35,0,1,
            "The share of ruins (trail ruins, ruined portals above ground) that an old overgrown road leads to from the "
          + "nearest village or crossroads. 0 turns forgotten roads off.");
    static final Flag MOD_PLACES=flag("modPlaces",true,
            "Roads to the villages, taverns, temples, witch huts, outposts and ruins of other structure mods (Dungeons "
          + "and Taverns, YUNG's, Repurposed Structures, Towns and Towers, CTOV, Explorify, Structory and more), "
          + "listed in the fourwindsroadworks:mods/ structure tags. A temple or witch hut that a YUNG's mod switches off "
          + "gets no road, and no road leads to a structure on the sea bed or deep underground. false plans the "
          + "same roads as 0.4.0, so a world started with 0.4.0 and structure mods keeps its roads.");

    // ---- gameplay: add keys below ----

    /** Extra speed on the roads, as a share of the speed off them; see {@link RoadPace}. */
    static final Decimal ROAD_SPEED=decimal("roadSpeedBonus",0.15,0,1,
            "Walking on the road, or riding a horse, donkey, mule, camel, pig or strider along it, is this much faster: "
          + "0.15 is 15 % faster, a little less than a Speed I potion. It holds on the tiles this mod laid, from its "
          + "first version that keeps them (0.4.0): an older road, a village street or a path a player made gives "
          + "none. The server decides, so it also works for players without the mod. 0 turns it off.");

    /** The advancements for travelling along the roads; see {@link RoadPace}. */
    static final Flag ROAD_ADVANCEMENTS=flag("roadAdvancements",true,
            "Advancements for the distance walked or ridden along the roads (100, 2,000 and 10,000 blocks), in the "
          + "Adventure tab. They count only the roads this mod built from 0.4.0 on. false stops awarding them.");

    /** True when the new road styles are built. Every look added in 0.4 checks this first. */
    static boolean styles() { return STYLES.get(); }

    // ---- key types --------------------------------------------------------------------------------------

    /** One setting: its name in the file, its default and the comment written above it. */
    abstract static class Key<T> {
        final String name,comment;
        final T fallback;

        Key(String name,T fallback,String comment) {
            this.name=name;
            this.fallback=java.util.Objects.requireNonNull(fallback,name);
            this.comment=comment;
            synchronized (KEYS) {
                for (var key:KEYS) if (key.name.equals(name)) throw new IllegalStateException("Two config keys named "+name);
                KEYS.add(this);
            }
        }

        /** The value from the file, or the default. Cheap: the value is parsed once per load. */
        @SuppressWarnings("unchecked")
        T get() {
            ensureLoaded();
            return (T)values.computeIfAbsent(this,RoadConfig::resolve);
        }

        /** The value parsed from text, or null when it cannot be read. */
        abstract T parse(String text);
        String hint() { return ""; }
        String format(T value) { return String.valueOf(value); }
    }

    static final class Flag extends Key<Boolean> {
        Flag(String name,boolean fallback,String comment) { super(name,fallback,comment); }
        @Override Boolean parse(String text) {
            String t=text.trim().toLowerCase(Locale.ROOT);
            return switch (t) { case "true", "yes", "on", "1" -> true; case "false", "no", "off", "0" -> false; default -> null; };
        }
        @Override String hint() { return "true or false"; }
    }

    static final class Whole extends Key<Integer> {
        final int min,max;
        Whole(String name,int fallback,int min,int max,String comment) { super(name,fallback,comment); this.min=min; this.max=max; }
        @Override Integer parse(String text) {
            try { int v=Integer.parseInt(text.trim()); return v<min || v>max?null:v; }
            catch (NumberFormatException e) { return null; }
        }
        @Override String hint() { return "a whole number from "+min+" to "+max; }
    }

    static final class Decimal extends Key<Double> {
        final double min,max;
        Decimal(String name,double fallback,double min,double max,String comment) { super(name,fallback,comment); this.min=min; this.max=max; }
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
        Text(String name,String fallback,Set<String> allowed,String comment) { super(name,fallback,comment); this.allowed=allowed; }
        @Override String parse(String text) {
            String t=text.trim();
            return allowed==null || allowed.contains(t)?t:null;
        }
        @Override String hint() { return allowed==null?"":"one of "+String.join(", ",allowed.stream().sorted().toList()); }
    }

    static Flag flag(String name,boolean fallback,String comment) { return new Flag(name,fallback,comment); }
    static Whole whole(String name,int fallback,int min,int max,String comment) { return new Whole(name,fallback,min,max,comment); }
    static Decimal decimal(String name,double fallback,double min,double max,String comment) { return new Decimal(name,fallback,min,max,comment); }
    /** A text value; {@code allowed} null accepts any text. */
    static Text text(String name,String fallback,Set<String> allowed,String comment) { return new Text(name,fallback,allowed,comment); }

    // ---- loading ----------------------------------------------------------------------------------------

    private static void ensureLoaded() {
        if (raw==null) synchronized (RoadConfig.class) { if (raw==null) load(); }
    }

    /** Reads the file again, writing it or the keys it lacks first. Called when a world loads. */
    static synchronized void load() {
        Map<String,String> read=new HashMap<>();
        try {
            var path=path();
            file=path;
            if (Files.isRegularFile(path)) {
                String text=Files.readString(path,StandardCharsets.UTF_8);
                var properties=new Properties();
                try (Reader in=new StringReader(text)) { properties.load(in); }
                for (String name:properties.stringPropertyNames()) read.put(name,properties.getProperty(name));
                var missing=new ArrayList<Key<?>>();
                for (var key:keys()) if (!read.containsKey(key.name)) missing.add(key);
                if (!missing.isEmpty()) {
                    var more=new StringBuilder(text.isEmpty() || text.endsWith("\n")?"":System.lineSeparator());
                    for (var key:missing) entry(more,key);
                    Files.writeString(path,more,StandardCharsets.UTF_8,StandardOpenOption.APPEND);
                }
            } else {
                Files.createDirectories(path.toAbsolutePath().getParent());
                var all=new StringBuilder();
                all.append("# Four Winds Roadworks. Changes apply to the next world loaded. A value that cannot be read")
                        .append(System.lineSeparator()).append("# is logged and its default used.").append(System.lineSeparator());
                for (var key:keys()) entry(all,key);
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

    private static List<Key<?>> keys() { synchronized (KEYS) { return List.copyOf(KEYS); } }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static void entry(StringBuilder out,Key key) {
        String nl=System.lineSeparator();
        out.append(nl);
        for (String line:wrap(key.comment,100)) out.append("# ").append(line).append(nl);
        if (!key.hint().isEmpty()) out.append("# Default ").append(key.format(key.fallback)).append("; ").append(key.hint()).append('.').append(nl);
        out.append(key.name).append('=').append(key.format(key.fallback)).append(nl);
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

    private static void warnOnce(String what,String message) {
        if (WARNED.add(what)) LOG.warn(message);
    }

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
