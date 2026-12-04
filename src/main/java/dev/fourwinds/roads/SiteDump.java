package dev.fourwinds.roads;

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
 * Development aid: {@code -Dfourwinds.dumpSites=x1,z1,x2,z2,file} writes, when the first road chunk is decorated, where
 * the roadside sites of every road crossing that square are looked for (from the route plan alone); then, as chunks
 * are generated, one line per site planned, built or given up. Nothing changes in the world. Lines:
 * <pre>
 * inn     ROAD X,Z rows=N IMPORTANCE          the middle of the inn's search window
 * shrine  ROAD X,Z                            a shrine's centre
 * pass    ROAD X,Z level=Y                    the top of a pass (a cairn is looked for there)
 * warning ROAD X,Z                            the outpost warning's centre
 * cross   X,Z arms=N well=0|1 board=0|1        a crossroads; well and board say whether its rolls allow them
 * done
 * planned KIND X,Z y=Y                         a site its chunk recorded while decorated
 * built   KIND X,Z y=Y | skipped KIND X,Z y=Y  what became of it before the chunk was lit
 * sign    WHAT X,Z y=Y                         a warning or notice board put up
 * none    KIND X,Z reason=N ...                no site found here, and how often each test turned a candidate down
 * </pre>
 */
final class SiteDump {
    private static final String SPEC=System.getProperty("fourwinds.dumpSites");
    private static volatile boolean written;

    private SiteDump() {}

    static boolean wanted() { return SPEC!=null && !SPEC.isBlank(); }

    private static Path file() {
        String[] part=SPEC.split(",",5);
        return Path.of((part.length==5?part[4]:SPEC).trim());
    }

    private static final ThreadLocal<Map<String,Integer>> WHY=ThreadLocal.withInitial(TreeMap::new);

    /** Counts why a candidate was turned down, for the next {@link #why} line; null, for the caller to return. */
    static <T> T no(String reason) {
        if (wanted()) WHY.get().merge(reason,1,Integer::sum);
        return null;
    }

    /** Forgets the reasons counted so far on this thread, before a new search. */
    static void reset() { if (wanted()) WHY.get().clear(); }

    /** The same, for a test that answers false. */
    static boolean fails(String reason) {
        no(reason);
        return false;
    }

    /** Writes and forgets the reasons counted on this thread: {@code none KIND X,Z reason=count ...}. */
    static void why(String kind,Point p) {
        if (!wanted()) return;
        var reasons=WHY.get();
        note("none "+kind+" "+xz(p)+" "+reasons.toString().replace(", "," ").replace("{","").replace("}",""));
        reasons.clear();
    }

    /** One line about a site, appended to the dump. */
    static void note(String line) {
        if (!wanted()) return;
        synchronized (SiteDump.class) {
            try { Files.writeString(file(),line+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND); }
            catch (IOException e) { RoadLog.failed("Writing the sites dump",e); }
        }
    }

    static void write(RoadNetwork network) {
        if (!wanted() || written) return;
        synchronized (SiteDump.class) {
            if (written) return;
            written=true;
            try { dump(network); }
            catch (IOException | RuntimeException e) { RoadLog.failed("Writing the sites dump",e); }
        }
    }

    private static void dump(RoadNetwork network) throws IOException {
        Point spawn=network.places.spawn;
        String[] part=SPEC.split(",",5);
        int x1,z1,x2,z2;
        if (part.length==5) {
            x1=Integer.parseInt(part[0].trim()); z1=Integer.parseInt(part[1].trim());
            x2=Integer.parseInt(part[2].trim()); z2=Integer.parseInt(part[3].trim());
        } else {
            x1=spawn.x()-1024; z1=spawn.z()-1024; x2=spawn.x()+1024; z2=spawn.z()+1024;
        }
        var file=file();
        if (file.toAbsolutePath().getParent()!=null) Files.createDirectories(file.toAbsolutePath().getParent());
        var roads=new LinkedHashMap<RouteChain,Boolean>();
        var seen=new IdentityHashMap<Route,Boolean>();
        int tile=RoadNetwork.TILE;
        for (int tx=Math.floorDiv(x1,tile);tx<=Math.floorDiv(x2,tile);tx++)
            for (int tz=Math.floorDiv(z1,tile);tz<=Math.floorDiv(z2,tile);tz++)
                for (Route r:network.routesFor(tx,tz)) if (seen.put(r,true)==null) roads.put(r.chain(),true);
        var ordered=new ArrayList<>(roads.keySet());
        ordered.sort(Comparator.comparingInt((RouteChain c)->c.leg(0).route()));
        long seed=network.seed;
        var crossings=new LinkedHashMap<Point,Integer>();
        try (var out=new PrintWriter(Files.newBufferedWriter(file,StandardCharsets.UTF_8))) {
            out.println("# Four Winds Roadworks sites dump");
            out.println("# seed "+seed+" area "+x1+","+z1+","+x2+","+z2+" tfc "+network.tfc+" styles="+RoadConfig.styles());
            for (var road:ordered) {
                int id=road.leg(0).route();
                int[] inn=RoadSites.innWindow(seed,road);
                if (inn!=null) out.println("inn "+id+" "+xz(at(road,inn[0]))+" rows="+road.length()+" "+RouteImportance.of(road));
                int shrine=RoadSites.shrineCentre(seed,road);
                if (shrine>=0) out.println("shrine "+id+" "+xz(at(road,shrine)));
                for (int pass:RoadSites.passes(road)) {
                    int i=road.legAt(pass);
                    out.println("pass "+id+" "+xz(at(road,pass))+" level="+road.leg(i).elevation(road.row(i,pass)));
                }
                int warning=RoadSites.warningCentre(seed,road);
                if (warning>=0) out.println("warning "+id+" "+xz(at(road,warning)));
            }
            for (Route r:seen.keySet()) for (var end:new Route.Terminal[]{r.first(),r.last()})
                if (end.kind()==Route.End.WAYPOINT) crossings.merge(end.point(),1,Integer::sum);
            long salt=seed^0xc055da7aL;
            for (var c:crossings.entrySet()) {
                Point p=c.getKey();
                out.println("cross "+xz(p)+" arms="+c.getValue()+" well="+(RoadLayout.roll(salt,p.x(),p.z(),3)==0?1:0)
                        +" board="+(c.getValue()>=3 && RoadLayout.roll(salt+1,p.x(),p.z(),100)<65?1:0));
            }
            out.println("done");
        }
    }

    private static Point at(RouteChain road,int s) {
        int i=road.legAt(s);
        return road.leg(i).point(road.row(i,s),0);
    }

    static String xz(Point p) { return p.x()+","+p.z(); }
}
