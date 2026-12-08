package dev.fourwinds.roads;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * {@code config/fourwindsroadworks.properties} on Minecraft 1.16.5 and 1.12.2: the same file, read and written the
 * same way as on the newer versions ({@code src/main/java/dev/fourwinds/roads/RoadConfig.java}), in Java 8. These
 * versions have only the keys that work on them: {@code roads} and the rammers' keys, declared where they are used,
 * and on 1.12.2 the block lists that take the place of the rammers' block tags ({@link BlockLists}).
 *
 * <p>It is read when it is first asked for and again when a world loads; a missing file is written with every key,
 * its default and a comment, and keys a newer version adds are appended to an existing file. A value that cannot be
 * read is logged once and its default used. Nothing here ever stops the game. The config folder is the loader's own
 * ({@code FabricLoader.getConfigDir()}, Forge's {@code FMLPaths.CONFIGDIR} on 1.16.5, {@code Loader.getConfigDir()}
 * on Forge 1.12.2), found by reflection; {@code config/} under the working directory if none answers.
 * {@code -Dfourwinds.configFile=<path>} reads another file, {@code -Dfourwinds.config.<key>=<value>} overrides one key.
 */
final class RoadConfig {
    private static final Logger LOG=LogManager.getLogger("Four Winds Roadworks");
    static final String FILE="fourwindsroadworks.properties";
    private static final List<Key<?>> KEYS=new ArrayList<>();
    private static final Set<String> WARNED=Collections.newSetFromMap(new ConcurrentHashMap<String,Boolean>());
    private static volatile Map<String,String> raw;
    private static volatile ConcurrentHashMap<Key<?>,Object> values=new ConcurrentHashMap<>();
    private static volatile Path file;

    private RoadConfig() {}

    /** Master switch for the generated roads. */
    static final Flag ROADS=flag("roads",true,
            "Roads in the world: false builds no road, signpost or roadside stop in the chunks generated from then on, "
          + "for a server that wants only the rammers. Roads already built stay. A world has the same switch as the "
          + "game rule generateFourWindsRoads.");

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
                for (Key<?> key:KEYS) if (key.name.equals(name)) throw new IllegalStateException("Two config keys named "+name);
                KEYS.add(this);
            }
        }

        /** The value from the file, or the default. Cheap: the value is parsed once per load. */
        @SuppressWarnings("unchecked")
        T get() {
            ensureLoaded();
            return (T)values.computeIfAbsent(this,RoadConfig::resolve);
        }

        abstract T parse(String text);
        String hint() { return ""; }
        String format(T value) { return String.valueOf(value); }
    }

    static final class Flag extends Key<Boolean> {
        Flag(String name,boolean fallback,String comment) { super(name,fallback,comment); }
        @Override Boolean parse(String text) {
            String t=text.trim().toLowerCase(Locale.ROOT);
            switch (t) {
                case "true": case "yes": case "on": case "1": return true;
                case "false": case "no": case "off": case "0": return false;
                default: return null;
            }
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
        @Override String hint() { return allowed==null?"":"one of "+String.join(", ",new TreeSet<>(allowed)); }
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
            Path path=path();
            file=path;
            if (Files.isRegularFile(path)) {
                String text=new String(Files.readAllBytes(path),StandardCharsets.UTF_8);
                Properties properties=new Properties();
                try (Reader in=new StringReader(text)) { properties.load(in); }
                for (String name:properties.stringPropertyNames()) read.put(name,properties.getProperty(name));
                List<Key<?>> missing=new ArrayList<>();
                for (Key<?> key:keys()) if (!read.containsKey(key.name)) missing.add(key);
                if (!missing.isEmpty()) {
                    StringBuilder more=new StringBuilder(text.isEmpty() || text.endsWith("\n")?"":System.lineSeparator());
                    for (Key<?> key:missing) entry(more,key);
                    Files.write(path,more.toString().getBytes(StandardCharsets.UTF_8),StandardOpenOption.APPEND);
                }
            } else {
                Files.createDirectories(path.toAbsolutePath().getParent());
                StringBuilder all=new StringBuilder();
                all.append("# Four Winds Roadworks. Changes apply to the next world loaded. A value that cannot be read")
                        .append(System.lineSeparator()).append("# is logged and its default used.").append(System.lineSeparator());
                for (Key<?> key:keys()) entry(all,key);
                Files.write(path,all.toString().getBytes(StandardCharsets.UTF_8));
                LOG.info("Wrote the default settings to {}",path.toAbsolutePath());
            }
        } catch (IOException | RuntimeException e) {
            warnOnce("io","Could not read or write the Four Winds Roadworks settings; the defaults apply. "+e);
        }
        raw=Collections.unmodifiableMap(read);
        ConcurrentHashMap<Key<?>,Object> parsed=new ConcurrentHashMap<>();
        for (Key<?> key:keys()) parsed.put(key,resolve(key));
        values=parsed;
    }

    private static Object resolve(Key<?> key) {
        Object v=read(key);
        return v!=null?v:key.fallback;
    }

    // The value of one key from the file as last read, with -Dfourwinds.config.<key> taking precedence.
    private static Object read(Key<?> key) {
        Map<String,String> known=raw;
        String text=System.getProperty("fourwinds.config."+key.name);
        if (text==null && known!=null) text=known.get(key.name);
        if (text==null) return null;
        Object v=key.parse(text);
        if (v==null) warnOnce(key.name+"="+text,"The setting "+key.name+"="+text+" in "+FILE+" is not "
                +(key.hint().isEmpty()?"valid":key.hint())+"; using "+key.fallback+".");
        return v;
    }

    private static List<Key<?>> keys() { synchronized (KEYS) { return new ArrayList<>(KEYS); } }

    @SuppressWarnings({"unchecked","rawtypes"})
    private static void entry(StringBuilder out,Key key) {
        String nl=System.lineSeparator();
        out.append(nl);
        for (String line:wrap(key.comment,100)) out.append("# ").append(line).append(nl);
        if (!key.hint().isEmpty()) out.append("# Default ").append(key.format(key.fallback)).append("; ").append(key.hint()).append('.').append(nl);
        out.append(key.name).append('=').append(key.format(key.fallback)).append(nl);
    }

    private static List<String> wrap(String text,int width) {
        List<String> lines=new ArrayList<>();
        StringBuilder line=new StringBuilder();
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
        if (forced!=null && !forced.trim().isEmpty()) return Paths.get(forced);
        return configFolder().resolve(FILE);
    }

    /** The game folder the loader was started with: the parent of its config folder. For the rammers' log. */
    static Path gameFolder() {
        Path parent=configFolder().toAbsolutePath().getParent();
        return parent==null?Paths.get("").toAbsolutePath():parent;
    }

    // The loader's config folder. Each loader keeps it under the game directory it was started with, which on a
    // client launched by a launcher need not be the working directory.
    private static Path configFolder() {
        ClassLoader loader=RoadConfig.class.getClassLoader();
        try {
            Class<?> fabric=Class.forName("net.fabricmc.loader.api.FabricLoader",false,loader);
            Object instance=fabric.getMethod("getInstance").invoke(null);
            return (Path)fabric.getMethod("getConfigDir").invoke(instance);
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            Class<?> paths=Class.forName("net.minecraftforge.fml.loading.FMLPaths",false,loader);
            Object configDir=null;
            for (Object constant:paths.getEnumConstants()) if (((Enum<?>)constant).name().equals("CONFIGDIR")) configDir=constant;
            if (configDir!=null) {
                Method get=paths.getMethod("get");
                return (Path)get.invoke(configDir);
            }
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        try {
            // Forge 1.12.2
            Class<?> fml=Class.forName("net.minecraftforge.fml.common.Loader",false,loader);
            Object instance=fml.getMethod("instance").invoke(null);
            return ((java.io.File)fml.getMethod("getConfigDir").invoke(instance)).toPath();
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        return Paths.get("config");
    }
}
