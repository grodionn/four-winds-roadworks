package dev.fourwinds.roads;

import dev.fourwinds.roads.Places.Hub;
import dev.fourwinds.roads.Places.Kind;
import dev.fourwinds.roads.RoadLayout.Point;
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
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.imageio.ImageIO;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.*; // on demand: 1.16.5 has its own Logger, see ports/README.md

/**
 * The roads of a new world, planned and shown before any chunk of it is made.
 *
 * <p>The game builds a new world in two steps: {@code MinecraftServer.createLevels} makes the levels (generator, seed,
 * registries), then {@code setInitialSpawn} looks for the spawn, which already generates a few chunks, and
 * {@code prepareLevels} builds the spawn area. {@code PreviewPauseMixin} stops the server thread at the head of
 * {@code setInitialSpawn}. The planner reads only the generator's noise surface, so it works there unchanged, and the
 * plan it makes is the one the world is then built with.
 *
 * <p>In a single player world the client shows the map ({@code PreviewCore}): the settings can still be changed, and
 * roads added or taken out ({@link PlanEdits}), until Create World. A dedicated server does the same in its console
 * with {@code previewOnServer}: it draws the map to {@code fourwinds-preview.png} and waits for
 * {@code fourwinds preview create}.
 *
 * <p>Switches for the unattended checks: {@code -Dfourwinds.preview=true} pauses on a dedicated server, plans, draws and
 * goes on; {@code .radius} (blocks, 1024) and {@code .threads} size the plan; {@code .after=true} plans the same area
 * after the spawn area is built instead, to compare.
 */
public final class WorldPreview {
    private static final Logger LOG=LoggerFactory.getLogger("Four Winds Roadworks");
    private static final String T="fourwindsroadworks.preview.";
    static final boolean FORCED=Boolean.getBoolean("fourwinds.preview");
    static final boolean AFTER=Boolean.getBoolean("fourwinds.preview.after");
    // 2×2 km round the spawn by default: on the slowest versions (1.18.2, 1.16.5) a 4×4 km plan takes minutes.
    private static final int RADIUS=Math.max(256,Integer.getInteger("fourwinds.preview.radius",1024));
    // Where the time of a plan goes, for the log.
    private static final java.util.concurrent.atomic.AtomicLong T_GROUND=new java.util.concurrent.atomic.AtomicLong(),
            T_ROUTES=new java.util.concurrent.atomic.AtomicLong(),T_HUBS=new java.util.concurrent.atomic.AtomicLong(),
            T_COLOUR=new java.util.concurrent.atomic.AtomicLong(),T_PUBLISH=new java.util.concurrent.atomic.AtomicLong();
    private static final int THREADS=Math.max(1,Integer.getInteger("fourwinds.preview.threads",
            PreviewTerrain.workers(Runtime.getRuntime().availableProcessors())));
    private static final boolean ASSIST=PreviewTerrain.canAssist(Runtime.getRuntime().availableProcessors(),THREADS,
            System.getProperty("fourwinds.preview.threads")!=null || Boolean.getBoolean("fourwinds.preview.noAssist"));
    /** Blocks to a pixel of the map, which is about 512 pixels across. */
    public static final int PIXEL=Math.max(1,2*RADIUS/512);
    // Blocks between two samples of the ground: one map pixel, so the map shows each of its pixels as the game's own
    // maps do. A tile of the network holds EDGE samples a side.
    private static final int SAMPLE=Math.max(4,PIXEL), EDGE=RoadNetwork.TILE/SAMPLE;
    /** A crossroads is put down no nearer than this to another place. */
    private static final int NODE_CLEARANCE=96;
    // A road drawn between two points is at least this long, and at most this long in a straight line.
    static final int PATH_SHORTEST=24, PATH_LONGEST=3200;
    private static volatile MinecraftServer starting;
    private static volatile boolean aborted;
    /** The session a client screen shows; null on a dedicated server and when no world waits. */
    public static volatile Session shown;
    // The session a dedicated server's console talks to.
    private static volatile Session console;

    private WorldPreview() {}

    /** From the head of {@code createLevels}. */
    public static void creatingLevels(MinecraftServer server) {
        starting=server;
        aborted=false;
    }

    // Do not keep a closed integrated server (and hence all of its levels and caches) at the title screen.
    static void stopped(MinecraftServer server) {
        if (starting==server) starting=null;
    }

    /** Set on the client when the player goes back; run by {@link #worldLoadReturned} once its world load is over. */
    public static volatile Runnable afterLoad;

    /** On the client thread once its world load is over: PreviewWaitMixin up to 1.21.1, PreviewLoadedMixin on 26.x. */
    public static void worldLoadReturned() {
        Runnable leave=afterLoad;
        afterLoad=null;
        if (leave!=null) leave.run();
    }

    // Closing the window sets Minecraft.running to false, but the nested world-load loop still waits for the
    // integrated server. Release its decision now. Halting the server here would keep it from ever becoming ready.
    private static volatile Session quitting;

    public static void clientStopping() {
        Session session=shown;
        if (session!=null && session.decision.complete(false)) {
            quitting=session;
            LOG.info("Preview: closing Minecraft during world creation");
        }
    }

    /** Minecraft.close runs after the load loop, even when there is no next full tick to handle Back. */
    public static void clientClosing() {
        Session session=quitting;
        quitting=null;
        if (session==null) return;
        session.server.halt(true);
        session.discardIfEmpty();
    }

    // Keep an existing save even if its initialization flag is missing. Check both region layouts.
    static boolean freshFolder(Path root) {
        return Files.notExists(root.resolve("level.dat_old")) && Files.notExists(root.resolve("region"))
                && Files.notExists(root.resolve("dimensions/minecraft/overworld/region"));
    }

    // Inspect every entry before deleting the first one. An unreadable directory is not an empty world.
    static boolean emptyPreview(List<Path> paths,Path root) {
        for (Path p:paths) {
            if (Files.isSymbolicLink(p)) return false;
            if (Files.isDirectory(p)) continue;
            if (!Files.isRegularFile(p,java.nio.file.LinkOption.NOFOLLOW_LINKS)) return false;
            String name=p.getFileName().toString();
            if (name.endsWith(".mca") || name.endsWith(".mcc") || name.endsWith(".mcr")) return false;
            if (p.startsWith(root.resolve("playerdata")) || p.startsWith(root.resolve("advancements"))
                    || p.startsWith(root.resolve("stats"))) return false;
            if (root.equals(p.getParent()) && !name.equals("session.lock") && !name.equals("level.dat")
                    && !name.equals("level.dat_old") && !name.equals("fourwinds-preview.png")
                    && !name.equals("fourwinds-preview.txt")) return false;
        }
        return true;
    }

    /** From the head of {@code setInitialSpawn}. True cancels it: the player went back. */
    public static boolean beforeSpawn() {
        var server=starting;
        if (AFTER || server==null) return false;
        if (server.getWorldData().overworldData().isInitialized()) return false;
        WorldSettings.open(server);
        chosenSpawn=null;
        try {
            chosenSpawn=RoadPlans.applyToNewWorld(server.overworld());
        } catch (RuntimeException e) {
            LOG.warn("A road plan could not be used for this new world",e);
        }
        boolean dedicated=server.isDedicatedServer();
        boolean wait=dedicated?RoadConfig.PREVIEW_ON_SERVER.get():RoadConfig.PREVIEW_NEW_WORLDS.get();
        if (!wait && !FORCED) return false;
        Session session=null;
        try {
            session=new Session(server);
            session.spawnAt=chosenSpawn;
            session.currentSpawn=chosenSpawn;
            LOG.info("Preview: paused before the spawn: {} chunks loaded, {} region files hold data",
                    session.level.getChunkSource().getLoadedChunksCount(),regionsWithData(session.root));
            session.replan();
            boolean create;
            if (!dedicated) create=client(session);
            else if (wait) create=console(session);
            else { session.planned.join(); session.write("before",true); create=true; }
            LOG.info("Preview: {}",create?"create the world":"go back");
            aborted=!create;
            if (create) chosenSpawn=session.chosenSpawn();
        } catch (RuntimeException | IOException e) {
            LOG.warn("Preview failed; the world is created as usual",e);
        } finally {
            if (session!=null) session.close();
        }
        return aborted;
    }

    // The spawn the player chose in the preview, or a road plan named; set once the game has chosen its own.
    private static volatile Point chosenSpawn;

    /** From the tail of {@code setInitialSpawn}: moves the spawn where the preview or a road plan put it. */
    public static void afterSpawn() {
        var at=chosenSpawn;
        var server=starting;
        chosenSpawn=null;
        if (at==null || server==null) return;
        try {
            if (RoadPlans.setSpawn(server.overworld(),at))
                LOG.info("The world spawn is put at {}, {}",at.x(),at.z());
            else LOG.warn("No safe ground at {}, {}. Keeping the game's spawn",at.x(),at.z());
        } catch (RuntimeException e) {
            LOG.warn("Could not move the world spawn",e);
        }
    }

    /** From the head of {@code prepareLevels}. True cancels it. */
    public static boolean skipSpawnArea() { return aborted; }

    /** From the tail of {@code prepareLevels}: with {@code .after}, plans the same area in the world just built. */
    public static void afterSpawnArea() {
        var server=starting;
        if (!FORCED || !AFTER || server==null) return;
        try {
            var session=new Session(server);
            try {
                session.replan();
                session.planned.join();
                session.write("after",true);
            } finally { session.close(); }
        } catch (RuntimeException | IOException e) {
            LOG.warn("Preview after the spawn failed",e);
        }
    }

    private static boolean client(Session session) {
        try {
            Class<?> hook=Class.forName("dev.fourwinds.roads.client.PreviewClient");
            shown=session;
            hook.getMethod("open",Session.class).invoke(null,session);
        } catch (ReflectiveOperationException | LinkageError e) {
            shown=null;
            LOG.info("Preview: no screen on this build ({}); the world is created",e.toString());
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
            shown=null;
        }
    }

    // ---- the dedicated server's console ----------------------------------------------------------------

    private static boolean console(Session session) throws IOException {
        session.planned.join();
        session.write(null,false);
        console=session;
        try {
            LOG.info("Preview: the map of the roads of this new world is {}",session.root.resolve(Session.PNG));
            LOG.info("Preview: the server waits. Type 'fourwinds preview create' to make the world, 'fourwinds preview back' to stop "
                    +"without it, 'fourwinds config apply key=value' to change a setting, or 'fourwinds preview help' for the rest.");
            return session.decision.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return true;
        } catch (java.util.concurrent.ExecutionException e) {
            return true;
        } finally {
            console=null;
        }
    }

    /**
     * A line typed in a dedicated server's console, from its console thread ({@code PreviewConsoleMixin}). True when it
     * was for the waiting preview; any other line waits for the world as usual.
     */
    public static boolean consoleLine(String typed,CommandSourceStack source) {
        var session=console;
        if (session==null || typed==null) return false;
        String line=typed.trim();
        if (line.startsWith("/")) line=line.substring(1);
        var out=Reply.of(source);
        if (line.startsWith("fourwinds config ")) {
            // The command's own answers name texts this server's game does not hold: say what changed instead.
            var before=Session.allTexts();
            RoadConfigCommand.line(Reply.to("the server console",session.server,text->{}),line.substring("fourwinds config ".length()));
            var changed=new ArrayList<String>();
            for (var e:Session.allTexts().entrySet()) if (!e.getValue().equals(before.get(e.getKey()))) changed.add(e.getKey()+"="+e.getValue());
            if (changed.isEmpty()) out.fail(session.tr("console.config"));
            else {
                out.ok(session.tr("console.changed",String.join(", ",changed)),false);
                session.settingsChanged();
                session.afterChange(out);
            }
            return true;
        }
        if (!line.startsWith("fourwinds preview")) {
            LOG.info("Preview: the server waits for 'fourwinds preview create'; '{}' runs once the world is made",line);
            return false;
        }
        String[] w=line.split("\\s+");
        String verb=w.length>2?w[2].toLowerCase(Locale.ROOT):"help";
        try {
            switch (verb) {
                case "create" -> session.decide(true);
                case "back" -> {
                    session.decide(false);
                    session.dropWorld();
                }
                case "redraw" -> session.afterChange(out);
                case "places" -> { for (var l:session.placeLines(20)) out.ok(l,false); }
                case "roads" -> { for (var l:session.roadLines(20)) out.ok(l,false); }
                case "edits" -> {
                    var lines=session.editLines();
                    var problems=session.editProblems();
                    if (lines.isEmpty()) out.ok(session.tr("edits.none"),false);
                    for (int i=0;i<lines.size();i++) {
                        var row=RoadGame.literal((i+1)+". ").append(lines.get(i));
                        if (i<problems.size() && problems.get(i)!=null) row.append(" - ").append(problems.get(i));
                        out.ok(row,false);
                    }
                }
                case "undo" -> report(session,out,w.length>3?session.removeEdit(Integer.parseInt(w[3])-1):session.undo());
                case "node" -> report(session,out,session.addNode(Integer.parseInt(w[3]),Integer.parseInt(w[4])));
                case "road" -> report(session,out,session.addRoad(session.near(w,3),session.near(w,5)));
                case "branch" -> report(session,out,session.addBranch(session.near(w,3),session.nearRoad(w,5)));
                case "path" -> {
                    String kind=w.length>7?w[7].toLowerCase(Locale.ROOT):"lane";
                    if (!List.of("track","lane","trunk").contains(kind)) out.fail(session.tr("console.help"));
                    else report(session,out,session.addPath(session.spot(w,3),session.spot(w,5),kind).join());
                }
                case "cut" -> report(session,out,session.remove(session.nearRoad(w,3)));
                case "spawn" -> report(session,out,w.length>3 && w[3].equalsIgnoreCase("game")?session.setSpawn(null):session.setSpawn(session.spot(w,3)));
                case "export" -> out.ok(session.export(),false);
                default -> out.ok(session.tr("console.help"),false);
            }
        } catch (NumberFormatException | ArrayIndexOutOfBoundsException e) {
            out.fail(session.tr("console.help"));
        }
        return true;
    }

    private static void report(Session session,Reply out,Component problem) {
        if (problem!=null) { out.fail(problem); return; }
        session.afterChange(out);
    }

    // A dedicated server's game holds only its own texts, so the console would show the keys of the mod's: the preview
    // speaks to it in the English of the mod's en_us.json.
    private static volatile Map<String,Object> english;

    @SuppressWarnings("unchecked")
    static String english(String key,Object... args) {
        var lang=english;
        if (lang==null) {
            lang=Map.of();
            String name="assets/fourwindsroadworks/lang/en_us.json";
            var in=WorldPreview.class.getClassLoader().getResourceAsStream(name);
            if (in==null) in=WorldPreview.class.getResourceAsStream("/"+name);
            if (in!=null) try (var reader=new java.io.InputStreamReader(in,StandardCharsets.UTF_8)) {
                lang=new com.google.gson.Gson().fromJson(reader,Map.class);
            } catch (IOException | RuntimeException e) {
                LOG.warn("Preview: could not read {}",name,e);
            }
            english=lang;
        }
        String pattern=String.valueOf(lang.getOrDefault(key,key));
        var out=new StringBuilder();
        int next=0;
        for (int i=0;i<pattern.length();i++) {
            char c=pattern.charAt(i);
            char d=i+1<pattern.length()?pattern.charAt(i+1):0;
            if (c=='%' && d=='%') { out.append('%'); i++; }
            else if (c=='%' && d=='s') { out.append(argument(args,next++)); i++; }
            else if (c=='%' && Character.isDigit(d) && i+3<pattern.length() && pattern.startsWith("$s",i+2)) { out.append(argument(args,d-'1')); i+=3; }
            else out.append(c);
        }
        return out.toString();
    }

    private static String argument(Object[] args,int i) {
        if (i<0 || i>=args.length) return "";
        return args[i] instanceof Component c?c.getString():String.valueOf(args[i]);
    }

    private static long regionsWithData(Path root) {
        try (Stream<Path> files=Files.list(root.resolve("region"))) {
            return files.filter(p->{ try { return Files.size(p)>0; } catch (IOException e) { return false; } }).count();
        } catch (IOException e) {
            return 0;
        }
    }

    // ---- one preview ---------------------------------------------------------------------------------------

    /** What lies at a spot of the map: a place, a road, water or land. {@code what} is for this class only. */
    public record Pick(String kind,int x,int z,Object what) {
        public boolean place() { return kind.equals("place"); }
        public boolean road() { return kind.equals("road"); }
        public boolean provisional() { return what instanceof Aim; }

        /** Use the centre of the road for both the rubber band and the planned connection. */
        public Pick snapped() {
            if (!road()) return this;
            var point=Session.spotOf(this);
            return new Pick(kind,point.x(),point.z(),what);
        }
    }

    // The roads and places of the last picture, and which of them each pixel shows.
    // How many actions Undo can take back.
    private static final int HISTORY=100;

    // A click before the local roads are ready keeps its fractional world position and hit radius.
    private record Aim(double u,double v,double blocksPerPixel,long key) {}
    private record Drawn(int generation,RoadNetwork network,List<Route> routes,List<Hub> hubs,Set<Long> ready) {}

    /** The plan of the area round the spawn, its picture, and the player's changes. */
    public static final class Session {
        static final String PNG="fourwinds-preview.png";
        /** The server of the new world; its own thread waits in the pause. */
        public final MinecraftServer server;
        final ServerLevel level;
        public final Path root;
        private final Object freshDirectory;
        /** True: create the world; false: go back. */
        public final CompletableFuture<Boolean> decision=new CompletableFuture<>();
        /** Pixels across and down; the map is {@link #PIXEL} blocks to a pixel, north up. */
        public final int size=2*RADIUS/PIXEL;
        /** The block at the north-west corner of the map. */
        public final int minX,minZ;
        final Point spawn;
        // Where the player put the world spawn with the Spawn tool; null leaves it to the game.
        private volatile Point spawnAt;
        /** Counts the plans drawn: the screen draws the map again when it changes. */
        public final AtomicInteger version=new AtomicInteger();
        private volatile Component status;
        // On a dedicated server every text of the preview goes to the console.
        private final boolean console;
        private volatile PreviewDrafts drafts;
        // The ground, a packed column (Column) every SAMPLE blocks, kept by tile of the network (EDGE samples a side),
        // and the map's colours worked out from it. The map has no edge: a tile is read when the view comes to it, and
        // far from the view a tile lets its ground go again once there are many.
        private record Terrain(int stride,int[] cells) {}
        private final Map<Long,Terrain> groundTiles=new ConcurrentHashMap<>();
        private final Map<Long,int[]> colourTiles=new ConcurrentHashMap<>();
        // Only visible tiles need roads. The extra ring supplies rough ground for shore shading.
        private volatile Set<Long> wanted;
        private Set<Long> visible;
        private volatile Set<Long> priority=Set.of();
        private volatile Set<Long> shadeOnly=Set.of();
        private record Tile(List<Hub> hubs,List<Route> routes) {}
        private final Map<Long,Tile> plannedTiles=new ConcurrentHashMap<>();
        // The locations are authoritative before detailed village streets or routes are available.
        private final Map<Long,List<Hub>> earlyPlaces=new ConcurrentHashMap<>();
        private int west=Integer.MIN_VALUE,east,north,south;
        private int shadeWest,shadeEast,shadeNorth,shadeSouth;
        private volatile int detail=1;
        private final Map<String,Route> found=new ConcurrentHashMap<>();
        // The block in the middle of the view; the plan works outwards from it.
        private volatile int lookX,lookZ;
        private volatile long movedAt;
        private final Object wake=new Object();
        private final PreviewMotion motion=new PreviewMotion();
        // Each road's box, min x, min z, max x, max z: the screen leaves out roads not in view.
        private final Map<Route,int[]> boxes=new com.google.common.collect.MapMaker().weakKeys().makeMap();
        // Each road's centre line smoothed, x and z by turns, for drawing.
        private final Map<Route,float[]> lines=new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private final Map<Route,String> routeKeys=new com.google.common.collect.MapMaker().weakKeys().makeMap();
        private volatile Drawn drawn;
        private volatile boolean busy;
        private volatile boolean planFailed;
        private final AtomicInteger run=new AtomicInteger();
        private final List<PlanEdits.Edit> edits=new ArrayList<>();
        // The changes as they stood before each action, newest first, so Undo takes back the last action whatever it
        // was: a removal of an added road, a road brought back, Clear. The list as it stands after the last action.
        private record Snapshot(List<PlanEdits.Edit> list,Point spawn) {}
        private Point currentSpawn;
        private final ArrayDeque<Snapshot> history=new ArrayDeque<>();
        private List<PlanEdits.Edit> current=List.of();
        // The lists Undo took back, newest first, for Redo; any other action forgets them.
        private final ArrayDeque<Snapshot> future=new ArrayDeque<>();
        // The changes the network last planned with.
        private List<PlanEdits.Edit> plannedEdits=List.of();
        private volatile Map<String,String> plannedWith=Map.of();
        /** Done when the first full plan is drawn. */
        final CompletableFuture<Void> planned=new CompletableFuture<>();
        private final ThreadPoolExecutor pool;
        private final boolean adjustable;
        private volatile int cpuMode=2;
        private int savedMode=2;

        public boolean adjustableCpu() { return adjustable; }
        public int cpuMode() { return cpuMode; }
        public int workers() { return pool.getCorePoolSize(); }

        private int modeWorkers() {
            return PreviewTerrain.editorWorkers(Runtime.getRuntime().availableProcessors(),cpuMode);
        }

        // Resize the existing queue in place. Never interrupt or resubmit a route or invalidate the plan.
        public void cpuMode(int mode) {
            if (!adjustable || mode<0 || mode>4 || cpuMode==mode || decision.isDone()) return;
            cpuMode=mode;
            int count=modeWorkers();
            // Neighbouring modes may use the same number of threads but different scheduling.
            if (count==workers()) {
                synchronized (wake) { wake.notifyAll(); }
                return;
            }
            if (count>workers()) pool.setMaximumPoolSize(count);
            pool.setCorePoolSize(count);
            if (count<pool.getMaximumPoolSize()) pool.setMaximumPoolSize(count);
            synchronized (wake) { wake.notifyAll(); }
        }

        public void saveCpuMode() {
            if (!adjustable || savedMode==cpuMode) return;
            try {
                Path file=RoadConfig.previewCpuFile();
                Files.createDirectories(file.getParent());
                Files.writeString(file,Integer.toString(cpuMode));
                savedMode=cpuMode;
            } catch (IOException e) { LOG.warn("Could not save editor CPU preference",e); }
        }

        private volatile List<Route> lastRoutes=List.of();

        Session(MinecraftServer server) {
            this.server=server;
            this.level=server.overworld();
            this.root=server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            // Inspect before the server saves on exit. Never treat a reopened save as a disposable preview.
            var settings=WorldSettings.current();
            freshDirectory=settings!=null && !settings.existingSettings && freshFolder(root)?directoryKey():null;
            console=server.isDedicatedServer();
            status=tr("status.start");
            var network=RoadNetwork.of(level);
            spawn=network.places.spawn;
            // The same corner as the unattended checks have always used, so their lists of roads compare.
            minX=spawn.x()-RADIUS;
            minZ=spawn.z()-RADIUS;
            lookX=spawn.x();
            lookZ=spawn.z();
            // To start with, the same square as the unattended checks have always planned.
            var start=new HashSet<Long>();
            for (int tx=Math.floorDiv(minX,RoadNetwork.TILE);tx<=Math.floorDiv(minX+2*RADIUS-1,RoadNetwork.TILE);tx++)
                for (int tz=Math.floorDiv(minZ,RoadNetwork.TILE);tz<=Math.floorDiv(minZ+2*RADIUS-1,RoadNetwork.TILE);tz++) start.add(tile(tx,tz));
            visible=wanted=Set.copyOf(start);
            edits.addAll(network.edits.list);
            current=List.copyOf(edits);
            plannedEdits=current;
            // Dedicated servers, explicit thread overrides and unattended checks keep their existing budgets.
            adjustable=!console && !AFTER && System.getProperty("fourwinds.preview.threads")==null
                    && System.getProperty("fourwinds.preview.autotest","").isEmpty();
            if (adjustable) {
                Path file=RoadConfig.previewCpuFile();
                try {
                    if (Files.isRegularFile(file)) {
                        int mode=Integer.parseInt(Files.readString(file).trim());
                        if (mode>=0 && mode<=4) savedMode=cpuMode=mode;
                    }
                } catch (IOException | NumberFormatException e) { LOG.warn("Using balanced editor CPU mode",e); }
            }
            int count=adjustable?modeWorkers():THREADS;
            pool=new ThreadPoolExecutor(count,count,0L,TimeUnit.MILLISECONDS,new LinkedBlockingQueue<>(),r->{
                var t=new Thread(r,"Four Winds preview");
                t.setDaemon(true);
                t.setPriority(previewPriority());
                return t;
            }) {
                @Override protected void beforeExecute(Thread thread,Runnable task) {
                    int priority=previewPriority();
                    if (thread.getPriority()!=priority) thread.setPriority(priority);
                }

                @Override protected void afterExecute(Runnable task,Throwable failure) {
                    // A submitted future is now complete, even if its tile left the view.
                    synchronized (wake) { wake.notifyAll(); }
                }
            };
        }

        private int previewPriority() {
            if (!adjustable || cpuMode<3) return Thread.MIN_PRIORITY;
            return cpuMode==4?Thread.NORM_PRIORITY:Thread.NORM_PRIORITY-1;
        }

        private void startEdit(Runnable job,String name) {
            var thread=new Thread(job,name);
            thread.setDaemon(true);
            if (adjustable && cpuMode>=3) thread.setPriority(Thread.NORM_PRIORITY+1);
            thread.start();
        }

        // Reuse the one foreground slot normally used for a path check. If all map
        // workers are inside long searches, do not wait for an unrelated one to finish.
        // The task participates in the same batch and is retired by the normal scan.
        private Future<?> clickJob(int id,RoadNetwork network,RoadNetwork.PreviewBatch batch,char kind,long key) {
            var task=new java.util.concurrent.FutureTask<Void>(traced(id,()->{
                if (priority.contains(key)) job(id,network,batch,kind,key);
            }),null);
            startEdit(()->{
                task.run();
                synchronized (wake) { wake.notifyAll(); }
            },"Four Winds preview endpoint");
            return task;
        }

        private static long tile(int tx,int tz) { return (long)tx<<32 | tz&0xFFFFFFFFL; }
        private static int tileX(long key) { return (int)(key>>32); }
        private static int tileZ(long key) { return (int)key; }


        // The world goes on with the network last planned. Work under way is not interrupted, as an interrupt could break
        // what a cache of the network is making: it finishes, and the plan stops at its next step.
        synchronized void close() {
            run.incrementAndGet();
            drafts=null;
            busy=false;
            pool.shutdown();
            synchronized (wake) { wake.notifyAll(); }
            var d=drawn;
            if (d!=null) d.network.previewDetails(false);
            if (planning!=null && (d==null || planning!=d.network)) planning.previewDetails(false);
        }

        private RoadNetwork planning;

        public Component status() { return status; }

        /** A text of the preview: translated by the client, or in English for a dedicated server's console. */
        Component tr(String key,Object... args) {
            return console?RoadGame.literal(english(T+key,args)):RoadGame.translated(T+key,args);
        }

        /** True while a plan is being made. */
        public boolean busy() { return busy; }
        public boolean planFailed() { return planFailed; }

        // Bind the task to its own plan. Late completions can only touch that plan's hints.
        private Runnable traced(int id,Runnable task) {
            var current=drafts;
            return current!=null && current.id==id?current.track(task):task;
        }

        /** Dotted links in GUI pixels. Never put these in a map texture, a pick or a saved plan. */
        public void drawDrafts(double u,double v,double span,int width,int height,PreviewDrafts.Dot dot) {
            var current=drafts;
            if (current!=null && busy && !decision.isDone())
                current.draw(minX+u*PIXEL,minZ+v*PIXEL,width/(span*PIXEL),width,height,dot);
        }

        // ---- planning ------------------------------------------------------------------------------------

        /** Plans again from the middle out, with the settings and changes as they are now; an older run stops. */
        void replan() { replan(false); }

        // With drawn: only roads drawn between two points changed, and the network keeps everything else it planned.
        private synchronized void replan(boolean drawn) {
            if (pool.isShutdown()) return;
            int id=run.incrementAndGet();
            if (!console && !AFTER) drafts=new PreviewDrafts(id);
            synchronized (wake) {
                if (id>1) motion.prioritize();
                wake.notifyAll();
            }
            busy=true;
            planFailed=false;
            status=tr("status.planning","0");
            // The changes and the settings are read when a network is made.
            var now=List.copyOf(edits);
            plannedEdits=now;
            // The constructor has already opened this world's unedited network.
            if ((id>1 || AFTER) && (!drawn || !RoadNetwork.takeDrawnRoads(level,new PlanEdits(now)))) RoadNetwork.forget(level);
            plannedTiles.clear();
            earlyPlaces.clear();
            found.clear();
            var thread=new Thread(()->{
                try { plan(id); }
                catch (RuntimeException e) {
                    if (run.get()==id) {
                        LOG.warn("Preview: planning failed",e);
                        status=tr("status.failed");
                        planFailed=true;
                        busy=false;
                        planned.complete(null);
                    }
                }
            },"Four Winds preview plan");
            thread.setPriority(previewPriority());
            thread.setDaemon(true);
            thread.start();
        }

        public void look(double u,double v,double span) { look(u,v,span,span,detail); }

        public void look(double u,double v,double span,boolean closeUp) { look(u,v,span,span,closeUp); }

        // The visible rectangle, plus just enough neighbours for shore shading. This runs every frame:
        // only rebuild the tile set when the view actually crosses a tile boundary.
        public void look(double u,double v,double width,double height,boolean closeUp) {
            look(u,v,width,height,closeUp?1:2);
        }

        public void look(double u,double v,double width,double height,int stride) {
            look(u,v,width,height,stride,false);
        }

        public void look(double u,double v,double width,double height,int stride,boolean dragging) {
            look(u,v,width,height,stride,dragging,0,0);
        }

        public void look(double u,double v,double width,double height,int stride,boolean dragging,int padX,int padZ) {
            if (stride<1 || stride>8 || (stride&(stride-1))!=0 || EDGE%stride!=0) stride=1;
            int margin=(DEEP+1)*SAMPLE;
            int x0=(int)Math.floor(minX+u*PIXEL),z0=(int)Math.floor(minZ+v*PIXEL);
            int x1=(int)Math.ceil(minX+(u+width)*PIXEL),z1=(int)Math.ceil(minZ+(v+height)*PIXEL);
            int l=Math.floorDiv(x0,RoadNetwork.TILE),r=Math.floorDiv(x1-1,RoadNetwork.TILE);
            int t=Math.floorDiv(z0,RoadNetwork.TILE),b=Math.floorDiv(z1-1,RoadNetwork.TILE);
            // Extra coverage belongs only to the ground pass. Never request routes for the gutter.
            int sl=Math.floorDiv(x0-margin-padX,RoadNetwork.TILE),sr=Math.floorDiv(x1+margin+padX-1,RoadNetwork.TILE);
            int st=Math.floorDiv(z0-margin-padZ,RoadNetwork.TILE),sb=Math.floorDiv(z1+margin+padZ-1,RoadNetwork.TILE);
            int cx=x0+(x1-x0)/2,cz=z0+(z1-z0)/2;
            boolean same=west==l && east==r && north==t && south==b && detail==stride
                    && shadeWest==sl && shadeEast==sr && shadeNorth==st && shadeSouth==sb;
            if (!same || lookX!=cx || lookZ!=cz) {
                movedAt=System.nanoTime();
                lookX=cx;
                lookZ=cz;
            }
            if (same) {
                // Wheel and small drag gestures can end entirely within the same tile set.
                if (adjustable) synchronized (wake) {
                    if (motion.update(u,v,width,height,dragging,System.nanoTime())) wake.notifyAll();
                }
                return;
            }
            var hints=drafts;
            if (hints!=null && west!=Integer.MIN_VALUE) hints.clear();
            west=l; east=r; north=t; south=b;
            shadeWest=sl; shadeEast=sr; shadeNorth=st; shadeSouth=sb;
            var next=new HashSet<Long>();
            var marginTiles=new HashSet<Long>();
            for (int tx=sl;tx<=sr;tx++) for (int tz=st;tz<=sb;tz++)
                (tx>=l && tx<=r && tz>=t && tz<=b?next:marginTiles).add(tile(tx,tz));
            synchronized (wake) {
                if (adjustable) motion.update(u,v,width,height,dragging,System.nanoTime());
                detail=stride;
                shadeOnly=Set.copyOf(marginTiles);
                visible=Set.copyOf(next);
                wanted=withClicks();
                wake.notifyAll();
            }
        }

        private Set<Long> withClicks() {
            if (priority.isEmpty()) return visible;
            var keys=new HashSet<>(visible);
            keys.addAll(priority);
            return Set.copyOf(keys);
        }

        /** Only committed pointer clicks pin a tile. A hover or a pan never adds work here. */
        public void focusClicks(Pick first,Pick second) {
            if (!adjustable) return;
            var keys=new HashSet<Long>();
            if (first!=null && first.what() instanceof Aim a) keys.add(a.key);
            if (second!=null && second.what() instanceof Aim b) keys.add(b.key);
            synchronized (wake) {
                if (keys.equals(priority)) return;
                priority=Set.copyOf(keys);
                wanted=withClicks();
                wake.notifyAll();
            }
        }

        private static long fromLook(long key,int lookX,int lookZ) {
            long dx=tileX(key)*(long)RoadNetwork.TILE+RoadNetwork.TILE/2-lookX,dz=tileZ(key)*(long)RoadNetwork.TILE+RoadNetwork.TILE/2-lookZ;
            return dx*dx+dz*dz;
        }

        // Plans the tiles in view as the view moves, nearest its middle first, until another run starts.
        private void plan(int id) {
            long start=System.nanoTime();
            if (run.get()!=id) return;
            var network=RoadNetwork.of(level);
            synchronized (this) {
                if (run.get()!=id) return;
                planning=network;
                network.previewDetails(true);
                plannedWith=worldTexts();
            }
            int sea=level.getSeaLevel();
            // fit() is independent of the first texture. The placeholder spawn square is
            // for headless planning only. Closing/replanning wakes us even before frame one.
            if (adjustable) synchronized (wake) {
                while (!motion.seen() && run.get()==id) {
                    try { wake.wait(); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
                if (run.get()!=id) return;
            }
            // Every thread kept busy: a job is a tile's rough ground, its roads, or its fine ground, in that order, the
            // tiles nearest the middle of the view first. The map is drawn again a few times a second as jobs end.
            var batch=network.new PreviewBatch();
            var running=new HashMap<String,Future<?>>();
            Runnable linkReady=()->{ synchronized (wake) { wake.notifyAll(); } };
            int helperId=0;
            Future<?> foreground=null;
            if (!console && !AFTER && id==1 && (adjustable?workers():THREADS)>1 && network.previewRoads()) {
                running.put("rSpawn",pool.submit(traced(id,()->{
                    if (adjustable && (motion.remaining(System.nanoTime(),cpuMode)>0 ||
                            !wanted.contains(tile(Math.floorDiv(spawn.x(),RoadNetwork.TILE),Math.floorDiv(spawn.z(),RoadNetwork.TILE))))) return;
                    if (run.get()==id) for (Route r:network.firstLink(spawn)) accept(id,r);
                })));
            }
            var changed=new HashSet<Long>();
            // A replan can supersede a completed sample before the previous plan has shaded it.
            if (id>1) for (long key:wanted)
                if (groundTiles.containsKey(key) && !colourTiles.containsKey(key)) changed.add(key);
            long shownAt=0;
            Set<Long> ordered=null,covered=null;
            int orderedX=0,orderedZ=0;
            var order=new ArrayList<Long>();
            var roadOrder=new ArrayList<Long>();
            int publishedRoads=0,reported=-1;
            boolean assist=!adjustable && ASSIST && !console && !AFTER && id==1;
            while (run.get()==id) {
                for (var it=running.entrySet().iterator();it.hasNext();) {
                    var job=it.next();
                    if (!job.getValue().isDone()) continue;
                    it.remove();
                    try { job.getValue().get(); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    catch (java.util.concurrent.CancellationException e) { return; }
                    catch (java.util.concurrent.ExecutionException e) {
                        if (run.get()==id) throw new IllegalStateException(e.getCause());
                        return;
                    }
                    String name=job.getKey();
                    if (name.charAt(0)=='g' || name.charAt(0)=='f') changed.add(Long.parseLong(name.substring(1)));
                    else changed.add(Long.MIN_VALUE);
                }
                if (run.get()!=id || adjustable && decision.isDone()) return;
                Set<Long> view,marginTiles,clicks;
                boolean deferred;
                int stride;
                synchronized (wake) {
                    view=wanted;
                    marginTiles=shadeOnly;
                    clicks=priority;
                    stride=detail;
                    deferred=adjustable && motion.remaining(System.nanoTime(),cpuMode)>0;
                }
                // Use one consistent limit per pass, even if the player moves the slider mid-pass.
                int workers=workers();
                int mode=adjustable?cpuMode:0;
                batch.scheduling(mode>=3?linkReady:null,clicks,lookX,lookZ);
                int earlyRoads=PreviewTerrain.earlyRoads(workers,mode);
                int jobLimit=adjustable?workers:earlyRoads>0?workers+1:2*workers;
                if (adjustable) {
                    Thread planner=Thread.currentThread();
                    int priority=previewPriority();
                    if (planner.getPriority()!=priority) planner.setPriority(priority);
                }
                // A click may arrive after the pool has filled up. At most one extra
                // user-requested task, never a worker per tile or mouse movement.
                if (!clicks.isEmpty() && running.size()>=jobLimit && (foreground==null || foreground.isDone())
                        && workers>1 && workers<Runtime.getRuntime().availableProcessors()) {
                    for (long key:clicks) {
                        char kind;
                        if (needsDetail(key,stride) && !running.containsKey("g"+key) && !running.containsKey("f"+key)) kind='f';
                        else if (!batch.waiting(key) && !plannedTiles.containsKey(key) && !running.containsKey("r"+key)) kind='r';
                        else continue;
                        foreground=clickJob(id,network,batch,kind,key);
                        running.put(kind+""+key,foreground);
                        break;
                    }
                }
                if (running.size()<jobLimit) {
                    if (view!=ordered || adjustable && !deferred && (lookX!=orderedX || lookZ!=orderedZ)) {
                        ordered=view;
                        order.clear();
                        order.addAll(view);
                        // Keep the comparator stable even while the player pans.
                        int cx=lookX,cz=lookZ;
                        orderedX=cx;
                        orderedZ=cz;
                        order.sort(Comparator.comparingLong(k->fromLook(k,cx,cz)));
                        // Adjacent tiles can now share unfinished links. Keep the nearest tiles
                        // first and leave the extra shore-shading margin to terrain sampling.
                        roadOrder.clear();
                        roadOrder.addAll(order);
                        order.addAll(marginTiles);
                    }
                    // Two clicked tiles at most. Run their terrain and exact tile requests before
                    // background work, including if the player has panned away from the first end.
                    for (long key:clicks) {
                        if (running.size()>=jobLimit) break;
                        if (needsDetail(key,stride) && !running.containsKey("g"+key) && !running.containsKey("f"+key))
                            running.put("f"+key,pool.submit(traced(id,()->job(id,network,batch,'f',key))));
                        if (running.size()<jobLimit && !batch.waiting(key) && !plannedTiles.containsKey(key) && !running.containsKey("r"+key))
                            running.put("r"+key,pool.submit(traced(id,()->job(id,network,batch,'r',key))));
                    }
                    // Start some independent routes alongside the first terrain samples. The regular
                    // road pass below picks up the rest as soon as rough terrain is in flight.
                    if (!deferred && earlyRoads>0 && network.previewRoads() && batch.queued()<workers) {
                        for (String key:running.keySet()) if (key.charAt(0)=='r' || key.charAt(0)=='l') earlyRoads--;
                        for (long key:roadOrder) {
                            if (earlyRoads<=0 || running.size()>=jobLimit) break;
                            if (batch.waiting(key) || plannedTiles.containsKey(key) || running.containsKey("r"+key)) continue;
                            running.put("r"+key,pool.submit(traced(id,()->job(id,network,batch,'r',key))));
                            earlyRoads--;
                        }
                    }
                    // At the normal starting scale locate visible places without waiting for every
                    // connecting road. A wide overview must not front-load hundreds of village jobs.
                    boolean placesFirst=adjustable && roadOrder.size()<=96;
                    for (int pass=0;pass<(deferred?1:4) && running.size()<jobLimit;pass++) {
                        if (pass==1 && !placesFirst) continue;
                        // Work on a full wave of registered links before opening still more tiles.
                        // Drain the tail even after a switch from a fast mode to a single worker.
                        int queued=batch.queued();
                        if (queued>0 && (mode>=3 && pass==2 && queued>=workers ||
                                pass==3 && (mode>=3 || adjustable && running.isEmpty()))) {
                            boolean terrain=mode==3 && roadOrder.stream().anyMatch(k->needsDetail(k,stride));
                            int help=mode<3?1:PreviewTerrain.helpers(mode,jobLimit-running.size(),queued,terrain);
                            for (int i=0;i<help;i++) {
                                running.put("link"+helperId++,pool.submit(traced(id,()->{
                                    long begin=System.nanoTime();
                                    batch.help(mode==4?12:4,()->run.get()==id && cpuMode==mode &&
                                            (motion.remaining(System.nanoTime(),mode)==0 || !priority.isEmpty()) && !decision.isDone());
                                    T_ROUTES.addAndGet(System.nanoTime()-begin);
                                })));
                            }
                        }
                        int passLimit=jobLimit;
                        if (mode==3 && pass==2 && workers>1 && roadOrder.stream().anyMatch(k->needsDetail(k,stride)))
                            passLimit--;
                        for (long key:pass==1 || pass==2?roadOrder:order) {
                            if (running.size()>=passLimit) break;
                            char kind=pass==0?'g':pass==1?'h':pass==2?'r':'f';
                            boolean need=switch (kind) {
                                case 'g' -> !groundTiles.containsKey(key) && !running.containsKey("f"+key);
                                case 'h' -> !earlyPlaces.containsKey(key) && !plannedTiles.containsKey(key)
                                        && !running.containsKey("r"+key) && !batch.waiting(key);
                                case 'r' -> !batch.waiting(key) && !plannedTiles.containsKey(key);
                                default -> view.contains(key) && needsDetail(key,stride);
                            };
                            // Fine ground waits for the rough ground of its tile, and one job of a kind per tile.
                            if (!need || running.containsKey(kind+""+key) || kind=='f' && running.containsKey("g"+key)) continue;
                            running.put(kind+""+key,pool.submit(traced(id,()->job(id,network,batch,kind,key))));
                        }
                    }
                }
                // A long search already in progress cannot be interrupted safely. During a pan
                // use the coordinator's idle wait to sample a couple of missing tiles instead.
                // This is the only submitter. Never sample over a queued coarse or fine job.
                boolean filled=false;
                if (adjustable && workers>1 && covered!=view && running.size()==jobLimit &&
                        (deferred || mode>=3) && running.keySet().stream().allMatch(k->k.startsWith("r") || k.startsWith("link"))) {
                    long until=System.nanoTime()+3_000_000L;
                    int count=0;
                    for (var keys:List.of(view,marginTiles)) {
                        for (long key:keys) {
                            if (wanted!=view || run.get()!=id || decision.isDone()) break;
                            if (groundTiles.containsKey(key)) continue;
                            job(id,network,batch,'g',key);
                            changed.add(key);
                            filled=true;
                            if (++count==2 || System.nanoTime()>=until) break;
                        }
                        if (filled) break;
                    }
                    if (!filled) covered=view;
                }
                if (!running.isEmpty() || deferred) {
                    int all=4*view.size(),left=0;
                    for (long key:view) {
                        if (!groundTiles.containsKey(key)) left++;
                        if (needsDetail(key,stride)) left++;
                        if (!plannedTiles.containsKey(key)) left+=2;
                    }
                    if (!busy && (left!=0 || !running.isEmpty())) { busy=true; start=System.nanoTime(); reported=-1; }
                    int progress=(all-left)*100/Math.max(1,all);
                    if (busy && progress!=reported) {
                        reported=progress;
                        status=tr("status.planning",String.valueOf(progress));
                    }
                }
                long now=System.nanoTime();
                long interval=adjustable && (deferred || filled)?40_000_000L:
                        adjustable && (publishedRoads<3 || !clicks.isEmpty() || mode>=3)?65_000_000L:180_000_000L;
                if ((!changed.isEmpty() || publishedRoads!=found.size()) && (running.isEmpty() || now-shownAt>interval)) {
                    long c0=System.nanoTime();
                    var again=new HashSet<Long>();
                    for (long key:changed) if (key!=Long.MIN_VALUE)
                        for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) again.add(tile(tileX(key)+dx,tileZ(key)+dz));
                    for (long key:again) colour(key,sea);
                    changed.clear();
                    letGo();
                    long c1=System.nanoTime();
                    publishedRoads=found.size();
                    publish(network,id);
                    T_COLOUR.addAndGet(c1-c0);
                    T_PUBLISH.addAndGet(System.nanoTime()-c1);
                    shownAt=System.nanoTime();
                }
                if (running.isEmpty()) {
                    if (wanted!=view) continue;
                    if (deferred) {
                        // The coarse pass cannot declare the view complete, even if the deadline
                        // expired while publishing. Always rescan once at full detail after it.
                        synchronized (wake) {
                            long delay=motion.remaining(System.nanoTime(),cpuMode);
                            if (delay>0 && wanted==view && run.get()==id) {
                                try { wake.wait(delay/1_000_000L,(int)(delay%1_000_000L)); }
                                catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                            }
                        }
                        continue;
                    }
                    if (batch.queued()>0) continue;
                    if (busy) finished(start,id);
                    synchronized (wake) {
                        try { if (wanted==view && run.get()==id) wake.wait(); }
                        catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                    }
                    continue;
                }
                // Once coarse ground is visible, road searches can occupy the whole pool
                // for seconds. Use one otherwise idle wait for a single detail tile.
                // Only this thread submits work. With only roads in flight no sample
                // can race another one for the same tile. Never hold wake while sampling.
                if (assist && !planned.isDone() && movedAt!=0 && now-movedAt>=250_000_000L
                        && running.size()==jobLimit && running.keySet().stream().allMatch(name->name.charAt(0)=='r')) {
                    for (long key:order) if (view.contains(key) && needsDetail(key,stride)) {
                        if (view==wanted && run.get()==id && !decision.isDone()) {
                            job(id,network,batch,'f',key);
                            changed.add(key);
                        }
                        break;
                    }
                }
                synchronized (wake) {
                    // A job can finish between the completion scan and this wait.
                    if (run.get()!=id || wanted!=view || running.values().stream().anyMatch(Future::isDone)) continue;
                    try { wake.wait(filled?6:40); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); return; }
                }
            }
        }

        // One job for a tile: 'g' rough ground, 'h' place markers, 'r' roads, 'f' fine ground.
        private void job(int id,RoadNetwork network,RoadNetwork.PreviewBatch batch,char kind,long key) {
            if (run.get()!=id || !(wanted.contains(key) || kind=='g' && shadeOnly.contains(key))) return;
            // A queued job may have been submitted before the user moved. Leave active caches alone.
            if (kind!='g' && adjustable && !priority.contains(key) && motion.remaining(System.nanoTime(),cpuMode)>0) return;
            int tx=tileX(key),tz=tileZ(key);
            long t0=System.nanoTime();
            switch (kind) {
                case 'g' -> { sampleGround(id,tx,tz,false); T_GROUND.addAndGet(System.nanoTime()-t0); }
                case 'f' -> { sampleGround(id,tx,tz,true); T_GROUND.addAndGet(System.nanoTime()-t0); }
                case 'h' -> {
                    var places=placesOf(network,tx,tz);
                    synchronized (this) {
                        if (id==run.get() && wanted.contains(key) && !plannedTiles.containsKey(key))
                            earlyPlaces.put(key,places);
                    }
                    T_HUBS.addAndGet(System.nanoTime()-t0);
                }
                default -> {
                    if (plannedTiles.containsKey(key)) return;
                    // Another worker may finish our last link and publish this tile. Keep the
                    // callback tied to the original plan and check the current view at delivery.
                    java.util.function.Consumer<List<Route>> complete=routes->{
                        if (run.get()!=id || !wanted.contains(key)) return;
                        long t1=System.nanoTime();
                        var hubs=earlyPlaces.get(key);
                        if (hubs==null) hubs=placesOf(network,tx,tz);
                        // Isolated villages still need streets after their tile is complete.
                        for (Hub h:hubs) if (h.kind()==Kind.VILLAGE) network.places.layout(h);
                        long hubTime=System.nanoTime()-t1;
                        T_HUBS.addAndGet(hubTime);
                        // The delivering worker records its whole batch below, including this callback.
                        T_ROUTES.addAndGet(-hubTime);
                        synchronized (this) {
                            if (run.get()!=id || !wanted.contains(key)) return;
                            for (Route r:routes) found.putIfAbsent(previewKey(r),r);
                            plannedTiles.put(key,new Tile(hubs,routes));
                            earlyPlaces.remove(key);
                        }
                    };
                    if (network.previewRoads()) {
                        batch.tile(key,tx,tz,()->run.get()==id && wanted.contains(key),
                                adjustable || found.size()<12?r->{ if (wanted.contains(key)) accept(id,r); }:null,complete);
                    } else complete.accept(List.of());
                    T_ROUTES.addAndGet(System.nanoTime()-t0);
                }
            }
        }

        private String previewKey(Route route) {
            // One immutable route can be delivered once per tile, again at tile completion,
            // and again on eviction. A weak key lets its fingerprint go with the route.
            return adjustable && cpuMode>=3?routeKeys.computeIfAbsent(route,WorldPreview::signature):signature(route);
        }

        private synchronized void accept(int id,Route route) {
            if (run.get()==id) found.putIfAbsent(previewKey(route),route);
        }

        // The tiles in view are planned: says so, and for the first view lets the waiting checks go on.
        private synchronized void finished(long start,int id) {
            if (run.get()!=id) return;
            long took=(System.nanoTime()-start)/1_000_000;
            var list=new ArrayList<>(found.values());
            lastRoutes=list;
            var counts=new TreeMap<String,Integer>();
            for (Route r:list) counts.merge(r.tier().name(),1,Integer::sum);
            // How far from the spawn the planned land reaches, in whole kilometres.
            long reach=0;
            for (long key:plannedTiles.keySet()) {
                long x0=tileX(key)*(long)RoadNetwork.TILE-spawn.x(),z0=tileZ(key)*(long)RoadNetwork.TILE-spawn.z();
                reach=Math.max(reach,Math.max(Math.max(Math.abs(x0),Math.abs(x0+RoadNetwork.TILE)),Math.max(Math.abs(z0),Math.abs(z0+RoadNetwork.TILE))));
            }
            status=tr("status.done",String.valueOf(list.size()),String.valueOf(Math.max(1,Math.round(reach/1000f))),
                    String.format(Locale.ROOT,"%.1f",took/1000.0));
            LOG.info("Preview before: {} tiles, {} threads, {} routes {}, planned in {} ms, {} changes, {} chunks loaded",plannedTiles.size(),
                    workers(),list.size(),counts,took,edits.size(),level.getChunkSource().getLoadedChunksCount());
            LOG.info("Preview timing: ground {} ms, routes {} ms, hubs {} ms (thread time), colour {} ms, publish {} ms (plan thread)",
                    T_GROUND.getAndSet(0)/1_000_000,T_ROUTES.getAndSet(0)/1_000_000,T_HUBS.getAndSet(0)/1_000_000,
                    T_COLOUR.getAndSet(0)/1_000_000,T_PUBLISH.getAndSet(0)/1_000_000);
            busy=false;
            boolean first=!planned.isDone();
            planned.complete(null);
            String dumpTo=System.getProperty("fourwinds.preview.dump");
            if (first && dumpTo!=null) dump(Path.of(dumpTo));
        }

        // The places whose middle lies in one tile.
        private List<Hub> placesOf(RoadNetwork network,int tx,int tz) {
            int x0=tx*RoadNetwork.TILE,z0=tz*RoadNetwork.TILE,half=RoadNetwork.TILE/2;
            var out=new ArrayList<Hub>();
            for (Hub h:network.places.hubs(new Point(x0+half,z0+half),half*3/2)) {
                int x=h.center().x(),z=h.center().z();
                if (x>=x0 && z>=z0 && x<x0+RoadNetwork.TILE && z<z0+RoadNetwork.TILE) out.add(h);
            }
            return out;
        }

        // Far from the view, the ground of tiles goes once there are many; it is read again if the view comes back.
        private static final int KEEP_TILES=1280;

        private void letGo() {
            earlyPlaces.keySet().removeIf(key->!wanted.contains(key));
            if (groundTiles.size()<=KEEP_TILES && plannedTiles.size()<=KEEP_TILES) return;
            var view=wanted;
            var keys=new HashSet<Long>(groundTiles.keySet());
            keys.addAll(plannedTiles.keySet());
            var all=new ArrayList<Long>(keys);
            all.removeIf(view::contains);
            int cx=lookX,cz=lookZ;
            all.sort(Comparator.<Long>comparingLong(k->fromLook(k,cx,cz)).reversed());
            // Drop the associated roads and places as well. An adjacent retained tile may still
            // reference the same road, so rebuild the union only after an eviction batch.
            synchronized (this) {
                boolean evicted=false;
                for (int i=0;i<all.size() && Math.max(groundTiles.size(),plannedTiles.size())>KEEP_TILES*9/10;i++) {
                    long key=all.get(i);
                    if (wanted.contains(key) || shadeOnly.contains(key)) continue;
                    groundTiles.remove(key);
                    colourTiles.remove(key);
                    evicted|=plannedTiles.remove(key)!=null;
                }
                if (evicted) {
                    found.clear();
                    for (var tile:plannedTiles.values())
                        for (Route r:tile.routes) found.putIfAbsent(previewKey(r),r);
                }
            }
        }

        private void publish(RoadNetwork network,int id) {
            // Completion inserts the tile after its routes. Only resolve a click against a
            // picture which includes both, never against the earlier empty background.
            var ready=Set.copyOf(plannedTiles.keySet());
            var entries=new ArrayList<>(found.entrySet());
            entries.sort(Comparator.comparingInt((Map.Entry<String,Route> e)->rank(e.getValue().tier()))
                    .thenComparing(Map.Entry::getKey));
            var routes=new ArrayList<Route>(entries.size());
            for (var entry:entries) routes.add(entry.getValue());
            var keys=new HashSet<Long>();
            var hubs=new ArrayList<Hub>();
            for (long key:ready) {
                var tile=plannedTiles.get(key);
                if (tile!=null) for (Hub h:tile.hubs) if (keys.add(h.key())) hubs.add(h);
            }
            for (var places:earlyPlaces.values()) for (Hub h:places) if (keys.add(h.key())) hubs.add(h);
            hubs.sort(Comparator.comparingLong(Hub::key));
            synchronized (this) {
                if (run.get()!=id) return;
                drawn=new Drawn(id,network,List.copyOf(routes),List.copyOf(hubs),ready);
                version.incrementAndGet();
            }
        }

        /** True when the tile under this block is planned, so the map shows it. */
        boolean shown(int x,int z) {
            return plannedTiles.containsKey(tile(Math.floorDiv(x,RoadNetwork.TILE),Math.floorDiv(z,RoadNetwork.TILE)));
        }

        // The packed column of the sample at (sx, sz) of the whole lattice (block sx*SAMPLE, sz*SAMPLE), or
        // Integer.MIN_VALUE where it was not read.
        private int column(int sx,int sz) {
            int tx=Math.floorDiv(sx,EDGE),tz=Math.floorDiv(sz,EDGE);
            var g=groundTiles.get(tile(tx,tz));
            return g==null?Integer.MIN_VALUE:g.cells[sx-tx*EDGE+(sz-tz*EDGE)*EDGE];
        }

        // Development aid (-Dfourwinds.preview.dump=FILE): the ground samples, roads and places of the plan as JSON,
        // for drawing trial maps outside the game.
        private void dump(Path file) {
            var d=drawn;
            if (d==null) return;
            var b=new StringBuilder("{");
            int samples=2*RADIUS/SAMPLE+2,groundX=Math.floorDiv(minX,SAMPLE)*SAMPLE,groundZ=Math.floorDiv(minZ,SAMPLE)*SAMPLE;
            var ground=new int[samples*samples];
            for (int z=0;z<samples;z++) for (int x=0;x<samples;x++) ground[x+z*samples]=column(groundX/SAMPLE+x,groundZ/SAMPLE+z);
            b.append("\"samples\":").append(samples).append(",\"sample\":").append(SAMPLE).append(",\"groundX\":").append(groundX)
                    .append(",\"groundZ\":").append(groundZ).append(",\"minX\":").append(minX).append(",\"minZ\":").append(minZ)
                    .append(",\"pixel\":").append(PIXEL).append(",\"size\":").append(size).append(",\"sea\":").append(level.getSeaLevel())
                    .append(",\"spawn\":[").append(spawn.x()).append(',').append(spawn.z()).append("]");
            b.append(",\"top\":[");
            for (int i=0;i<ground.length;i++) { if (i>0) b.append(','); b.append(ground[i]==Integer.MIN_VALUE?-9999:Column.top(ground[i])); }
            b.append("],\"wet\":[");
            for (int i=0;i<ground.length;i++) { if (i>0) b.append(','); b.append(ground[i]!=Integer.MIN_VALUE && Column.wet(ground[i])?1:0); }
            b.append("],\"roads\":[");
            boolean firstRoad=true;
            for (Route r:d.routes) {
                var o=d.network.origin(r);
                boolean mine=o!=null && (o.edit()!=null || o.line().equals("link") && o.b()!=null && d.network.edits.forced(o.a(),o.b()));
                if (!firstRoad) b.append(',');
                firstRoad=false;
                b.append("{\"tier\":\"").append(r.tier()).append("\",\"mine\":").append(mine).append(",\"pts\":[");
                for (int t=r.start();t<=r.end();t++) {
                    int c=r.center(t);
                    if (t>r.start()) b.append(',');
                    b.append(r.eastWest()?t:c).append(',').append(r.eastWest()?c:t);
                }
                b.append("]}");
            }
            b.append("],\"places\":[");
            var nodes=d.network.edits.nodes();
            for (int i=0;i<d.hubs.size();i++) {
                Hub h=d.hubs.get(i);
                if (i>0) b.append(',');
                b.append("{\"kind\":\"").append(nodes.contains(h.center())?"NODE":h.kind().name()).append("\",\"x\":").append(h.center().x())
                        .append(",\"z\":").append(h.center().z()).append('}');
            }
            b.append("]}");
            try { Files.writeString(file,b); LOG.info("Preview: plan written to {}",file); }
            catch (IOException e) { LOG.warn("Preview: could not write {}",file,e); }
        }

        private boolean needsDetail(long key,int stride) {
            var g=groundTiles.get(key);
            return g==null || g.stride>stride;
        }

        // First show a sparse sample. Fill in the missing columns without asking for earlier samples
        // again. The final lattice is unchanged, including when zooming in from the overview.
        private void sampleGround(int id,int tx,int tz,boolean refine) {
            long key=tile(tx,tz);
            var old=groundTiles.get(key);
            int target=detail;
            int stride=refine?target:PreviewTerrain.initialStride(target,adjustable);
            if (EDGE%stride!=0) stride=1;
            if (old!=null && old.stride<=stride) return;
            var survey=GroundSurvey.of(level);
            int[] g=new int[EDGE*EDGE];
            int x0=tx*RoadNetwork.TILE,z0=tz*RoadNetwork.TILE;
            for (int z=0;z<EDGE;z+=stride) {
                if (run.get()!=id || !(wanted.contains(key) || !refine && shadeOnly.contains(key))
                        || refine && stride<detail) return;
                for (int x=0;x<EDGE;x+=stride) {
                    int c=old!=null && x%old.stride==0 && z%old.stride==0?old.cells[x+z*EDGE]
                            :survey.estimateOnce(x0+x*SAMPLE,z0+z*SAMPLE);
                    if (stride==1) g[x+z*EDGE]=c;
                    else for (int row=z;row<z+stride;row++) Arrays.fill(g,row*EDGE+x,row*EDGE+x+stride,c);
                }
            }
            var next=new Terrain(stride,g);
            synchronized (this) {
                if (run.get()==id && (wanted.contains(key) || !refine && shadeOnly.contains(key)))
                    groundTiles.merge(key,next,(a,b)->a.stride<=b.stride?a:b);
            }
        }

        private static Map<String,String> worldTexts() {
            var out=new LinkedHashMap<String,String>();
            for (var key:RoadConfig.all()) if (key.kind==RoadConfig.Kind.WORLD) out.put(key.name,text(key));
            return out;
        }

        static Map<String,String> allTexts() {
            var out=new LinkedHashMap<String,String>();
            for (var key:RoadConfig.all()) out.put(key.name,text(key));
            return out;
        }

        @SuppressWarnings({"unchecked","rawtypes"})
        private static String text(RoadConfig.Key key) { return key.format(key.get()); }

        /** After the settings changed: plans again when a key that shapes the network did. */
        public void settingsChanged() {
            if (!worldTexts().equals(plannedWith)) replan();
        }

        private static int rank(Route.Tier tier) { return tier==Route.Tier.TRACK?0:tier==Route.Tier.LANE?1:2; }

        // ---- the map as the screen shows it -----------------------------------------------------------------

        // How far out from the shore water stops getting darker, in samples.
        private static final int DEEP=7;

        // Read a margin from neighbouring tiles for both the shore distance and the slope.
        private void colour(long key,int sea) {
            if (!groundTiles.containsKey(key)) return;
            int m=DEEP+1,w=EDGE+2*m,all=w*w;
            int sx0=tileX(key)*EDGE-m,sz0=tileZ(key)*EDGE-m;
            var height=new int[all];
            var wet=new boolean[all];
            var known=new boolean[all];
            for (int z=0;z<w;z++) {
                int sz=sz0+z,tz=Math.floorDiv(sz,EDGE),row=Math.floorMod(sz,EDGE)*EDGE;
                int last=Integer.MIN_VALUE;
                Terrain tile=null;
                for (int x=0;x<w;x++) {
                    int sx=sx0+x,tx=Math.floorDiv(sx,EDGE);
                    if (tx!=last) { tile=groundTiles.get(tile(tx,tz)); last=tx; }
                    if (tile==null) continue;
                    int c=tile.cells[sx-tx*EDGE+row],i=x+z*w;
                    known[i]=true;
                    height[i]=Column.top(c);
                    wet[i]=Column.wet(c);
                }
            }
            // Fill the first picture smoothly between real samples. These scratch buffers
            // never feed the cursor, the planner, or the final sampling lattice.
            var centre=groundTiles.get(key);
            if (adjustable && centre!=null && centre.stride==8 && detail<8)
                PreviewTerrain.interpolate(height,wet,known,w,m,EDGE,8);
            // The distance of each wet sample from the shore (a chamfer distance, close to a straight line). A lone
            // dry sample in open water is no shore.
            var depth=new float[all];
            Arrays.fill(depth,DEEP);
            for (int z=0;z<w;z++) for (int x=0;x<w;x++) {
                int i=x+z*w;
                if (!known[i] || wet[i]) continue;
                int dry=0;
                for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                    int qx=x+dx,qz=z+dz;
                    if ((dx!=0 || dz!=0) && qx>=0 && qz>=0 && qx<w && qz<w && known[qx+qz*w] && !wet[qx+qz*w]) dry++;
                }
                if (dry>=2) depth[i]=0;
            }
            for (int pass=0;pass<2;pass++)
                for (int k=0;k<all;k++) {
                    int i=pass==0?k:all-1-k,x=i%w,z=i/w,step=pass==0?-1:1;
                    float best=depth[i];
                    int qz=z+step;
                    if (x+step>=0 && x+step<w) best=Math.min(best,depth[i+step]+1);
                    if (qz>=0 && qz<w) {
                        best=Math.min(best,depth[x+qz*w]+1);
                        if (x-1>=0) best=Math.min(best,depth[x-1+qz*w]+1.41f);
                        if (x+1<w) best=Math.min(best,depth[x+1+qz*w]+1.41f);
                    }
                    depth[i]=Math.min(DEEP,best);
                }
            var surface=PreviewTerrain.smooth(height,wet,known,w);
            var out=new int[EDGE*EDGE];
            for (int z=0;z<EDGE;z++) for (int x=0;x<EDGE;x++) {
                int i=x+m+(z+m)*w,o=x+z*EDGE;
                if (!known[i]) { out[o]=UNKNOWN; continue; }
                out[o]=wet[i]?PreviewTerrain.water(depth[i]/DEEP)
                        :PreviewTerrain.land(height[i]-sea,i,w,SAMPLE,surface,wet,known);
            }
            colourTiles.put(key,out);
        }

        /**
         * The map as the screen shows it: {@code res} by {@code res} ARGB pixels of the part of the picture from
         * {@code (u, v)}, {@code span} of its pixels across. The ground keeps its square pixels at every zoom;
         * roads are lines of their own width, outlined, and places are marks of a fixed size.
         */
        public int[] render(double u,double v,double span,int res,double scale) {
            var pixels=new int[res*res];
            render(u,v,span,res,scale,null,pixels,new byte[pixels.length]);
            return pixels;
        }

        /** The client owns both buffers and reuses them between frames. Console renders are independent. */
        public void render(double u,double v,double span,int res,double scale,Selection selected,int[] out,byte[] mask) {
            render(u,v,span,res,scale,selected,out,mask,span);
        }

        // A pan buffer changes the texture bounds, never the zoom at which village streets become visible.
        public void render(double u,double v,double span,int res,double scale,Selection selected,int[] out,byte[] mask,double visibleSpan) {
            var d=drawn;
            double perPixel=span/res*PIXEL/SAMPLE;
            double sx0=(minX+u*PIXEL)/(double)SAMPLE,sz0=(minZ+v*PIXEL)/(double)SAMPLE;
            PreviewTerrain.draw(out,res,EDGE,sx0,sz0,perPixel,UNKNOWN,(x,z)->colourTiles.get(tile(x,z)));
            if (d!=null) new Sketch(out,res,u,v,span,scale).draw(d,selected,mask,showStreets(visibleSpan));
        }

        // Draws the roads and places of a plan over the ground of render(), in that view.
        private int[] bounds(Route r) {
            return boxes.computeIfAbsent(r,k->{
                int lo=Integer.MAX_VALUE,hi=Integer.MIN_VALUE;
                for (int t=k.start();t<=k.end();t++) { int c=k.center(t); lo=Math.min(lo,c); hi=Math.max(hi,c); }
                return k.eastWest()?new int[]{k.start(),lo,k.end(),hi}:new int[]{lo,k.start(),hi,k.end()};
            });
        }

        // The centre line every 2 blocks, each point the mean of the points round it (fewer near the ends, which
        // stay where they are), so a road drawn thin does not wobble block by block.
        private float[] smoothed(Route r) {
            return lines.computeIfAbsent(r,k->{
                int n=(k.end()-k.start())/2+1+((k.end()-k.start())%2==0?0:1);
                var xs=new double[n];
                var zs=new double[n];
                for (int i=0;i<n;i++) {
                    int t=Math.min(k.end(),k.start()+2*i),c=k.center(t);
                    xs[i]=k.eastWest()?t:c;
                    zs[i]=k.eastWest()?c:t;
                }
                var sx=new double[n+1];
                var sz=new double[n+1];
                for (int i=0;i<n;i++) { sx[i+1]=sx[i]+xs[i]; sz[i+1]=sz[i]+zs[i]; }
                var out=new float[2*n];
                for (int i=0;i<n;i++) {
                    int w=Math.min(SMOOTH,Math.min(i,n-1-i));
                    out[2*i]=(float)((sx[i+w+1]-sx[i-w])/(2*w+1)+0.5);
                    out[2*i+1]=(float)((sz[i+w+1]-sz[i-w])/(2*w+1)+0.5);
                }
                return out;
            });
        }

        private final class Sketch {
            final int[] out;
            final int res,rows;
            final double u,v,span,scale,perBlock;

            Sketch(int[] out,int res,double u,double v,double span,double scale) {
                this.out=out; this.res=res; this.rows=out.length/res; this.u=u; this.v=v; this.span=span; this.scale=scale;
                perBlock=res/(span*PIXEL);
            }

            double ox(double x) { return ((x-minX)/PIXEL-u)/span*res; }
            double oz(double z) { return ((z-minZ)/PIXEL-v)/span*res; }

            void draw(Drawn d,Selection selected,byte[] mask,boolean showVillageStreets) {
                var roads=new PreviewRoads(out,res,minX+u*PIXEL,minZ+v*PIXEL,perBlock,scale,mask);
                if (showVillageStreets) streets(d,roads);
                var shown=new ArrayList<Route>();
                double margin=Math.max(4*scale,4*perBlock);
                for (Route r:d.routes) {
                    int[] b=bounds(r);
                    if (ox(b[2])<-margin || ox(b[0])>res+margin || oz(b[3])<-margin || oz(b[1])>rows+margin) continue;
                    shown.add(r);
                    var style=style(r,d,selected);
                    roads.line(smoothed(r),r.tier().width,style);
                }
                roads.paint();
                // Crossroads: where a road ends on another, and the crossroads of open country.
                for (Route r:shown)
                    for (var end:List.of(r.first(),r.last()))
                        if (end!=null && (end.kind()==Route.End.TEE || end.kind()==Route.End.WAYPOINT)) crossroads(end.point().x(),end.point().z(),RING);
                int s=(int)Math.max(1,Math.round(scale));
                var nodes=d.network.edits.nodes();
                for (Hub h:d.hubs) {
                    int px=(int)Math.floor(ox(h.center().x())),pz=(int)Math.floor(oz(h.center().z()));
                    if (h.kind()==Kind.VILLAGE || h.kind()==Kind.PIXIES) house(px,pz,s);
                    else if (nodes.contains(h.center())) crossroads(h.center().x(),h.center().z(),OWN_FILL);
                    else if (h.kind()==Kind.WAYPOINT) crossroads(h.center().x(),h.center().z(),RING);
                    else { box(px,pz,s,1,BLACK,LANDMARK); dot(px,pz-3*s,s,LANDMARK); }
                }
                if (!console) return; // The interactive view places its flag in GUI pixels.
                var at=spawnAt!=null?spawnAt:spawn;
                int sx=(int)Math.floor(ox(at.x())),sz=(int)Math.floor(oz(at.z()));
                // The spawn: a cross with a dark rim, so it shows on sand and snow too; the player's own is bigger.
                int arm=spawnAt!=null?8:6;
                for (int k=-arm;k<=arm;k++) if (Math.abs(k)>2) { dot(sx+k*s-s,sz-s,3*s,BLACK); dot(sx-s,sz+k*s-s,3*s,BLACK); }
                for (int k=-arm;k<=arm;k++) if (Math.abs(k)>2) { dot(sx+k*s,sz,s,WHITE); dot(sx,sz+k*s,s,WHITE); }
            }

            // A crossroads: a dark dot in a ring.
            void crossroads(int x,int z,int ring) {
                double cx=ox(x),cz=oz(z);
                if (cx<-8*scale || cz<-8*scale || cx>res+8*scale || cz>rows+8*scale) return;
                disc(cx,cz,1.4*scale,ring);
                disc(cx,cz,1.0*scale,DOT);
            }

            // Draw all borders together, then all interiors. Adjacent rows and touching templates join seamlessly.
            void streets(Drawn d,PreviewRoads roads) {
                int x0=minX+(int)Math.floor(u*PIXEL)-4,z0=minZ+(int)Math.floor(v*PIXEL)-4;
                int x1=x0+(int)Math.ceil(res/perBlock)+8,z1=z0+(int)Math.ceil(rows/perBlock)+8;
                double extra=Math.max(0,(0.72*scale-3*perBlock)*0.5);
                int edge=Math.max(1,(int)Math.round(0.32*scale));
                for (int pass=0;pass<2;pass++) {
                    double pad=extra+(pass==0?edge:0);
                    for (Hub h:d.hubs) {
                        if (h.kind()!=Kind.VILLAGE) continue;
                        var paths=d.network.places.streets(h);
                        if (paths==null || !paths.intersects(x0,z0,x1,z1)) continue;
                        for (var row:paths.rows) {
                            int top=Math.max(0,(int)Math.round(oz(row.z())-pad));
                            int bottom=Math.min(rows,(int)Math.round(oz(row.z()+1.0)+pad));
                            if (top>=bottom) continue;
                            int left=Math.max(0,(int)Math.round(ox(row.x1())-pad));
                            int right=Math.min(res,(int)Math.round(ox(row.x2()+1.0)+pad));
                            if (left>=right) continue;
                            for (int j=top;j<bottom;j++) roads.street(j,left,right,pass==0);
                        }
                    }
                }
            }

            void disc(double cx,double cz,double r,int colour) {
                int x0=(int)Math.floor(cx-r),x1=(int)Math.ceil(cx+r),z0=(int)Math.floor(cz-r),z1=(int)Math.ceil(cz+r);
                double r2=r*r;
                for (int z=Math.max(0,z0);z<=Math.min(rows-1,z1);z++)
                    for (int x=Math.max(0,x0);x<=Math.min(res-1,x1);x++) {
                        double dx=x+0.5-cx,dz=z+0.5-cz;
                        if (dx*dx+dz*dz<=r2) out[x+z*res]=colour;
                    }
            }

            void dot(int x,int z,int s,int colour) {
                for (int dz=0;dz<s;dz++) for (int dx=0;dx<s;dx++) {
                    int qx=x+dx,qz=z+dz;
                    if (qx>=0 && qz>=0 && qx<res && qz<rows) out[qx+qz*res]=colour;
                }
            }

            // A square mark, size cells out from the middle: an edge of one colour round a middle of another.
            void box(int x,int z,int s,int size,int edge,int middle) {
                for (int dz=-size;dz<=size;dz++) for (int dx=-size;dx<=size;dx++)
                    dot(x+dx*s,z+dz*s,s,Math.abs(dx)==size || Math.abs(dz)==size?edge:middle);
            }

            // A village: a cream house with a brown outline under a red roof.
            void house(int x,int z,int s) {
                for (int dx=-3;dx<=3;dx++) dot(x+dx*s,z-1*s,s,ROOF);
                for (int dx=-2;dx<=2;dx++) dot(x+dx*s,z-2*s,s,ROOF);
                for (int dx=-1;dx<=1;dx++) dot(x+dx*s,z-3*s,s,ROOF);
                dot(x,z-4*s,s,ROOF);
                for (int dz=0;dz<=2;dz++) for (int dx=-3;dx<=3;dx++)
                    dot(x+dx*s,z+dz*s,s,Math.abs(dx)==3 || dz==2?WALL:dz==1 && dx==0?WALL:WALL_LIGHT);
            }
        }

        /** Writes the picture, and with {@code list} the roads one to a line, into the world folder. */
        void write(String name,boolean list) throws IOException {
            // The square round the spawn the plan started with, a map pixel to a pixel.
            var image=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
            image.setRGB(0,0,size,size,render(0,0,size,size,1),0,size);
            String base=name==null?"fourwinds-preview":"fourwinds-preview-"+name;
            ImageIO.write(image,"png",root.resolve(base+".png").toFile());
            if (!list) return;
            var lines=new ArrayList<String>();
            for (Route r:lastRoutes) lines.add(signature(r));
            lines.sort(null);
            Files.write(root.resolve(base+".txt"),lines,StandardCharsets.UTF_8);
        }

        // ---- what the pointer is on ------------------------------------------------------------------------

        private static boolean showStreets(double span) { return span*PIXEL<=2048; }

        /** The actual block under the cursor. A regular pick snaps to a coarser sample or to a nearby road. */
        public boolean villagePath(double u,double v,double span) {
            var d=drawn;
            if (d==null || !showStreets(span)) return false;
            int x=minX+(int)Math.floor(u*PIXEL),z=minZ+(int)Math.floor(v*PIXEL);
            for (Hub h:d.hubs) {
                if (h.kind()!=Kind.VILLAGE) continue;
                var paths=d.network.places.streets(h);
                if (paths!=null && paths.contains(x,z)) return true;
            }
            return false;
        }

        /** What lies at a pixel of the map: a place within about 3 pixels, a road within 1, or the ground. */
        private PreviewRoads.Style style(Route r,Drawn d,Selection selected) {
            var origin=d.network.origin(r);
            if (selected!=null && selected.includes(origin)) return PreviewRoads.Style.SELECTED;
            if (origin!=null && (origin.edit()!=null || origin.line().equals("link") && origin.b()!=null
                    && d.network.edits.forced(origin.a(),origin.b()))) return PreviewRoads.Style.OWN;
            return switch (r.tier()) {
                case TRUNK -> PreviewRoads.Style.TRUNK;
                case LANE -> PreviewRoads.Style.LANE;
                case TRACK -> PreviewRoads.Style.TRACK;
            };
        }

        public Pick pick(int px,int pz) { return pick(px,pz,3); }

        public Pick pick(int px,int pz,double reach) {
            return pickAt(px+0.5,pz+0.5,reach*PIXEL/5,null);
        }

        /** Keep fractional coordinates until after the hit test. The tolerance is in GUI pixels. */
        public Pick pickAt(double u,double v,double blocksPerPixel,Selection selected) {
            return pickAt(drawn,u,v,blocksPerPixel,selected);
        }

        /** The Build tool can accept a click while the background is still filling in. */
        public Pick buildAt(double u,double v,double blocksPerPixel) {
            var d=drawn;
            if (!adjustable) return pickAt(d,u,v,blocksPerPixel,null);
            int x=(int)Math.floor(minX+u*PIXEL),z=(int)Math.floor(minZ+v*PIXEL);
            long key=tile(Math.floorDiv(x,RoadNetwork.TILE),Math.floorDiv(z,RoadNetwork.TILE));
            if (d!=null && d.generation==run.get() && d.ready.contains(key) && !needsDetail(key,detail))
                return pickAt(d,u,v,blocksPerPixel,null);
            return new Pick("pending",x,z,new Aim(u,v,blocksPerPixel,key));
        }

        /** Use the same hit test, ordering, centre line and water check as a click on a finished map. */
        public Pick resolveClick(Pick point) {
            if (point==null || !(point.what() instanceof Aim a)) return point;
            var d=drawn;
            if (d==null || d.generation!=run.get() || !d.ready.contains(a.key) || needsDetail(a.key,detail))
                return point;
            var pick=pickAt(d,a.u,a.v,a.blocksPerPixel,null);
            return pick==null?point:pick.snapped();
        }

        private Pick pickAt(Drawn d,double u,double v,double blocksPerPixel,Selection selected) {
            double wx=minX+u*PIXEL,wz=minZ+v*PIXEL;
            int x=(int)Math.floor(wx),z=(int)Math.floor(wz);
            if (d!=null) {
                double best=25*blocksPerPixel*blocksPerPixel;
                Hub near=null;
                for (Hub h:d.hubs) {
                    double dx=h.center().x()+0.5-wx,dz=h.center().z()+0.5-wz,d2=dx*dx+dz*dz;
                    if (d2<=best) { best=d2; near=h; }
                }
                if (near!=null) return new Pick("place",near.center().x(),near.center().z(),near);
                Route road=null;
                best=Double.POSITIVE_INFINITY;
                for (Route r:d.routes) {
                    int[] b=bounds(r);
                    double margin=1+r.tier().width*0.5+3*blocksPerPixel;
                    if (wx<b[0]-margin || wx>b[2]+margin || wz<b[1]-margin || wz>b[3]+margin) continue;
                    double reach=PreviewRoads.radius(1,blocksPerPixel,r.tier().width,style(r,d,selected))+1.5*blocksPerPixel;
                    double gap=PreviewRoads.distanceSquared(smoothed(r),wx,wz);
                    if (gap<=reach*reach && gap<best) { best=gap; road=r; }
                }
                if (road!=null) return new Pick("road",x,z,road);
            }
            if (!shown(x,z)) return null;
            return terrainPick(x,z);
        }

        // Rubber band only. Never pass this unsnapped point to an edit.
        public Pick dragAt(double u,double v) {
            return terrainPick((int)Math.floor(minX+u*PIXEL),(int)Math.floor(minZ+v*PIXEL));
        }

        private Pick terrainPick(int x,int z) {
            int c=column(Math.floorDiv(x,SAMPLE),Math.floorDiv(z,SAMPLE));
            return new Pick(c!=Integer.MIN_VALUE && Column.wet(c)?"water":"land",x,z,c);
        }

        /** A few lines about what lies at a pick, for the panel beside the map. */
        public List<Component> info(Pick pick) {
            var out=new ArrayList<Component>();
            var d=drawn;
            if (pick==null) return out;
            if (pick.what() instanceof Hub h && d!=null) {
                out.add(placeName(h,d.network));
                out.add(tr("info.at",String.valueOf(h.center().x()),String.valueOf(h.center().z())));
                int roads=0;
                for (Route r:d.routes) if (endsAt(r,h)) roads++;
                if (roads>0) out.add(tr("info.roads",String.valueOf(roads)));
                else if (!busy) out.add(why(h,d.network));
            } else if (pick.what() instanceof Route r && d!=null) {
                out.add(tr("tier."+r.tier().name().toLowerCase(Locale.ROOT)));
                out.add(tr("info.length",String.valueOf(length(r,d.routes,d.network))));
                var origin=d.network.origin(r);
                if (origin!=null) out.add(originText(origin,d.network));
            } else {
                out.add(tr("info.at",String.valueOf(pick.x()),String.valueOf(pick.z())));
                if (pick.kind().equals("water")) out.add(tr("info.water"));
                else if (pick.what() instanceof Integer c && c!=Integer.MIN_VALUE) {
                    out.add(tr("info.height",String.valueOf(Column.top(c))));
                    int slope=localSlope(pick.x(),pick.z(),Column.top(c));
                    if (slope>=0) out.add(tr("info.slope",String.valueOf(slope)));
                }
            }
            return out;
        }

        // Steepest of eight nearby slopes, over roughly one step of the road search. Never read
        // the generator on the render thread or turn missing ground and the sea into cliffs.
        private int localSlope(int x,int z,int height) {
            int sx=Math.floorDiv(x,SAMPLE),sz=Math.floorDiv(z,SAMPLE);
            int step=Math.max(1,RouteSearch.LATTICE/SAMPLE);
            double grade=-1;
            for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                if (dx==0 && dz==0) continue;
                int c=column(sx+dx*step,sz+dz*step);
                if (c==Integer.MIN_VALUE || Column.wet(c)) continue;
                grade=Math.max(grade,Math.abs(Column.top(c)-height)/(step*SAMPLE*Math.hypot(dx,dz)));
            }
            return grade<0?-1:(int)Math.round(Math.toDegrees(Math.atan(grade)));
        }

        private static boolean endsAt(Route r,Hub h) {
            return r.first().kind()!=Route.End.TEE && h.center().equals(r.first().target())
                    || r.last().kind()!=Route.End.TEE && h.center().equals(r.last().target());
        }

        // The whole road a leg belongs to: all the legs with the same origin.
        private static int length(Route r,List<Route> routes,RoadNetwork network) {
            var origin=network.origin(r);
            if (origin==null) return r.length();
            int sum=0;
            for (Route o:routes) if (origin.equals(network.origin(o))) sum+=o.length();
            return sum;
        }

        // Why no road reaches a place, from the roads already planned: nothing is planned for the question.
        private Component why(Hub h,RoadNetwork network) {
            if (!RoadConfig.ROADS.get()) return tr("why.off");
            String refusal=null;
            if (h.settlement()) for (Hub b:network.neighbours(h)) {
                String r=network.refusal(h,b);
                if (r!=null) { refusal=r; break; }
            }
            return tr("why."+(refusal==null?"none":whyKey(refusal,"none")));
        }

        Component placeName(Hub h,RoadNetwork network) {
            if (h.kind()==Kind.WAYPOINT)
                return tr((network.edits.nodes().contains(h.center())?"place.node":"place.crossroads"));
            String label=h.label()==null?"":h.label().replace('_',' ');
            return switch (h.kind()) {
                case VILLAGE -> label.isEmpty() || label.equals("village")?tr("place.village")
                        :tr("place.village_named",label);
                case PIXIES -> tr("place.pixies");
                case RUIN -> tr("place.ruin");
                default -> tr("place.landmark",label);
            };
        }

        private Component originText(RoadNetwork.Origin o,RoadNetwork network) {
            // A drawn road: its ends are places, or spots named by where they are.
            if (o.line().equals("path")) return tr("from.added",name(o.a().center(),network),name(o.b().center(),network));
            String a=o.a()==null?"?":placeName(o.a(),network).getString();
            if (o.line().equals("link") && o.b()!=null)
                return tr((network.edits.forced(o.a(),o.b())?"from.added":"from.link"),a,placeName(o.b(),network).getString());
            return tr("from."+o.line(),a);
        }

        // ---- the player's changes --------------------------------------------------------------------------

        /** The changes made so far, in the words of the screen. */
        public synchronized List<Component> editLines() {
            var out=new ArrayList<Component>();
            var d=drawn;
            for (var e:edits) out.add(editText(e,d==null?null:d.network));
            var at=spawnAt;
            if (at!=null) out.add(tr("spawn.line",at.x(),at.z()));
            return out;
        }

        /** For each change, why it laid no road; null where it did, or where it lays none. */
        public synchronized List<Component> editProblems() {
            var out=new ArrayList<Component>();
            var d=drawn;
            for (var e:edits) out.add(d==null?null:problem(e,d.network));
            if (spawnAt!=null) out.add(null);
            return out;
        }

        private Component problem(PlanEdits.Edit e,RoadNetwork network) {
            switch (e.type()) {
                case ROAD -> {
                    Hub a=network.places.at(e.at()),b=network.places.at(e.to());
                    if (a==null || b==null) return tr("why.gone");
                    String r=network.refusal(a,b);
                    return r==null?null:tr("why."+whyKey(r,"failed"));
                }
                case PATH -> {
                    Boolean laid=network.pathLaid(e);
                    if (laid==null || laid) return null;
                    String r=network.pathRefusal(e);
                    return tr("why."+whyKey(r==null?"":r,"failed"));
                }
                case BRANCH -> {
                    var ref=e.road();
                    if (network.places.at(e.at())==null || network.places.at(ref.a())==null
                            || ref.b()!=null && network.places.at(ref.b())==null) return tr("why.gone");
                    Boolean laid=network.branchLaid(e);
                    if (laid==null || laid) return null;
                    String r=network.branchRefusal(e);
                    if ("road".equals(r)) return tr("why.removed");
                    return tr("why."+whyKey(r==null?"":r,"failed"));
                }
                default -> { return null; }
            }
        }

        private static String whyKey(String refusal,String otherwise) {
            if (refusal.equals("removed")) return "removed";
            if (refusal.startsWith("water") || refusal.startsWith("crossing") || refusal.startsWith("slanting crossing")
                    || refusal.equals("bridge along a shore") || refusal.contains("search none at sea")) return "water";
            if (refusal.contains("search limit") || refusal.contains("search budget")) return "limit";
            if (refusal.contains("search")) return "failed";
            if (refusal.equals("grade") || refusal.startsWith("switchback")) return "steep";
            if (refusal.equals("crosses a road")) return "crosses";
            return otherwise;
        }

        private Component editText(PlanEdits.Edit e,RoadNetwork network) {
            return switch (e.type()) {
                case NODE -> tr("edit.node",String.valueOf(e.at().x()),String.valueOf(e.at().z()));
                case ROAD -> tr("edit.road",name(e.at(),network),name(e.to(),network));
                case PATH -> tr("edit.path",tr("tier."+(e.tier()==null?"lane":e.tier().name().toLowerCase(Locale.ROOT))),
                        name(e.at(),network),name(e.to(),network));
                case BRANCH -> tr("edit.branch",name(e.at(),network));
                case CUT -> e.road().b()!=null?tr("edit.cut",name(e.road().a(),network),name(e.road().b(),network))
                        :tr("edit.cut_added",tr("line."+e.road().line()),name(e.road().a(),network));
            };
        }

        // Keep the coordinates of a connection to a road so two such edits can be told apart.
        private String name(Point p,RoadNetwork network) {
            Hub h=network==null?null:network.places.at(p);
            return h==null?p.x()+", "+p.z():placeName(h,network).getString();
        }

        /** Puts down a crossroads; null when done, otherwise why not. */
        public synchronized Component addNode(int x,int z) {
            var d=drawn;
            if (d==null) return tr("edit.wait");
            if (!shown(x,z)) return tr("edit.outside");
            int c=GroundSurvey.of(level).estimate(x,z);
            if (Column.wet(c) || Column.top(c)<=level.getSeaLevel()) return tr("edit.water");
            for (Hub h:d.network.places.hubs(new Point(x,z),NODE_CLEARANCE))
                return tr("edit.close",placeName(h,d.network));
            return add(new PlanEdits.Edit(PlanEdits.Type.NODE,new Point(x,z),null,null));
        }

        /** Adds a road between two places. */
        public synchronized Component addRoad(Pick from,Pick to) {
            var d=drawn;
            if (d==null) return tr("edit.wait");
            if (from==null || to==null || !(from.what() instanceof Hub a) || !(to.what() instanceof Hub b)) return tr("edit.place");
            if (a.key()==b.key()) return tr("edit.same");
            if (!a.settlement() && !b.settlement()) return tr("edit.landmarks");
            if (d.network.edits.forced(a,b)) return tr("edit.exists");
            // A road taken out before comes back.
            for (var e:edits) if (e.type()==PlanEdits.Type.CUT && e.road().names("link",a.center(),b.center())) {
                edits.remove(e);
                return saved();
            }
            for (Route r:d.routes) {
                var o=d.network.origin(r);
                if (o!=null && o.line().equals("link") && o.b()!=null && (o.a().key()==a.key() && o.b().key()==b.key()
                        || o.a().key()==b.key() && o.b().key()==a.key())) return tr("edit.exists");
            }
            return add(new PlanEdits.Edit(PlanEdits.Type.ROAD,a.center(),b.center(),null));
        }

        /** Adds a side road from a place to a road of the plan. */
        public synchronized Component addBranch(Pick from,Pick road) {
            var d=drawn;
            if (d==null) return tr("edit.wait");
            if (from==null || !(from.what() instanceof Hub a)) return tr("edit.place");
            if (road==null || !(road.what() instanceof Route r)) return tr("edit.road_needed");
            var o=d.network.origin(r);
            if (o==null || o.edit()!=null) return tr("edit.branch_on_branch");
            if (o.a().key()==a.key() || o.b()!=null && o.b().key()==a.key()) return tr("edit.same");
            var ref=new PlanEdits.RoadRef(o.line(),o.a().center(),o.b()==null?null:o.b().center());
            return add(new PlanEdits.Edit(PlanEdits.Type.BRANCH,a.center(),null,ref));
        }

        /**
         * Draws a road from one spot of the map to another: each end is the place there, the spot on a road there, or
         * open land. Between two places it is an ordinary added road ({@link #addRoad}). Otherwise the way is looked
         * for at once, on the plan as drawn, and the change is made only when a road can be laid: the answer is null
         * when it was, otherwise why not.
         */
        public CompletableFuture<Component> addPath(Pick from,Pick to) { return addPath(from,to,"lane"); }

        /** As {@link #addPath(Pick,Pick)}, a road of this kind: {@code track}, {@code lane} or {@code trunk}. */
        public CompletableFuture<Component> addPath(Pick from,Pick to,String kind) {
            var d=drawn;
            if (d==null) return CompletableFuture.completedFuture(tr("edit.wait"));
            if (from==null || to==null) return CompletableFuture.completedFuture(tr("edit.outside"));
            if (from.provisional() || to.provisional()) return CompletableFuture.completedFuture(tr("edit.wait"));
            var invalid=pathProblem(from,to);
            if (invalid!=null) return CompletableFuture.completedFuture(invalid);
            Point a=spotOf(from),b=spotOf(to);
            if (from.place() && to.place() && kind.equals("lane")) return CompletableFuture.completedFuture(addRoad(from,to));
            int tees=(from.road()?PlanEdits.AT_ROAD:0)|(to.road()?PlanEdits.TO_ROAD:0);
            var tier=Route.Tier.valueOf(kind.toUpperCase(Locale.ROOT));
            var edit=new PlanEdits.Edit(PlanEdits.Type.PATH,a,b,null,tees,tier==Route.Tier.LANE?null:tier);
            int generation=run.get();
            synchronized (this) {
                if (edits.stream().anyMatch(edit::samePath)) return CompletableFuture.completedFuture(tr("edit.exists"));
            }
            return CompletableFuture.supplyAsync(()->{
                var problem=checkPath(d.network,edit);
                if (problem!=null) return problem;
                List<PlanEdits.Edit> pieces=null;
                if (!console) try {
                    pieces=shareBranch(d,edit,generation);
                } catch (RuntimeException e) {
                    LOG.warn("Preview: could not check a shared stretch, keeping the validated path",e);
                }
                synchronized (this) {
                    if (decision.isDone() || generation!=run.get()) return tr("edit.wait");
                    if (pieces!=null) {
                        if (pieces.isEmpty()) return tr("edit.exists");
                        for (var part:pieces)
                            if (edits.stream().anyMatch(part::samePath)) return tr("edit.exists");
                        edits.addAll(pieces);
                        return saved(); // One commit and one undo for the whole gesture.
                    }
                    return add(edit);
                }
            },job->startEdit(job,"Four Winds preview path"));
        }

        // The selected route was validated first. Only replace it when a parallel road
        // really saves construction and both new junctions pass the normal path checks.
        private List<PlanEdits.Edit> shareBranch(Drawn d,PlanEdits.Edit edit,int generation) {
            if (decision.isDone() || generation!=run.get() || d.generation!=generation) return null;
            var original=d.network.path(edit);
            var span=PreviewBranch.find(edit.at(),edit.to(),original,d.routes);
            if (span==null) return null;
            var parts=PreviewBranch.connectors(edit,span);
            if (parts.isEmpty()) return parts;
            int built=0;
            for (var part:parts) {
                if (decision.isDone() || generation!=run.get()) return null;
                var join=part.at().equals(edit.at())?part.to():part.at();
                var start=join.equals(part.to())?part.at():part.to();
                long distance=Places.distance2(join,start);
                if (distance<(long)PATH_SHORTEST*PATH_SHORTEST || distance>(long)PATH_LONGEST*PATH_LONGEST) return null;
                var landing=BridgeSharing.landing(d.network,span.host(),join,start);
                if (landing==null || !landing.point().equals(join)
                        || !d.network.survey(span.host()).point(span.host().along(join),0).equals(join)
                        || Column.wet(d.network.ground.surface(join.x(),join.z()))) return null;
                if (checkPath(d.network,part)!=null) return null;
                for (var leg:d.network.path(part)) built+=leg.length()-1;
            }
            int direct=0;
            for (var leg:original) direct+=leg.length()-1;
            return built+Math.max(24,span.saved()/2)<=direct?parts:null;
        }

        // A road hit wins over the terrain in pick(), including on a bridge. Use the ground under its centre.
        public boolean overWater(Pick pick) {
            if (!pick.road()) return pick.kind().equals("water");
            var p=spotOf(pick);
            int c=column(Math.floorDiv(p.x(),SAMPLE),Math.floorDiv(p.z(),SAMPLE));
            return c!=Integer.MIN_VALUE && Column.wet(c);
        }

        // Only on the planning thread. A control point splits the line into two routes. A bridge ending in
        // the river cannot reach both banks, and RoadCell would leave a gap even if the planner found a line.
        private Component checkPath(RoadNetwork network,PlanEdits.Edit edit) {
            var ground=network.ground;
            for (Point p:edit.via()) if (Column.wet(ground.surface(p.x(),p.z()))) return tr("edit.water");
            var legs=network.path(edit);
            if (legs.isEmpty()) {
                String reason=network.pathRefusal(edit);
                if ("exists".equals(reason)) return tr("edit.exists");
                return tr("why."+whyKey(reason==null?"":reason,"failed"));
            }
            for (Route r:legs) {
                BridgeSurvey bridge=null;
                for (int t=r.start();t<=r.end();t++) {
                    var p=r.point(t,0);
                    if (!Column.wet(ground.estimate(p.x(),p.z()))) continue;
                    if (bridge==null) bridge=new BridgeSurvey(network,r);
                    if (bridge.surveyedWet(t) && !bridge.reachesLand(t)) return tr("why.water");
                }
            }
            return null;
        }

        /** Cheap checks shared by the hover hint and the command. Never start a search on mouse movement. */
        public Component pathProblem(Pick from,Pick to) {
            if (overWater(to) || from!=null && overWater(from)) return tr("edit.water");
            if (from==null) return null;
            double length=Math.sqrt(Places.distance2(spotOf(from),spotOf(to)));
            if (length<PATH_SHORTEST) return tr("edit.too_close",String.valueOf(PATH_SHORTEST));
            if (length>PATH_LONGEST) return tr("edit.too_far",String.valueOf(PATH_LONGEST));
            return null;
        }

        /** The identity and editable points of a complete connection, across all its bends. */
        public static final class Selection {
            private final RoadNetwork.Origin origin;
            private final PlanEdits.Edit path;
            private Selection(RoadNetwork.Origin origin,PlanEdits.Edit path) { this.origin=origin; this.path=path; }
            private boolean includes(RoadNetwork.Origin other) {
                return other!=null && (origin.equals(other) || path.equals(other.edit()));
            }
            public int tier() { return path.tier()==null?1:rank(path.tier()); }
            public int size() { return path.via().size(); }
            public Pick point(int i) {
                Point p=i<0?path.at():i>=size()?path.to():path.via().get(i);
                return new Pick("land",p.x(),p.z(),null);
            }
            // Insert into the nearest segment, preserving the order of existing control points.
            public int segment(Pick p) {
                double best=Double.MAX_VALUE;
                int index=0;
                for (int i=0;i<=size();i++) {
                    Pick a=point(i-1),b=point(i);
                    double dx=b.x-a.x,dz=b.z-a.z;
                    double t=Math.min(1,Math.max(0,((p.x-a.x)*dx+(p.z-a.z)*dz)/Math.max(1,dx*dx+dz*dz)));
                    double d=Math.hypot(p.x-a.x-t*dx,p.z-a.z-t*dz);
                    if (d<best) { best=d; index=i; }
                }
                return index;
            }
        }

        public Selection select(Pick pick) {
            var d=drawn;
            if (d==null || pick==null || !(pick.what() instanceof Route r)) return null;
            var o=d.network.origin(r);
            if (o==null) return null;
            if (o.edit()!=null && o.edit().type()==PlanEdits.Type.PATH) return new Selection(o,o.edit());
            var chain=r.chain();
            var a=chain.head();
            var b=chain.tail();
            if (a==null || b==null) return null;
            boolean link=o.line().equals("link") && o.b()!=null;
            Point start=link?o.a().center():a.point(),end=link?o.b().center():b.point();
            var ref=o.edit()!=null?null:new PlanEdits.RoadRef(o.line(),o.a().center(),o.b()==null?null:o.b().center());
            int tees=(a.kind()==Route.End.TEE?PlanEdits.AT_ROAD:0)|(b.kind()==Route.End.TEE?PlanEdits.TO_ROAD:0);
            return new Selection(o,new PlanEdits.Edit(PlanEdits.Type.PATH,start,end,ref,tees,r.tier()));
        }

        public boolean onRoad(Selection selected,Pick pick) {
            var d=drawn;
            return d!=null && selected!=null && pick!=null && pick.what() instanceof Route r && selected.includes(d.network.origin(r));
        }

        /** Check a candidate off the render thread. A refused search must never remove the previous route. */
        public CompletableFuture<Component> reshape(Selection selection,int tier,int index,Pick at,boolean insert) {
            var d=drawn;
            if (d==null) return CompletableFuture.completedFuture(tr("edit.wait"));
            var p=selection.path;
            var via=new ArrayList<>(p.via());
            if (index>=0) {
                if (at!=null && overWater(at)) return CompletableFuture.completedFuture(tr("edit.water"));
                if (insert) via.add(index,spotOf(at));
                else if (at==null) via.remove(index);
                else via.set(index,spotOf(at));
            }
            var type=tier==0?Route.Tier.TRACK:tier==2?Route.Tier.TRUNK:null;
            var candidate=new PlanEdits.Edit(PlanEdits.Type.PATH,p.at(),p.to(),p.road(),p.tees(),type,via);
            var next=new Selection(selection.origin,candidate);
            for (int i=0;i<=next.size();i++) {
                var error=pathProblem(next.point(i-1),next.point(i));
                if (error!=null) return CompletableFuture.completedFuture(error);
            }
            int generation=run.get();
            return CompletableFuture.supplyAsync(()->{
                var problem=checkPath(d.network,candidate);
                if (problem!=null) return problem;
                synchronized (this) {
                    if (generation!=run.get() || decision.isDone()) return tr("edit.wait");
                    var old=selection.origin.edit();
                    if (old!=null && !edits.contains(old)) return tr("edit.wait");
                    for (var e:edits) if (!e.equals(old) && candidate.samePath(e)) return tr("edit.exists");
                    if (old!=null) edits.set(edits.indexOf(old),candidate);
                    else edits.add(candidate);
                    Component answer=saved();
                    if (answer==null) revised=new Selection(new RoadNetwork.Origin("path",null,null,candidate),candidate);
                    return answer;
                }
            },job->startEdit(job,"Four Winds preview reshape"));
        }

        private volatile Selection revised;
        public Selection revised() { return revised; }

        public synchronized Pick editPosition(int index) {
            if (index==edits.size() && spawnAt!=null) return new Pick("land",homeX(),homeZ(),null);
            if (index<0 || index>=edits.size()) return null;
            var e=edits.get(index);
            var point=e.at()!=null?e.at():e.road().a();
            return new Pick("land",point.x(),point.z(),null);
        }

        public interface Section {
            void trace(boolean eastWest,int start,int end,java.util.function.IntUnaryOperator center);
        }

        /** A cut affects the whole connection, including bends split into several routes. */
        public boolean traceCut(Pick pick,Section highlight) {
            var d=drawn;
            if (d==null || pick==null) return false;
            if (pick.what() instanceof Hub h) return d.network.edits.nodes().contains(h.center());
            if (!(pick.what() instanceof Route road)) return false;
            var origin=d.network.origin(road);
            if (origin==null) return false;
            for (Route r:d.routes) if (origin.equals(d.network.origin(r)))
                highlight.trace(r.eastWest(),r.start(),r.end(),r::center);
            return true;
        }

        // The block an end of a drawn road is at: a place's centre, the middle of a road across from the spot, or the spot.
        private static Point spotOf(Pick p) {
            if (p.what() instanceof Hub h) return h.center();
            if (p.what() instanceof Route r) {
                int along=r.eastWest()?p.x():p.z();
                along=Math.max(r.start(),Math.min(r.end(),along));
                int c=r.center(along);
                return r.eastWest()?new Point(along,c):new Point(c,along);
            }
            return new Point(p.x(),p.z());
        }

        /** Takes out a road, or a crossroads put down here; a road added here is simply dropped. */
        public synchronized Component remove(Pick pick) {
            var d=drawn;
            if (d==null) return tr("edit.wait");
            if (pick!=null && pick.what() instanceof Hub h) {
                if (!d.network.edits.nodes().contains(h.center())) return tr("edit.not_removable");
                dropWith(h.center());
                return saved();
            }
            if (pick==null || !(pick.what() instanceof Route r)) return tr("edit.not_removable");
            var o=d.network.origin(r);
            if (o==null) return tr("edit.not_removable");
            if (o.edit()!=null) {
                if (!edits.remove(o.edit())) return tr("edit.wait");
                if (o.edit().type()==PlanEdits.Type.PATH && o.edit().road()!=null)
                    edits.add(new PlanEdits.Edit(PlanEdits.Type.CUT,null,null,o.edit().road()));
                return saved();
            }
            if (o.line().equals("link") && o.b()!=null && d.network.edits.forced(o.a(),o.b())) {
                edits.removeIf(e->e.type()==PlanEdits.Type.ROAD && (e.at().equals(o.a().center()) && e.to().equals(o.b().center())
                        || e.at().equals(o.b().center()) && e.to().equals(o.a().center())));
                return saved();
            }
            var ref=new PlanEdits.RoadRef(o.line(),o.a().center(),o.b()==null?null:o.b().center());
            return add(new PlanEdits.Edit(PlanEdits.Type.CUT,null,null,ref));
        }

        // A crossroads goes with every change that leads to it.
        private void dropWith(Point p) {
            edits.removeIf(e->p.equals(e.at()) || p.equals(e.to()) || e.road()!=null && (p.equals(e.road().a()) || p.equals(e.road().b())));
        }

        /** Takes back the last action; with none taken here (changes kept from before), drops the last change. */
        public synchronized Component undo() {
            if (!canUndo()) return tr("edits.none");
            boolean previous=!history.isEmpty();
            if (previous) restore(history.peek());
            else if (edits.isEmpty()) spawnAt=null;
            else {
                var gone=edits.remove(edits.size()-1);
                if (gone.type()==PlanEdits.Type.NODE) dropWith(gone.at());
            }
            var before=new Snapshot(current,currentSpawn);
            var error=commit();
            if (error!=null) return error;
            if (previous) history.pop();
            future.push(before);
            return null;
        }

        public synchronized Component redo() {
            if (future.isEmpty()) return null;
            var before=new Snapshot(current,currentSpawn);
            restore(future.peek());
            var error=commit();
            if (error!=null) return error;
            future.pop();
            pushHistory(before);
            return null;
        }

        public synchronized boolean canUndo() { return !history.isEmpty() || !edits.isEmpty() || spawnAt!=null; }
        public synchronized boolean canRedo() { return !future.isEmpty(); }

        private void restore(Snapshot snapshot) {
            spawnAt=snapshot.spawn();
            edits.clear();
            edits.addAll(snapshot.list());
        }

        /** Drops one change, counted from 0. */
        public synchronized Component removeEdit(int index) {
            if (index==edits.size() && spawnAt!=null) return setSpawn(null);
            if (index<0 || index>=edits.size()) return tr("edits.none");
            var gone=edits.remove(index);
            if (gone.type()==PlanEdits.Type.NODE) dropWith(gone.at());
            return saved();
        }

        /** Drops every change. */
        public synchronized Component clearEdits() {
            if (edits.isEmpty()) return setSpawn(null);
            spawnAt=null;
            edits.clear();
            return saved();
        }

        /** The places on the map of one kind (village, waypoint, landmark...), nearest the spawn first. */
        public List<Pick> places(String kind) {
            var out=new ArrayList<Pick>();
            var d=drawn;
            if (d==null) return out;
            for (Hub h:d.hubs) if (h.kind().name().equalsIgnoreCase(kind)) out.add(new Pick("place",h.center().x(),h.center().z(),h));
            out.sort(Comparator.comparingLong(p->Places.distance2(new Point(p.x(),p.z()),spawn)));
            return out;
        }

        /** Roads on the map, at the middle of each leg: the player's own ({@code added}) or the plan's. */
        public List<Pick> roads(boolean added) {
            var out=new ArrayList<Pick>();
            var d=drawn;
            if (d==null) return out;
            for (Route r:d.routes) {
                var o=d.network.origin(r);
                if (o==null) continue;
                boolean mine=o.edit()!=null || o.line().equals("link") && o.b()!=null && d.network.edits.forced(o.a(),o.b());
                if (mine!=added) continue;
                int t=(r.start()+r.end())/2,c=r.center(t);
                out.add(new Pick("road",r.eastWest()?t:c,r.eastWest()?c:t,r));
            }
            out.sort(Comparator.comparingLong(p->Places.distance2(new Point(p.x(),p.z()),spawn)));
            return out;
        }

        /** The pixel of the map a block is on. */
        public int pixelX(int x) { return Math.floorDiv(x-minX,PIXEL); }
        public int pixelZ(int z) { return Math.floorDiv(z-minZ,PIXEL); }

        /** How many changes there are. */
        /** Where the plan started: the generator's spawn target. */
        public int spawnX() { return spawn.x(); }
        public int spawnZ() { return spawn.z(); }

        public int homeX() { var point=spawnAt; return point==null?spawn.x():point.x(); }
        public int homeZ() { var point=spawnAt; return point==null?spawn.z():point.z(); }

        public synchronized int edits() { return edits.size()+(spawnAt==null?0:1); }

        /** Puts the world spawn at a pick on land; null puts it back where the game chooses it. */
        public synchronized Component setSpawn(Pick pick) {
            if (pick!=null && spawnBlocked(pick)) return tr("spawn.water");
            spawnAt=pick==null?null:new Point(pick.x(),pick.z());
            return saved();
        }

        public boolean spawnBlocked(Pick pick) {
            if (overWater(pick)) return true;
            int c=column(Math.floorDiv(pick.x(),SAMPLE),Math.floorDiv(pick.z(),SAMPLE));
            return c!=Integer.MIN_VALUE && Column.wet(c);
        }

        private volatile Path exportedFile;

        /** A successful export includes finding the same file already on disk. */
        public boolean exported() { return exportedFile!=null; }
        public Path exportedFile() { return exportedFile; }

        /** Where the player put the world spawn; null for where the game chooses it. */
        public Point chosenSpawn() { return spawnAt; }

        /**
         * Writes the plan as it stands, with the seed, the settings of the roads and the spawn, to a file a dedicated
         * server makes the same world with; see {@link RoadPlans}. Says where it went.
         */
        public synchronized Component export() {
            var settings=new LinkedHashMap<String,String>();
            for (var key:RoadConfig.all()) if (SettingsPresets.inPreset(key)) settings.put(key.name,text(key));
            String name=server.getWorldData().getLevelName();
            try {
                var result=RoadPlans.export(name,root.getFileName().toString(),level.getSeed(),spawnAt,settings,List.copyOf(edits));
                exportedFile=result.file().toAbsolutePath().normalize();
                if (!result.written()) return tr("export.unchanged");
                LOG.info("Preview: the plan is exported to {}",exportedFile);
                return tr("export.done",exportedFile.getFileName().toString());
            } catch (IOException | RuntimeException e) {
                LOG.warn("Preview: could not export the plan",e);
                exportedFile=null;
                return tr("export.failed");
            }
        }

        private Component add(PlanEdits.Edit edit) {
            edits.add(edit);
            return saved();
        }

        private void pushHistory(Snapshot snapshot) {
            history.push(snapshot);
            while (history.size()>HISTORY) history.removeLast();
        }

        private Component saved() {
            if (edits.equals(current) && java.util.Objects.equals(spawnAt,currentSpawn)) return null;
            var before=new Snapshot(current,currentSpawn);
            var error=commit();
            if (error!=null) return error;
            future.clear();
            pushHistory(before);
            return null;
        }

        // The list is staged under the session lock. Commit to disk before publishing a revision or
        // moving either history stack. A failed write must also roll back a combined Clear + spawn.
        private Component commit() {
            boolean roads=!edits.equals(current);
            if (roads) {
                var world=WorldSettings.current();
                try {
                    if (world==null || !world.folder.startsWith(root)) throw new IOException("World no longer open");
                    PlanEdits.write(world.folder,edits);
                } catch (IOException | SecurityException e) {
                    restore(new Snapshot(current,currentSpawn));
                    LOG.warn("Preview: could not write the changes to the plan",e);
                    return tr("edit.unsaved");
                }
                current=List.copyOf(edits);
            }
            currentSpawn=spawnAt;
            version.incrementAndGet();
            if (roads) {
                boolean drawn=new PlanEdits(current).besidesPathsAndCuts().equals(new PlanEdits(plannedEdits).besidesPathsAndCuts());
                var texts=new ArrayList<String>();
                for (var e:current) texts.add(e.text());
                LOG.info("Preview: {} changes to the plan: {}",current.size(),texts);
                replan(drawn);
            }
            return null;
        }

        // ---- the console's words for the same --------------------------------------------------------------

        /** The places on the map nearest the spawn, with where they are: what the console's commands need. */
        List<Component> placeLines(int max) {
            var out=new ArrayList<Component>();
            var d=drawn;
            if (d==null) return out;
            var hubs=new ArrayList<>(d.hubs);
            hubs.sort(Comparator.comparingLong(h->Places.distance2(h.center(),spawn)));
            for (Hub h:hubs.subList(0,Math.min(max,hubs.size())))
                out.add(placeName(h,d.network).copy().append(" - ")
                        .append(tr("info.at",String.valueOf(h.center().x()),String.valueOf(h.center().z()))));
            return out;
        }

        /** The roads nearest the spawn, one line for each, with a spot on it. */
        List<Component> roadLines(int max) {
            var out=new ArrayList<Component>();
            var d=drawn;
            if (d==null) return out;
            var seen=new java.util.HashSet<Object>();
            for (Pick p:allRoads()) {
                Route r=(Route)p.what();
                var o=d.network.origin(r);
                if (!seen.add(o==null?r:o)) continue;
                var line=tr("tier."+r.tier().name().toLowerCase(Locale.ROOT)).copy();
                if (o!=null) line.append(", ").append(originText(o,d.network));
                out.add(line.append(" - ").append(tr("info.at",String.valueOf(p.x()),String.valueOf(p.z()))));
                if (out.size()>=max) break;
            }
            return out;
        }

        private List<Pick> allRoads() {
            var all=new ArrayList<Pick>(roads(true));
            all.addAll(roads(false));
            all.sort(Comparator.comparingLong(p->Places.distance2(new Point(p.x(),p.z()),spawn)));
            return all;
        }

        // The place nearest to the two numbers at w[i] and w[i+1], within 64 blocks.
        Pick near(String[] w,int i) {
            var at=new Point(Integer.parseInt(w[i]),Integer.parseInt(w[i+1]));
            var d=drawn;
            Hub best=null;
            if (d!=null) for (Hub h:d.hubs)
                if (best==null || Places.distance2(h.center(),at)<Places.distance2(best.center(),at)) best=h;
            return best==null || Places.distance2(best.center(),at)>64L*64?null:new Pick("place",best.center().x(),best.center().z(),best);
        }

        // What lies at the two numbers at w[i] and w[i+1]: a place within 64 blocks, a road within 32, or the spot.
        Pick spot(String[] w,int i) {
            var place=near(w,i);
            if (place!=null) return place;
            var road=nearRoad(w,i);
            if (road!=null) return road;
            int x=Integer.parseInt(w[i]),z=Integer.parseInt(w[i+1]);
            int c=GroundSurvey.of(level).estimate(x,z);
            return new Pick(Column.wet(c)?"water":"land",x,z,c);
        }

        // The road passing nearest to the two numbers at w[i] and w[i+1], within 32 blocks.
        Pick nearRoad(String[] w,int i) {
            int x=Integer.parseInt(w[i]),z=Integer.parseInt(w[i+1]);
            var d=drawn;
            if (d==null) return null;
            Route best=null;
            int bestGap=33;
            for (Route r:d.routes) {
                int along=r.eastWest()?x:z,across=r.eastWest()?z:x;
                if (!r.contains(along)) continue;
                int gap=Math.abs(r.center(along)-across);
                if (gap<bestGap) { bestGap=gap; best=r; }
            }
            return best==null?null:new Pick("road",x,z,best);
        }

        // Once the plan is drawn again, writes the map and says so.
        void afterChange(Reply out) {
            var thread=new Thread(()->{
                try {
                    while (busy && !decision.isDone()) Thread.sleep(250);
                    if (decision.isDone()) return;
                    write(null,false);
                    out.ok(tr("console.drawn",status,root.resolve(PNG).toString()),false);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                } catch (IOException e) {
                    LOG.warn("Preview: could not write the map",e);
                }
            },"Four Winds preview map");
            thread.setDaemon(true);
            thread.start();
        }

        /** The player's answer: create the world, or go back. */
        public void decide(boolean create) { decision.complete(create); }

        private Object directoryKey() {
            try {
                var attrs=Files.readAttributes(root,java.nio.file.attribute.BasicFileAttributes.class,
                        java.nio.file.LinkOption.NOFOLLOW_LINKS);
                if (!attrs.isDirectory() || attrs.isSymbolicLink()) return null;
                return attrs.fileKey()!=null?attrs.fileKey():attrs.creationTime();
            } catch (IOException | SecurityException e) {
                return null;
            }
        }

        private synchronized void discardIfEmpty() {
            if (freshDirectory==null || !server.isShutdown() || !freshDirectory.equals(directoryKey())) return;
            try {
                List<Path> paths;
                try (var files=Files.walk(root)) {
                    paths=files.sorted(Comparator.reverseOrder()).collect(java.util.stream.Collectors.toList());
                }
                if (!emptyPreview(paths,root)) return;
                for (Path p:paths) Files.deleteIfExists(p);
                LOG.info("Preview: the world {} was removed",root.getFileName());
            } catch (IOException | java.io.UncheckedIOException | SecurityException e) {
                LOG.warn("Preview: could not remove {}",root,e);
            }
        }

        /** On Back the game must finish shutting down before the disposable save can go. */
        public void dropWorld() {
            if (server.isDedicatedServer() && freshDirectory!=null)
                Runtime.getRuntime().addShutdownHook(new Thread(this::discardIfEmpty,"Four Winds preview cleanup at exit"));
            server.halt(false);
            if (freshDirectory==null) return;
            new Thread(()->{
                for (int i=0;i<600 && !server.isShutdown();i++) {
                    try { Thread.sleep(100); } catch (InterruptedException e) { return; }
                }
                discardIfEmpty();
            },"Four Winds preview cleanup").start();
        }
    }

    // Ink for the roads and places. Roads the player added are orange.
    private static final int UNKNOWN=0xFF2A2A2A, BLACK=0xFF191919, WHITE=0xFFFFFFFF;
    private static final int RING=0xFFE3CFAD, OWN_FILL=0xFFE28140, DOT=0xFF493627;
    // Points each side a road's centre line is averaged over (every 2 blocks).
    private static final int SMOOTH=6;
    private static final int TRUNK=shade(0x664C33,220), LANE=shade(0x8F7748,180), TRACK=shade(0x976D4D,220),
            ADDED=shade(0xD87F33,255), ROOF=shade(0x993333,180), WALL=shade(0x664C33,180), WALL_LIGHT=shade(0xF7E9A3,220),
            LANDMARK=shade(0x7F3FB2,220);

    private static int shade(int rgb,int light) {
        int r=((rgb>>16)&255)*light/255,g=((rgb>>8)&255)*light/255,b=(rgb&255)*light/255;
        return 0xff000000|r<<16|g<<8|b;
    }

    // The same road gives the same line in every run, whatever its id.
    static String signature(Route r) {
        int hash=1;
        for (int t=r.start();t<=r.end();t++) hash=31*hash+r.center(t);
        return r.tier()+" "+(r.eastWest()?"EW":"NS")+" "+r.start()+".."+r.end()+" "+Integer.toHexString(hash);
    }
}
