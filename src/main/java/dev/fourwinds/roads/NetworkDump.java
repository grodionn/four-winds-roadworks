package dev.fourwinds.roads;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Development aid: -Dfourwinds.dumpNetwork=x1,z1,x2,z2,file writes the planned network and a coarse map of the
 * undecorated ground for that square, without generating any chunk. -Dfourwinds.dumpSpans marks the bridged rows,
 * -Dfourwinds.dumpShore adds the ground beside each of them, and -Dfourwinds.dumpProbe=x,z,radius lists the estimated
 * and the exact ground along the roads near a point. -Dfourwinds.dumpStyles writes the style runs ({@link StyleDump}).
 */
final class NetworkDump {
    private static final String AREA=System.getProperty("fourwinds.dumpNetwork"), PROBE=System.getProperty("fourwinds.dumpProbe");
    private static final boolean SPANS=Boolean.getBoolean("fourwinds.dumpSpans"), SHORE=Boolean.getBoolean("fourwinds.dumpShore");
    private final RoadNetwork network;
    private final int sea;
    private volatile boolean written;

    NetworkDump(RoadNetwork network,int sea) {
        this.network=network;
        this.sea=sea;
    }

    /** Writes the network the first time a road is asked for, when the aid is turned on. */
    void write() {
        if (written || AREA==null && !StyleDump.wanted()) return;
        synchronized (this) {
            if (written) return;
            written=true;
            if (StyleDump.wanted()) StyleDump.write(network);
            if (AREA==null) return;
            String[] part=AREA.split(",",5);
            int x1=Integer.parseInt(part[0]),z1=Integer.parseInt(part[1]),x2=Integer.parseInt(part[2]),z2=Integer.parseInt(part[3]);
            try (var out=new PrintWriter(Files.newBufferedWriter(Path.of(part[4])))) {
                ground(out,x1,z1,x2,z2);
                routes(out,x1,z1,x2,z2);
                out.println("done");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private void ground(PrintWriter out,int x1,int z1,int x2,int z2) {
        for (int x=x1;x<=x2;x+=16) for (int z=z1;z<=z2;z+=16) {
            int s=network.ground.estimate(x,z);
            out.println("g "+x+" "+z+" "+Column.top(s)+" "+bit(Column.wet(s))+" "+bit(network.places.ocean(x,sea,z)));
        }
        var seen=new HashSet<Long>();
        for (var h:network.places.hubs(new Point((x1+x2)/2,(z1+z2)/2),Math.max(x2-x1,z2-z1)))
            if (seen.add(h.key())) out.println("h "+h.kind()+" "+h.center().x()+" "+h.center().z()+" "+h.label());
        // The ruins forgotten roads may lead to, only listed while they are built, so a dump with styles off stays as it was.
        if (RoadConfig.styles() && RoadConfig.FORGOTTEN_ROADS.get()>0)
            for (var h:network.places.ruins(new Point((x1+x2)/2,(z1+z2)/2),Math.max(x2-x1,z2-z1)))
                if (seen.add(h.key())) out.println("h "+h.kind()+" "+h.center().x()+" "+h.center().z()+" "+h.label());
        out.flush();
    }

    private void routes(PrintWriter out,int x1,int z1,int x2,int z2) {
        int tile=RoadNetwork.TILE;
        var seen=new HashSet<Integer>();
        for (int tx=Math.floorDiv(x1,tile);tx<=Math.floorDiv(x2,tile);tx++)
            for (int tz=Math.floorDiv(z1,tile);tz<=Math.floorDiv(z2,tile);tz++)
                for (Route r:network.routesFor(tx,tz)) {
                    if (!seen.add(r.route())) continue;
                    line(out,r);
                    if (SPANS && SHORE) shore(out,r);
                    if (PROBE!=null) probe(out,r);
                    out.flush();
                }
    }

    private void line(PrintWriter out,Route r) {
        var line=new StringBuilder("r "+r.route()+" "+r.tier()+" "+r.first().kind()+" "+r.last().kind());
        var survey=SPANS?network.survey(r):null;
        for (int t=r.start();t<=r.end();t+=4) {
            Point p=r.point(t,0);
            int mark=survey==null?0:survey.span(t)!=null?1:survey.viaduct(t)!=null?2:0;
            line.append(' ').append(p.x()).append(',').append(p.z()).append(',').append(mark);
        }
        out.println(line);
    }

    // For each bridged row: is the ground dry a little way out on either side of the deck?
    private void shore(PrintWriter out,Route r) {
        var survey=network.survey(r);
        var line=new StringBuilder("s "+r.route());
        int reach=r.width()/2+3;
        for (int t=r.start();t<=r.end();t++) {
            if (survey.span(t)==null) continue;
            line.append(' ').append(t);
            for (int offset:new int[]{-reach,reach}) {
                Point p=survey.point(t,offset);
                line.append(',').append(bit(!Column.wet(network.ground.surface(p.x(),p.z()))));
            }
        }
        out.println(line);
    }

    private void probe(PrintWriter out,Route r) {
        String[] part=PROBE.split(",");
        var at=new Point(Integer.parseInt(part[0]),Integer.parseInt(part[1]));
        int radius=Integer.parseInt(part[2]);
        for (int t=r.start();t<=r.end();t+=2) {
            Point p=r.point(t,0);
            if (p.distanceTo(at)>radius) continue;
            int rough=network.ground.estimate(p.x(),p.z()),exact=network.ground.surface(p.x(),p.z());
            out.println("p "+r.route()+" "+t+" "+p.x()+" "+p.z()+" est "+Column.top(rough)+" "+bit(Column.wet(rough))
                    +" exact "+Column.top(exact)+" "+bit(Column.wet(exact)));
        }
    }

    private static int bit(boolean value) { return value?1:0; }
}
