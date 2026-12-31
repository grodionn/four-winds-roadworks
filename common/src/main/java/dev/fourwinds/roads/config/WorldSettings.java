package dev.fourwinds.roads.config;

import dev.fourwinds.roads.network.RoadNetwork;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * Keep the settings that generated a world's roads in {@code data/fourwindsroadworks}. Editing the shared
 * template mustn't move roads in an existing save.
 * {@code settings.properties} holds current values. {@code explored.txt} records the first settings epoch seen
 * in each area. {@code changes.txt} lets {@link SettingsLedger} recover the values in effect at that epoch.
 * WorldSettingsMixin opens the files before gameplay starts, even if this session never generates a chunk.
 */
public final class WorldSettings {
    public static final String FOLDER = "fourwindsroadworks", FILE = "settings.properties", EXPLORED = "explored.txt",
            CHANGES = "changes.txt";
    static final int LAYOUT = 1;
    private static final String LAYOUT_KEY = "fourwinds.layout";
    private static final Pattern REGION = Pattern.compile("r\\.(-?\\d+)\\.(-?\\d+)\\.mca");
    private static volatile WorldSettings current;
    // The create-world screen passes these values to the next new save only.
    private static volatile Map<String, String> forNewWorld;

    private final MinecraftServer server;
    public final Path folder;
    public final boolean existingSettings;
    private volatile boolean classicRoads;
    final SettingsLedger ledger;
    final ConcurrentHashMap<RoadConfig.Key<?>, Object> values = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> texts = new ConcurrentHashMap<>();
    private final Object writing = new Object();

    public static WorldSettings current() { return current; }

    public boolean usesClassicRoads() { return classicRoads; }

    public void setClassicRoads(boolean classic) { classicRoads = classic; }

    public boolean belongsTo(MinecraftServer owner) { return server == owner; }

    public static synchronized WorldSettings open(MinecraftServer server) {
        var open = current;
        if (open != null && open.server == server) return open;
        RoadConfig.load();
        WorldSettings made;
        try {
            made = new WorldSettings(server);
        } catch (IOException | RuntimeException e) {
            // Keep the shared settings for this session if the save folder is inaccessible.
            LOG.error(
                    "Could not read or write the Four Winds Roadworks settings of this world; the shared settings apply",
                    e);
            current = null;
            return null;
        }
        current = made;
        return made;
    }

    static void forNewWorld(Map<String, String> texts) { forNewWorld = texts == null ? null : Map.copyOf(texts); }

    static Map<String, String> forNewWorld() { return forNewWorld; }

    /** Release the server's settings so the title screen reads the shared template again. */
    public static synchronized void close(MinecraftServer server) {
        if (current != null && current.server == server) current = null;
    }

    /** Record the area before the road feature reads its first setting. */
    public static void explored(ServerLevel level, int chunkX, int chunkZ) {
        var world = current;
        if (world == null || world.server != level.getServer()) world = open(level.getServer());
        if (world != null) world.ledger.explore(chunkX << 4, chunkZ << 4);
    }

    private WorldSettings(MinecraftServer server) throws IOException {
        this.server = server;
        Path root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        folder = root.resolve("data").resolve(FOLDER);
        boolean creating = !server.getWorldData().overworldData().isInitialized();
        Files.createDirectories(folder);
        ledger = new SettingsLedger(new Store());

        Path file = folder.resolve(FILE);
        existingSettings = !Files.notExists(file);
        boolean existed = Files.isRegularFile(file);
        var read = new HashMap<String, String>();
        var missing = new ArrayList<RoadConfig.Key<?>>();
        if (existed) {
            read.putAll(RoadConfig.properties(Files.readString(file, StandardCharsets.UTF_8)));
            var moved = RoadConfig.migrate(read);
            for (var key : RoadConfig.all())
                if (!read.containsKey(key.name) || moved.contains(key.name)) missing.add(key);
        }
        var chosen = creating && !existed ? forNewWorld : null;
        if (chosen != null) forNewWorld = null;
        for (var key : RoadConfig.all()) {
            String text = read.get(key.name);
            if (text == null && chosen != null && chosen.containsKey(key.name))
                text = key.canonical(chosen.get(key.name));
            // A 0.6.1 save predates per-world settings. Never opt its existing roads into the new layout.
            if (text == null && !creating && key.kind == RoadConfig.Kind.WORLD && !key.legacy().equals(key.fallback))
                text = legacyText(key);
            if (text == null) text = existed && !creating ? forOldWorld(key) : RoadConfig.template(key);
            texts.put(key.name, text);
        }

        // Older saves and saves missing explored.txt need an initial survey. Treat populated regions as
        // explored so their roads keep the old settings.
        Path explored = folder.resolve(EXPLORED);
        if (Files.isRegularFile(explored))
            readExplored(explored);
        else if (!creating) seedExplored(root, explored);
        Path changes = folder.resolve(CHANGES);
        if (Files.isRegularFile(changes)) readChanges(changes);

        for (var key : RoadConfig.all()) {
            if (key.kind != RoadConfig.Kind.PLACES) continue;
            String text = texts.get(key.name);
            String latest = ledger.latest(key.name);
            if (latest == null) {
                // Start the ledger with the previous behaviour for explored areas.
                // The new value applies from the next epoch.
                boolean added = existed && !creating && missing.contains(key) && !read.containsKey(key.name);
                if (added) {
                    ledger.begin(key.name, legacyText(key));
                    ledger.change(key.name, text);
                } else
                    ledger.begin(key.name, text);
            } else if (!latest.equals(text)) {
                LOG.info("{}={} was changed in {} while the world was closed; it applies to the land not explored yet",
                        key.name, text, file);
                ledger.change(key.name, text);
            }
        }

        if (!existed) {
            writeAll(file);
            LOG.info(creating ? "Settings of this new world written to {}"
                    : "Settings of this world (made before they were kept in the world) copied to {}", file);
        } else if (!missing.isEmpty()) append(file, missing);
        LOG.info("Four Winds Roadworks settings of this world: {} squares of land explored, {} changes for new places",
                ledger.exploredCount(), ledger.epoch());
    }

    // A missing layout key must preserve the old generator's behaviour.
    // Other missing keys inherit the shared template.
    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String forOldWorld(RoadConfig.Key key) {
        return key.kind == RoadConfig.Kind.WORLD ? legacyText(key) : RoadConfig.template(key);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static String legacyText(RoadConfig.Key key) { return key.format(key.legacy()); }

    String text(String name) { return texts.get(name); }

    String textAt(String name, int minX, int minZ, int maxX, int maxZ) {
        String v = ledger.valueAt(name, minX, minZ, maxX, maxZ);
        return v != null ? v : texts.get(name);
    }

    /** Once the first area is explored, changing the network would break joins to existing roads. */
    public boolean explored() {
        return ledger.anyExplored();
    }

    Path file() { return folder.resolve(FILE); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public synchronized RoadConfig.Outcome set(RoadConfig.Key key, String text, boolean confirmed) {
        String canon = key.canonical(text);
        if (canon == null) return RoadConfig.Outcome.INVALID;
        if (canon.equals(texts.get(key.name))) return RoadConfig.Outcome.UNCHANGED;
        RoadConfig.Outcome outcome = switch (key.kind) {
            case NOW -> RoadConfig.Outcome.NOW;
            case PLACES -> RoadConfig.Outcome.NEW_PLACES;
            case WORLD -> !explored() ? RoadConfig.Outcome.PLANNED_AGAIN
                    : !key.stoppable() ? RoadConfig.Outcome.FIXED
                            : confirmed ? RoadConfig.Outcome.STOPPED : RoadConfig.Outcome.CONFIRM;
        };
        if (!outcome.done()) return outcome;
        // Write first. If saving fails, the active values and ledger must still agree with the previous file.
        try {
            writeKey(key, canon);
        } catch (IOException | RuntimeException e) {
            RoadConfig.warnOnce("world set " + key.name, "Could not write " + key.name + " to " + file() + ": " + e);
            return RoadConfig.Outcome.FAILED;
        }
        if (key.kind == RoadConfig.Kind.PLACES) ledger.change(key.name, canon);
        texts.put(key.name, canon);
        values.remove(key);
        // Drop cached plans only for settings that affect generation.
        if (key.kind != RoadConfig.Kind.NOW) RoadNetwork.forgetAll();
        return outcome;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void writeAll(Path file) throws IOException {
        String nl = System.lineSeparator();
        var out = new StringBuilder();
        out.append("# Four Winds Roadworks settings for this world").append(nl)
                .append("# Edit this file while the world is closed or use /fourwinds config in game.").append(nl)
                .append("# Once you explore any part of a site, the rest uses the same settings.").append(nl)
                .append("# The network locks after exploration so new roads still meet old ones at chunk borders.")
                .append(nl)
                .append(LAYOUT_KEY).append('=').append(LAYOUT).append(nl);
        for (RoadConfig.Key key : RoadConfig.all())
            RoadConfig.entry(out, key, texts.get(key.name));
        replace(file, out.toString());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private void append(Path file, List<RoadConfig.Key<?>> keys) throws IOException {
        synchronized (writing) {
            String text = Files.readString(file, StandardCharsets.UTF_8);
            var out = new StringBuilder(text.isEmpty() || text.endsWith("\n") ? "" : System.lineSeparator());
            for (RoadConfig.Key key : keys)
                RoadConfig.entry(out, key, texts.get(key.name));
            Files.writeString(file, out, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        }
    }

    @SuppressWarnings("rawtypes")
    private void writeKey(RoadConfig.Key key, String text) throws IOException {
        synchronized (writing) {
            Path file = file();
            var lines = new ArrayList<String>(
                    Files.isRegularFile(file) ? Files.readAllLines(file, StandardCharsets.UTF_8) : List.of());
            String line = key.name + "=" + RoadConfig.escape(text);
            if (!RoadConfig.replaceLine(lines, key.name, line)) lines.add(line);
            replace(file, String.join(System.lineSeparator(), lines) + System.lineSeparator());
        }
    }

    // Write a sibling file first. Some filesystems don't support an atomic replacement.
    private static void replace(Path file, String text) throws IOException {
        Path next = file.resolveSibling(file.getFileName() + ".new");
        Files.writeString(next, text, StandardCharsets.UTF_8);
        try {
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(next, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // Each line is independent. A partial write at the end must not discard the rest of the ledger.
    private void readExplored(Path file) throws IOException {
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            String[] p = line.trim().split("\\s+");
            if (p.length != 3) continue;
            try {
                ledger.loadExplored(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            } catch (NumberFormatException ignored) {}
        }
    }

    private void readChanges(Path file) throws IOException {
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            line = line.trim();
            int space = line.indexOf(' '), equals = line.indexOf('=');
            if (line.startsWith("#") || space < 1 || equals < space) continue;
            try {
                int at = Integer.parseInt(line.substring(0, space));
                String name = line.substring(space + 1, equals).trim();
                var key = RoadConfig.named(name);
                if (key != null) ledger.loadChange(at, key.name, line.substring(equals + 1));
            } catch (NumberFormatException ignored) {}
        }
    }

    // Each region file that holds a chunk covers four squares of land.
    private void seedExplored(Path root, Path file) throws IOException {
        Path region = null;
        for (Path p : new Path[]{root.resolve("region"),
                root.resolve("dimensions").resolve("minecraft").resolve("overworld").resolve("region")})
            if (Files.isDirectory(p)) {
                region = p;
                break;
            }
        var out = new StringBuilder();
        int per = 512 / SettingsLedger.CELL;
        if (region != null) try (Stream<Path> files = Files.list(region)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                var m = REGION.matcher(f.getFileName().toString());
                if (!m.matches() || size(f) == 0) continue;
                int rx = Integer.parseInt(m.group(1)), rz = Integer.parseInt(m.group(2));
                for (int dx = 0; dx < per; dx++)
                    for (int dz = 0; dz < per; dz++) {
                        ledger.loadExplored(rx * per + dx, rz * per + dz, 0);
                        out.append(rx * per + dx).append(' ').append(rz * per + dz).append(" 0")
                                .append(System.lineSeparator());
                    }
            }
        }
        Files.writeString(file, out, StandardCharsets.UTF_8);
        LOG.info("This world was explored before 0.7: {} squares of land counted from its region files",
                ledger.exploredCount());
    }

    private static long size(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            return 1;
        }
    }

    // Append the epoch before Minecraft saves any chunk in the area. Otherwise a crash could leave a built road
    // marked as unexplored.
    private final class Store implements SettingsLedger.Store {
        @Override
        public void explored(int cellX, int cellZ, int epoch) {
            line(EXPLORED, cellX + " " + cellZ + " " + epoch);
        }

        @Override
        public void changed(int epoch, String key, String value) {
            line(CHANGES, epoch + " " + key + "=" + value);
        }

        private void line(String name, String line) {
            synchronized (writing) {
                try {
                    Files.writeString(folder.resolve(name), line + System.lineSeparator(), StandardCharsets.UTF_8,
                            StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                } catch (IOException e) {
                    RoadConfig.warnOnce("ledger " + name, "Could not write " + folder.resolve(name) + ": " + e);
                }
            }
        }
    }

    Map<String, String> texts() {
        var out = new java.util.LinkedHashMap<String, String>();
        for (var key : RoadConfig.all())
            out.put(key.name, texts.get(key.name));
        return out;
    }
}
