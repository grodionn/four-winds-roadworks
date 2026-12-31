package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteImportance;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * {@code -Dfourwinds.dumpSites=x1,z1,x2,z2,file} records candidate locations from the plan.
 * The {@code done} line ends that first pass.
 * Later lines come from actual chunks and distinguish planned, built and skipped sites.
 */
public final class SiteDump {
    private static final String SPEC = System.getProperty("fourwinds.dumpSites");
    private static volatile boolean written;

    private SiteDump() {}

    public static boolean wanted() { return SPEC != null && !SPEC.isBlank(); }

    private static Path file() {
        String[] part = SPEC.split(",", 5);
        return Path.of((part.length == 5 ? part[4] : SPEC).trim());
    }

    private static final ThreadLocal<Map<String, Integer>> WHY = ThreadLocal.withInitial(TreeMap::new);

    /** Count this rejection on the current thread and return null to the search. */
    static <T> T no(String reason) {
        if (wanted()) WHY.get().merge(reason, 1, Integer::sum);
        return null;
    }

    static void reset() { if (wanted()) WHY.get().clear(); }

    static boolean fails(String reason) {
        no(reason);
        return false;
    }

    /** Write the rejection counts for one search and reset them before trying another site. */
    static void why(String kind, Point p) {
        if (!wanted()) return;
        var reasons = WHY.get();
        note("none " + kind + " " + xz(p) + " "
                + reasons.toString().replace(", ", " ").replace("{", "").replace("}", ""));
        reasons.clear();
    }

    public static void note(String line) {
        if (!wanted()) return;
        synchronized (SiteDump.class) {
            try {
                Files.writeString(file(), line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                        StandardOpenOption.APPEND);
            } catch (IOException e) {
                RoadLog.failed("Writing the sites dump", e);
            }
        }
    }

    static void write(RoadNetwork network) {
        if (!wanted() || written) return;
        synchronized (SiteDump.class) {
            if (written) return;
            written = true;
            try {
                dump(network);
            } catch (IOException | RuntimeException e) {
                RoadLog.failed("Writing the sites dump", e);
            }
        }
    }

    private static void dump(RoadNetwork network) throws IOException {
        Point spawn = network.places.spawn;
        String[] part = SPEC.split(",", 5);
        int x1, z1, x2, z2;
        if (part.length == 5) {
            x1 = Integer.parseInt(part[0].trim());
            z1 = Integer.parseInt(part[1].trim());
            x2 = Integer.parseInt(part[2].trim());
            z2 = Integer.parseInt(part[3].trim());
        } else {
            x1 = spawn.x() - 1024;
            z1 = spawn.z() - 1024;
            x2 = spawn.x() + 1024;
            z2 = spawn.z() + 1024;
        }
        var file = file();
        if (file.toAbsolutePath().getParent() != null) Files.createDirectories(file.toAbsolutePath().getParent());
        var roads = new LinkedHashMap<RouteChain, Boolean>();
        var seen = new IdentityHashMap<Route, Boolean>();
        int tile = RoadNetwork.TILE;
        for (int tx = Math.floorDiv(x1, tile); tx <= Math.floorDiv(x2, tile); tx++)
            for (int tz = Math.floorDiv(z1, tile); tz <= Math.floorDiv(z2, tile); tz++)
                for (Route r : network.routesFor(tx, tz))
                    if (seen.put(r, true) == null) roads.put(r.chain(), true);
        var ordered = new ArrayList<>(roads.keySet());
        ordered.sort(Comparator.comparingInt((RouteChain c) -> c.leg(0).route()));
        long seed = network.seed;
        var crossings = new LinkedHashMap<Point, Integer>();
        try (var out = new PrintWriter(Files.newBufferedWriter(file, StandardCharsets.UTF_8))) {
            out.println("# Four Winds Roadworks sites dump");
            out.println("# seed " + seed + " area " + x1 + "," + z1 + "," + x2 + "," + z2 + " tfc " + network.tfc
                    + " styles=" + RoadConfig.styles());
            for (var road : ordered) {
                int id = road.leg(0).route();
                int[] inn = RoadSites.innWindow(seed, road);
                if (inn != null) out.println("inn " + id + " " + xz(at(road, inn[0])) + " rows=" + road.length() + " "
                        + RouteImportance.of(road));
                int shrine = RoadSites.shrineCentre(seed, road);
                if (shrine >= 0) out.println("shrine " + id + " " + xz(at(road, shrine)));
                for (int pass : RoadSites.passes(road)) {
                    int i = road.legAt(pass);
                    out.println("pass " + id + " " + xz(at(road, pass)) + " level="
                            + road.leg(i).elevation(road.row(i, pass)));
                }
                int warning = RoadSites.warningCentre(seed, road);
                if (warning >= 0) out.println("warning " + id + " " + xz(at(road, warning)));
            }
            for (Route r : seen.keySet())
                for (var end : new Route.Terminal[]{r.first(), r.last()})
                    if (end.kind() == Route.End.WAYPOINT) crossings.merge(end.point(), 1, Integer::sum);
            long salt = seed ^ 0xc055da7aL;
            for (var c : crossings.entrySet()) {
                Point p = c.getKey();
                out.println("cross " + xz(p) + " arms=" + c.getValue() + " well="
                        + (RoadLayout.roll(salt, p.x(), p.z(), 3) == 0 ? 1 : 0)
                        + " board=" + (c.getValue() >= 3 && RoadLayout.roll(salt + 1, p.x(), p.z(), 100) < 65 ? 1 : 0));
            }
            out.println("done");
        }
    }

    private static Point at(RouteChain road, int s) {
        int i = road.legAt(s);
        return road.leg(i).point(road.row(i, s), 0);
    }

    public static String xz(Point p) { return p.x() + "," + p.z(); }
}
