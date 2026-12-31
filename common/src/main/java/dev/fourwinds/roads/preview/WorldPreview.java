package dev.fourwinds.roads.preview;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.bridge.BridgeSharing;
import dev.fourwinds.roads.bridge.BridgeSurvey;
import dev.fourwinds.roads.config.Reply;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.config.RoadConfigCommand;
import dev.fourwinds.roads.config.SettingsPresets;
import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.network.GroundSurvey;
import dev.fourwinds.roads.network.Places;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import dev.fourwinds.roads.network.PlanEdits;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteSearch;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.travel.Signpost;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntBinaryOperator;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * Preview a new world before Minecraft generates spawn chunks.
 * PreviewPauseMixin pauses the server at {@code setInitialSpawn}, when the seed,
 * registries and generator are available. Sample terrain from the generator here.
 * Loading a chunk would generate it with an unfinished road plan. In single player, PreviewCore shows the map.
 * A dedicated server with {@code previewOnServer} writes {@code fourwinds-preview.png} and waits
 * for a console decision. An existing world uses a disposable copy and skips spawn preparation.
 */
public final class WorldPreview {
    private static final String T = "fourwindsroadworks.preview.";
    // For an unattended dedicated server run, set -Dfourwinds.preview=true with previewOnServer off. Use
    // fourwinds.preview.after to compare the same area after spawn generation.
    static final boolean FORCED = Boolean.getBoolean("fourwinds.preview");
    static final boolean AFTER = Boolean.getBoolean("fourwinds.preview.after");
    // Doubling the radius quadruples the area the first plan has to cover.
    private static final int RADIUS = Math.max(256, Integer.getInteger("fourwinds.preview.radius", 1024));
    private static final java.util.concurrent.atomic.AtomicLong T_GROUND = new java.util.concurrent.atomic.AtomicLong(),
            T_ROUTES = new java.util.concurrent.atomic.AtomicLong(),
            T_HUBS = new java.util.concurrent.atomic.AtomicLong(),
            T_COLOUR = new java.util.concurrent.atomic.AtomicLong(),
            T_PUBLISH = new java.util.concurrent.atomic.AtomicLong();
    private static final int THREADS = Math.max(1, Integer.getInteger("fourwinds.preview.threads",
            PreviewTerrain.workers(Runtime.getRuntime().availableProcessors())));
    private static final boolean ASSIST = PreviewTerrain.canAssist(Runtime.getRuntime().availableProcessors(), THREADS,
            System.getProperty("fourwinds.preview.threads") != null
                    || Boolean.getBoolean("fourwinds.preview.noAssist"));
    public static final int PIXEL = Math.max(1, 2 * RADIUS / 512);
    // Keep samples at least four blocks apart even when one map pixel covers less ground.
    private static final int SAMPLE = Math.max(4, PIXEL), EDGE = RoadNetwork.TILE / SAMPLE;
    private static final int NODE_CLEARANCE = 96;
    // Straight-line limits in blocks, before routing around obstacles.
    static final int PATH_SHORTEST = 24, PATH_LONGEST = 3200;
    private static volatile MinecraftServer starting;
    private static volatile boolean aborted;
    public static volatile Session shown;
    private static volatile Session console;

    private record Request(SavedPlan plan, java.util.function.Consumer<String> finish) {}
    private static volatile Request pending;
    private static volatile Request attached;
    private record SavedExit(MinecraftServer server, Request request, String error) {}
    private static volatile SavedExit savedExit;

    /** Called from Edit World while vanilla still holds the selected world's lock. */
    public static synchronized String prepareSavedWorld(Path saves, Path source,
            java.util.function.Consumer<String> finish) throws IOException {
        if (pending != null || attached != null || savedExit != null || shown != null)
            throw new IOException("Preview already open");
        var copy = SavedPlan.open(saves, source);
        pending = new Request(copy, finish);
        return copy.levelId();
    }

    public static boolean waitingForWorld() { return pending != null; }

    /** Forge loads server configs before createLevels. Match the actual copy, even on a cancelled load. */
    public static boolean loadingCopy(MinecraftServer server) {
        var request = pending;
        return request != null && !server.isDedicatedServer()
                && request.plan.root.equals(server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize());
    }

    // Vanilla can ask about a missing data pack or a version change and never start the server.
    public static synchronized void cancelPendingWorld() {
        var request = pending;
        pending = null;
        if (request != null) request.plan.close();
    }
    private WorldPreview() {}

    public static synchronized void creatingLevels(MinecraftServer server) {
        starting = server;
        aborted = false;
        if (loadingCopy(server)) {
            attached = pending;
            pending = null;
        }
    }

    // Do not keep a closed integrated server (and hence all of its levels and caches) at the title screen.
    public static void stopped(MinecraftServer server) {
        if (starting == server) starting = null;
        var request = attached;
        if (request != null && request.plan.root.equals(
                server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize())) {
            attached = null;
            request.plan.close();
        }
    }

    /** Schedule Back on the client thread once the nested world load has returned. */
    public static volatile Runnable afterLoad;

    /** On the client thread once its world load is over: PreviewWaitMixin up to 1.21.1, PreviewLoadedMixin on 26.x. */
    public static void worldLoadReturned() {
        finishSavedWorld(true);
        Runnable leave = afterLoad;
        afterLoad = null;
        if (leave != null) leave.run();
    }

    // Closing the window sets Minecraft.running to false, but the nested world-load loop still waits for the
    // integrated server. Release its decision now. Halting the server here would keep it from ever becoming ready.
    private static volatile Session quitting;

    public static void clientStopping() {
        Session session = shown;
        if (session != null && session.decision.complete(false)) {
            quitting = session;
            LOG.info("Preview: closing Minecraft during world creation");
        }
    }

    /** Minecraft.close runs after the load loop, even when there is no next full tick to handle Back. */
    public static void clientClosing() {
        cancelPendingWorld();
        Session session = quitting;
        quitting = null;
        finishSavedWorld(false);
        if (session == null || session.savedWorld()) return;
        session.server.halt(true);
        session.discardIfEmpty();
    }

    // Forge can still write serverconfig after stopServer returns. Wait for the server thread
    // before deleting the copy, including when Minecraft exits without another client tick.
    private static void finishSavedWorld(boolean showList) {
        var exit = savedExit;
        if (exit == null) return;
        savedExit = null;
        try {
            if (showList) exit.request.finish.accept(exit.error);
        } finally {
            exit.server.halt(true);
            exit.request.plan.close();
        }
    }

    // Keep an existing save even if its initialization flag is missing. Check both region layouts.
    static boolean freshFolder(Path root) {
        return Files.notExists(root.resolve("level.dat_old")) && Files.notExists(root.resolve("region"))
                && Files.notExists(root.resolve("dimensions/minecraft/overworld/region"));
    }

    // Inspect every entry before deleting the first one. An unreadable directory is not an empty world.
    static boolean emptyPreview(List<Path> paths, Path root) {
        for (Path p : paths) {
            if (Files.isSymbolicLink(p)) return false;
            if (Files.isDirectory(p)) continue;
            if (!Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
            String name = p.getFileName().toString();
            if (name.endsWith(".mca") || name.endsWith(".mcc") || name.endsWith(".mcr")) return false;
            if (p.startsWith(root.resolve("playerdata")) || p.startsWith(root.resolve("advancements"))
                    || p.startsWith(root.resolve("stats")))
                return false;
            if (root.equals(p.getParent()) && !name.equals("session.lock") && !name.equals("level.dat")
                    && !name.equals("level.dat_old") && !name.equals("fourwinds-preview.png")
                    && !name.equals("fourwinds-preview.txt"))
                return false;
        }
        return true;
    }

    /** Returning true cancels vanilla spawn selection after the player backs out. */
    public static boolean beforeSpawn() {
        var server = starting;
        if (attached != null) {
            // A save without its initial spawn isn't safe to edit. Don't import a new-world plan into the copy.
            aborted = true;
            return true;
        }
        if (AFTER || server == null) return false;
        if (server.getWorldData().overworldData().isInitialized()) return false;
        WorldSettings.open(server);
        chosenSpawn = null;
        try {
            chosenSpawn = RoadPlans.applyToNewWorld(server.overworld());
        } catch (RuntimeException e) {
            LOG.warn("A road plan could not be used for this new world", e);
        }
        boolean dedicated = server.isDedicatedServer();
        boolean wait = dedicated ? RoadConfig.PREVIEW_ON_SERVER.get() : RoadConfig.PREVIEW_NEW_WORLDS.get();
        if (!wait && !FORCED) return false;
        Session session = null;
        try {
            session = new Session(server);
            session.spawnAt = chosenSpawn;
            session.currentSpawn = chosenSpawn;
            session.updateControls();
            LOG.info("Preview: paused before the spawn: {} chunks loaded, {} region files hold data",
                    session.level.getChunkSource().getLoadedChunksCount(), regionsWithData(session.root));
            session.replan();
            boolean create;
            if (!dedicated)
                create = client(session);
            else if (wait)
                create = console(session);
            else {
                session.planned.join();
                session.write("before", true);
                create = true;
            }
            LOG.info("Preview: {}", create ? "create the world" : "go back");
            aborted = !create;
            if (create) chosenSpawn = session.chosenSpawn();
        } catch (RuntimeException | IOException e) {
            LOG.warn("Preview failed; the world is created as usual", e);
        } finally {
            if (session != null) session.close();
        }
        return aborted;
    }

    private static volatile Point chosenSpawn;

    /** Let Minecraft choose a safe fallback before trying the spawn from the preview or imported plan. */
    public static void afterSpawn() {
        var at = chosenSpawn;
        var server = starting;
        chosenSpawn = null;
        if (at == null || server == null) return;
        try {
            if (RoadPlans.setSpawn(server.overworld(), at))
                LOG.info("The world spawn is put at {}, {}", at.x(), at.z());
            else
                LOG.warn("No safe ground at {}, {}. Keeping the game's spawn", at.x(), at.z());
        } catch (RuntimeException e) {
            LOG.warn("Could not move the world spawn", e);
        }
    }

    public static boolean skipSpawnArea() {
        var request = attached;
        var server = starting;
        if (request == null || server == null) return aborted;
        // An initialized save skips setInitialSpawn. Its generator is ready here, before the spawn chunks load.
        String error = "failed";
        Session session = null;
        try {
            var world = WorldSettings.current();
            if (world != null && world.usesClassicRoads()) {
                error = "classic";
            } else if (!aborted && world != null && world.belongsTo(server)
                    && server.getWorldData().overworldData().isInitialized()) {
                session = new Session(server, request.plan);
                session.replan();
                if (!client(session)) error = null;
            }
        } catch (RuntimeException e) {
            LOG.warn("Cannot preview the saved road plan", e);
        } finally {
            if (session != null) session.close();
            // The client owns cleanup from here. The load loop needs the server until it returns.
            savedExit = new SavedExit(server, request, error);
            attached = null;
        }
        return true;
    }

    /** With {@code fourwinds.preview.after}, repeat the survey after spawn chunks exist. */
    public static void afterSpawnArea() {
        var server = starting;
        if (!FORCED || !AFTER || server == null) return;
        try {
            var session = new Session(server);
            try {
                session.replan();
                session.planned.join();
                session.write("after", true);
            } finally {
                session.close();
            }
        } catch (RuntimeException | IOException e) {
            LOG.warn("Preview after the spawn failed", e);
        }
    }

    private static boolean client(Session session) {
        try {
            Class<?> hook = Class.forName("dev.fourwinds.roads.client.PreviewClient");
            shown = session;
            hook.getMethod("open", Session.class).invoke(null, session);
        } catch (ReflectiveOperationException | LinkageError e) {
            shown = null;
            LOG.warn("Could not open the preview screen", e);
            return true;
        }
        try {
            return session.decision.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        } catch (java.util.concurrent.ExecutionException e) {
            return true;
        } finally {
            shown = null;
        }
    }

    private static boolean console(Session session) throws IOException {
        session.planned.join();
        session.write(null, false);
        console = session;
        try {
            LOG.info("Preview: the map of the roads of this new world is {}", session.root.resolve(Session.PNG));
            LOG.info(
                    "Preview: the server waits. Type 'fourwinds preview create' to make the world, 'fourwinds preview back' to stop "
                            + "without it, 'fourwinds config apply key=value' to change a setting, or 'fourwinds preview help' for the rest.");
            return session.decision.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        } catch (java.util.concurrent.ExecutionException e) {
            return true;
        } finally {
            console = null;
        }
    }

    /**
     * Consume commands for the waiting preview on the console thread. Leave other input in the server queue.
     */
    public static boolean consoleLine(String typed, CommandSourceStack source) {
        var session = console;
        if (session == null || typed == null) return false;
        String line = typed.trim();
        if (line.startsWith("/")) line = line.substring(1);
        // Since 26.4 the server queues raw text. The command source doesn't exist until the server resumes.
        var out = source == null ? Reply.to("the server console", session.server, text -> LOG.info("{}", text.getString()))
                : Reply.of(source);
        if (line.startsWith("fourwinds config ")) {
            // The server may lack translations for command feedback.
            // Report the result in the preview's own words.
            var before = Session.allTexts();
            RoadConfigCommand.line(Reply.to("the server console", session.server, text -> {}),
                    line.substring("fourwinds config ".length()));
            var changed = new ArrayList<String>();
            for (var e : Session.allTexts().entrySet())
                if (!e.getValue().equals(before.get(e.getKey()))) changed.add(e.getKey() + "=" + e.getValue());
            if (changed.isEmpty())
                out.fail(session.tr("console.config"));
            else {
                out.ok(session.tr("console.changed", String.join(", ", changed)), false);
                session.settingsChanged();
                session.afterChange(out);
            }
            return true;
        }
        if (!line.startsWith("fourwinds preview")) {
            LOG.info("Preview: the server waits for 'fourwinds preview create'; '{}' runs once the world is made",
                    line);
            return false;
        }
        previewCommand(session, out, line);
        return true;
    }

    private static void previewCommand(Session session, Reply out, String line) {
        String[] w = line.split("\\s+");
        String verb = w.length > 2 ? w[2].toLowerCase(Locale.ROOT) : "help";
        try {
            switch (verb) {
                case "create" -> session.decide(true);
                case "back" -> {
                    session.decide(false);
                    session.dropWorld();
                }
                case "redraw" -> session.afterChange(out);
                case "places" -> {
                    for (var l : session.placeLines(20))
                        out.ok(l, false);
                }
                case "roads" -> {
                    for (var l : session.roadLines(20))
                        out.ok(l, false);
                }
                case "edits" -> listChanges(session, out);
                case "undo" -> report(session, out,
                        w.length > 3 ? session.removeEdit(Integer.parseInt(w[3]) - 1) : session.undo());
                case "node" -> report(session, out, session.addNode(Integer.parseInt(w[3]), Integer.parseInt(w[4])));
                case "road" -> report(session, out, session.addRoad(session.near(w, 3), session.near(w, 5)));
                case "branch" -> report(session, out, session.addBranch(session.near(w, 3), session.nearRoad(w, 5)));
                case "path" -> {
                    String kind = w.length > 7 ? w[7].toLowerCase(Locale.ROOT) : "lane";
                    if (!List.of("track", "lane", "trunk").contains(kind))
                        out.fail(session.tr("console.help"));
                    else
                        report(session, out, session.addPath(session.spot(w, 3), session.spot(w, 5), kind).join());
                }
                case "cut" -> report(session, out, session.remove(session.nearRoad(w, 3)));
                case "spawn" ->
                    report(session, out, w.length > 3 && w[3].equalsIgnoreCase("game") ? session.setSpawn(null)
                            : session.setSpawn(session.spot(w, 3)));
                case "export" -> out.ok(session.export(), false);
                default -> out.ok(session.tr("console.help"), false);
            }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            out.fail(session.tr("console.help"));
        }
    }

    private static void listChanges(Session session, Reply out) {
        var lines = session.editLines();
        var problems = session.editProblems();
        if (lines.isEmpty()) out.ok(session.tr("edits.none"), false);
        for (int i = 0; i < lines.size(); i++) {
            var row = RoadGame.literal((i + 1) + ". ").append(lines.get(i));
            if (i < problems.size() && problems.get(i) != null) row.append(" - ").append(problems.get(i));
            out.ok(row, false);
        }
    }

    private static void report(Session session, Reply out, Component problem) {
        if (problem != null) {
            out.fail(problem);
            return;
        }
        session.afterChange(out);
    }

    // Dedicated servers may print raw translation keys. Load the mod's English strings for console output.
    private static volatile Map<String, Object> english;

    @SuppressWarnings("unchecked")
    public static String raw(String key) {
        var lang = english;
        if (lang == null) {
            lang = Map.of();
            String name = "assets/fourwindsroadworks/lang/en_us.json";
            var in = WorldPreview.class.getClassLoader().getResourceAsStream(name);
            if (in == null) in = WorldPreview.class.getResourceAsStream("/" + name);
            if (in != null) try (var reader = new java.io.InputStreamReader(in, StandardCharsets.UTF_8)) {
                lang = new com.google.gson.Gson().fromJson(reader, Map.class);
            } catch (IOException | RuntimeException e) {
                LOG.warn("Preview: could not read {}", name, e);
            }
            english = lang;
        }
        return String.valueOf(lang.getOrDefault(key, key));
    }

    public static String english(String key, Object... args) {
        String pattern = raw(key);
        var out = new StringBuilder();
        int next = 0;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            char d = i + 1 < pattern.length() ? pattern.charAt(i + 1) : 0;
            if (c == '%' && d == '%') {
                out.append('%');
                i++;
            } else if (c == '%' && d == 's') {
                out.append(argument(args, next++));
                i++;
            } else if (c == '%' && Character.isDigit(d) && i + 3 < pattern.length()
                    && pattern.startsWith("$s", i + 2)) {
                out.append(argument(args, d - '1'));
                i += 3;
            } else
                out.append(c);
        }
        return out.toString();
    }

    private static String argument(Object[] args, int i) {
        if (i < 0 || i >= args.length) return "";
        return args[i] instanceof Component c ? c.getString() : String.valueOf(args[i]);
    }

    private static long regionsWithData(Path root) {
        try (Stream<Path> files = Files.list(root.resolve("region"))) {
            return files.filter(p -> {
                try {
                    return Files.size(p) > 0;
                } catch (IOException e) {
                    return false;
                }
            }).count();
        } catch (IOException e) {
            return 0;
        }
    }

    /** {@code what} is internal. Clients should use the hit tests below. */
    public record Pick(String kind, int x, int z, Object what) {
        public boolean place() { return kind.equals("place"); }

        public boolean road() { return kind.equals("road"); }

        public boolean provisional() { return what instanceof Aim; }

        /** Use the centre of the road for both the rubber band and the planned connection. */
        public Pick snapped() {
            if (!road()) return this;
            var point = Session.spotOf(this);
            return new Pick(kind, point.x(), point.z(), what);
        }
    }

    private static final int HISTORY = 100;

    // A click before the local roads are ready keeps its fractional world position and hit radius.
    private record Aim(double u, double v, double blocksPerPixel, long key) {}

    private record Drawn(int generation, RoadNetwork network, List<Route> routes, List<Hub> hubs, Set<Long> ready) {}

    public static final class Session {
        static final String PNG = "fourwinds-preview.png";
        public final MinecraftServer server;
        public final ServerLevel level;
        public final Path root;
        private final Object freshDirectory;
        private final SavedPlan savedPlan;
        private final List<PlanEdits.Edit> original;

        public boolean savedWorld() { return savedPlan != null; }
        // Complete with true to create the world or false to return to the menu.
        public final CompletableFuture<Boolean> decision = new CompletableFuture<>();
        /** Width and height in pixels, north up. One pixel spans {@link WorldPreview#PIXEL} blocks. */
        public final int size = 2 * RADIUS / PIXEL;
        /** The block at the north-west corner of the map. */
        public final int minX, minZ;
        final Point spawn;
        private volatile Point spawnAt;
        public final AtomicInteger version = new AtomicInteger();
        private volatile Component status;
        private final boolean console;
        private volatile PreviewDrafts drafts;

        // Keep terrain samples separate from the shaded colours. Panning can evict and later resample a tile.
        private record Terrain(int stride, int[] cells) {}

        private final Map<Long, Terrain> groundTiles = new ConcurrentHashMap<>();
        private final Map<Long, int[]> colourTiles = new ConcurrentHashMap<>();
        // A replan can arrive between a refinement and the next colour publication.
        private final Map<Long, Terrain> unshaded = new HashMap<>();
        private volatile PreviewRelief relief;

        public void useRelief(PreviewRelief client) {
            if (adjustable && SAMPLE == 4 && EDGE == 64) relief = client;
        }

        // Only visible tiles need roads. The extra ring supplies rough ground for shore shading.
        private volatile Set<Long> wanted;
        private Set<Long> visible;
        private volatile Set<Long> priority = Set.of();
        private List<Pick> pinned = List.of();
        private volatile Map<Long, Integer> probes = Map.of();
        private volatile Set<Long> shadeOnly = Set.of();

        private record Tile(List<Hub> hubs, List<Route> routes) {}

        private final Map<Long, Tile> plannedTiles = new ConcurrentHashMap<>();
        // The locations are authoritative before detailed village streets or routes are available.
        private final Map<Long, List<Hub>> earlyPlaces = new ConcurrentHashMap<>();
        private int west = Integer.MIN_VALUE, east, north, south;
        private int shadeWest, shadeEast, shadeNorth, shadeSouth;
        private volatile int detail = 1;
        private final Map<String, Route> found = new ConcurrentHashMap<>();
        private volatile int lookX, lookZ;
        private volatile long movedAt;
        private final Object wake = new Object();
        private final PreviewMotion motion = new PreviewMotion();
        // Road bounds in block coordinates, ordered minX, minZ, maxX, maxZ.
        // Smoothed centre lines stored as alternating x and z coordinates.
        private final Map<Route, float[]> lines = new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private final Map<Route, String> routeKeys = new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private volatile Drawn drawn;
        private volatile boolean busy;
        private volatile boolean planFailed;
        private final AtomicInteger run = new AtomicInteger();
        private final List<PlanEdits.Edit> edits = new ArrayList<>();

        // Store the whole state before each action.
        // Clearing the plan or replacing several links must undo in one step.
        private record Snapshot(List<PlanEdits.Edit> list, Point spawn) {}

        private Point currentSpawn;
        private final ArrayDeque<Snapshot> history = new ArrayDeque<>();
        private List<PlanEdits.Edit> current = List.of();
        private final ArrayDeque<Snapshot> future = new ArrayDeque<>();
        // Edits used for the last plan.
        private List<PlanEdits.Edit> plannedEdits = List.of();
        private volatile Map<String, String> plannedWith = Map.of();
        /** Unblocks unattended checks when the first view is complete. */
        final CompletableFuture<Void> planned = new CompletableFuture<>();
        private final ThreadPoolExecutor pool;
        private final boolean adjustable;
        private volatile int cpuMode = 2;
        private int savedMode = 2;

        public boolean adjustableCpu() { return adjustable; }

        public int cpuMode() { return cpuMode; }

        public int workers() { return pool.getCorePoolSize(); }

        private int modeWorkers() {
            return PreviewTerrain.editorWorkers(Runtime.getRuntime().availableProcessors(), cpuMode);
        }

        // Resize the existing queue in place. Never interrupt or resubmit a route or invalidate the plan.
        public void cpuMode(int mode) {
            if (!adjustable || mode < 0 || mode > 4 || cpuMode == mode || decision.isDone()) return;
            cpuMode = mode;
            int count = modeWorkers();
            // Neighbouring modes may use the same number of threads but different scheduling.
            if (count == workers()) {
                synchronized (wake) {
                    wake.notifyAll();
                }
                return;
            }
            if (count > workers()) pool.setMaximumPoolSize(count);
            pool.setCorePoolSize(count);
            if (count < pool.getMaximumPoolSize()) pool.setMaximumPoolSize(count);
            synchronized (wake) {
                wake.notifyAll();
            }
        }

        public void saveCpuMode() {
            if (!adjustable || savedMode == cpuMode) return;
            try {
                Path file = RoadConfig.previewCpuFile();
                Files.createDirectories(file.getParent());
                Files.writeString(file, Integer.toString(cpuMode));
                savedMode = cpuMode;
            } catch (IOException e) {
                LOG.warn("Could not save editor CPU preference", e);
            }
        }

        private volatile List<Route> lastRoutes = List.of();

        Session(MinecraftServer server) { this(server, null); }

        private Session(MinecraftServer server, SavedPlan savedPlan) {
            this.server = server;
            this.savedPlan = savedPlan;
            this.level = server.overworld();
            this.root = server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            // Only Back on a brand-new world may delete the level directory.
            var settings = WorldSettings.current();
            freshDirectory = savedPlan == null && settings != null && !settings.existingSettings && freshFolder(root)
                    ? directoryKey()
                    : null;
            console = server.isDedicatedServer();
            status = tr("status.start");
            var network = RoadNetwork.of(level);
            if (savedWorld()) {
                // A player may have moved spawn. Only the map centre changes, never the seed-based network.
                var pos = RoadGame.savedSpawn(level);
                spawn = new Point(pos.getX(), pos.getZ());
            } else
                spawn = network.places.spawn;
            minX = spawn.x() - RADIUS;
            minZ = spawn.z() - RADIUS;
            lookX = spawn.x();
            lookZ = spawn.z();
            var start = new HashSet<Long>();
            for (int tx = Math.floorDiv(minX, RoadNetwork.TILE); tx <= Math.floorDiv(minX + 2 * RADIUS - 1,
                    RoadNetwork.TILE); tx++)
                for (int tz = Math.floorDiv(minZ, RoadNetwork.TILE); tz <= Math.floorDiv(minZ + 2 * RADIUS - 1,
                        RoadNetwork.TILE); tz++)
                    start.add(tile(tx, tz));
            visible = wanted = Set.copyOf(start);
            original = network.planEdits().list;
            edits.addAll(original);
            current = List.copyOf(edits);
            updateControls();
            plannedEdits = current;
            // Dedicated servers, explicit thread overrides and unattended checks keep their existing budgets.
            adjustable = !console && !AFTER && System.getProperty("fourwinds.preview.threads") == null
                    && System.getProperty("fourwinds.preview.autotest", "player").startsWith("player");
            if (adjustable) {
                Path file = RoadConfig.previewCpuFile();
                try {
                    if (Files.isRegularFile(file)) {
                        int mode = Integer.parseInt(Files.readString(file).trim());
                        if (mode >= 0 && mode <= 4) savedMode = cpuMode = mode;
                    }
                } catch (IOException | NumberFormatException e) {
                    LOG.warn("Using balanced editor CPU mode", e);
                }
            }
            int count = adjustable ? modeWorkers() : THREADS;
            pool = new ThreadPoolExecutor(count, count, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>(), r -> {
                var t = new Thread(r, "Four Winds preview");
                t.setDaemon(true);
                t.setPriority(previewPriority());
                return t;
            }) {
                @Override
                protected void beforeExecute(Thread thread, Runnable task) {
                    int priority = previewPriority();
                    if (thread.getPriority() != priority) thread.setPriority(priority);
                }

                @Override
                protected void afterExecute(Runnable task, Throwable failure) {
                    // A submitted future is now complete, even if its tile left the view.
                    synchronized (wake) {
                        wake.notifyAll();
                    }
                }
            };
        }

        private volatile boolean opening = true;
        private volatile PlanEdits.Edit connecting;

        public boolean connecting(Pick a, Pick b) {
            var edit = connecting;
            return edit != null && !planFailed && a != null && b != null && edit.at().x() == a.x()
                    && edit.at().z() == a.z()
                    && edit.to().x() == b.x() && edit.to().z() == b.z();
        }

        private int previewPriority() {
            if (!adjustable) return Thread.MIN_PRIORITY;
            // Prioritise the first frame and user edits over background refinement during world creation.
            if (cpuMode >= 2 && (opening || connecting != null || !priority.isEmpty() || checking.get() != 0))
                return Thread.NORM_PRIORITY;
            if (cpuMode < 3) return Thread.MIN_PRIORITY;
            return cpuMode == 4 ? Thread.NORM_PRIORITY : Thread.NORM_PRIORITY - 1;
        }

        private final AtomicInteger checking = new AtomicInteger();

        private void startEdit(Runnable job, String name) {
            checking.incrementAndGet();
            var thread = new Thread(() -> {
                try {
                    job.run();
                } finally {
                    checking.decrementAndGet();
                    synchronized (wake) {
                        wake.notifyAll();
                    }
                }
            }, name);
            thread.setDaemon(true);
            if (adjustable && cpuMode >= 3) thread.setPriority(Thread.NORM_PRIORITY + 1);
            thread.start();
        }

        // Long searches may occupy every map worker. Borrow the single foreground slot used for path checks and
        // retire this job with its batch.
        private Future<?> clickJob(int id, Runnable work) {
            var task = new java.util.concurrent.FutureTask<Void>(traced(id, work), null);
            startEdit(() -> {
                task.run();
                synchronized (wake) {
                    wake.notifyAll();
                }
            }, "Four Winds preview endpoint");
            return task;
        }

        private static long tile(int tx, int tz) { return (long) tx << 32 | tz & 0xFFFFFFFFL; }

        private static int tileX(long key) { return (int) (key >> 32); }

        private static int tileZ(long key) { return (int) key; }

        // Let active jobs finish populating shared caches. The planner checks for shutdown between steps.
        synchronized void close() {
            run.incrementAndGet();
            drafts = null;
            endpointSurface = surveySurface = null;
            busy = false;
            pool.shutdown();
            synchronized (wake) {
                wake.notifyAll();
            }
            var d = drawn;
            if (d != null) d.network.previewDetails(null);
            if (planning != null && (d == null || planning != d.network)) planning.previewDetails(null);
        }

        private RoadNetwork planning;
        public final Places.Villages villages = new Places.Villages();
        private volatile IntBinaryOperator endpointSurface, surveySurface;

        public void setEndpointSampler(IntBinaryOperator sampler) { endpointSurface = sampler; }

        public void setSurveySampler(IntBinaryOperator sampler) { surveySurface = sampler; }

        public IntBinaryOperator surfaceSampler(boolean endpoint) {
            return endpoint ? endpointSurface : surveySurface;
        }

        public PreviewGraph graph() { return villages.graph; }

        public Component status() { return status; }

        Component tr(String key, Object... args) {
            return console ? RoadGame.literal(english(T + key, args)) : RoadGame.translated(T + key, args);
        }

        public boolean busy() { return busy; }

        public boolean planFailed() { return planFailed; }

        // Bind the task to its own plan. Late completions can only touch that plan's hints.
        private Runnable traced(int id, Runnable task) {
            var current = drafts;
            return current != null && current.id == id ? current.track(task) : task;
        }

        /** Dotted links in GUI pixels. Never put these in a map texture, a pick or a saved plan. */
        public void drawDrafts(double u, double v, double span, int width, int height, PreviewDrafts.Dot dot) {
            var current = drafts;
            if (current != null && busy && !decision.isDone())
                current.draw(minX + u * PIXEL, minZ + v * PIXEL, width / (span * PIXEL), width, height, dot);
        }

        void replan() { replan(false); }

        // Set drawn when the edit only affects a hand-drawn path. The rest of the network can be reused.
        private synchronized void replan(boolean drawn) {
            if (pool.isShutdown()) return;
            int id = run.incrementAndGet();
            var client = relief;
            if (client != null) client.cancel();
            if (!console && !AFTER) drafts = new PreviewDrafts(id);
            synchronized (wake) {
                if (id > 1) motion.prioritize();
                wake.notifyAll();
            }
            busy = true;
            planFailed = false;
            status = tr("status.planning", "0");
            // Network construction reads both the current settings and edits.
            var now = List.copyOf(edits);
            var before = plannedEdits;
            plannedEdits = now;
            var next = new PlanEdits(now);
            var network = planning;
            boolean unchanged = adjustable && id > 1 && !now.equals(before)
                    && worldTexts().equals(plannedWith);
            boolean cuts = unchanged && !new PlanEdits(before).suppressed().equals(next.suppressed());
            boolean retained = drawn && !cuts && RoadNetwork.takeDrawnRoads(level, next);
            var revised = unchanged && !retained ? RoadNetwork.reconnect(level, network, next) : null;
            if ((id > 1 || AFTER) && !retained && revised == null) RoadNetwork.forget(level);
            var change = retained && adjustable && network != null && network == RoadNetwork.of(level)
                    && this.drawn != null && this.drawn.generation == id - 1 && this.drawn.network == network
                            ? network.pathChange(new PlanEdits(before))
                            : null;
            found.clear();
            if (change == null) {
                if (revised == null)
                    earlyPlaces.clear();
                else {
                    for (var entry : plannedTiles.entrySet())
                        if (wanted.contains(entry.getKey()))
                            earlyPlaces.put(entry.getKey(), entry.getValue().hubs);
                    planning = revised;
                    revised.previewDetails(villages);
                }
                plannedTiles.clear();
                if (revised != null) publish(revised, id);
            } else {
                // Advance the run id under the publication lock so a late tile cannot overwrite the new plan.
                var view = wanted;
                for (var entry : plannedTiles.entrySet()) {
                    long key = entry.getKey();
                    var tile = entry.getValue();
                    var routes = view.contains(key) ? network.updatePaths(change, tileX(key), tileZ(key), tile.routes)
                            : null;
                    if (routes == null) {
                        plannedTiles.remove(key);
                        continue;
                    }
                    if (routes != tile.routes) plannedTiles.put(key, new Tile(tile.hubs, routes));
                    for (Route r : routes)
                        found.putIfAbsent(previewKey(r), r);
                }
                publish(network, id);
            }
            var last = revised != null && !now.isEmpty() ? now.get(now.size() - 1) : null;
            var connection = last != null && last.type() == PlanEdits.Type.ROAD && !before.contains(last)
                    && RoadConfig.ROADS.get() ? last : null;
            connecting = connection;
            var thread = new Thread(() -> {
                try {
                    plan(id, connection);
                } catch (RuntimeException e) {
                    if (run.get() == id) {
                        LOG.warn("Preview: planning failed", e);
                        status = tr("status.failed");
                        planFailed = true;
                        busy = false;
                        planned.complete(null);
                    }
                }
            }, "Four Winds preview plan");
            thread.setPriority(previewPriority());
            thread.setDaemon(true);
            thread.start();
        }

        public void look(double u, double v, double span) { look(u, v, span, span, detail); }

        public void look(double u, double v, double span, boolean closeUp) { look(u, v, span, span, closeUp); }

        // The visible rectangle, plus just enough neighbours for shore shading. This runs every frame:
        // only rebuild the tile set when the view actually crosses a tile boundary.
        public void look(double u, double v, double width, double height, boolean closeUp) {
            look(u, v, width, height, closeUp ? 1 : 2);
        }

        public void look(double u, double v, double width, double height, int stride) {
            look(u, v, width, height, stride, false);
        }

        public void look(double u, double v, double width, double height, int stride, boolean dragging) {
            look(u, v, width, height, stride, dragging, 0, 0);
        }

        public void look(double u, double v, double width, double height, int stride, boolean dragging, int padX,
                int padZ) {
            if (stride < 1 || stride > 8 || (stride & (stride - 1)) != 0 || EDGE % stride != 0) stride = 1;
            int margin = (DEEP + 1) * SAMPLE;
            int x0 = (int) Math.floor(minX + u * PIXEL), z0 = (int) Math.floor(minZ + v * PIXEL);
            int x1 = (int) Math.ceil(minX + (u + width) * PIXEL), z1 = (int) Math.ceil(minZ + (v + height) * PIXEL);
            int l = Math.floorDiv(x0, RoadNetwork.TILE), r = Math.floorDiv(x1 - 1, RoadNetwork.TILE);
            int t = Math.floorDiv(z0, RoadNetwork.TILE), b = Math.floorDiv(z1 - 1, RoadNetwork.TILE);
            // Extra coverage belongs only to the ground pass. Never request routes for the gutter.
            int sl = Math.floorDiv(x0 - margin - padX, RoadNetwork.TILE),
                    sr = Math.floorDiv(x1 + margin + padX - 1, RoadNetwork.TILE);
            int st = Math.floorDiv(z0 - margin - padZ, RoadNetwork.TILE),
                    sb = Math.floorDiv(z1 + margin + padZ - 1, RoadNetwork.TILE);
            int cx = x0 + (x1 - x0) / 2, cz = z0 + (z1 - z0) / 2;
            boolean same = west == l && east == r && north == t && south == b && detail == stride
                    && shadeWest == sl && shadeEast == sr && shadeNorth == st && shadeSouth == sb;
            if (!same || lookX != cx || lookZ != cz) {
                movedAt = System.nanoTime();
                lookX = cx;
                lookZ = cz;
            }
            if (same) {
                // Wheel and small drag gestures can end entirely within the same tile set.
                if (adjustable) synchronized (wake) {
                    if (motion.update(u, v, width, height, dragging, System.nanoTime())) wake.notifyAll();
                }
                return;
            }
            var hints = drafts;
            if (hints != null && west != Integer.MIN_VALUE) hints.clear();
            west = l;
            east = r;
            north = t;
            south = b;
            shadeWest = sl;
            shadeEast = sr;
            shadeNorth = st;
            shadeSouth = sb;
            var next = new HashSet<Long>();
            var marginTiles = new HashSet<Long>();
            for (int tx = sl; tx <= sr; tx++)
                for (int tz = st; tz <= sb; tz++)
                    (tx >= l && tx <= r && tz >= t && tz <= b ? next : marginTiles).add(tile(tx, tz));
            synchronized (wake) {
                if (adjustable) motion.update(u, v, width, height, dragging, System.nanoTime());
                detail = stride;
                shadeOnly = Set.copyOf(marginTiles);
                visible = Set.copyOf(next);
                wanted = withClicks();
                wake.notifyAll();
            }
        }

        // The client may use the immutable view to precompute density. No extra world reads on the render thread.
        public int noiseSpacing() { return Math.min(16, SAMPLE * detail); }

        // Panning can bring back a completed tile. An unfinished route only needs the search grid until the
        // detailed terrain is requested.
        public boolean awaitsNoise(long key, int spacing) {
            return needsDetail(key, detail) || spacing == 16 && !plannedTiles.containsKey(key);
        }

        public boolean deferNoise() {
            // Collect the last dispatch even when the plan no longer needs more samples.
            return adjustable && priority.isEmpty() && (!busy && checking.get() == 0
                    || motion.remaining(System.nanoTime(), cpuMode) > 0);
        }

        public Set<Long> noiseView() { return wanted == null ? Set.of() : wanted; }

        public java.util.function.LongUnaryOperator noiseDistance() {
            var clicks = priority;
            int x = lookX, z = lookZ;
            return key -> clicks.contains(key) ? -1 : fromLook(key, x, z);
        }

        private Set<Long> withClicks() {
            if (priority.isEmpty()) return visible;
            var keys = new HashSet<>(visible);
            keys.addAll(priority);
            return Set.copyOf(keys);
        }

        /** Only committed pointer clicks pin a tile. A hover or a pan never adds work here. */
        public void focusClicks(Pick first, Pick second) {
            if (!adjustable) return;
            var keys = new HashSet<Long>();
            var points = new ArrayList<Pick>(2);
            if (first != null && first.what() instanceof Aim a) {
                keys.add(a.key);
                points.add(first);
            }
            if (second != null && second.what() instanceof Aim b) {
                keys.add(b.key);
                points.add(second);
            }
            synchronized (wake) {
                if (points.equals(pinned)) return;
                pinned = List.copyOf(points);
                priority = Set.copyOf(keys);
                wanted = withClicks();
                wake.notifyAll();
            }
        }

        // Probe the exact endpoints before the tile is ready. Don't put partial results in the tile cache.
        private void probeClicks(List<Pick> points, int stride) {
            if (points.isEmpty()) {
                probes = Map.of();
                return;
            }
            var next = new HashMap<Long, Integer>();
            for (var point : points) {
                long key = PreviewTerrain.sampleKey(point.x(), point.z(), SAMPLE * stride);
                Integer value = probes.get(key);
                if (value == null) value = GroundSurvey.of(level).estimateOnce(tileX(key), tileZ(key));
                next.put(key, value);
            }
            probes = Map.copyOf(next);
        }

        private static long fromLook(long key, int lookX, int lookZ) {
            long dx = tileX(key) * (long) RoadNetwork.TILE + RoadNetwork.TILE / 2 - lookX,
                    dz = tileZ(key) * (long) RoadNetwork.TILE + RoadNetwork.TILE / 2 - lookZ;
            return dx * dx + dz * dz;
        }

        // Process visible tiles from the centre out. A new run supersedes the old one.
        private void plan(int id, PlanEdits.Edit connection) {
            long start = System.nanoTime();
            if (run.get() != id) return;
            var network = RoadNetwork.of(level);
            var settings = worldTexts();
            synchronized (this) {
                if (run.get() != id) return;
                planning = network;
                network.previewDetails(villages);
                plannedWith = settings;
            }
            int sea = level.getSeaLevel();
            var batch = network.new PreviewBatch();
            var running = new HashMap<String, Future<?>>();
            // Spawn is known before the screen size.
            // Sample it first so the map has something to show during startup.
            if (adjustable && id == 1) {
                long key = tile(Math.floorDiv(spawn.x(), RoadNetwork.TILE), Math.floorDiv(spawn.z(), RoadNetwork.TILE));
                job(id, network, batch, 'g', key);
                if (run.get() != id) return;
                if (colourTiles.containsKey(key)) publish(network, id);
            }
            if (adjustable) synchronized (wake) {
                while (!motion.seen() && run.get() == id) {
                    try {
                        wake.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                if (run.get() != id) return;
            }
            // Schedule surveys, links and detail tiles in passes.
            // Each pass takes a fresh view of the pending clicks.
            Runnable linkReady = () -> {
                synchronized (wake) {
                    wake.notifyAll();
                }
            };
            Runnable helpClicks = () -> {
                long begin = System.nanoTime();
                batch.helpClicks(() -> run.get() == id && !priority.isEmpty() && !decision.isDone());
                T_ROUTES.addAndGet(System.nanoTime() - begin);
            };
            int helperId = 0;
            Future<?> foreground = null;
            if (connection != null) {
                running.put("rConnection", pool.submit(traced(id, () -> {
                    if (run.get() != id || decision.isDone() || !network.previewRoads()) return;
                    for (Route r : network.firstConnection(connection)) {
                        for (long key : wanted)
                            if (RoadNetwork.visibleConnection(connection, r, tileX(key), tileZ(key))) {
                                if (wanted.contains(key)) accept(id, r);
                                break;
                            }
                    }
                })));
                if (workers() >= 3) {
                    var first = running.get("rConnection");
                    running.put("rFork", pool.submit(traced(id, () -> {
                        if (run.get() == id && !decision.isDone()) network.otherFork(connection);
                    })));
                    var probe = network.forkProbes(connection, () -> run.get() == id && !first.isDone()
                            && !decision.isDone() && priority.isEmpty());
                    int helpers = Math.min(workers() - 2, 4);
                    for (int i = 0; i < helpers; i++)
                        running.put("rStem" + i, pool.submit(traced(id, probe)));
                }
            }
            if (!console && !AFTER && id == 1 && (adjustable ? workers() : THREADS) > 1 && RoadConfig.ROADS.get()) {
                running.put("rSpawn", pool.submit(traced(id, () -> {
                    if (adjustable && (motion.remaining(System.nanoTime(), cpuMode) > 0 ||
                            !wanted.contains(tile(Math.floorDiv(spawn.x(), RoadNetwork.TILE),
                                    Math.floorDiv(spawn.z(), RoadNetwork.TILE)))))
                        return;
                    if (run.get() == id && network.previewRoads())
                        for (Route r : network.firstLink(spawn,
                                () -> run.get() == id && priority.isEmpty() && checking.get() == 0))
                            accept(id, r);
                })));
            }
            var changed = new HashSet<Long>();
            var again = new HashSet<Long>();
            var updates = new HashMap<Long, Terrain>();
            boolean dirty = false;
            PreviewRelief.Batch shading = null;
            List<Pick> sampled = null;
            int sampledStride = 0;
            synchronized (this) {
                changed.addAll(unshaded.keySet());
            }
            long shownAt = 0;
            Set<Long> ordered = null, covered = null;
            int orderedX = 0, orderedZ = 0;
            var order = new ArrayList<Long>();
            var roadOrder = new ArrayList<Long>();
            int publishedRoads = 0, reported = -1;
            boolean assist = !adjustable && ASSIST && !console && !AFTER && id == 1;
            while (run.get() == id) {
                boolean connected = false;
                for (var it = running.entrySet().iterator(); it.hasNext();) {
                    var job = it.next();
                    if (!job.getValue().isDone()) continue;
                    it.remove();
                    try {
                        job.getValue().get();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (java.util.concurrent.CancellationException e) {
                        return;
                    } catch (java.util.concurrent.ExecutionException e) {
                        if (run.get() == id) throw new IllegalStateException(e.getCause());
                        return;
                    }
                    String name = job.getKey();
                    if (name.equals("rConnection")) connected = true;
                    if (name.charAt(0) == 'g' || name.charAt(0) == 'f')
                        changed.add(Long.parseLong(name.substring(1)));
                    else
                        changed.add(Long.MIN_VALUE);
                }
                if (run.get() != id || adjustable && decision.isDone()) return;
                if (connected) {
                    // Publish the complete connection or its refusal before spending time on lighting.
                    publishedRoads = found.size();
                    publish(network, id);
                    shownAt = System.nanoTime();
                    synchronized (this) {
                        if (run.get() == id) connecting = null;
                    }
                }
                Set<Long> view, marginTiles, clicks;
                List<Pick> points;
                boolean deferred;
                int stride;
                synchronized (wake) {
                    view = wanted;
                    marginTiles = shadeOnly;
                    clicks = priority;
                    points = pinned;
                    stride = detail;
                    deferred = adjustable && motion.remaining(System.nanoTime(), cpuMode) > 0;
                }
                if (points != sampled || stride != sampledStride) {
                    probeClicks(points, stride);
                    sampled = points;
                    sampledStride = stride;
                }
                // Use one consistent limit per pass, even if the player moves the slider mid-pass.
                int workers = workers();
                int mode = adjustable ? cpuMode : 0;
                if (opening && (id > 1 || groundTiles.size() >= 48 || groundTiles.keySet().containsAll(view)))
                    opening = false;
                batch.scheduling(adjustable ? linkReady : null, clicks, workers > 1 && mode >= 2 ? visible : Set.of(),
                        lookX, lookZ);
                int earlyRoads = PreviewTerrain.earlyRoads(workers, mode);
                int jobLimit = adjustable ? workers : earlyRoads > 0 ? workers + 1 : 2 * workers;
                if (adjustable) {
                    Thread planner = Thread.currentThread();
                    int priority = previewPriority();
                    if (planner.getPriority() != priority) planner.setPriority(priority);
                }
                // One extra slot serves clicks that arrive while all map workers are busy.
                if (!clicks.isEmpty() && running.size() >= jobLimit && (foreground == null || foreground.isDone())
                        && workers > 1 && workers < Runtime.getRuntime().availableProcessors()) {
                    // A full tile needs 4096 samples.
                    // The two probes suffice on land, but snapping needs the road first.
                    for (int pass = 0; pass < 2 && (foreground == null || foreground.isDone()); pass++) {
                        char kind = pass == 0 ? 'r' : 'f';
                        for (long key : clicks) {
                            if (kind == 'r') {
                                if (batch.waiting(key) || plannedTiles.containsKey(key)
                                        || running.containsKey("r" + key))
                                    continue;
                            } else if (!plannedTiles.containsKey(key)
                                    || !needsDetail(key, stride) || running.containsKey("g" + key)
                                    || running.containsKey("f" + key))
                                continue;
                            foreground = clickJob(id, () -> {
                                if (priority.contains(key)) job(id, network, batch, kind, key);
                            });
                            running.put(kind + "" + key, foreground);
                            break;
                        }
                    }
                    if ((foreground == null || foreground.isDone()) && batch.urgent()) {
                        foreground = clickJob(id, helpClicks);
                        running.put("link" + helperId++, foreground);
                    }
                }
                if (running.size() < jobLimit) {
                    if (view != ordered || adjustable && !deferred && (lookX != orderedX || lookZ != orderedZ)) {
                        ordered = view;
                        order.clear();
                        order.addAll(view);
                        // Keep the comparator stable even while the player pans.
                        int cx = lookX, cz = lookZ;
                        orderedX = cx;
                        orderedZ = cz;
                        order.sort(Comparator.comparingLong(k -> fromLook(k, cx, cz)));
                        // Neighbours can share a pending link.
                        // Keep the margin used for shading out of the route queue.
                        roadOrder.clear();
                        roadOrder.addAll(order);
                        order.addAll(marginTiles);
                    }
                    // Reserve a slot for the first terrain sample even
                    // if a click arrived before the first frame.
                    if (!clicks.isEmpty() && groundTiles.isEmpty() && !roadOrder.isEmpty()
                            && running.keySet().stream().noneMatch(k -> k.startsWith("g") || k.startsWith("f"))) {
                        long centre = roadOrder.get(0);
                        running.put("g" + centre, pool.submit(traced(id, () -> job(id, network, batch, 'g', centre))));
                    }
                    // After a pan both endpoints may be blank.
                    // Queue the short 8 × 8 surveys before the long searches.
                    for (long key : clicks) {
                        if (running.size() >= jobLimit) break;
                        if (!groundTiles.containsKey(key) && PreviewTerrain.freeToSample(running, key))
                            running.put("g" + key, pool.submit(traced(id, () -> job(id, network, batch, 'g', key))));
                    }
                    // Snapping to the centre of a road can move a click over water.
                    for (long key : clicks) {
                        if (running.size() >= jobLimit) break;
                        if (plannedTiles.containsKey(key) && needsDetail(key, stride) && !running.containsKey("g" + key)
                                && !running.containsKey("f" + key))
                            running.put("f" + key, pool.submit(traced(id, () -> job(id, network, batch, 'f', key))));
                        if (running.size() < jobLimit && !batch.waiting(key) && !plannedTiles.containsKey(key)
                                && !running.containsKey("r" + key))
                            running.put("r" + key, pool.submit(traced(id, () -> job(id, network, batch, 'r', key))));
                    }
                    // The link blocking a click may belong to another tile.
                    if (!clicks.isEmpty() && batch.urgent()) {
                        int slots = Math.min(jobLimit - running.size(), batch.queued());
                        for (int i = 0; i < slots; i++)
                            running.put("link" + helperId++, pool.submit(traced(id, helpClicks)));
                    }
                    // Leave capacity for missing click dependencies while work is in flight. When the queue
                    // drains, resume normal scheduling.
                    boolean focus = (!clicks.isEmpty() || checking.get() != 0) && !running.isEmpty();
                    // Start independent routes while the first terrain samples run.
                    if (!focus && !deferred && earlyRoads > 0 && RoadConfig.ROADS.get() && batch.queued() < workers) {
                        for (String key : running.keySet())
                            if (key.charAt(0) == 'r' || key.charAt(0) == 'l') earlyRoads--;
                        for (long key : roadOrder) {
                            if (earlyRoads <= 0 || running.size() >= jobLimit) break;
                            if (batch.waiting(key) || plannedTiles.containsKey(key) || running.containsKey("r" + key))
                                continue;
                            running.put("r" + key, pool.submit(traced(id, () -> job(id, network, batch, 'r', key))));
                            earlyRoads--;
                        }
                    }
                    // Show nearby places before their links finish. A zoomed-out map could otherwise queue
                    // hundreds of village searches at once.
                    boolean placesFirst = adjustable && roadOrder.size() <= 96;
                    for (int pass = 0; pass < (focus ? 0 : deferred ? 1 : 4) && running.size() < jobLimit; pass++) {
                        if (pass == 1 && !placesFirst) continue;
                        // Work on a full wave of registered links before opening still more tiles.
                        // Drain the tail even after a switch from a fast mode to a single worker.
                        int queued = batch.queued();
                        if (queued > 0 && adjustable && (pass == 2 && queued >= workers || pass == 3)) {
                            boolean terrain = mode == 3 && roadOrder.stream().anyMatch(k -> needsDetail(k, stride));
                            int help = mode < 3 ? Math.min(jobLimit - running.size(), queued)
                                    : PreviewTerrain.helpers(mode, jobLimit - running.size(), queued, terrain);
                            for (int i = 0; i < help; i++) {
                                running.put("link" + helperId++, pool.submit(traced(id, () -> {
                                    long begin = System.nanoTime();
                                    batch.help(mode == 4 ? 12 : 4, () -> run.get() == id && cpuMode == mode &&
                                            (motion.remaining(System.nanoTime(), mode) == 0 || !priority.isEmpty())
                                            && !decision.isDone());
                                    T_ROUTES.addAndGet(System.nanoTime() - begin);
                                })));
                            }
                        }
                        int passLimit = jobLimit;
                        if (mode == 3 && pass == 2 && workers > 1
                                && roadOrder.stream().anyMatch(k -> needsDetail(k, stride)))
                            passLimit--;
                        for (long key : pass == 1 || pass == 2 ? roadOrder : order) {
                            if (running.size() >= passLimit) break;
                            char kind = pass == 0 ? 'g' : pass == 1 ? 'h' : pass == 2 ? 'r' : 'f';
                            boolean need = switch (kind) {
                                case 'g' -> !groundTiles.containsKey(key) && !running.containsKey("f" + key);
                                case 'h' -> !earlyPlaces.containsKey(key) && !plannedTiles.containsKey(key)
                                        && !running.containsKey("r" + key) && !batch.waiting(key);
                                case 'r' -> !batch.waiting(key) && !plannedTiles.containsKey(key);
                                default -> view.contains(key) && needsDetail(key, stride);
                            };
                            // A detail pass needs its tile's rough samples first.
                            if (!need || running.containsKey(kind + "" + key)
                                    || kind == 'f' && running.containsKey("g" + key))
                                continue;
                            running.put(kind + "" + key,
                                    pool.submit(traced(id, () -> job(id, network, batch, kind, key))));
                        }
                    }
                }
                // Village searches can occupy the entire pool. Only the coordinator submits jobs, so it can
                // fill in missing terrain during a wait.
                boolean filled = false;
                if (adjustable && workers > 1 && covered != view && running.size() >= jobLimit &&
                        running.keySet().stream().anyMatch(k -> k.startsWith("r") || k.startsWith("link"))) {
                    long until = System.nanoTime() + 3_000_000L;
                    int count = 0;
                    for (var keys : List.of(clicks, view, marginTiles)) {
                        for (long key : keys == view && view == ordered ? roadOrder : keys) {
                            if (wanted != view || run.get() != id || decision.isDone()) break;
                            if (groundTiles.containsKey(key) || !PreviewTerrain.freeToSample(running, key)) continue;
                            job(id, network, batch, 'g', key);
                            changed.add(key);
                            filled = true;
                            if (++count == 2 || System.nanoTime() >= until) break;
                        }
                        if (filled) break;
                    }
                    if (!filled) covered = view;
                }
                if (!running.isEmpty() || deferred) {
                    int all = 4 * view.size(), left = 0;
                    for (long key : view) {
                        if (!groundTiles.containsKey(key)) left++;
                        if (needsDetail(key, stride)) left++;
                        if (!plannedTiles.containsKey(key)) left += 2;
                    }
                    if (!busy && (left != 0 || !running.isEmpty())) {
                        busy = true;
                        start = System.nanoTime();
                        reported = -1;
                    }
                    int progress = (all - left) * 100 / Math.max(1, all);
                    if (busy && progress != reported) {
                        reported = progress;
                        status = tr("status.planning", String.valueOf(progress));
                    }
                }
                long now = System.nanoTime();
                // Each lighting pass also reads eight neighbours. Batch updates while the click is pending,
                // except for the endpoints and first road.
                boolean firstRoad = adjustable && publishedRoads == 0 && !found.isEmpty();
                long interval = adjustable && deferred ? 40_000_000L
                        : adjustable && (!clicks.isEmpty() || checking.get() != 0) ? 120_000_000L
                                : adjustable && filled ? 40_000_000L
                                        : adjustable && (publishedRoads < 3 || mode >= 3) ? 65_000_000L : 180_000_000L;
                // A subscriber may have completed inside a helper that is still running.
                // Don't hold an exact hit test for the next periodic map refresh.
                boolean endpoint = false;
                var current = drawn;
                for (long key : clicks)
                    if (plannedTiles.containsKey(key) &&
                            (current == null || current.generation != id || !current.ready.contains(key))) {
                        endpoint = true;
                        break;
                    }
                if (!changed.isEmpty()) {
                    dirty = true;
                    synchronized (this) {
                        if (run.get() != id) return;
                        for (long key : changed)
                            if (key != Long.MIN_VALUE) {
                                var next = unshaded.get(key);
                                if (next == null) continue;
                                updates.put(key, next);
                                for (int dx = -1; dx <= 1; dx++)
                                    for (int dz = -1; dz <= 1; dz++)
                                        again.add(tile(tileX(key) + dx, tileZ(key) + dz));
                            }
                    }
                    changed.clear();
                }
                var client = relief;
                boolean due = firstRoad || running.isEmpty() || now - shownAt > interval;
                // A click can arrive during sampling. Check again before starting a lighting pass.
                boolean urgent = adjustable && !running.isEmpty()
                        && (opening || connecting != null || !priority.isEmpty() || checking.get() != 0);
                if (urgent && (endpoint || due && (dirty || publishedRoads != found.size()))) {
                    // The first colours are already visible. Keep tiles marked for lighting across replans
                    // until the click completes.
                    dirty = false;
                    publishedRoads = found.size();
                    publish(network, id);
                    shownAt = System.nanoTime();
                } else if (endpoint
                        || due && (dirty || !urgent && !again.isEmpty() || publishedRoads != found.size())) {
                    long c0 = System.nanoTime();
                    boolean ready = shading != null && client != null && client.retire(shading);
                    if (ready && !client.check(shading, Session::referenceColour)) {
                        LOG.warn("Preview: GPU relief differs from CPU, using CPU for this map");
                        ready = false;
                    }
                    for (var keys = again.iterator(); keys.hasNext();) {
                        if (run.get() != id) return;
                        if (adjustable && (!priority.isEmpty() && clicks.isEmpty()
                                || checking.get() != 0 && !running.isEmpty()))
                            break;
                        long key = keys.next();
                        var result = ready ? client.take(shading, key, interpolate(key), this::ground) : null;
                        colour(key, sea, id, result);
                        keys.remove();
                    }
                    if (again.isEmpty()) {
                        synchronized (this) {
                            if (run.get() != id) return;
                            for (var e : updates.entrySet())
                                unshaded.remove(e.getKey(), e.getValue());
                        }
                        updates.clear();
                    }
                    shading = null;
                    dirty = false;
                    letGo();
                    long c1 = System.nanoTime();
                    publishedRoads = found.size();
                    publish(network, id);
                    T_COLOUR.addAndGet(c1 - c0);
                    T_PUBLISH.addAndGet(System.nanoTime() - c1);
                    shownAt = System.nanoTime();
                } else if (client != null && client.enabled() && shading == null
                        && again.size() >= 4 && interval - (now - shownAt) >= 25_000_000L) {
                    // Never delay a scheduled publication waiting for the client.
                    var keys = new ArrayList<Long>();
                    for (long key : again)
                        if (groundTiles.containsKey(key)) {
                            keys.add(key);
                            if (keys.size() == PreviewRelief.MAX) break;
                        }
                    if (keys.size() >= 4) {
                        var next = new PreviewRelief.Batch(sea, keys.size());
                        for (long key : keys)
                            next.add(key, interpolate(key), this::ground);
                        synchronized (this) {
                            if (run.get() == id && client.offer(next)) shading = next;
                        }
                    }
                }
                if (running.isEmpty()) {
                    if (wanted != view || !again.isEmpty()) continue;
                    if (deferred) {
                        // Always rescan at full detail after a coarse pass,
                        // even when publication crossed the deadline.
                        synchronized (wake) {
                            long delay = motion.remaining(System.nanoTime(), cpuMode);
                            if (delay > 0 && wanted == view && run.get() == id) {
                                try {
                                    wake.wait(delay / 1_000_000L, (int) (delay % 1_000_000L));
                                } catch (InterruptedException e) {
                                    Thread.currentThread().interrupt();
                                    return;
                                }
                            }
                        }
                        continue;
                    }
                    if (batch.queued() > 0) continue;
                    if (busy) finished(start, id);
                    synchronized (wake) {
                        try {
                            if (wanted == view && run.get() == id) wake.wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    continue;
                }
                // With only roads in flight, the coordinator can sample one detail tile without racing another
                // sampler. Release wake first.
                if (assist && !planned.isDone() && movedAt != 0 && now - movedAt >= 250_000_000L
                        && running.size() == jobLimit
                        && running.keySet().stream().allMatch(name -> name.charAt(0) == 'r')) {
                    for (long key : order)
                        if (view.contains(key) && needsDetail(key, stride)) {
                            if (view == wanted && run.get() == id && !decision.isDone()) {
                                job(id, network, batch, 'f', key);
                                changed.add(key);
                            }
                            break;
                        }
                }
                synchronized (wake) {
                    // A job can finish between the completion scan and this wait.
                    if (run.get() != id || wanted != view || running.values().stream().anyMatch(Future::isDone))
                        continue;
                    try {
                        wake.wait(filled ? 6 : 40);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }

        // Tile jobs use 'g' for rough terrain, 'h' for places, 'r' for roads and 'f' for detail.
        private void job(int id, RoadNetwork network, RoadNetwork.PreviewBatch batch, char kind, long key) {
            if (run.get() != id || !(wanted.contains(key) || kind == 'g' && shadeOnly.contains(key))) return;
            // A queued job may have been submitted before the user moved. Leave active caches alone.
            if (kind != 'g' && adjustable && !priority.contains(key)
                    && motion.remaining(System.nanoTime(), cpuMode) > 0)
                return;
            int tx = tileX(key), tz = tileZ(key);
            long t0 = System.nanoTime();
            switch (kind) {
                case 'g' -> {
                    sampleGround(id, tx, tz, false);
                    T_GROUND.addAndGet(System.nanoTime() - t0);
                }
                case 'f' -> {
                    sampleGround(id, tx, tz, true);
                    T_GROUND.addAndGet(System.nanoTime() - t0);
                }
                case 'h' -> locate(id, network, key);
                default -> {
                    if (plannedTiles.containsKey(key)) return;
                    if (adjustable && !earlyPlaces.containsKey(key)) {
                        locate(id, network, key);
                        if (run.get() != id || !wanted.contains(key)) return;
                        List<Pick> targets;
                        synchronized (wake) {
                            targets = pinned;
                        }
                        boolean resolved = false, unresolved = false;
                        for (var target : targets) {
                            if (!(target.what() instanceof Aim aim) || aim.key() != key) continue;
                            var place = settlement(target);
                            if (place == null)
                                unresolved = true;
                            else {
                                resolved = true;
                                if (place.what() instanceof Hub h && h.kind() == Kind.VILLAGE) network.places.layout(h);
                            }
                        }
                        // A settlement centre takes precedence over roads. Defer this tile while the other
                        // endpoint or the edit is pending.
                        if (resolved && !unresolved && (!priority.isEmpty() || checking.get() != 0)) return;
                        if (run.get() != id || !wanted.contains(key)) return;
                        t0 = System.nanoTime();
                    }
                    // The last link can finish on another worker after the player has panned. Check the plan
                    // and view again inside the callback.
                    java.util.function.Consumer<List<Route>> complete = routes -> {
                        if (run.get() != id || !wanted.contains(key)) return;
                        long t1 = System.nanoTime();
                        var hubs = earlyPlaces.get(key);
                        if (hubs == null) hubs = placesOf(network, tx, tz);
                        // Isolated villages still need streets after their tile is complete.
                        for (Hub h : hubs)
                            if (h.kind() == Kind.VILLAGE) network.places.layout(h);
                        long hubTime = System.nanoTime() - t1;
                        T_HUBS.addAndGet(hubTime);
                        // The worker invoking the callback records its batch below.
                        T_ROUTES.addAndGet(-hubTime);
                        synchronized (this) {
                            if (run.get() != id || !wanted.contains(key)) return;
                            for (Route r : routes)
                                found.putIfAbsent(previewKey(r), r);
                            plannedTiles.put(key, new Tile(hubs, routes));
                            earlyPlaces.remove(key);
                        }
                        if (priority.contains(key)) synchronized (wake) {
                            wake.notifyAll();
                        }
                    };
                    if (network.previewRoads()) {
                        batch.tile(key, tx, tz, () -> run.get() == id && wanted.contains(key),
                                adjustable || found.size() < 12 ? r -> {
                                    if (wanted.contains(key)) accept(id, r);
                                } : null, complete);
                    } else
                        complete.accept(List.of());
                    T_ROUTES.addAndGet(System.nanoTime() - t0);
                }
            }
        }

        private void locate(int id, RoadNetwork network, long key) {
            long start = System.nanoTime();
            var places = placesOf(network, tileX(key), tileZ(key));
            synchronized (this) {
                if (id == run.get() && wanted.contains(key) && !plannedTiles.containsKey(key))
                    earlyPlaces.put(key, places);
            }
            T_HUBS.addAndGet(System.nanoTime() - start);
        }

        private String previewKey(Route route) {
            // One immutable route can be delivered once per tile, again at tile completion,
            // and again on eviction. A weak key lets its fingerprint go with the route.
            return adjustable ? routeKeys.computeIfAbsent(route, WorldPreview::signature) : signature(route);
        }

        private synchronized void accept(int id, Route route) {
            if (run.get() == id) found.putIfAbsent(previewKey(route), route);
        }

        private synchronized void finished(long start, int id) {
            if (run.get() != id) return;
            long took = (System.nanoTime() - start) / 1_000_000;
            var list = new ArrayList<>(found.values());
            lastRoutes = list;
            var counts = new TreeMap<String, Integer>();
            for (Route r : list)
                counts.merge(r.tier().name(), 1, Integer::sum);
            long reach = 0;
            for (long key : plannedTiles.keySet()) {
                long x0 = tileX(key) * (long) RoadNetwork.TILE - spawn.x(),
                        z0 = tileZ(key) * (long) RoadNetwork.TILE - spawn.z();
                reach = Math.max(reach, Math.max(Math.max(Math.abs(x0), Math.abs(x0 + RoadNetwork.TILE)),
                        Math.max(Math.abs(z0), Math.abs(z0 + RoadNetwork.TILE))));
            }
            status = tr("status.done", String.valueOf(list.size()),
                    String.valueOf(Math.max(1, Math.round(reach / 1000f))),
                    String.format(Locale.ROOT, "%.1f", took / 1000.0));
            LOG.info(
                    "Preview before: {} tiles, {} threads, {} routes {}, planned in {} ms, {} changes, {} chunks loaded",
                    plannedTiles.size(),
                    workers(), list.size(), counts, took, edits.size(), level.getChunkSource().getLoadedChunksCount());
            LOG.info(
                    "Preview timing: ground {} ms, routes {} ms, hubs {} ms (thread time), colour {} ms, publish {} ms (plan thread)",
                    T_GROUND.getAndSet(0) / 1_000_000, T_ROUTES.getAndSet(0) / 1_000_000,
                    T_HUBS.getAndSet(0) / 1_000_000,
                    T_COLOUR.getAndSet(0) / 1_000_000, T_PUBLISH.getAndSet(0) / 1_000_000);
            busy = false;
            boolean first = !planned.isDone();
            planned.complete(null);
            String dumpTo = System.getProperty("fourwinds.preview.dump");
            if (first && dumpTo != null) dump(Path.of(dumpTo));
        }

        private List<Hub> placesOf(RoadNetwork network, int tx, int tz) {
            int x0 = tx * RoadNetwork.TILE, z0 = tz * RoadNetwork.TILE, half = RoadNetwork.TILE / 2;
            var out = new ArrayList<Hub>();
            for (Hub h : network.places.hubs(new Point(x0 + half, z0 + half), half * 3 / 2)) {
                int x = h.center().x(), z = h.center().z();
                if (x >= x0 && z >= z0 && x < x0 + RoadNetwork.TILE && z < z0 + RoadNetwork.TILE) out.add(h);
            }
            return out;
        }

        private static final int KEEP_TILES = 1280;

        private void letGo() {
            earlyPlaces.keySet().removeIf(key -> !wanted.contains(key));
            if (groundTiles.size() <= KEEP_TILES && plannedTiles.size() <= KEEP_TILES) return;
            var view = wanted;
            var keys = new HashSet<Long>(groundTiles.keySet());
            keys.addAll(plannedTiles.keySet());
            var all = new ArrayList<Long>(keys);
            all.removeIf(view::contains);
            int cx = lookX, cz = lookZ;
            all.sort(Comparator.<Long>comparingLong(k -> fromLook(k, cx, cz)).reversed());
            // Drop the associated roads and places as well. An adjacent retained tile may still
            // reference the same road, so rebuild the union only after an eviction batch.
            synchronized (this) {
                boolean evicted = false;
                for (int i = 0; i < all.size()
                        && Math.max(groundTiles.size(), plannedTiles.size()) > KEEP_TILES * 9 / 10; i++) {
                    long key = all.get(i);
                    if (wanted.contains(key) || shadeOnly.contains(key)) continue;
                    groundTiles.remove(key);
                    unshaded.remove(key);
                    colourTiles.remove(key);
                    evicted |= plannedTiles.remove(key) != null;
                }
                if (evicted) {
                    found.clear();
                    for (var tile : plannedTiles.values())
                        for (Route r : tile.routes)
                            found.putIfAbsent(previewKey(r), r);
                }
            }
        }

        private void publish(RoadNetwork network, int id) {
            // Publish the tile and its routes together. Resolving a click against an empty background could
            // miss the road under the pointer.
            var ready = Set.copyOf(plannedTiles.keySet());
            var entries = new ArrayList<>(found.entrySet());
            entries.sort(Comparator.comparingInt((Map.Entry<String, Route> e) -> rank(e.getValue().tier()))
                    .thenComparing(Map.Entry::getKey));
            var routes = new ArrayList<Route>(entries.size());
            for (var entry : entries)
                routes.add(entry.getValue());
            var keys = new HashSet<Long>();
            var hubs = new ArrayList<Hub>();
            for (long key : ready) {
                var tile = plannedTiles.get(key);
                if (tile != null)
                    for (Hub h : tile.hubs)
                        if (keys.add(h.key())) hubs.add(h);
            }
            for (var places : earlyPlaces.values())
                for (Hub h : places)
                    if (keys.add(h.key())) hubs.add(h);
            hubs.sort(Comparator.comparingLong(Hub::key));
            synchronized (this) {
                if (run.get() != id) return;
                drawn = new Drawn(id, network, List.copyOf(routes), List.copyOf(hubs), ready);
                version.incrementAndGet();
            }
        }

        boolean shown(int x, int z) {
            return plannedTiles
                    .containsKey(tile(Math.floorDiv(x, RoadNetwork.TILE), Math.floorDiv(z, RoadNetwork.TILE)));
        }

        /** Never request or generate a chunk for a moving guide. */
        public int draftColumn(int x, int z) {
            return column(Math.floorDiv(x, SAMPLE), Math.floorDiv(z, SAMPLE));
        }

        // Grid coordinates are in units of SAMPLE blocks. Integer.MIN_VALUE marks an unsampled column.
        private int column(int sx, int sz) {
            int tx = Math.floorDiv(sx, EDGE), tz = Math.floorDiv(sz, EDGE);
            var g = groundTiles.get(tile(tx, tz));
            return g == null ? Integer.MIN_VALUE : g.cells[sx - tx * EDGE + (sz - tz * EDGE) * EDGE];
        }

        // Set -Dfourwinds.preview.dump=FILE to inspect terrain samples, roads and places as JSON.
        private void dump(Path file) {
            var d = drawn;
            if (d == null) return;
            var b = new StringBuilder("{");
            int samples = 2 * RADIUS / SAMPLE + 2, groundX = Math.floorDiv(minX, SAMPLE) * SAMPLE,
                    groundZ = Math.floorDiv(minZ, SAMPLE) * SAMPLE;
            var ground = new int[samples * samples];
            for (int z = 0; z < samples; z++)
                for (int x = 0; x < samples; x++)
                    ground[x + z * samples] = column(groundX / SAMPLE + x, groundZ / SAMPLE + z);
            b.append("\"samples\":").append(samples).append(",\"sample\":").append(SAMPLE).append(",\"groundX\":")
                    .append(groundX)
                    .append(",\"groundZ\":").append(groundZ).append(",\"minX\":").append(minX).append(",\"minZ\":")
                    .append(minZ)
                    .append(",\"pixel\":").append(PIXEL).append(",\"size\":").append(size).append(",\"sea\":")
                    .append(level.getSeaLevel())
                    .append(",\"spawn\":[").append(spawn.x()).append(',').append(spawn.z()).append("]");
            b.append(",\"top\":[");
            for (int i = 0; i < ground.length; i++) {
                if (i > 0) b.append(',');
                b.append(ground[i] == Integer.MIN_VALUE ? -9999 : Column.top(ground[i]));
            }
            b.append("],\"wet\":[");
            for (int i = 0; i < ground.length; i++) {
                if (i > 0) b.append(',');
                b.append(ground[i] != Integer.MIN_VALUE && Column.wet(ground[i]) ? 1 : 0);
            }
            b.append("],\"roads\":[");
            boolean firstRoad = true;
            for (Route r : d.routes) {
                var o = d.network.origin(r);
                boolean mine = o != null && (o.edit() != null
                        || o.line().equals("link") && o.b() != null && d.network.planEdits().forced(o.a(), o.b()));
                if (!firstRoad) b.append(',');
                firstRoad = false;
                b.append("{\"tier\":\"").append(r.tier()).append("\",\"mine\":").append(mine).append(",\"pts\":[");
                for (int t = r.start(); t <= r.end(); t++) {
                    int c = r.center(t);
                    if (t > r.start()) b.append(',');
                    b.append(r.eastWest() ? t : c).append(',').append(r.eastWest() ? c : t);
                }
                b.append("]}");
            }
            b.append("],\"places\":[");
            var nodes = d.network.planEdits().nodes();
            for (int i = 0; i < d.hubs.size(); i++) {
                Hub h = d.hubs.get(i);
                if (i > 0) b.append(',');
                b.append("{\"kind\":\"").append(nodes.contains(h.center()) ? "NODE" : h.kind().name())
                        .append("\",\"x\":").append(h.center().x())
                        .append(",\"z\":").append(h.center().z()).append('}');
            }
            b.append("]}");
            try {
                Files.writeString(file, b);
                LOG.info("Preview: plan written to {}", file);
            } catch (IOException e) {
                LOG.warn("Preview: could not write {}", file, e);
            }
        }

        private boolean needsDetail(long key, int stride) {
            var g = groundTiles.get(key);
            return g == null || g.stride > stride;
        }

        // Fill gaps in the coarse grid without resampling existing columns.
        // Zooming in must produce the same final grid.
        private void sampleGround(int id, int tx, int tz, boolean refine) {
            long key = tile(tx, tz);
            var old = groundTiles.get(key);
            int target = detail;
            int stride = refine ? target : PreviewTerrain.initialStride(target, adjustable);
            if (EDGE % stride != 0) stride = 1;
            if (old != null && old.stride <= stride) return;
            var survey = GroundSurvey.of(level);
            int[] g = new int[EDGE * EDGE];
            int x0 = tx * RoadNetwork.TILE, z0 = tz * RoadNetwork.TILE;
            for (int z = 0; z < EDGE; z += stride) {
                if (run.get() != id || !(wanted.contains(key) || !refine && shadeOnly.contains(key))
                        || refine && stride < detail)
                    return;
                for (int x = 0; x < EDGE; x += stride) {
                    int c = old != null && x % old.stride == 0 && z % old.stride == 0 ? old.cells[x + z * EDGE]
                            : survey.estimateOnce(x0 + x * SAMPLE, z0 + z * SAMPLE);
                    if (stride == 1)
                        g[x + z * EDGE] = c;
                    else
                        for (int row = z; row < z + stride; row++)
                            Arrays.fill(g, row * EDGE + x, row * EDGE + x + stride, c);
                }
            }
            var next = new Terrain(stride, g);
            var first = adjustable && !refine && stride == 8 && wanted.contains(key) && !colourTiles.containsKey(key)
                    ? PreviewTerrain.overview(g, EDGE, stride, SAMPLE, level.getSeaLevel())
                    : null;
            synchronized (this) {
                if (run.get() == id && (wanted.contains(key) || !refine && shadeOnly.contains(key))
                        && groundTiles.merge(key, next, (a, b) -> a.stride <= b.stride ? a : b) == next) {
                    if (first != null) colourTiles.putIfAbsent(key, first);
                    unshaded.put(key, next);
                }
            }
        }

        private static Map<String, String> worldTexts() {
            var out = new LinkedHashMap<String, String>();
            for (var key : RoadConfig.all())
                if (key.kind == RoadConfig.Kind.WORLD) out.put(key.name, text(key));
            return out;
        }

        static Map<String, String> allTexts() {
            var out = new LinkedHashMap<String, String>();
            for (var key : RoadConfig.all())
                out.put(key.name, text(key));
            return out;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static String text(RoadConfig.Key key) { return key.format(key.get()); }

        public void settingsChanged() {
            if (!worldTexts().equals(plannedWith)) replan();
        }

        private static int rank(Route.Tier tier) {
            return tier == Route.Tier.TRACK ? 0 : tier == Route.Tier.LANE ? 1 : 2;
        }

        // Maximum distance from shore used for shading, in samples.
        private static final int DEEP = 7;

        // Read a margin from neighbouring tiles for both the shore distance and the slope.
        private void colour(long key, int sea, int id, int[] result) {
            if (result == null) result = colours(key, sea);
            if (result != null) synchronized (this) {
                if (run.get() == id) colourTiles.put(key, result);
            }
        }

        private int[] colours(long key, int sea) {
            if (!groundTiles.containsKey(key)) return null;
            int m = DEEP + 1, w = EDGE + 2 * m, all = w * w;
            int sx0 = tileX(key) * EDGE - m, sz0 = tileZ(key) * EDGE - m;
            var height = new int[all];
            var wet = new boolean[all];
            var known = new boolean[all];
            for (int z = 0; z < w; z++) {
                int sz = sz0 + z, tz = Math.floorDiv(sz, EDGE), row = Math.floorMod(sz, EDGE) * EDGE;
                int last = Integer.MIN_VALUE;
                Terrain tile = null;
                for (int x = 0; x < w; x++) {
                    int sx = sx0 + x, tx = Math.floorDiv(sx, EDGE);
                    if (tx != last) {
                        tile = groundTiles.get(tile(tx, tz));
                        last = tx;
                    }
                    if (tile == null) continue;
                    int c = tile.cells[sx - tx * EDGE + row], i = x + z * w;
                    known[i] = true;
                    height[i] = Column.top(c);
                    wet[i] = Column.wet(c);
                }
            }
            return shade(height, wet, known, interpolate(key), sea);
        }

        private int[] ground(int x, int z) {
            var g = groundTiles.get(tile(x, z));
            return g == null ? null : g.cells;
        }

        private boolean interpolate(long key) {
            var centre = groundTiles.get(key);
            return adjustable && centre != null && centre.stride == 8 && detail < 8;
        }

        private static int[] referenceColour(int[] input, int offset, boolean rough, int sea) {
            int[] height = new int[PreviewRelief.INPUT];
            boolean[] wet = new boolean[height.length], known = new boolean[height.length];
            for (int i = 0; i < height.length; i++) {
                int c = input[offset + i];
                known[i] = c != Integer.MIN_VALUE;
                height[i] = Column.top(c);
                wet[i] = Column.wet(c);
            }
            return shade(height, wet, known, rough, sea);
        }

        // These scratch buffers never feed the cursor, the planner, or the sampling lattice.
        private static int[] shade(int[] height, boolean[] wet, boolean[] known, boolean rough, int sea) {
            int m = DEEP + 1, w = EDGE + 2 * m, all = w * w;
            if (rough) PreviewTerrain.interpolate(height, wet, known, w, m, EDGE, 8);
            // Approximate distance to shore with a chamfer pass. Ignore isolated dry samples in open water.
            var depth = new float[all];
            Arrays.fill(depth, DEEP);
            for (int z = 0; z < w; z++)
                for (int x = 0; x < w; x++) {
                    int i = x + z * w;
                    if (!known[i] || wet[i]) continue;
                    if (x > 0 && x + 1 < w && known[i - 1] && !wet[i - 1] && known[i + 1] && !wet[i + 1]) {
                        depth[i] = 0;
                        continue;
                    }
                    int dry = 0;
                    for (int dz = -1; dz <= 1; dz++)
                        for (int dx = -1; dx <= 1; dx++) {
                            int qx = x + dx, qz = z + dz;
                            if ((dx != 0 || dz != 0) && qx >= 0 && qz >= 0 && qx < w && qz < w && known[qx + qz * w]
                                    && !wet[qx + qz * w])
                                dry++;
                        }
                    if (dry >= 2) depth[i] = 0;
                }
            for (int pass = 0; pass < 2; pass++)
                for (int k = 0; k < all; k++) {
                    int i = pass == 0 ? k : all - 1 - k;
                    float best = depth[i];
                    if (best == 0) continue;
                    int x = i % w, z = i / w, step = pass == 0 ? -1 : 1;
                    int qz = z + step;
                    if (x + step >= 0 && x + step < w) best = Math.min(best, depth[i + step] + 1);
                    if (qz >= 0 && qz < w) {
                        best = Math.min(best, depth[x + qz * w] + 1);
                        if (x - 1 >= 0) best = Math.min(best, depth[x - 1 + qz * w] + 1.41f);
                        if (x + 1 < w) best = Math.min(best, depth[x + 1 + qz * w] + 1.41f);
                    }
                    depth[i] = Math.min(DEEP, best);
                }
            var surface = PreviewTerrain.smooth(height, wet, known, w);
            var out = new int[EDGE * EDGE];
            for (int z = 0; z < EDGE; z++)
                for (int x = 0; x < EDGE; x++) {
                    int i = x + m + (z + m) * w, o = x + z * EDGE;
                    if (!known[i]) {
                        out[o] = UNKNOWN;
                        continue;
                    }
                    out[o] = wet[i] ? PreviewTerrain.water(depth[i] / DEEP)
                            : PreviewTerrain.land(height[i] - sea, i, w, SAMPLE, surface, wet, known);
                }
            return out;
        }

        /**
         * Render a square of {@code span} map pixels starting at
         * {@code (u, v)} into a {@code res} × {@code res} ARGB buffer.
         * Scale the terrain and roads with zoom, but keep place markers legible at a fixed size.
         */
        public int[] render(double u, double v, double span, int res, double scale) {
            var pixels = new int[res * res];
            render(u, v, span, res, scale, null, pixels, new byte[pixels.length]);
            return pixels;
        }

        /** The client owns both buffers and reuses them between frames. Console renders are independent. */
        public void render(double u, double v, double span, int res, double scale, Selection selected, int[] out,
                byte[] mask) {
            render(u, v, span, res, scale, selected, out, mask, span);
        }

        // A pan buffer changes the texture bounds, never the zoom at which village streets become visible.
        public void render(double u, double v, double span, int res, double scale, Selection selected, int[] out,
                byte[] mask, double visibleSpan) {
            var d = drawn;
            double perPixel = span / res * PIXEL / SAMPLE;
            double sx0 = (minX + u * PIXEL) / (double) SAMPLE, sz0 = (minZ + v * PIXEL) / (double) SAMPLE;
            PreviewTerrain.draw(out, res, EDGE, sx0, sz0, perPixel, UNKNOWN, (x, z) -> colourTiles.get(tile(x, z)));
            if (d != null) new Sketch(out, res, u, v, span, scale).draw(d, selected, mask, showStreets(visibleSpan));
        }

        // Average the centre line every two blocks to hide single-block zigzags.
        // Keep the endpoints fixed so roads still meet.
        private float[] smoothed(Route r) {
            return lines.computeIfAbsent(r, k -> {
                int n = (k.end() - k.start()) / 2 + 1 + ((k.end() - k.start()) % 2 == 0 ? 0 : 1);
                var xs = new double[n];
                var zs = new double[n];
                for (int i = 0; i < n; i++) {
                    int t = Math.min(k.end(), k.start() + 2 * i), c = k.center(t);
                    xs[i] = k.eastWest() ? t : c;
                    zs[i] = k.eastWest() ? c : t;
                }
                var sx = new double[n + 1];
                var sz = new double[n + 1];
                for (int i = 0; i < n; i++) {
                    sx[i + 1] = sx[i] + xs[i];
                    sz[i + 1] = sz[i] + zs[i];
                }
                var out = new float[2 * n];
                for (int i = 0; i < n; i++) {
                    int w = Math.min(SMOOTH, Math.min(i, n - 1 - i));
                    out[2 * i] = (float) ((sx[i + w + 1] - sx[i - w]) / (2 * w + 1) + 0.5);
                    out[2 * i + 1] = (float) ((sz[i + w + 1] - sz[i - w]) / (2 * w + 1) + 0.5);
                }
                return out;
            });
        }

        private final class Sketch {
            final int[] out;
            final int res, rows;
            final double u, v, span, scale, perBlock;

            Sketch(int[] out, int res, double u, double v, double span, double scale) {
                this.out = out;
                this.res = res;
                this.rows = out.length / res;
                this.u = u;
                this.v = v;
                this.span = span;
                this.scale = scale;
                perBlock = res / (span * PIXEL);
            }

            double ox(double x) { return ((x - minX) / PIXEL - u) / span * res; }

            double oz(double z) { return ((z - minZ) / PIXEL - v) / span * res; }

            void draw(Drawn d, Selection selected, byte[] mask, boolean showVillageStreets) {
                var roads = new PreviewRoads(out, res, minX + u * PIXEL, minZ + v * PIXEL, perBlock, scale, mask);
                if (showVillageStreets) streets(d, roads);
                var shown = new ArrayList<Route>();
                double margin = Math.max(4 * scale, 4 * perBlock);
                for (Route r : d.routes) {
                    if (ox(r.maxX()) < -margin || ox(r.minX()) > res + margin || oz(r.maxZ()) < -margin
                            || oz(r.minZ()) > rows + margin)
                        continue;
                    shown.add(r);
                    var style = style(r, d, selected);
                    roads.line(smoothed(r), r.tier().width, style);
                }
                roads.paint();
                for (Route r : shown)
                    for (var end : List.of(r.first(), r.last()))
                        if (end != null && (end.kind() == Route.End.TEE || end.kind() == Route.End.WAYPOINT))
                            crossroads(end.point().x(), end.point().z(), RING);
                int s = (int) Math.max(1, Math.round(scale));
                var nodes = d.network.planEdits().nodes();
                for (Hub h : d.hubs) {
                    int px = (int) Math.floor(ox(h.center().x())), pz = (int) Math.floor(oz(h.center().z()));
                    if (h.kind() == Kind.VILLAGE || h.kind() == Kind.PIXIES)
                        house(px, pz, s);
                    else if (nodes.contains(h.center()))
                        crossroads(h.center().x(), h.center().z(), OWN_FILL);
                    else if (h.kind() == Kind.WAYPOINT)
                        crossroads(h.center().x(), h.center().z(), RING);
                    else {
                        box(px, pz, s, 1, BLACK, LANDMARK);
                        dot(px, pz - 3 * s, s, LANDMARK);
                    }
                }
                if (!console) return; // The interactive view places its flag in GUI pixels.
                var at = spawnAt != null ? spawnAt : spawn;
                int sx = (int) Math.floor(ox(at.x())), sz = (int) Math.floor(oz(at.z()));
                // A dark outline keeps the spawn marker visible against sand and snow.
                int arm = spawnAt != null ? 8 : 6;
                for (int k = -arm; k <= arm; k++)
                    if (Math.abs(k) > 2) {
                        dot(sx + k * s - s, sz - s, 3 * s, BLACK);
                        dot(sx - s, sz + k * s - s, 3 * s, BLACK);
                    }
                for (int k = -arm; k <= arm; k++)
                    if (Math.abs(k) > 2) {
                        dot(sx + k * s, sz, s, WHITE);
                        dot(sx, sz + k * s, s, WHITE);
                    }
            }

            void crossroads(int x, int z, int ring) {
                double cx = ox(x), cz = oz(z);
                if (cx < -8 * scale || cz < -8 * scale || cx > res + 8 * scale || cz > rows + 8 * scale) return;
                disc(cx, cz, 1.4 * scale, ring);
                disc(cx, cz, 1.0 * scale, DOT);
            }

            // Draw all borders together, then all interiors. Adjacent rows and touching templates join seamlessly.
            void streets(Drawn d, PreviewRoads roads) {
                int x0 = minX + (int) Math.floor(u * PIXEL) - 4, z0 = minZ + (int) Math.floor(v * PIXEL) - 4;
                int x1 = x0 + (int) Math.ceil(res / perBlock) + 8, z1 = z0 + (int) Math.ceil(rows / perBlock) + 8;
                double extra = Math.max(0, (0.72 * scale - 3 * perBlock) * 0.5);
                int edge = Math.max(1, (int) Math.round(0.32 * scale));
                for (int pass = 0; pass < 2; pass++) {
                    double pad = extra + (pass == 0 ? edge : 0);
                    for (Hub h : d.hubs) {
                        if (h.kind() != Kind.VILLAGE) continue;
                        var paths = d.network.places.streets(h);
                        if (paths == null || !paths.intersects(x0, z0, x1, z1)) continue;
                        for (var row : paths.rows) {
                            int top = Math.max(0, (int) Math.round(oz(row.z()) - pad));
                            int bottom = Math.min(rows, (int) Math.round(oz(row.z() + 1.0) + pad));
                            if (top >= bottom) continue;
                            int left = Math.max(0, (int) Math.round(ox(row.x1()) - pad));
                            int right = Math.min(res, (int) Math.round(ox(row.x2() + 1.0) + pad));
                            if (left >= right) continue;
                            for (int j = top; j < bottom; j++)
                                roads.street(j, left, right, pass == 0);
                        }
                    }
                }
            }

            void disc(double cx, double cz, double r, int colour) {
                int x0 = (int) Math.floor(cx - r), x1 = (int) Math.ceil(cx + r), z0 = (int) Math.floor(cz - r),
                        z1 = (int) Math.ceil(cz + r);
                double r2 = r * r;
                for (int z = Math.max(0, z0); z <= Math.min(rows - 1, z1); z++)
                    for (int x = Math.max(0, x0); x <= Math.min(res - 1, x1); x++) {
                        double dx = x + 0.5 - cx, dz = z + 0.5 - cz;
                        if (dx * dx + dz * dz <= r2) out[x + z * res] = colour;
                    }
            }

            void dot(int x, int z, int s, int colour) {
                for (int dz = 0; dz < s; dz++)
                    for (int dx = 0; dx < s; dx++) {
                        int qx = x + dx, qz = z + dz;
                        if (qx >= 0 && qz >= 0 && qx < res && qz < rows) out[qx + qz * res] = colour;
                    }
            }

            void box(int x, int z, int s, int size, int edge, int middle) {
                for (int dz = -size; dz <= size; dz++)
                    for (int dx = -size; dx <= size; dx++)
                        dot(x + dx * s, z + dz * s, s, Math.abs(dx) == size || Math.abs(dz) == size ? edge : middle);
            }

            void house(int x, int z, int s) {
                for (int dx = -3; dx <= 3; dx++)
                    dot(x + dx * s, z - 1 * s, s, ROOF);
                for (int dx = -2; dx <= 2; dx++)
                    dot(x + dx * s, z - 2 * s, s, ROOF);
                for (int dx = -1; dx <= 1; dx++)
                    dot(x + dx * s, z - 3 * s, s, ROOF);
                dot(x, z - 4 * s, s, ROOF);
                for (int dz = 0; dz <= 2; dz++)
                    for (int dx = -3; dx <= 3; dx++)
                        dot(x + dx * s, z + dz * s, s,
                                Math.abs(dx) == 3 || dz == 2 ? WALL : dz == 1 && dx == 0 ? WALL : WALL_LIGHT);
            }
        }

        void write(String name, boolean list) throws IOException {
            // Console exports always cover the original square around spawn, one map pixel per image pixel.
            var image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0, 0, size, size, render(0, 0, size, size, 1), 0, size);
            String base = name == null ? "fourwinds-preview" : "fourwinds-preview-" + name;
            ImageIO.write(image, "png", root.resolve(base + ".png").toFile());
            if (!list) return;
            var lines = new ArrayList<String>();
            for (Route r : lastRoutes)
                lines.add(signature(r));
            lines.sort(null);
            Files.write(root.resolve(base + ".txt"), lines, StandardCharsets.UTF_8);
        }

        private static boolean showStreets(double span) { return span * PIXEL <= 2048; }

        /** The actual block under the cursor. A regular pick snaps to a coarser sample or to a nearby road. */
        public boolean villagePath(double u, double v, double span) {
            var d = drawn;
            if (d == null || !showStreets(span)) return false;
            int x = minX + (int) Math.floor(u * PIXEL), z = minZ + (int) Math.floor(v * PIXEL);
            for (Hub h : d.hubs) {
                if (h.kind() != Kind.VILLAGE) continue;
                var paths = d.network.places.streets(h);
                if (paths != null && paths.contains(x, z)) return true;
            }
            return false;
        }

        private PreviewRoads.Style style(Route r, Drawn d, Selection selected) {
            var origin = d.network.origin(r);
            if (selected != null && selected.includes(origin)) return PreviewRoads.Style.SELECTED;
            if (origin != null && (origin.edit() != null || origin.line().equals("link") && origin.b() != null
                    && d.network.planEdits().forced(origin.a(), origin.b())))
                return PreviewRoads.Style.OWN;
            return switch (r.tier()) {
                case TRUNK -> PreviewRoads.Style.TRUNK;
                case LANE -> PreviewRoads.Style.LANE;
                case TRACK -> PreviewRoads.Style.TRACK;
            };
        }

        public Pick pick(int px, int pz) { return pick(px, pz, 3); }

        public Pick pick(int px, int pz, double reach) {
            return pickAt(px + 0.5, pz + 0.5, reach * PIXEL / 5, null);
        }

        /** Keep fractional coordinates until after the hit test. The tolerance is in GUI pixels. */
        public Pick pickAt(double u, double v, double blocksPerPixel, Selection selected) {
            return pickAt(drawn, u, v, blocksPerPixel, selected);
        }

        public Pick buildAt(double u, double v, double blocksPerPixel) {
            var d = drawn;
            if (!adjustable) return pickAt(d, u, v, blocksPerPixel, null);
            var click = aimAt(u, v, blocksPerPixel);
            long key = ((Aim) click.what()).key;
            if (d != null && d.generation == run.get() && d.ready.contains(key) && !needsDetail(key, detail))
                return pickAt(d, u, v, blocksPerPixel, null);
            return click;
        }

        // A queued click must snap against the plan containing the previous edit.
        // Store only coordinates and the radius as seen when the mouse was released.
        public Pick aimAt(double u, double v, double blocksPerPixel) {
            int x = (int) Math.floor(minX + u * PIXEL), z = (int) Math.floor(minZ + v * PIXEL);
            long key = tile(Math.floorDiv(x, RoadNetwork.TILE), Math.floorDiv(z, RoadNetwork.TILE));
            return new Pick("pending", x, z, new Aim(u, v, blocksPerPixel, key));
        }

        // Resolve two settlement centres early only if a nearer one can't be hidden across a tile boundary.
        public Pick settlement(Pick point) {
            if (point.what() instanceof Hub h) return h.settlement() ? point : null;
            var d = drawn;
            if (!(point.what() instanceof Aim a) || d == null || d.generation != run.get()) return null;
            var list = earlyPlaces.get(a.key);
            if (list == null) return null;
            double x = minX + a.u * PIXEL, z = minZ + a.v * PIXEL;
            var near = closest(list, x, z, a.blocksPerPixel);
            if (near == null || !near.settlement()) return null;
            double radius = Math.hypot(near.center().x() + 0.5 - x, near.center().z() + 0.5 - z);
            if (!PreviewTerrain.inside(x, z, radius, tileX(a.key), tileZ(a.key), RoadNetwork.TILE)) return null;
            return new Pick("place", near.center().x(), near.center().z(), near);
        }

        private static Hub closest(List<Hub> hubs, double x, double z, double blocksPerPixel) {
            double best = 25 * blocksPerPixel * blocksPerPixel;
            Hub near = null;
            for (Hub h : hubs) {
                double dx = h.center().x() + 0.5 - x, dz = h.center().z() + 0.5 - z, d2 = dx * dx + dz * dz;
                if (d2 < best || d2 == best && (near == null || h.key() > near.key())) {
                    best = d2;
                    near = h;
                }
            }
            return near;
        }

        /** Use the same hit test, ordering, centre line and water check as a click on a finished map. */
        public Pick resolveClick(Pick point) {
            if (point == null || !(point.what() instanceof Aim a)) return point;
            var d = drawn;
            if (d == null || d.generation != run.get()) return point;
            if (!d.ready.contains(a.key)) {
                // Keep the full hit test for landmarks or a possible nearer centre in an unfinished tile.
                var center = settlement(point);
                return center == null ? point : center;
            }
            int stride = detail;
            boolean exact = !needsDetail(a.key, stride);
            var pick = pickAt(d, a.u, a.v, a.blocksPerPixel, null);
            if (pick == null) return point;
            if (pick.place() || exact) return pick.snapped();
            // Snapping on a bridge or bend can change the water check. Wait for the full tile in that case.
            if (pick.road()) return point;
            Integer c = probes.get(PreviewTerrain.sampleKey(point.x(), point.z(), SAMPLE * stride));
            return c == null ? point : new Pick(Column.wet(c) ? "water" : "land", point.x(), point.z(), c);
        }

        private Pick pickAt(Drawn d, double u, double v, double blocksPerPixel, Selection selected) {
            double wx = minX + u * PIXEL, wz = minZ + v * PIXEL;
            int x = (int) Math.floor(wx), z = (int) Math.floor(wz);
            if (d != null) {
                Hub near = closest(d.hubs, wx, wz, blocksPerPixel);
                if (near != null) return new Pick("place", near.center().x(), near.center().z(), near);
                Route road = null;
                double best = Double.POSITIVE_INFINITY;
                for (Route r : d.routes) {
                    double margin = 1 + r.tier().width * 0.5 + 3 * blocksPerPixel;
                    if (wx < r.minX() - margin || wx > r.maxX() + margin || wz < r.minZ() - margin
                            || wz > r.maxZ() + margin)
                        continue;
                    double reach = PreviewRoads.radius(1, blocksPerPixel, r.tier().width, style(r, d, selected))
                            + 1.5 * blocksPerPixel;
                    double gap = PreviewRoads.distanceSquared(smoothed(r), wx, wz);
                    if (gap <= reach * reach && gap < best) {
                        best = gap;
                        road = r;
                    }
                }
                if (road != null) return new Pick("road", x, z, road);
            }
            if (!shown(x, z)) return null;
            return terrainPick(x, z);
        }

        // Rubber band only. Never pass this unsnapped point to an edit.
        public Pick dragAt(double u, double v) {
            return terrainPick((int) Math.floor(minX + u * PIXEL), (int) Math.floor(minZ + v * PIXEL));
        }

        private Pick terrainPick(int x, int z) {
            int c = column(Math.floorDiv(x, SAMPLE), Math.floorDiv(z, SAMPLE));
            return new Pick(c != Integer.MIN_VALUE && Column.wet(c) ? "water" : "land", x, z, c);
        }

        public List<Component> info(Pick pick) {
            var out = new ArrayList<Component>();
            var d = drawn;
            if (pick == null) return out;
            if (pick.what() instanceof Hub h && d != null) {
                out.add(placeName(h, d.network));
                out.add(tr("info.at", String.valueOf(h.center().x()), String.valueOf(h.center().z())));
                int roads = 0;
                for (Route r : d.routes)
                    if (endsAt(r, h)) roads++;
                if (roads > 0)
                    out.add(tr("info.roads", String.valueOf(roads)));
                else if (!busy) out.add(why(h, d.network));
            } else if (pick.what() instanceof Route r && d != null) {
                // A tee is the end of a side road, not a hub. Its ring can be picked from either road.
                Point at = new Point(pick.x(), pick.z()), fork = null;
                int gap = 7;
                for (Route leg : d.routes) {
                    if (!leg.near(at.x(), at.z(), gap)) continue;
                    for (var end : List.of(leg.first(), leg.last())) {
                        if (end.kind() != Route.End.TEE || end.point().gridStepsTo(at) >= gap) continue;
                        fork = end.point();
                        gap = fork.gridStepsTo(at);
                    }
                }
                if (fork != null) out.add(tr("place.crossroads"));
                out.add(tr("tier." + r.tier().name().toLowerCase(Locale.ROOT)));
                out.add(tr("info.length", String.valueOf(length(r, d.routes, d.network))));
                var origin = d.network.origin(r);
                if (origin != null) out.add(originText(origin, d.network));
            } else {
                out.add(tr("info.at", String.valueOf(pick.x()), String.valueOf(pick.z())));
                if (pick.kind().equals("water"))
                    out.add(tr("info.water"));
                else if (pick.what() instanceof Integer c && c != Integer.MIN_VALUE) {
                    out.add(tr("info.height", String.valueOf(Column.top(c))));
                    int slope = localSlope(pick.x(), pick.z(), Column.top(c));
                    if (slope >= 0) out.add(tr("info.slope", String.valueOf(slope)));
                }
            }
            return out;
        }

        // Estimate the steepest of eight slopes from cached samples.
        // Missing terrain and water mustn't look like cliffs.
        private int localSlope(int x, int z, int height) {
            int sx = Math.floorDiv(x, SAMPLE), sz = Math.floorDiv(z, SAMPLE);
            int step = Math.max(1, RouteSearch.LATTICE / SAMPLE);
            double grade = -1;
            for (int dz = -1; dz <= 1; dz++)
                for (int dx = -1; dx <= 1; dx++) {
                    if (dx == 0 && dz == 0) continue;
                    int c = column(sx + dx * step, sz + dz * step);
                    if (c == Integer.MIN_VALUE || Column.wet(c)) continue;
                    grade = Math.max(grade, Math.abs(Column.top(c) - height) / (step * SAMPLE * Math.hypot(dx, dz)));
                }
            return grade < 0 ? -1 : (int) Math.round(Math.toDegrees(Math.atan(grade)));
        }

        private static boolean endsAt(Route r, Hub h) {
            return r.first().kind() != Route.End.TEE && h.center().equals(r.first().target())
                    || r.last().kind() != Route.End.TEE && h.center().equals(r.last().target());
        }

        // Include every leg with the same origin when reporting road length.
        private static int length(Route r, List<Route> routes, RoadNetwork network) {
            var origin = network.origin(r);
            if (origin == null) return r.length();
            int sum = 0;
            for (Route o : routes)
                if (origin.equals(network.origin(o))) sum += o.length();
            return sum;
        }

        // Explain the missing connection from the current plan without starting another search.
        private Component why(Hub h, RoadNetwork network) {
            if (!RoadConfig.ROADS.get()) return tr("why.off");
            String refusal = null;
            if (h.settlement())
                for (Hub b : network.neighbours(h)) {
                    String r = network.refusal(h, b);
                    if (r != null) {
                        refusal = r;
                        break;
                    }
                }
            return tr("why." + (refusal == null ? "none" : whyKey(refusal, "none")));
        }

        Component placeName(Hub h, RoadNetwork network) {
            return switch (h.kind()) {
                case WAYPOINT -> tr(network.planEdits().nodes().contains(h.center()) ? "place.node" : "place.crossroads");
                case VILLAGE -> Signpost.village(network, h.center(), h.structureKey());
                case PIXIES -> Signpost.title("pixies", h.structureKey());
                case RUIN -> Signpost.title("landmark", h.structureKey());
                case LANDMARK -> Signpost.title(h.label(), h.structureKey());
            };
        }

        private Component originText(RoadNetwork.Origin o, RoadNetwork network) {
            if (o.line().equals("path"))
                return tr("from.added", name(o.a().center(), network), name(o.b().center(), network));
            String a = o.a() == null ? "?" : placeName(o.a(), network).getString();
            if (o.line().equals("link") && o.b() != null)
                return tr((network.planEdits().forced(o.a(), o.b()) ? "from.added" : "from.link"), a,
                        placeName(o.b(), network).getString());
            return tr("from." + o.line(), a);
        }

        public synchronized List<Component> editLines() {
            var out = new ArrayList<Component>();
            var d = drawn;
            for (var e : edits)
                out.add(editText(e, d == null ? null : d.network));
            var at = spawnAt;
            if (at != null) out.add(tr("spawn.line", at.x(), at.z()));
            return out;
        }

        /** One entry per edit. Null means the edit succeeded or didn't require a road. */
        public synchronized List<Component> editProblems() {
            var out = new ArrayList<Component>();
            var d = drawn;
            for (var e : edits)
                out.add(d == null ? null : problem(e, d.network));
            if (spawnAt != null) out.add(null);
            return out;
        }

        private Component problem(PlanEdits.Edit e, RoadNetwork network) {
            switch (e.type()) {
                case ROAD -> {
                    Hub a = network.places.at(e.at()), b = network.places.at(e.to());
                    if (a == null || b == null) return tr("why.gone");
                    String r = network.refusal(a, b);
                    return r == null ? null : tr("why." + whyKey(r, "failed"));
                }
                case PATH -> {
                    Boolean laid = network.pathLaid(e);
                    if (laid == null || laid) return null;
                    String r = network.pathRefusal(e);
                    return tr("why." + whyKey(r == null ? "" : r, "failed"));
                }
                case BRANCH -> {
                    var ref = e.road();
                    if (network.places.at(e.at()) == null || network.places.at(ref.a()) == null
                            || ref.b() != null && network.places.at(ref.b()) == null)
                        return tr("why.gone");
                    Boolean laid = network.branchLaid(e);
                    if (laid == null || laid) return null;
                    String r = network.branchRefusal(e);
                    if ("road".equals(r)) return tr("why.removed");
                    return tr("why." + whyKey(r == null ? "" : r, "failed"));
                }
                default -> {
                    return null;
                }
            }
        }

        private static String whyKey(String refusal, String otherwise) {
            if (refusal.equals("removed")) return "removed";
            if (refusal.startsWith("water") || refusal.startsWith("crossing") || refusal.startsWith("slanting crossing")
                    || refusal.equals("bridge along a shore") || refusal.contains("search none at sea"))
                return "water";
            if (refusal.contains("search limit") || refusal.contains("search budget")) return "limit";
            if (refusal.contains("search")) return "failed";
            if (refusal.equals("grade") || refusal.startsWith("switchback")) return "steep";
            if (refusal.equals("crosses a road")) return "crosses";
            return otherwise;
        }

        private Component editText(PlanEdits.Edit e, RoadNetwork network) {
            return switch (e.type()) {
                case NODE -> tr("edit.node", String.valueOf(e.at().x()), String.valueOf(e.at().z()));
                case ROAD -> tr("edit.road", name(e.at(), network), name(e.to(), network));
                case PATH, PAVE -> tr("edit.path",
                            tr("tier." + (e.tier() == null ? "lane" : e.tier().name().toLowerCase(Locale.ROOT))),
                            name(e.at(), network), name(e.to(), network));
                case BRANCH -> tr("edit.branch", name(e.at(), network));
                case CUT ->
                    e.road().b() != null ? tr("edit.cut", name(e.road().a(), network), name(e.road().b(), network))
                            : tr("edit.cut_added", tr("line." + e.road().line()), name(e.road().a(), network));
            };
        }

        // Keep the coordinates of a connection to a road so two such edits can be told apart.
        private String name(Point p, RoadNetwork network) {
            Hub h = network == null ? null : network.places.at(p);
            return h == null ? p.x() + ", " + p.z() : placeName(h, network).getString();
        }

        public synchronized Component addNode(int x, int z) {
            var d = drawn;
            if (d == null) return tr("edit.wait");
            if (!shown(x, z)) return tr("edit.outside");
            int c = GroundSurvey.of(level).estimate(x, z);
            if (Column.wet(c) || Column.top(c) <= level.getSeaLevel()) return tr("edit.water");
            for (Hub h : d.network.places.hubs(new Point(x, z), NODE_CLEARANCE))
                return tr("edit.close", placeName(h, d.network));
            return add(new PlanEdits.Edit(PlanEdits.Type.NODE, new Point(x, z), null, null));
        }

        private static boolean ready(Drawn d, Pick point) {
            return d.ready.contains(
                    tile(Math.floorDiv(point.x(), RoadNetwork.TILE), Math.floorDiv(point.z(), RoadNetwork.TILE)));
        }

        public synchronized Component addRoad(Pick from, Pick to) {
            var d = drawn;
            if (d == null) return tr("edit.wait");
            if (from == null || to == null || !(from.what() instanceof Hub a) || !(to.what() instanceof Hub b))
                return tr("edit.place");
            if (a.key() == b.key()) return tr("edit.same");
            if (!a.settlement() && !b.settlement()) return tr("edit.landmarks");
            if (d.network.planEdits().forced(a, b)) return tr("edit.exists");
            // Restore a removed connection instead of adding a duplicate.
            for (var e : edits)
                if (e.type() == PlanEdits.Type.CUT && e.road().names("link", a.center(), b.center())) {
                    edits.remove(e);
                    return saved();
                }
            for (Route r : d.routes) {
                var o = d.network.origin(r);
                if (o != null && o.line().equals("link") && o.b() != null
                        && (o.a().key() == a.key() && o.b().key() == b.key()
                                || o.a().key() == b.key() && o.b().key() == a.key()))
                    return tr("edit.exists");
            }
            return add(new PlanEdits.Edit(PlanEdits.Type.ROAD, a.center(), b.center(), null));
        }

        public synchronized Component addBranch(Pick from, Pick road) {
            var d = drawn;
            if (d == null) return tr("edit.wait");
            if (from == null || !(from.what() instanceof Hub a)) return tr("edit.place");
            if (road == null || !(road.what() instanceof Route r)) return tr("edit.road_needed");
            var o = d.network.origin(r);
            if (o == null || o.edit() != null) return tr("edit.branch_on_branch");
            if (o.a().key() == a.key() || o.b() != null && o.b().key() == a.key()) return tr("edit.same");
            var ref = new PlanEdits.RoadRef(o.line(), o.a().center(), o.b() == null ? null : o.b().center());
            return add(new PlanEdits.Edit(PlanEdits.Type.BRANCH, a.center(), null, ref));
        }

        /**
         * Between two places, delegate to {@link #addRoad}. For any other pair, find a path on the current plan
         * before saving the edit. Return null on success or a message explaining why the connection failed.
         */
        public CompletableFuture<Component> addPath(Pick from, Pick to) { return addPath(from, to, "lane"); }

        public CompletableFuture<Component> addPath(Pick from, Pick to, String kind) {
            var d = drawn;
            if (d == null) return CompletableFuture.completedFuture(tr("edit.wait"));
            if (from == null || to == null) return CompletableFuture.completedFuture(tr("edit.outside"));
            if (from.provisional() || to.provisional()) return CompletableFuture.completedFuture(tr("edit.wait"));
            var invalid = pathProblem(from, to);
            if (invalid != null) return CompletableFuture.completedFuture(invalid);
            Point a = spotOf(from), b = spotOf(to);
            if (from.place() && to.place() && kind.equals("lane")) {
                if (adjustable && from.what() instanceof Hub start && to.what() instanceof Hub end
                        && (start.settlement() || end.settlement()) && (!ready(d, from) || !ready(d, to))) {
                    return CompletableFuture.supplyAsync(() -> {
                        if (d.generation != run.get() || decision.isDone()) return tr("edit.wait");
                        boolean duplicate = d.network.existingLink(start, end);
                        synchronized (this) {
                            if (d.generation != run.get() || decision.isDone()) return tr("edit.wait");
                            return duplicate ? tr("edit.exists") : addRoad(from, to);
                        }
                    }, job -> startEdit(job, "Four Winds preview connection"));
                }
                return CompletableFuture.completedFuture(addRoad(from, to));
            }
            int tees = (from.road() ? PlanEdits.AT_ROAD : 0) | (to.road() ? PlanEdits.TO_ROAD : 0);
            var tier = Route.Tier.valueOf(kind.toUpperCase(Locale.ROOT));
            var edit = new PlanEdits.Edit(PlanEdits.Type.PATH, a, b, null, tees,
                    tier == Route.Tier.LANE ? null : tier);
            int generation = run.get();
            synchronized (this) {
                if (edits.stream().anyMatch(edit::samePath))
                    return CompletableFuture.completedFuture(tr("edit.exists"));
            }
            return CompletableFuture.supplyAsync(() -> {
                var problem = checkPath(d.network, edit);
                if (problem != null) return problem;
                List<PlanEdits.Edit> pieces = null;
                if (!console) try {
                    pieces = shareBranch(d, edit, generation);
                } catch (RuntimeException e) {
                    LOG.warn("Preview: could not check a shared stretch, keeping the validated path", e);
                }
                synchronized (this) {
                    if (decision.isDone() || generation != run.get()) return tr("edit.wait");
                    if (pieces != null) {
                        if (pieces.isEmpty()) return tr("edit.exists");
                        for (var part : pieces)
                            if (edits.stream().anyMatch(part::samePath)) return tr("edit.exists");
                        edits.addAll(pieces);
                        return saved(); // One commit and one undo for the whole gesture.
                    }
                    return add(edit);
                }
            }, job -> startEdit(job, "Four Winds preview path"));
        }

        // The selected route was validated first. Only replace it when a parallel road
        // really saves construction and both new junctions pass the normal path checks.
        private List<PlanEdits.Edit> shareBranch(Drawn d, PlanEdits.Edit edit, int generation) {
            if (decision.isDone() || generation != run.get() || d.generation != generation) return null;
            var original = d.network.path(edit);
            var span = PreviewBranch.find(edit.at(), edit.to(), original, d.routes);
            if (span == null) return null;
            var parts = PreviewBranch.connectors(edit, span);
            if (parts.isEmpty()) return parts;
            int built = 0;
            for (var part : parts) {
                if (decision.isDone() || generation != run.get()) return null;
                var join = part.at().equals(edit.at()) ? part.to() : part.at();
                var start = join.equals(part.to()) ? part.at() : part.to();
                long distance = Places.distance2(join, start);
                if (distance < (long) PATH_SHORTEST * PATH_SHORTEST || distance > (long) PATH_LONGEST * PATH_LONGEST)
                    return null;
                var landing = BridgeSharing.landing(d.network, span.host(), join, start);
                if (landing == null || !landing.point().equals(join)
                        || !d.network.survey(span.host()).point(span.host().along(join), 0).equals(join)
                        || Column.wet(d.network.ground.surface(join.x(), join.z())))
                    return null;
                if (checkPath(d.network, part) != null) return null;
                for (var leg : d.network.path(part))
                    built += leg.length() - 1;
            }
            int direct = 0;
            for (var leg : original)
                direct += leg.length() - 1;
            return built + Math.max(24, span.saved() / 2) <= direct ? parts : null;
        }

        // A road hit wins over the terrain in pick(), including on a bridge. Use the ground under its centre.
        public boolean overWater(Pick pick) {
            if (!pick.road()) return pick.kind().equals("water");
            var p = spotOf(pick);
            int c = column(Math.floorDiv(p.x(), SAMPLE), Math.floorDiv(p.z(), SAMPLE));
            return c != Integer.MIN_VALUE && Column.wet(c);
        }

        // Run on the planning thread. A control point splits the road into two routes. If the split is in water
        // neither half can span the river, leaving a gap in the bridge.
        private Component checkPath(RoadNetwork network, PlanEdits.Edit edit) {
            var ground = network.ground;
            for (Point p : edit.via())
                if (Column.wet(ground.surface(p.x(), p.z()))) return tr("edit.water");
            var legs = network.path(edit);
            if (legs.isEmpty()) {
                String reason = network.pathRefusal(edit);
                if ("exists".equals(reason)) return tr("edit.exists");
                return tr("why." + whyKey(reason == null ? "" : reason, "failed"));
            }
            for (Route r : legs) {
                BridgeSurvey bridge = null;
                for (int t = r.start(); t <= r.end(); t++) {
                    var p = r.point(t, 0);
                    if (!ground.wet(p.x(), p.z())) continue;
                    if (bridge == null) bridge = new BridgeSurvey(network, r);
                    if (bridge.surveyedWet(t) && !bridge.reachesLand(t)) return tr("why.water");
                }
            }
            return null;
        }

        /** Cheap checks shared by the hover hint and the command. Never start a search on mouse movement. */
        public Component pathProblem(Pick from, Pick to) {
            if (overWater(to) || from != null && overWater(from)) return tr("edit.water");
            if (from == null) return null;
            double length = Math.sqrt(Places.distance2(spotOf(from), spotOf(to)));
            if (length < PATH_SHORTEST) return tr("edit.too_close", String.valueOf(PATH_SHORTEST));
            if (length > PATH_LONGEST) return tr("edit.too_far", String.valueOf(PATH_LONGEST));
            return null;
        }

        public static final class Selection {
            private final RoadNetwork.Origin origin;
            private final PlanEdits.Edit path;

            private Selection(RoadNetwork.Origin origin, PlanEdits.Edit path) {
                this.origin = origin;
                this.path = path;
            }

            private boolean includes(RoadNetwork.Origin other) {
                return other != null && (origin.equals(other) || path.equals(other.edit()));
            }

            public int tier() { return path.tier() == null ? 1 : rank(path.tier()); }

            public int size() { return path.via().size(); }

            public Pick point(int i) {
                Point p = i < 0 ? path.at() : i >= size() ? path.to() : path.via().get(i);
                return new Pick("land", p.x(), p.z(), null);
            }

            // Insert into the nearest segment, preserving the order of existing control points.
            public int segment(Pick p) {
                double best = Double.MAX_VALUE;
                int index = 0;
                for (int i = 0; i <= size(); i++) {
                    Pick a = point(i - 1), b = point(i);
                    double dx = b.x - a.x, dz = b.z - a.z;
                    double t = Math.min(1,
                            Math.max(0, ((p.x - a.x) * dx + (p.z - a.z) * dz) / Math.max(1, dx * dx + dz * dz)));
                    double d = Math.hypot(p.x - a.x - t * dx, p.z - a.z - t * dz);
                    if (d < best) {
                        best = d;
                        index = i;
                    }
                }
                return index;
            }
        }

        public Selection select(Pick pick) {
            var d = drawn;
            if (d == null || pick == null || !(pick.what() instanceof Route r)) return null;
            var o = d.network.origin(r);
            if (o == null) return null;
            if (o.edit() != null && o.edit().type() == PlanEdits.Type.PATH) return new Selection(o, o.edit());
            var chain = r.chain();
            var a = chain.head();
            var b = chain.tail();
            if (a == null || b == null) return null;
            boolean link = o.line().equals("link") && o.b() != null;
            Point start = link ? o.a().center() : a.point(), end = link ? o.b().center() : b.point();
            var ref = o.edit() != null ? null
                    : new PlanEdits.RoadRef(o.line(), o.a().center(), o.b() == null ? null : o.b().center());
            int tees = (a.kind() == Route.End.TEE ? PlanEdits.AT_ROAD : 0)
                    | (b.kind() == Route.End.TEE ? PlanEdits.TO_ROAD : 0);
            return new Selection(o, new PlanEdits.Edit(PlanEdits.Type.PATH, start, end, ref, tees, r.tier()));
        }

        public boolean onRoad(Selection selected, Pick pick) {
            var d = drawn;
            return d != null && selected != null && pick != null && pick.what() instanceof Route r
                    && selected.includes(d.network.origin(r));
        }

        /** Check a candidate off the render thread. A refused search must never remove the previous route. */
        public CompletableFuture<Component> reshape(Selection selection, int tier, int index, Pick at, boolean insert) {
            var d = drawn;
            if (d == null) return CompletableFuture.completedFuture(tr("edit.wait"));
            var p = selection.path;
            var via = new ArrayList<>(p.via());
            if (index >= 0) {
                if (at != null && overWater(at)) return CompletableFuture.completedFuture(tr("edit.water"));
                if (insert)
                    via.add(index, spotOf(at));
                else if (at == null)
                    via.remove(index);
                else
                    via.set(index, spotOf(at));
            }
            var type = tier == 0 ? Route.Tier.TRACK : tier == 2 ? Route.Tier.TRUNK : null;
            var candidate = new PlanEdits.Edit(PlanEdits.Type.PATH, p.at(), p.to(),
                    p.road(), p.tees(), type, via);
            var next = new Selection(selection.origin, candidate);
            for (int i = 0; i <= next.size(); i++) {
                var error = pathProblem(next.point(i - 1), next.point(i));
                if (error != null) return CompletableFuture.completedFuture(error);
            }
            int generation = run.get();
            return CompletableFuture.supplyAsync(() -> {
                var problem = checkPath(d.network, candidate);
                if (problem != null) return problem;
                synchronized (this) {
                    if (generation != run.get() || decision.isDone()) return tr("edit.wait");
                    var old = selection.origin.edit();
                    if (old != null && !edits.contains(old)) return tr("edit.wait");
                    for (var e : edits)
                        if (!e.equals(old) && candidate.samePath(e)) return tr("edit.exists");
                    if (old != null)
                        edits.set(edits.indexOf(old), candidate);
                    else
                        edits.add(candidate);
                    Component answer = saved();
                    if (answer == null)
                        revised = new Selection(new RoadNetwork.Origin("path", null, null, candidate), candidate);
                    return answer;
                }
            }, job -> startEdit(job, "Four Winds preview reshape"));
        }

        private volatile Selection revised;

        public Selection revised() { return revised; }

        public synchronized Pick editPosition(int index) {
            if (index == edits.size() && spawnAt != null) return new Pick("land", homeX(), homeZ(), null);
            if (index < 0 || index >= edits.size()) return null;
            var e = edits.get(index);
            var point = e.at() != null ? e.at() : e.road().a();
            return new Pick("land", point.x(), point.z(), null);
        }

        public interface Section {
            void trace(boolean eastWest, int start, int end, java.util.function.IntUnaryOperator center);
        }

        /** A cut affects the whole connection, including bends split into several routes. */
        public boolean traceCut(Pick pick, Section highlight) {
            var d = drawn;
            if (d == null || pick == null) return false;
            if (pick.what() instanceof Hub h) return d.network.planEdits().nodes().contains(h.center());
            if (!(pick.what() instanceof Route road)) return false;
            var origin = d.network.origin(road);
            if (origin == null) return false;
            for (Route r : d.routes)
                if (origin.equals(d.network.origin(r)))
                    highlight.trace(r.eastWest(), r.start(), r.end(), r::center);
            return true;
        }

        private static Point spotOf(Pick p) {
            if (p.what() instanceof Hub h) return h.center();
            if (p.what() instanceof Route r) {
                int along = r.eastWest() ? p.x() : p.z();
                along = Math.max(r.start(), Math.min(r.end(), along));
                int c = r.center(along);
                return r.eastWest() ? new Point(along, c) : new Point(c, along);
            }
            return new Point(p.x(), p.z());
        }

        /**
         * Drop a user-added road outright.
         * A generated road needs a removal edit to keep it out of future plans.
         */
        public synchronized Component remove(Pick pick) {
            var d = drawn;
            if (d == null) return tr("edit.wait");
            if (pick != null && pick.what() instanceof Hub h) {
                if (!d.network.planEdits().nodes().contains(h.center())) return tr("edit.not_removable");
                dropWith(h.center());
                return saved();
            }
            if (pick == null || !(pick.what() instanceof Route r)) return tr("edit.not_removable");
            var o = d.network.origin(r);
            if (o == null) return tr("edit.not_removable");
            if (o.edit() != null) {
                if (!edits.remove(o.edit())) return tr("edit.wait");
                if (o.edit().type() == PlanEdits.Type.PATH && o.edit().road() != null)
                    edits.add(new PlanEdits.Edit(PlanEdits.Type.CUT, null, null, o.edit().road()));
                return saved();
            }
            if (o.line().equals("link") && o.b() != null && d.network.planEdits().forced(o.a(), o.b())) {
                edits.removeIf(e -> e.type() == PlanEdits.Type.ROAD
                        && (e.at().equals(o.a().center()) && e.to().equals(o.b().center())
                                || e.at().equals(o.b().center()) && e.to().equals(o.a().center())));
                return saved();
            }
            var ref = new PlanEdits.RoadRef(o.line(), o.a().center(), o.b() == null ? null : o.b().center());
            return add(new PlanEdits.Edit(PlanEdits.Type.CUT, null, null, ref));
        }

        // Removing a crossroads also removes edits that depend on it.
        private void dropWith(Point p) {
            edits.removeIf(e -> p.equals(e.at()) || p.equals(e.to())
                    || e.road() != null && (p.equals(e.road().a()) || p.equals(e.road().b())));
        }

        /**
         * For edits loaded from disk there's no session history.
         * Undo the last saved edit, then the spawn override.
         */
        public synchronized Component undo() {
            if (!canUndo()) return tr("edits.none");
            boolean previous = !history.isEmpty();
            if (previous)
                restore(history.peek());
            else if (edits.isEmpty())
                spawnAt = null;
            else {
                var gone = edits.remove(edits.size() - 1);
                if (gone.type() == PlanEdits.Type.NODE) dropWith(gone.at());
            }
            var before = new Snapshot(current, currentSpawn);
            var error = commit();
            if (error != null) return error;
            if (previous) history.pop();
            future.push(before);
            updateControls();
            return null;
        }

        public synchronized Component redo() {
            if (future.isEmpty()) return null;
            var before = new Snapshot(current, currentSpawn);
            restore(future.peek());
            var error = commit();
            if (error != null) return error;
            future.pop();
            pushHistory(before);
            return null;
        }

        // Buttons are queried on every frame. Read a single committed state
        // even when a lower-priority worker owns the tile publication lock.
        private record Controls(int changes, boolean undo, boolean redo) {}

        private volatile Controls controls;

        private void updateControls() {
            int count = current.size() + (currentSpawn == null ? 0 : 1);
            controls = new Controls(count, count != 0 || !history.isEmpty(), !future.isEmpty());
        }

        public boolean canUndo() { return controls.undo; }

        public boolean canRedo() { return controls.redo; }

        private void restore(Snapshot snapshot) {
            spawnAt = snapshot.spawn();
            edits.clear();
            edits.addAll(snapshot.list());
        }

        public synchronized Component removeEdit(int index) {
            if (index == edits.size() && spawnAt != null) return setSpawn(null);
            if (index < 0 || index >= edits.size()) return tr("edits.none");
            var gone = edits.remove(index);
            if (gone.type() == PlanEdits.Type.NODE) dropWith(gone.at());
            return saved();
        }

        public synchronized Component clearEdits() {
            if (edits.isEmpty()) return setSpawn(null);
            spawnAt = null;
            edits.clear();
            return saved();
        }

        public List<Pick> places(String kind) {
            var out = new ArrayList<Pick>();
            var d = drawn;
            if (d == null) return out;
            for (Hub h : d.hubs)
                if (h.kind().name().equalsIgnoreCase(kind))
                    out.add(new Pick("place", h.center().x(), h.center().z(), h));
            out.sort(Comparator.comparingLong(p -> Places.distance2(new Point(p.x(), p.z()), spawn)));
            return out;
        }

        public List<Pick> roads(boolean added) {
            var out = new ArrayList<Pick>();
            var d = drawn;
            if (d == null) return out;
            for (Route r : d.routes) {
                var o = d.network.origin(r);
                if (o == null) continue;
                boolean mine = o.edit() != null
                        || o.line().equals("link") && o.b() != null && d.network.planEdits().forced(o.a(), o.b());
                if (mine != added) continue;
                int t = (r.start() + r.end()) / 2, c = r.center(t);
                out.add(new Pick("road", r.eastWest() ? t : c, r.eastWest() ? c : t, r));
            }
            out.sort(Comparator.comparingLong(p -> Places.distance2(new Point(p.x(), p.z()), spawn)));
            return out;
        }

        public int pixelX(int x) { return Math.floorDiv(x - minX, PIXEL); }

        public int pixelZ(int z) { return Math.floorDiv(z - minZ, PIXEL); }

        /** Original spawn target. The home coordinates include the player's override. */
        public int spawnX() {
            return spawn.x();
        }

        public int spawnZ() { return spawn.z(); }

        public int homeX() {
            var point = spawnAt;
            return point == null ? spawn.x() : point.x();
        }

        public int homeZ() {
            var point = spawnAt;
            return point == null ? spawn.z() : point.z();
        }

        public int edits() { return controls.changes; }

        /** Pass null to restore the game's choice of spawn. */
        public synchronized Component setSpawn(Pick pick) {
            if (savedWorld()) return tr("saved.hint");
            if (pick != null && spawnBlocked(pick)) return tr("spawn.water");
            spawnAt = pick == null ? null : new Point(pick.x(), pick.z());
            return saved();
        }

        public boolean spawnBlocked(Pick pick) {
            if (overWater(pick)) return true;
            int c = column(Math.floorDiv(pick.x(), SAMPLE), Math.floorDiv(pick.z(), SAMPLE));
            return c != Integer.MIN_VALUE && Column.wet(c);
        }

        private volatile Path exportedFile;

        /** A successful export includes finding the same file already on disk. */
        public boolean exported() {
            return exportedFile != null;
        }

        public Path exportedFile() { return exportedFile; }

        public Point chosenSpawn() { return spawnAt; }

        /** Export the seed, settings, edits and spawn for {@link RoadPlans} to load on a dedicated server. */
        public synchronized Component export() {
            var settings = new LinkedHashMap<String, String>();
            for (var key : RoadConfig.all())
                if (SettingsPresets.inPreset(key)) settings.put(key.name, text(key));
            String name = server.getWorldData().getLevelName();
            try {
                Path slot = savedWorld() ? savedPlan.source : root;
                var result = RoadPlans.export(name, slot.getFileName().toString(), level.getSeed(), spawnAt,
                        settings, List.copyOf(edits));
                exportedFile = result.file().toAbsolutePath().normalize();
                if (!result.written()) return tr("export.unchanged");
                LOG.info("Preview: the plan is exported to {}", exportedFile);
                return tr("export.done", exportedFile.getFileName().toString());
            } catch (IOException | RuntimeException e) {
                LOG.warn("Preview: could not export the plan", e);
                exportedFile = null;
                return tr("export.failed");
            }
        }

        private Component add(PlanEdits.Edit edit) {
            edits.add(edit);
            return saved();
        }

        private void pushHistory(Snapshot snapshot) {
            history.push(snapshot);
            while (history.size() > HISTORY)
                history.removeLast();
            updateControls();
        }

        private Component saved() {
            if (edits.equals(current) && java.util.Objects.equals(spawnAt, currentSpawn)) return null;
            var before = new Snapshot(current, currentSpawn);
            var error = commit();
            if (error != null) return error;
            future.clear();
            pushHistory(before);
            return null;
        }

        // RoadNetwork reads edits from the level folder. In the saved-world editor this is the scratch copy.
        // Write before changing the undo stack so a failed write leaves history intact.
        private Component commit() {
            boolean roads = !edits.equals(current);
            if (roads) {
                var world = WorldSettings.current();
                try {
                    if (world == null || !world.folder.startsWith(root)) throw new IOException("World no longer open");
                    PlanEdits.write(world.folder, edits);
                } catch (IOException | SecurityException e) {
                    restore(new Snapshot(current, currentSpawn));
                    LOG.warn("Preview: could not write the changes to the plan", e);
                    return tr("edit.unsaved");
                }
                current = List.copyOf(edits);
            }
            currentSpawn = spawnAt;
            version.incrementAndGet();
            if (roads) {
                boolean drawn = new PlanEdits(current).besidesPathsAndCuts()
                        .equals(new PlanEdits(plannedEdits).besidesPathsAndCuts());
                var texts = new ArrayList<String>();
                for (var e : current)
                    texts.add(e.text());
                LOG.info("Preview: {} changes to the plan: {}", current.size(), texts);
                replan(drawn);
            }
            return null;
        }

        List<Component> placeLines(int max) {
            var out = new ArrayList<Component>();
            var d = drawn;
            if (d == null) return out;
            var hubs = new ArrayList<>(d.hubs);
            hubs.sort(Comparator.comparingLong(h -> Places.distance2(h.center(), spawn)));
            for (Hub h : hubs.subList(0, Math.min(max, hubs.size())))
                out.add(placeName(h, d.network).copy().append(" - ")
                        .append(tr("info.at", String.valueOf(h.center().x()), String.valueOf(h.center().z()))));
            return out;
        }

        List<Component> roadLines(int max) {
            var out = new ArrayList<Component>();
            var d = drawn;
            if (d == null) return out;
            var seen = new java.util.HashSet<Object>();
            for (Pick p : allRoads()) {
                Route r = (Route) p.what();
                var o = d.network.origin(r);
                if (!seen.add(o == null ? r : o)) continue;
                var line = tr("tier." + r.tier().name().toLowerCase(Locale.ROOT)).copy();
                if (o != null) line.append(", ").append(originText(o, d.network));
                out.add(line.append(" - ").append(tr("info.at", String.valueOf(p.x()), String.valueOf(p.z()))));
                if (out.size() >= max) break;
            }
            return out;
        }

        private List<Pick> allRoads() {
            var all = new ArrayList<Pick>(roads(true));
            all.addAll(roads(false));
            all.sort(Comparator.comparingLong(p -> Places.distance2(new Point(p.x(), p.z()), spawn)));
            return all;
        }

        Pick near(String[] w, int i) {
            var at = new Point(Integer.parseInt(w[i]), Integer.parseInt(w[i + 1]));
            var d = drawn;
            Hub best = null;
            if (d != null)
                for (Hub h : d.hubs)
                    if (best == null || Places.distance2(h.center(), at) < Places.distance2(best.center(), at)) best = h;
            return best == null || Places.distance2(best.center(), at) > 64L * 64 ? null
                    : new Pick("place", best.center().x(), best.center().z(), best);
        }

        // Console selection radii are in blocks.
        // Try a place within 64, then a road within 32, then the given coordinates.
        Pick spot(String[] w, int i) {
            var place = near(w, i);
            if (place != null) return place;
            var road = nearRoad(w, i);
            if (road != null) return road;
            int x = Integer.parseInt(w[i]), z = Integer.parseInt(w[i + 1]);
            int c = GroundSurvey.of(level).estimate(x, z);
            return new Pick(Column.wet(c) ? "water" : "land", x, z, c);
        }

        Pick nearRoad(String[] w, int i) {
            int x = Integer.parseInt(w[i]), z = Integer.parseInt(w[i + 1]);
            var d = drawn;
            if (d == null) return null;
            Route best = null;
            int bestGap = 33;
            for (Route r : d.routes) {
                int along = r.eastWest() ? x : z, across = r.eastWest() ? z : x;
                if (!r.contains(along)) continue;
                int gap = Math.abs(r.center(along) - across);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = r;
                }
            }
            return best == null ? null : new Pick("road", x, z, best);
        }

        void afterChange(Reply out) {
            var thread = new Thread(() -> {
                try {
                    while (busy && !decision.isDone())
                        Thread.sleep(250);
                    if (decision.isDone()) return;
                    write(null, false);
                    out.ok(tr("console.drawn", status, root.resolve(PNG).toString()), false);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    LOG.warn("Preview: could not write the map", e);
                }
            }, "Four Winds preview map");
            thread.setDaemon(true);
            thread.start();
        }

        public synchronized boolean changed() { return !original.equals(current); }

        public synchronized boolean canSave() {
            return savedWorld() && !decision.isDone() && changed() && !busy && !planFailed
                    && drawn != null && drawn.generation == run.get();
        }

        /** Called only after the player confirms Save. All earlier writes went to the preview copy. */
        public synchronized Component savePlan() {
            if (!canSave()) return tr("edit.wait");
            try {
                savedPlan.save(original, current);
                LOG.info("Saved the road plan for new chunks. Edits: {}", current.size());
                return null;
            } catch (IOException | RuntimeException e) {
                LOG.warn("Could not save the road plan", e);
                return tr("saved.stale");
            }
        }

        public void decide(boolean create) { decision.complete(create && !savedWorld()); }

        // The same path can refer to a different world by the time shutdown finishes.
        private Object directoryKey() {
            try {
                var attrs = Files.readAttributes(root, java.nio.file.attribute.BasicFileAttributes.class,
                        java.nio.file.LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isDirectory() || attrs.isSymbolicLink()) return null;
                return attrs.fileKey() != null ? attrs.fileKey() : attrs.creationTime();
            } catch (IOException | SecurityException e) {
                return null;
            }
        }

        private synchronized void discardIfEmpty() {
            if (freshDirectory == null || !server.isShutdown() || !freshDirectory.equals(directoryKey())) return;
            try {
                List<Path> paths;
                try (var files = Files.walk(root)) {
                    paths = files.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList());
                }
                if (!emptyPreview(paths, root)) return;
                for (Path p : paths)
                    Files.deleteIfExists(p);
                LOG.info("Preview: the world {} was removed", root.getFileName());
            } catch (IOException | java.io.UncheckedIOException | SecurityException e) {
                LOG.warn("Preview: could not remove {}", root, e);
            }
        }

        /** On Back, wait for shutdown and verify the directory again before deleting a disposable preview. */
        public void dropWorld() {
            if (savedWorld()) return;
            if (server.isDedicatedServer() && freshDirectory != null)
                Runtime.getRuntime()
                        .addShutdownHook(new Thread(this::discardIfEmpty, "Four Winds preview cleanup at exit"));
            server.halt(false);
            if (freshDirectory == null) return;
            new Thread(() -> {
                for (int i = 0; i < 600 && !server.isShutdown(); i++) {
                    try {
                        Thread.sleep(100);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
                discardIfEmpty();
            }, "Four Winds preview cleanup").start();
        }
    }

    private static final int UNKNOWN = 0xFF2A2A2A, BLACK = 0xFF191919, WHITE = 0xFFFFFFFF;
    private static final int RING = 0xFFE3CFAD, OWN_FILL = 0xFFE28140, DOT = 0xFF493627;
    private static final int SMOOTH = 6;
    private static final int ROOF = shade(0x993333, 180), WALL = shade(0x664C33, 180),
            WALL_LIGHT = shade(0xF7E9A3, 220), LANDMARK = shade(0x7F3FB2, 220);

    private static int shade(int rgb, int light) {
        int r = ((rgb >> 16) & 255) * light / 255, g = ((rgb >> 8) & 255) * light / 255, b = (rgb & 255) * light / 255;
        return 0xff000000 | r << 16 | g << 8 | b;
    }

    // Ignore transient ids so the same road can be compared across runs.
    static String signature(Route r) {
        int hash = 1;
        for (int t = r.start(); t <= r.end(); t++)
            hash = 31 * hash + r.center(t);
        return r.tier() + " " + (r.eastWest() ? "EW" : "NS") + " " + r.start() + ".." + r.end() + " "
                + Integer.toHexString(hash);
    }
}
