import java.io.PrintWriter;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Client checks for an isolated, muted NeoForge 1.21.1 profile. */
public class EditorCheck {
    private static Object game;
    private static PrintWriter log;
    private static final String SEED = "38473917";

    public static void premain(String options, Instrumentation instrumentation) throws Exception {
        check(Files.isRegularFile(Path.of("editor-check.disposable")) && !Files.exists(Path.of("saves")),
                "Use a fresh test game directory with an editor-check.disposable marker");
        log = new PrintWriter("editor-check.log", StandardCharsets.UTF_8);
        Thread thread = new Thread(() -> {
            try {
                runClient(instrumentation);
                say("COMPLETE");
            } catch (Throwable failure) {
                failure.printStackTrace(log);
                say("FAIL " + failure);
            } finally {
                if (game instanceof Executor executor) executor.execute(() -> {
                    try {
                        call(game, "stop");
                    } catch (Exception error) {
                        error.printStackTrace();
                    }
                });
            }
        }, "Editor QA");
        thread.setDaemon(true);
        thread.start();
    }

    static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    static void say(String message) {
        log.println(System.currentTimeMillis() + " " + message);
        log.flush();
    }

    static Class<?> type(String name) throws Exception {
        return game.getClass().getClassLoader().loadClass(name);
    }

    private static Field member(Object owner, String name) throws Exception {
        for (Class<?> c = owner.getClass(); c != null; c = c.getSuperclass()) {
            try {
                Field f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(owner.getClass() + "." + name);
    }

    static Object field(Object owner, String name) throws Exception {
        return member(owner, name).get(owner);
    }

    static void set(Object owner, String name, Object value) throws Exception {
        member(owner, name).set(owner, value);
    }

    private static Method method(Class<?> type, String name, int arity) throws Exception {
        for (Class<?> c = type; c != null; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                if (m.getName().equals(name) && m.getParameterCount() == arity && !m.isBridge()) {
                    m.setAccessible(true);
                    return m;
                }
            }
        }
        throw new NoSuchMethodException(type + "." + name + "/" + arity);
    }

    static Object call(Object owner, String name, Object... args) throws Exception {
        Class<?> c = owner instanceof Class<?> k ? k : owner.getClass();
        return method(c, name, args.length).invoke(owner instanceof Class<?> ? null : owner, args);
    }

    private static boolean screen(String name) throws Exception {
        Object s = field(game, "screen");
        return s != null && s.getClass().getSimpleName().equals(name);
    }

    // Minecraft waits for the server during the preview. Its usual executor does not run there.
    private static <T> FutureTask<T> submit(Callable<T> action) throws Exception {
        var task = new FutureTask<>(action);
        if (screen("PreviewScreen")) {
            var recorder = method(type("com.mojang.blaze3d.systems.RenderSystem"), "recordRenderCall", 1);
            Class<?> callback = recorder.getParameterTypes()[0];
            recorder.invoke(null, Proxy.newProxyInstance(callback.getClassLoader(), new Class<?>[]{callback},
                    (p, m, a) -> {
                        task.run();
                        return null;
                    }));
        } else
            ((Executor) game).execute(task);
        return task;
    }

    static <T> T render(Callable<T> action) throws Exception {
        return submit(action).get(60, TimeUnit.SECONDS);
    }

    static void until(String stage, Callable<Boolean> condition) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(180);
        while (!condition.call()) {
            if (System.nanoTime() > end) throw new AssertionError("timeout waiting for " + stage);
            Thread.sleep(60);
        }
    }

    private static void press(String name) throws Exception {
        Object s = field(game, "screen");
        for (Object button : (List<?>) call(s, "children")) {
            if (!type("net.minecraft.client.gui.components.Button").isInstance(button)) continue;
            var label = type("net.minecraft.network.chat.Component").getMethod("getString")
                    .invoke(call(button, "getMessage"));
            if (name.equals(label) && (boolean) field(button, "active")) {
                call(button, "onPress");
                return;
            }
        }
        throw new AssertionError("No active " + name + " button on " + s);
    }

    record Editor(Object map, Object session, ThreadPoolExecutor pool, Path root) {}

    interface Observer { void run(Editor editor) throws Exception; }

    static Observer observer;

    private static Editor open(String seed) throws Exception {
        until("title", () -> screen("TitleScreen") && field(game, "overlay") == null);
        render(() -> {
            press("Singleplayer");
            return null;
        });
        until("world menu", () -> screen("SelectWorldScreen") || screen("CreateWorldScreen"));
        if (screen("SelectWorldScreen")) render(() -> {
            press("Create New World");
            return null;
        });
        until("seed input", () -> screen("CreateWorldScreen"));
        var request = submit(() -> {
            Object state = call(field(game, "screen"), "getUiState");
            call(state, "setSeed", seed);
            press("Create New World");
            return true;
        });
        until("preview", () -> {
            if (request.isDone()) request.get();
            return screen("PreviewScreen");
        });
        Object map = field(game, "screen"), session = field(map, "session");
        Path root = (Path) field(session, "root");
        check(root.startsWith(Path.of("saves").toAbsolutePath().normalize()), "unexpected world folder");
        check(((Long) call(field(session, "level"), "getSeed")) == Long.parseLong(seed), "wrong seed");
        say("OPEN seed=" + seed + " folder=" + root.getFileName());
        return new Editor(map, session, (ThreadPoolExecutor) field(session, "pool"), root);
    }

    private static int counter(Object session, String name) throws Exception {
        return ((AtomicInteger) field(session, name)).get();
    }

    static void settle(Editor e) throws Exception {
        until("render of latest plan", () -> render(() -> {
            if (field(e.map, "renderedSelection") != field(e.map, "selected") || field(e.map, "pending") != null
                    || (boolean) field(e.session, "busy")
                    || counter(e.session, "version") == 0
                    || (int) field(e.map, "uploaded") != counter(e.session, "version"))
                return false;
            Set<?> view = (Set<?>) field(e.session, "wanted");
            for (String key : List.of("groundTiles", "plannedTiles", "colourTiles")) {
                if (!((Map<?, ?>) field(e.session, key)).keySet().containsAll(view)) return false;
            }
            return e.pool.getActiveCount() == 0 && e.pool.getQueue().isEmpty();
        }));
        check(field(field(e.session, "drawn"), "network") == field(e.session, "planning"), "old network displayed");
    }

    // Hold every worker at an explicit barrier so that a reply from an old run cannot
    // accidentally be hidden by a newer publication before the assertions run.
    private static final class Gate implements AutoCloseable {
        final CountDownLatch release = new CountDownLatch(1);

        Gate(ThreadPoolExecutor pool) throws Exception {
            int workers = pool.getCorePoolSize();
            var entered = new CountDownLatch(workers);
            for (int i = 0; i < workers; i++)
                pool.execute(() -> {
                    entered.countDown();
                    try {
                        release.await(120, TimeUnit.SECONDS);
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                    }
                });
            if (!entered.await(60, TimeUnit.SECONDS)) {
                close();
                throw new AssertionError("workers did not reach the barrier");
            }
        }

        @Override
        public void close() { release.countDown(); }
    }

    private static void auto(Editor e, int step) throws Exception {
        settle(e);
        render(() -> {
            long ready = System.currentTimeMillis() - 5000;
            set(e.map, "autoStep", step);
            set(e.map, "autoAt", ready);
            set(e.map, "idleSince", ready);
            call(e.map, "autotest");
            check((int) field(e.map, "autoStep") == step + 1, "editor input skipped at step " + step);
            return null;
        });
        settle(e);
    }

    private static List<String> saved(Editor e) throws Exception {
        Path edits = e.root.resolve("data/fourwindsroadworks/edits.txt");
        if (!Files.exists(edits)) return List.of();
        return Files.readAllLines(edits).stream().filter(s -> !s.startsWith("#") && !s.isBlank()).toList();
    }

    private static void shortcut(Editor e, char letter) throws Exception {
        render(() -> call(e.map, "key", (int) letter, 2));
    }

    private static void undoWithLatePublish(Editor e) throws Exception {
        Object session = e.session;
        int id = counter(session, "run");
        Object shown = field(session, "drawn"), network = field(shown, "network");
        FutureTask<Object> reply = new FutureTask<>(() -> call(session, "publish", network, id));
        Thread late = new Thread(reply, "QA delayed publication");
        try (Gate gate = new Gate(e.pool)) {
            record Snapshot(int version, Object plan) {}
            Snapshot afterUndo = render(() -> {
                synchronized (session) {
                    late.start();
                    var bean = ManagementFactory.getThreadMXBean();
                    until("old publication blocked on the session", () -> {
                        if (reply.isDone()) throw new AssertionError("old publication bypassed lock");
                        var info = bean.getThreadInfo(late.threadId(), 10);
                        return info != null && info.getThreadState() == Thread.State.BLOCKED
                                && info.getLockOwnerId() == Thread.currentThread().threadId()
                                && Arrays.stream(info.getStackTrace())
                                        .anyMatch(f -> f.getMethodName().equals("publish"));
                    });
                    call(e.map, "key", (int) 'Z', 2);
                    check(counter(session, "run") == id + 1, "undo did not replace the plan");
                    // With reusable places, undo synchronously publishes the
                    // next network's hubs before any of its workers can start.
                    // Capture this exact snapshot while the old reply is blocked.
                    Object plan = field(session, "drawn");
                    if ((boolean) call(session, "adjustableCpu")) {
                        check(plan != shown && (int) field(plan, "generation") == id + 1
                                && field(plan, "network") != network
                                && field(plan, "network") == field(session, "planning"),
                                "undo did not install a fresh network");
                        check(!((List<?>) field(plan, "hubs")).isEmpty()
                                && ((List<?>) field(plan, "routes")).isEmpty()
                                && ((Set<?>) field(plan, "ready")).isEmpty(),
                                "replacement must contain known hubs without superseded roads");
                    } else
                        check(plan == shown, "unexpected publication while workers blocked");
                    return new Snapshot(counter(session, "version"), plan);
                }
            });
            reply.get(15, TimeUnit.SECONDS);
            until("work queued for replacement", () -> !e.pool.getQueue().isEmpty());
            check(counter(session, "version") == afterUndo.version() && field(session, "drawn") == afterUndo.plan(),
                    "late result replaced the new plan");
            check(((Map<?, ?>) field(session, "found")).isEmpty(), "roads leaked across replan");
            say("PASS old publication blocked then rejected oldRun=" + id + " newRun=" + counter(session, "run") +
                    " version=" + afterUndo.version() + " queued=" + e.pool.getQueue().size());
        }
        settle(e);
        check(field(session, "drawn") != shown && (int) call(session, "edits") == 1, "undo did not publish");
    }

    private static void expectMessage(Object message, String suffix) throws Exception {
        check(message != null, "missing preview message " + suffix);
        Object key = call(call(message, "getContents"), "getKey");
        check(("fourwindsroadworks.preview." + suffix).equals(key), "expected " + suffix + ", got " + key);
    }

    private static void village(Editor e) throws Exception {
        var original = saved(e);
        int x = 779, z = 683;
        render(() -> {
            set(e.map, "centerU", ((Integer) call(e.session, "pixelX", x)).doubleValue());
            set(e.map, "centerV", ((Integer) call(e.session, "pixelZ", z)).doubleValue());
            call(e.map, "fit");
            call(e.map, "key", (int) 'R', 0);
            return null;
        });
        settle(e);

        // On this seed the far end is on a hillside. A refusal should leave the village
        // selected so the player can shorten the same path with one more click.
        render(() -> {
            call(e.map, "click", x, z);
            call(e.map, "click", 978, 684);
            check(field(e.map, "pending") != null, "village path not submitted");
            return null;
        });
        settle(e);
        expectMessage(field(e.map, "lastAnswer"), "why.steep");
        check(saved(e).equals(original), "rejected path changed the plan");
        render(() -> {
            var start = field(e.map, "first");
            check(start != null && (int) field(start, "x") == x && (int) field(start, "z") == z
                    && "place".equals(field(start, "kind")), "lost the village after a refusal");
            call(e.map, "click", 890, 684);
            return null;
        });
        settle(e);
        var paths = saved(e);
        check(field(e.map, "lastAnswer") == null && (int) call(e.session, "edits") == 2
                && paths.equals(List.of(original.getFirst(), "path 779 683 to 890 684 as track")),
                "wrong plan after shortening village path " + paths);
        say("PASS village path, steep slope and retry " + paths);
    }

    private static void reshape(Editor e, List<String> original) throws Exception {
        render(() -> {
            var paths = (List<?>) call(e.session, "roads", true);
            check(!paths.isEmpty(), "new path missing from rendered network");
            call(e.map, "key", (int) 'V', 0);
            call(e.map, "use", paths.getFirst());
            check(field(e.map, "selected") != null, "path could not be selected");
            return null;
        });
        until("selection overlay", () -> render(() -> field(e.map, "renderedSelection") == field(e.map, "selected")));
        render(() -> call(e.map, "key", (int) '1', 0));
        settle(e);
        check(saved(e).equals(List.of(original.getFirst() + " as track")), "reshape failed to update path");
        check((int) call(field(e.map, "selected"), "tier") == 0, "selection did not follow changed path");
        shortcut(e, 'Z');
        settle(e);
        check(saved(e).equals(original) && field(e.map, "renderedSelection") == null,
                "reshape undo did not clear selection");
        say("PASS selected new path, changed it to a track and restored original");
    }

    private static void export(Editor e) throws Exception {
        auto(e, 17); // Step 17 pans west, returns Home and picks a new spawn.
        Object spawn = call(e.session, "chosenSpawn");
        check(spawn != null, "spawn tool could not find land");
        shortcut(e, 'S');
        Path file = (Path) call(e.session, "exportedFile");
        check(file != null && Files.isRegularFile(file), "no plan was exported");
        Object plan = call(type("dev.fourwinds.roads.preview.RoadPlans"), "read", file);
        check(plan != null && (long) field(plan, "seed") == Long.parseLong(SEED), "wrong plan seed");
        check(spawn.equals(field(plan, "spawn")) && saved(e).equals(field(plan, "edits")),
                "plan omitted edits or spawn");
        var settings = (Map<?, ?>) field(plan, "settings");
        check(!settings.isEmpty(), "no settings in plan");
        byte[] bytes = Files.readAllBytes(file);
        var time = Files.getLastModifiedTime(file);
        shortcut(e, 'S');
        check(file.equals(call(e.session, "exportedFile")) && Arrays.equals(bytes, Files.readAllBytes(file))
                && time.equals(Files.getLastModifiedTime(file)), "unchanged export rewrote file");
        say("PASS plan export and readback seed=" + SEED + " edits=" + saved(e).size() + " spawn=" + spawn
                + " settings=" + settings.size());
    }

    private static List<String> connection(Editor e) throws Exception {
        var result = new java.util.ArrayList<String>();
        for (var pick : (List<?>) call(e.session, "roads", true))
            result.add((String) call(type("dev.fourwinds.roads.preview.WorldPreview"), "signature", field(pick, "what")));
        return result;
    }

    private static Object place(Editor e, String kind, int x, int z) throws Exception {
        for (var pick : (List<?>) call(e.session, "places", kind)) {
            if ((int) field(pick, "x") == x && (int) field(pick, "z") == z) return pick;
        }
        throw new AssertionError("missing " + kind + " at " + x + ", " + z);
    }

    private static void villageLinks(Editor e) throws Exception {
        double old = render(() -> {
            double center = (double) field(e.map, "centerV");
            set(e.map, "centerV", (680.0 - (int) field(e.session, "minZ")) / 4.0);
            call(e.map, "fit");
            return center;
        });
        settle(e);
        // Each bend can split one connection into several sections. Count them before
        // comparing the two plans so a missing route can't match itself.
        record Trial(int x, int z, String kind, int toX, int toZ, int sections, String refusal) {}
        for (Trial pair : List.of(
                new Trial(332, 764, "village", 1083, 708, 8, null),
                new Trial(332, 764, "village", 779, 683, 12, null),
                new Trial(779, 683, "village", 1083, 708, 0, "limit"),
                new Trial(332, 764, "waypoint", 452, 118, 0, "water"))) {
            render(() -> {
                var a = place(e, "village", pair.x, pair.z);
                var b = place(e, pair.kind, pair.toX, pair.toZ);
                check(call(e.session, "addRoad", a, b) == null, "could not request " + pair);
                return null;
            });
            settle(e);
            var roads = connection(e);
            check(roads.size() == pair.sections, "unexpected sections for " + pair + " " + roads);
            var edit = "road " + pair.x + " " + pair.z + " to " + pair.toX + " " + pair.toZ;
            check(saved(e).equals(List.of(edit)), "missing village edit " + pair);
            var problems = (List<?>) call(e.session, "editProblems");
            check(problems.size() == 1, "missing status for " + pair);
            if (pair.refusal == null)
                check(problems.getFirst() == null, "unexpected refusal for " + pair + " " + problems);
            else
                expectMessage(problems.getFirst(), "why." + pair.refusal);

            render(() -> call(e.session, "replan"));
            settle(e);
            check(connection(e).equals(roads) && problems.equals(call(e.session, "editProblems")),
                    "different route or refusal after replan for " + pair);
            shortcut(e, 'Z');
            settle(e);
            check(saved(e).isEmpty() && connection(e).isEmpty(), "undo left a village link " + pair);
        }
        render(() -> {
            set(e.map, "centerV", old);
            call(e.map, "fit");
            return null;
        });
        settle(e);
        say("PASS village links, detours, water, search limit, replan and undo");
    }

    // The same location reaches mouseMoved and the click with full precision.
    // The frame only receives integer GUI pixels, each of which spans several blocks.
    private static Object hoverEnd(Editor e) throws Exception {
        double scale = (int) field(e.map, "side") / (double) field(e.map, "viewSpan");
        double x = (int) field(e.map, "mapX")
                + ((576.1 - (int) field(e.session, "minX")) / 4 - (double) field(e.map, "viewU")) * scale;
        double y = (int) field(e.map, "mapY")
                + ((36.1 - (int) field(e.session, "minZ")) / 4 - (double) field(e.map, "viewV")) * scale;
        call(e.map, "mouseMoved", x, y);
        call(e.map, "frame", (int) x, (int) y);
        Object guide = field(e.map, "pointerGuide");
        if (field(guide, "waiting") != null) call(e.map, "frame", (int) x, (int) y);
        Object path = field(guide, "path");
        check(path != null && (boolean) call(path, "connects", 452, 118, 576, 36), "rounded road hint");
        return path;
    }

    // Use one render call so the first check cannot retire between clicks.
    // The last pair starts on the first path, which did not exist at click time.
    private static void queuedRoads(Editor e) throws Exception {
        render(() -> {
            call(e.map, "key", (int) 'R', 0);
            call(e.map, "click", 452, 118);
            Object offered = hoverEnd(e);
            call(e.map, "click", 576, 36);
            check(field(e.map, "pending") != null, "missing pending road");
            check(field(field(e.map, "pendingGuide"), "path") == offered, "recomputed unchanged road hint");
            say("PASS fractional pointer, same road hint on click");
            call(e.map, "click", 440, -48); // water
            call(e.map, "click", 600, 4);
            call(e.map, "click", 538, 41);
            call(e.map, "click", 672, 32);
            var waiting = (java.util.Collection<?>) field(e.map, "later");
            check(waiting.size() == 2, "strokes not queued");
            call(e.map, "key", (int) 'Z', 2);
            check(waiting.size() == 1 && field(e.map, "first") != null, "undo cancelled wrong stroke");
            call(e.map, "key", 256, 0);
            check(field(e.map, "first") == null && field(e.map, "pending") != null, "escape dropped pending road");
            call(e.map, "click", 538, 41);
            call(e.map, "click", 688, 96);
            // A not-yet-validated end can move, including when the previous road
            // is waiting to commit. A drag must not pan or create a third stroke.
            double x = (int) call(e.map, "screenX", 688), z = (int) call(e.map, "screenY", 96);
            double scale = (int) field(e.map, "side") / (double) field(e.map, "viewSpan");
            double u = (int) field(e.map, "mapX")
                    + ((672.1 - (int) field(e.session, "minX")) / 4 - (double) field(e.map, "viewU")) * scale;
            double v = (int) field(e.map, "mapY")
                    + ((32.1 - (int) field(e.session, "minZ")) / 4 - (double) field(e.map, "viewV")) * scale;
            call(e.map, "pressed", x, z, 0);
            check(field(e.map, "held") != null, "no queued endpoint");
            call(e.map, "dragged", u, v, 0);
            call(e.map, "released", u, v, 0);
            check(field(e.map, "held") == null && waiting.size() == 2 && field(e.map, "first") == null, "bad drag");
            return null;
        });
        settle(e);
        check(saved(e).equals(List.of("path 452 118 to 576 36", "path road 538 41 to 672 32")),
                "queued path missed the new road or wrote an invalid stroke: " + saved(e));
        expectMessage(field(e.map, "lastAnswer"), "edit.water");
        shortcut(e, 'Z');
        settle(e);
        check(saved(e).equals(List.of("path 452 118 to 576 36")), "undo crossed two gestures");
        shortcut(e, 'Z');
        settle(e);
        check(saved(e).isEmpty(), "queue left an edit behind");
        say("PASS queued input, water, cancellation, snap to new road and separate undo");
    }

    private static void edits(Editor e) throws Exception {
        check(saved(e).isEmpty() && (int) call(e.session, "edits") == 0, "edits carried across worlds");
        auto(e, 3);
        var first = saved(e);
        check(first.size() == 1 && first.getFirst().startsWith("path "), "road from road not committed");
        auto(e, 7);
        var cut = saved(e);
        check(cut.size() == 2 && cut.getLast().startsWith("cut "), "cut not committed");
        undoWithLatePublish(e);
        check(first.equals(saved(e)), "undo did not restore file");
        shortcut(e, 'Y');
        settle(e);
        check(cut.equals(saved(e)), "redo did not restore file");
        shortcut(e, 'Z');
        settle(e);
        check(first.equals(saved(e)), "second undo did not restore file");
        say("PASS invalid endpoints, add, remove, undo, redo and undo on disk " + cut);
        reshape(e, first);
        village(e);
        export(e);
    }

    private static void finish(Editor e, boolean create) throws Exception {
        var before = saved(e);
        try (Gate gate = new Gate(e.pool)) {
            render(() -> call(e.session, "replan"));
            until("active editor work", () -> (boolean) field(e.session, "busy") && !e.pool.getQueue().isEmpty());
            say("CLOSE create=" + create + " queued=" + e.pool.getQueue().size() + " workers="
                    + e.pool.getActiveCount());
            render(() -> call(e.map, "decide", create));
            until("session shutdown", () -> e.pool.isShutdown());
            check(((CompletableFuture<?>) field(e.session, "decision")).join().equals(create), "wrong decision");
            int closed = counter(e.session, "version");
            Object shown = field(e.session, "drawn");
            call(e.session, "publish", field(shown, "network"), counter(e.session, "run") - 1);
            check(counter(e.session, "version") == closed && field(e.session, "drawn") == shown,
                    "late publication after close");
        }
        check(e.pool.awaitTermination(45, TimeUnit.SECONDS), "pool survived shutdown");
        until("preview workers to exit", () -> Thread.getAllStackTraces().keySet().stream()
                .noneMatch(t -> t.isAlive() && t.getName().startsWith("Four Winds preview")));
        if (create) {
            until("entered world", () -> field(game, "player") != null && field(game, "screen") == null);
            check(saved(e).equals(before), "saved edits changed on create");
        } else {
            until("menu after Back", () -> screen("TitleScreen"));
            until("disposable folder removed", () -> Files.notExists(e.root));
        }
        say("PASS " + (create ? "Create" : "Back") + " during pending replan, workers=0 edits=" + before.size());
    }

    private static void runClient(Instrumentation inst) throws Exception {
        // Resolving getInstance as soon as Minecraft is loaded can run its class
        // initializer on this thread and deadlock the game's own bootstrap.
        String client = "net.minecraft.client.Minecraft";
        until("client render loop", () -> Thread.getAllStackTraces().entrySet().stream()
                .anyMatch(entry -> entry.getKey().getName().equals("Render thread")
                        && Arrays.stream(entry.getValue()).anyMatch(frame -> frame.getClassName().equals(client)
                                && frame.getMethodName().equals("run"))));
        for (Class<?> c : inst.getAllLoadedClasses())
            if (c.getName().equals(client)) {
                game = call(c, "getInstance");
                break;
            }
        check(game != null, "client instance unavailable");
        check(((java.io.File) field(game, "gameDirectory")).toPath().toRealPath().equals(Path.of(".").toRealPath()),
                "test directory and --gameDir must match");
        Editor e = open(SEED);
        settle(e);
        say("READY tiles=" + ((Map<?, ?>) field(e.session, "plannedTiles")).size());
        if (observer != null) observer.run(e);
        Eviction.run(e.session);
        villageLinks(e);
        queuedRoads(e);
        edits(e);
        finish(e, false);
        Editor second = open("38473918");
        check(second.session != e.session && saved(second).isEmpty() && (int) call(second.session, "edits") == 0,
                "second session inherited old edits");
        say("PASS reopen with a new seed, no previous edits");
        settle(second);
        auto(second, 7);
        check(saved(second).size() == 1 && saved(second).getFirst().startsWith("cut "), "missing second-world edit");
        finish(second, true);
        if (Files.exists(Path.of("editor-check.wayposts"))) WaypostCheck.run(game);
    }
}
