package dev.fourwinds.roads.network;

import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.network.Places.Hub;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * One edit per line in {@code data/fourwindsroadworks/edits.txt}. Coordinates name place centres, so the file
 * doesn't depend on runtime IDs.
 * For example, {@code node 120 -340} adds a crossroads and {@code cut link 300 -100 700 -80} suppresses a
 * generated link. Keep {@link Edit#text()} and the parser compatible with existing saves.
 */
public final class PlanEdits {
    public static final String FILE = "edits.txt";
    static final PlanEdits NONE = new PlanEdits(List.of());

    public enum Type { NODE, ROAD, BRANCH, CUT, PATH, PAVE }

    // Bit flags for the endpoints that join an existing road.
    public static final int AT_ROAD = 1, TO_ROAD = 2;

    static final List<String> LINES = List.of("link", "road", "climb", "forgotten", "onward", "distant");

    /** A link has two place centres. For roads identified by their starting place alone, {@code b} is null. */
    public record RoadRef(String line, Point a, Point b) {
        String text() { return line + " " + a.x() + " " + a.z() + (b == null ? "" : " " + b.x() + " " + b.z()); }

        public boolean names(String line, Point x, Point y) {
            if (!this.line.equals(line)) return false;
            if (b == null) return y == null && a.equals(x);
            return y != null && (a.equals(x) && b.equals(y) || a.equals(y) && b.equals(x));
        }
    }

    /**
     * {@code at} and {@code to} follow click order. {@code via} contains intermediate points. A null tier
     * preserves the lane default from saves made before the width selector.
     */
    public record Edit(Type type, Point at, Point to, RoadRef road, int tees, Route.Tier tier, List<Point> via) {
        public Edit {
            via = List.copyOf(via);
        }

        public Edit(Type type, Point at, Point to, RoadRef road, int tees, Route.Tier tier) {
            this(type, at, to, road, tees, tier, List.of());
        }

        public Edit(Type type, Point at, Point to, RoadRef road) { this(type, at, to, road, 0, null); }

        Route.Tier pavingTier() { return tier == null ? Route.Tier.LANE : tier; }

        public boolean samePath(Edit other) {
            if (type != other.type) return false;
            if (type != Type.PATH && type != Type.PAVE) return equals(other);
            // Old saves can contain two widths of paving between the same clicks.
            if (type == Type.PAVE && pavingTier() != other.pavingTier()) return false;
            // A second stroke can snap to the first road. Ignore the new junction flags and click direction.
            if (!java.util.Objects.equals(road, other.road) || via.size() != other.via.size()) return false;
            if (at.equals(other.at) && to.equals(other.to)) return via.equals(other.via);
            if (!at.equals(other.to) || !to.equals(other.at)) return false;
            for (int i = 0; i < via.size(); i++)
                if (!via.get(i).equals(other.via.get(via.size() - i - 1))) return false;
            return true;
        }

        public boolean atRoad() { return (tees & AT_ROAD) != 0; }

        public boolean toRoad() { return (tees & TO_ROAD) != 0; }

        private String waypoints() {
            var s = new StringBuilder();
            for (Point p : via)
                s.append(" via ").append(p.x()).append(' ').append(p.z());
            return s.toString();
        }

        // PATH and PAVE share the same endpoint, waypoint and replacement syntax.
        public String text() {
            return switch (type) {
                case NODE -> "node " + at.x() + " " + at.z();
                case ROAD -> "road " + at.x() + " " + at.z() + " to " + to.x() + " " + to.z();
                case BRANCH -> "branch " + at.x() + " " + at.z() + " to " + road.text();
                case CUT -> "cut " + road.text();
                case PATH, PAVE -> (type == Type.PAVE ? "pave " : "path ") + (atRoad() ? "road " : "")
                            + at.x() + " " + at.z() + " to "
                            + (toRoad() ? "road " : "") + to.x() + " " + to.z()
                            + waypoints() + (tier == null ? "" : " as " + tier.name().toLowerCase(Locale.ROOT))
                            + (road == null ? "" : " replaces " + road.text());
            };
        }
    }

    public final List<Edit> list;

    public PlanEdits(List<Edit> list) { this.list = List.copyOf(list); }

    public boolean isEmpty() { return list.isEmpty(); }

    public List<Point> nodes() {
        var out = new ArrayList<Point>();
        for (Edit e : list)
            if (e.type() == Type.NODE) out.add(e.at());
        return out;
    }

    List<Edit> besidesPaths() {
        var out = new ArrayList<Edit>();
        for (Edit e : list)
            if (e.type() != Type.PATH) out.add(e);
        return out;
    }

    public List<Edit> besidesPathsAndCuts() {
        var out = new ArrayList<Edit>();
        for (Edit e : list)
            if (e.type() != Type.PATH && e.type() != Type.CUT) out.add(e);
        return out;
    }

    List<Edit> of(Type type) {
        var out = new ArrayList<Edit>();
        for (Edit e : list)
            if (e.type() == type) out.add(e);
        return out;
    }

    /** Both a cut and a replacement suppress the original generated connection. */
    public List<RoadRef> suppressed() {
        var out = new ArrayList<RoadRef>();
        for (Edit e : list)
            if (e.type() == Type.CUT || (e.type() == Type.PATH || e.type() == Type.PAVE) && e.road() != null)
                out.add(e.road());
        return out;
    }

    boolean cut(String line, Hub a, Hub b) {
        if (list.isEmpty()) return false;
        Point x = a.center(), y = b == null ? null : b.center();
        for (Edit e : list)
            if ((e.type() == Type.CUT || (e.type() == Type.PATH || e.type() == Type.PAVE) && e.road() != null)
                    && e.road().names(line, x, y))
                return true;
        return false;
    }

    public boolean forced(Hub a, Hub b) {
        if (list.isEmpty()) return false;
        for (Edit e : list)
            if (e.type() == Type.ROAD && (e.at().equals(a.center()) && e.to().equals(b.center())
                    || e.at().equals(b.center()) && e.to().equals(a.center())))
                return true;
        return false;
    }

    public static PlanEdits read(Path folder) {
        if (folder == null) return NONE;
        Path file = folder.resolve(FILE);
        if (!Files.isRegularFile(file)) return NONE;
        try {
            return load(file, false);
        } catch (IOException | RuntimeException e) {
            LOG.error("Could not read {}; the road plan is made without its changes", file, e);
            return NONE;
        }
    }

    private static PlanEdits load(Path file, boolean strict) throws IOException {
        var edits = new ArrayList<Edit>();
        int number = 0;
        for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
            number++;
            String text = line.strip();
            if (text.isEmpty() || text.startsWith("#")) continue;
            Edit e = parse(text);
            if (strict && e == null) throw new IOException("Unrecognized edit at " + file + ":" + number);
            if (e == null)
                LOG.warn("{} line {}: not understood, left out: {}", file,
                        number, text);
            else
                edits.add(e);
        }
        return edits.isEmpty() ? NONE : new PlanEdits(edits);
    }

    // Never discard a line that the lenient world loader skipped.
    public static void apply(Path folder, List<Edit> original, List<Edit> draft) throws IOException {
        if (original.equals(draft)) return;
        Path file = folder.resolve(FILE);
        var disk = Files.notExists(file) ? NONE.list : load(file, true).list;
        if (!original.equals(disk)) throw new IOException("Road plan changed on disk: " + file);
        write(folder, draft);
    }

    public static void write(Path folder, List<Edit> edits) throws IOException {
        Path file = folder.resolve(FILE);
        if (edits.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        var lines = new ArrayList<String>();
        lines.add("# Four Winds Roadworks: changes to the road plan of this world.");
        lines.add("# node X Z: a crossroads. road X Z to X Z: a road between the places at these centres.");
        lines.add("# branch X Z to <road>: a side road from a place to a road. cut <road>: that road is not built.");
        lines.add(
                "# <road> is link X Z X Z (between two places) or climb, forgotten, onward or distant X Z (the added road of a place).");
        lines.add(
                "# path [road] X Z to [road] X Z [via X Z ...] [as track|lane|trunk] [replaces <road>]: a road between two points; \"road\" marks an end on a road it joins.");
        lines.add("# Older saves may contain pave entries for roads already built.");
        for (Edit e : edits)
            lines.add(e.text());
        Files.createDirectories(folder);
        Path temp = Files.createTempFile(folder, FILE, ".tmp");
        try {
            Files.write(temp, lines, StandardCharsets.UTF_8);
            replace(temp, file);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    public static void replace(Path temp, Path file) throws IOException {
        try {
            Files.move(temp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Return null for an unrecognised line. The caller decides whether to skip it or abort the edit. */
    public static Edit parse(String text) {
        String[] w = text.trim().toLowerCase(Locale.ROOT).split("\\s+");
        try {
            switch (w[0]) {
                case "node":
                    if (w.length != 3) return null;
                    return new Edit(Type.NODE, point(w, 1), null, null);
                case "road":
                    if (w.length != 6 || !w[3].equals("to")) return null;
                    return new Edit(Type.ROAD, point(w, 1), point(w, 4), null);
                case "branch": {
                    if (w.length < 5 || !w[3].equals("to")) return null;
                    RoadRef road = ref(w, 4);
                    return road == null ? null : new Edit(Type.BRANCH, point(w, 1), null, road);
                }
                case "cut": {
                    RoadRef road = ref(w, 1);
                    return road == null ? null : new Edit(Type.CUT, null, null, road);
                }
                case "pave":
                case "path": {
                    int i = 1, tees = 0;
                    if (w[i].equals("road")) {
                        tees |= AT_ROAD;
                        i++;
                    }
                    Point a = point(w, i);
                    i += 2;
                    if (!w[i].equals("to")) return null;
                    i++;
                    if (w[i].equals("road")) {
                        tees |= TO_ROAD;
                        i++;
                    }
                    Point b = point(w, i);
                    i += 2;
                    var via = new ArrayList<Point>();
                    while (i < w.length && w[i].equals("via")) {
                        via.add(point(w, i + 1));
                        i += 3;
                    }
                    Route.Tier tier = null;
                    if (w.length >= i + 2 && w[i].equals("as")) {
                        tier = Route.Tier.valueOf(w[i + 1].toUpperCase(Locale.ROOT));
                        i += 2;
                    }
                    RoadRef replaces = null;
                    if (i < w.length && w[i].equals("replaces")) {
                        replaces = ref(w, i + 1);
                        if (replaces == null) return null;
                        i = w.length;
                    }
                    if (w.length != i || a.equals(b)) return null;
                    return new Edit(w[0].equals("pave") ? Type.PAVE : Type.PATH, a, b, replaces, tees, tier, via);
                }
                default:
                    return null;
            }
        } catch (IllegalArgumentException | ArrayIndexOutOfBoundsException e) {
            return null;
        }
    }

    private static RoadRef ref(String[] w, int i) {
        String line = w[i];
        if (!LINES.contains(line)) return null;
        boolean pair = line.equals("link") || line.equals("road");
        if (w.length != i + (pair ? 5 : 3)) return null;
        return new RoadRef(line.equals("road") ? "link" : line, point(w, i + 1), pair ? point(w, i + 3) : null);
    }

    public static Point point(String[] w, int i) {
        int x = Integer.parseInt(w[i]), z = Integer.parseInt(w[i + 1]);
        if (Math.abs((long) x) > 29999984 || Math.abs((long) z) > 29999984)
            throw new IllegalArgumentException("outside world bounds");
        return new Point(x, z);
    }
}
