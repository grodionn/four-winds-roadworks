package dev.fourwinds.roads.network;

import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.StyleDump;
import dev.fourwinds.roads.terrain.Column;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Dump a planned area without generating chunks with {@code -Dfourwinds.dumpNetwork=x1,z1,x2,z2,file}. The last
 * line is {@code done} on a complete dump.
 * Under the fourwinds prefix, dumpSpans marks bridge rows and dumpShore adds shore samples.
 * dumpProbe=x,z,radius compares estimated and exact terrain. dumpGrades adds grade samples (y) and street exits
 * (x). See {@link StyleDump} for dumpStyles.
 */
final class NetworkDump {
    private static final String AREA = System.getProperty("fourwinds.dumpNetwork"),
            PROBE = System.getProperty("fourwinds.dumpProbe");
    private static final boolean SPANS = Boolean.getBoolean("fourwinds.dumpSpans"),
            SHORE = Boolean.getBoolean("fourwinds.dumpShore"),
            GRADES = Boolean.getBoolean("fourwinds.dumpGrades");
    // Include the endpoints of the whole route to distinguish consecutive legs from separate roads.
    private static final boolean CHAINS = Boolean.getBoolean("fourwinds.dumpChains");
    // Ground sample spacing in blocks. Use a positive value, for example -Dfourwinds.dumpStep=4.
    private static final int STEP = Integer.getInteger("fourwinds.dumpStep", 16);
    private final RoadNetwork network;
    private final int sea;
    private volatile boolean written;

    NetworkDump(RoadNetwork network, int sea) {
        this.network = network;
        this.sea = sea;
    }

    void write() {
        if (written || AREA == null && !StyleDump.wanted()) return;
        synchronized (this) {
            if (written) return;
            written = true;
            if (StyleDump.wanted()) StyleDump.write(network);
            if (AREA == null) return;
            String[] part = AREA.split(",", 5);
            int x1 = Integer.parseInt(part[0]), z1 = Integer.parseInt(part[1]), x2 = Integer.parseInt(part[2]),
                    z2 = Integer.parseInt(part[3]);
            try (var out = new PrintWriter(Files.newBufferedWriter(Path.of(part[4])))) {
                ground(out, x1, z1, x2, z2);
                routes(out, x1, z1, x2, z2);
                out.println("done");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private void ground(PrintWriter out, int x1, int z1, int x2, int z2) {
        for (int x = x1; x <= x2; x += STEP)
            for (int z = z1; z <= z2; z += STEP) {
                int s = network.ground.estimate(x, z);
                out.println("g " + x + " " + z + " " + Column.top(s) + " " + bit(Column.wet(s)) + " "
                        + bit(network.places.ocean(x, sea, z)));
            }
        var seen = new HashSet<Long>();
        for (var h : network.places.hubs(new Point((x1 + x2) / 2, (z1 + z2) / 2), Math.max(x2 - x1, z2 - z1)))
            if (seen.add(h.key()))
                out.println("h " + h.kind() + " " + h.center().x() + " " + h.center().z() + " " + h.label());
        if (network.places.landforms != null) network.places.landforms.dump(out, x1, z1, x2, z2);
        // Keep the old dump format when the style that adds ruin tracks is disabled.
        if (RoadConfig.styles() && RoadConfig.FORGOTTEN_ROADS.get() > 0)
            for (var h : network.places.ruins(new Point((x1 + x2) / 2, (z1 + z2) / 2), Math.max(x2 - x1, z2 - z1)))
                if (seen.add(h.key()))
                    out.println("h " + h.kind() + " " + h.center().x() + " " + h.center().z() + " " + h.label());
        if (GRADES)
            for (var h : network.places.hubs(new Point((x1 + x2) / 2, (z1 + z2) / 2), Math.max(x2 - x1, z2 - z1))) {
                if (h.kind() != Places.Kind.VILLAGE || h.center().x() < x1 || h.center().x() > x2 || h.center().z() < z1
                        || h.center().z() > z2)
                    continue;
                for (var exit : network.places.layout(h).exits())
                    out.println("x " + h.center().x() + " " + h.center().z() + " " + exit.at().x() + " " + exit.at().z()
                            + " " + exit.dx() + " " + exit.dz());
            }
        out.flush();
    }

    private void routes(PrintWriter out, int x1, int z1, int x2, int z2) {
        int tile = RoadNetwork.TILE;
        var seen = new HashSet<Integer>();
        for (int tx = Math.floorDiv(x1, tile); tx <= Math.floorDiv(x2, tile); tx++)
            for (int tz = Math.floorDiv(z1, tile); tz <= Math.floorDiv(z2, tile); tz++)
                for (Route r : network.routesFor(tx, tz)) {
                    if (!seen.add(r.route())) continue;
                    line(out, r);
                    if (SPANS && SHORE) shore(out, r);
                    if (PROBE != null) probe(out, r);
                    if (GRADES) grades(out, r);
                    out.flush();
                }
    }

    private void line(PrintWriter out, Route r) {
        var line = new StringBuilder(
                "r " + r.route() + " " + r.tier() + " " + r.first().kind() + " " + r.last().kind());
        var survey = SPANS ? network.survey(r) : null;
        for (int t = r.start(); t <= r.end(); t += 4) {
            Point p = r.point(t, 0);
            int mark = survey == null ? 0 : survey.span(t) != null ? 1 : survey.viaduct(t) != null ? 2 : 0;
            line.append(' ').append(p.x()).append(',').append(p.z()).append(',').append(mark);
        }
        if (CHAINS) {
            var head = r.chain().head().point();
            var tail = r.chain().tail().point();
            line.append(" chain=").append(head.x()).append(':').append(head.z()).append(':').append(tail.x())
                    .append(':').append(tail.z())
                    .append(':').append(r.chain().plan());
        }
        out.println(line);
    }

    private void shore(PrintWriter out, Route r) {
        var survey = network.survey(r);
        var line = new StringBuilder("s " + r.route());
        int reach = r.width() / 2 + 3;
        for (int t = r.start(); t <= r.end(); t++) {
            if (survey.span(t) == null) continue;
            line.append(' ').append(t);
            for (int offset : new int[]{-reach, reach}) {
                Point p = survey.point(t, offset);
                line.append(',').append(bit(!Column.wet(network.ground.surface(p.x(), p.z()))));
            }
        }
        out.println(line);
    }

    private void probe(PrintWriter out, Route r) {
        String[] part = PROBE.split(",");
        var at = new Point(Integer.parseInt(part[0]), Integer.parseInt(part[1]));
        int radius = Integer.parseInt(part[2]);
        for (int t = r.start(); t <= r.end(); t += 2) {
            Point p = r.point(t, 0);
            if (p.gridStepsTo(at) > radius) continue;
            int rough = network.ground.estimate(p.x(), p.z()), exact = network.ground.surface(p.x(), p.z());
            out.println("p " + r.route() + " " + t + " " + p.x() + " " + p.z() + " est " + Column.top(rough) + " "
                    + bit(Column.wet(rough))
                    + " exact " + Column.top(exact) + " " + bit(Column.wet(exact)));
        }
    }

    // t, x, z, finished grade, ground at the centre, left and right of the road, 1 on a bridge.
    private void grades(PrintWriter out, Route r) {
        var survey = network.survey(r);
        var line = new StringBuilder("y " + r.route());
        int beside = r.width() / 2 + 6;
        for (int t = r.start(); t <= r.end(); t += 8) {
            line.append(' ').append(t);
            Point c = survey.point(t, 0);
            line.append(',').append(c.x()).append(',').append(c.z()).append(',').append(survey.grade(t));
            for (int offset : new int[]{0, -beside, beside}) {
                Point p = survey.point(t, offset);
                line.append(',').append(Column.top(network.ground.surface(p.x(), p.z())));
            }
            line.append(',').append(bit(survey.raised(t)));
        }
        out.println(line);
    }

    private static int bit(boolean value) { return value ? 1 : 0; }
}
