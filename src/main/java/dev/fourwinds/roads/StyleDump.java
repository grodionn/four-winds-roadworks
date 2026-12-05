package dev.fourwinds.roads;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Development aid: {@code -Dfourwinds.dumpStyles=x1,z1,x2,z2,file} (or just {@code file}, for 1024 blocks round the
 * spawn) plans every road crossing that square when the first chunk is generated, and writes its style runs, areas
 * and importance. Nothing is placed. Each line is one record of space-separated fields:
 * <pre>
 * # header lines: seed, area, spawn, config, which version-dependent blocks the running game has
 * road  ROAD_ID TIER IMPORTANCE imperial=0|1 from=END@X,Z to=END@X,Z rows=N legs=ID,ID,...
 * route ID road=ROAD_ID leg=I/N TIER IMPORTANCE imperial=0|1 ends=FIRST,LAST start=X,Z end=X,Z rows=N
 * run   ROUTE_ID STYLE area=AX,AZ from=X,Z to=X,Z rows=N        (one per stretch of one style in one area, in t order)
 * border ROUTE_ID X,Z AX,AZ>AX,AZ                               (the first row of a new area)
 * area  AX,AZ classic=0|1 fence=WOOD/WOOD wall=WALL kerb=KERB timber=WOOD
 * nearest WHAT X,Z distance=D route=ID rows=N                   (per style and importance, the stretch nearest the spawn)
 * summary roads=N main=N ordinary=N minor=N ancient=N imperial=N ...
 * done
 * </pre>
 * The road id is the id of its first leg in the order of travel. Coordinates are the planned centre line.
 */
final class StyleDump {
    private static final String SPEC=System.getProperty("fourwinds.dumpStyles");
    private static final String[] PROBES={"minecraft:mud","minecraft:mangrove_log","minecraft:cherry_fence","minecraft:bamboo_fence",
            "minecraft:polished_tuff","minecraft:pale_oak_fence","minecraft:leaf_litter","minecraft:bush","minecraft:wildflowers",
            "minecraft:short_dry_grass","minecraft:iron_chain","minecraft:chain"};

    private StyleDump() {}

    static boolean wanted() { return SPEC!=null && !SPEC.isBlank(); }

    private record Stretch(Route route,String what,Point from,Point to,int rows) {
        Point middle() { return new Point((from.x()+to.x())/2,(from.z()+to.z())/2); }
    }

    static void write(RoadNetwork network) {
        try { dump(network); }
        catch (IOException | RuntimeException e) { RoadLog.failed("Writing the styles dump",e); }
    }

    private static void dump(RoadNetwork network) throws IOException {
        Point spawn=network.places.spawn;
        String[] part=SPEC.split(",",5);
        int x1,z1,x2,z2;
        Path file;
        if (part.length==5) {
            x1=Integer.parseInt(part[0].trim()); z1=Integer.parseInt(part[1].trim());
            x2=Integer.parseInt(part[2].trim()); z2=Integer.parseInt(part[3].trim());
            file=Path.of(part[4].trim());
        } else {
            x1=spawn.x()-1024; z1=spawn.z()-1024; x2=spawn.x()+1024; z2=spawn.z()+1024;
            file=Path.of(SPEC.trim());
        }
        // Every leg of every road that crosses the square, grouped by road.
        var roads=new LinkedHashMap<RouteChain,Boolean>();
        var seen=new IdentityHashMap<Route,Boolean>();
        int tile=RoadNetwork.TILE;
        for (int tx=Math.floorDiv(x1,tile);tx<=Math.floorDiv(x2,tile);tx++)
            for (int tz=Math.floorDiv(z1,tile);tz<=Math.floorDiv(z2,tile);tz++)
                for (Route r:network.routesFor(tx,tz)) if (seen.put(r,true)==null) roads.put(r.chain(),true);
        var ordered=new ArrayList<>(roads.keySet());
        ordered.sort(Comparator.comparingInt((RouteChain c)->c.leg(0).route()));

        var areas=new LinkedHashMap<Long,RegionCharacter>();
        var stretches=new ArrayList<Stretch>();
        var counts=new EnumMap<RouteImportance,Integer>(RouteImportance.class);
        var styleRows=new EnumMap<RoadStyle,Integer>(RoadStyle.class);
        int imperial=0,trunks=0,mainRoads=0;
        if (file.toAbsolutePath().getParent()!=null) Files.createDirectories(file.toAbsolutePath().getParent());
        try (var out=new PrintWriter(Files.newBufferedWriter(file))) {
            out.println("# Four Winds Roadworks styles dump");
            out.println("# seed "+network.seed+" area "+x1+","+z1+","+x2+","+z2+" spawn "+spawn.x()+","+spawn.z()
                    +" tfc "+network.tfc);
            out.println("# config "+RoadConfig.file()+" styles="+RoadConfig.styles());
            var probes=new StringBuilder("# blocks");
            for (String id:PROBES) probes.append(' ').append(id.substring(id.indexOf(':')+1)).append('=').append(BlockIds.has(id)?1:0);
            out.println(probes);
            for (var road:ordered) {
                var look=RouteCharacter.of(network,road.leg(0));
                counts.merge(look.importance(),1,Integer::sum);
                if (look.imperial()) imperial++;
                if (road.tier()==Route.Tier.TRUNK) trunks++;
                if (look.importance()==RouteImportance.MAIN) mainRoads++;
                var legs=new StringBuilder();
                for (int i=0;i<road.legCount();i++) legs.append(i>0?",":"").append(road.leg(i).route());
                out.println("road "+road.leg(0).route()+" "+road.tier()+" "+look.importance()+" imperial="+bit(look.imperial())
                        +" from="+end(road.head())+" to="+end(road.tail())+" rows="+road.length()+" legs="+legs);
                for (int i=0;i<road.legCount();i++) {
                    Route r=road.leg(i);
                    if (!seen.containsKey(r)) continue;
                    leg(out,road,i,RouteCharacter.of(network,r),areas,stretches,styleRows);
                }
                out.flush();
            }
            for (var area:areas.values())
                out.println("area "+area.id()+" classic="+bit(area.classic())+" fence="+area.fence()+"/"+area.otherFence()
                        +" wall="+area.wall()+" kerb="+area.kerb()+" timber="+area.timber());
            nearest(out,stretches,spawn);
            var summary=new StringBuilder("summary roads="+ordered.size()+" trunks="+trunks+" main="+mainRoads+" imperial="+imperial);
            for (var importance:RouteImportance.values()) summary.append(' ').append(importance.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(counts.getOrDefault(importance,0));
            for (var style:RoadStyle.values()) summary.append(" rows_").append(style.name().toLowerCase(java.util.Locale.ROOT)).append('=').append(styleRows.getOrDefault(style,0));
            out.println(summary);
            out.println("done");
        }
    }

    private static void leg(PrintWriter out,RouteChain road,int i,RouteCharacter look,Map<Long,RegionCharacter> areas,
            List<Stretch> stretches,Map<RoadStyle,Integer> styleRows) {
        Route r=road.leg(i);
        out.println("route "+r.route()+" road="+road.leg(0).route()+" leg="+(i+1)+"/"+road.legCount()+" "+r.tier()+" "+look.importance()
                +" imperial="+bit(look.imperial())+" ends="+r.first().kind()+","+r.last().kind()
                +" start="+xz(r.point(r.start(),0))+" end="+xz(r.point(r.end(),0))+" rows="+r.length());
        stretches.add(new Stretch(r,look.importance().name(),r.point(r.start(),0),r.point(r.end(),0),r.length()));
        if (look.imperial()) stretches.add(new Stretch(r,"IMPERIAL",r.point(r.start(),0),r.point(r.end(),0),r.length()));
        int from=r.start();
        RoadStyle style=look.style(from);
        RegionCharacter area=look.region(from);
        for (int t=r.start();t<=r.end()+1;t++) {
            boolean last=t>r.end();
            RoadStyle s=last?null:look.style(t);
            RegionCharacter a=last?null:look.region(t);
            if (!last && look.regionBorder(t)) {
                var before=look.region(t-(road.reversed(i)?-1:1));
                out.println("border "+r.route()+" "+xz(r.point(t,0))+" "+before.id()+">"+a.id());
            }
            if (!last && s==style && a==area) continue;
            Point a0=r.point(from,0),b0=r.point(t-1,0);
            out.println("run "+r.route()+" "+style+" area="+area.id()+" from="+xz(a0)+" to="+xz(b0)+" rows="+(t-from));
            areas.putIfAbsent(RegionCharacter.pack(area.ax(),area.az()),area);
            stretches.add(new Stretch(r,style.name(),a0,b0,t-from));
            styleRows.merge(style,t-from,Integer::sum);
            from=t; style=s; area=a;
        }
    }

    // Per style and importance, the stretch whose middle lies nearest the spawn.
    private static void nearest(PrintWriter out,List<Stretch> stretches,Point spawn) {
        var best=new LinkedHashMap<String,Stretch>();
        var names=new ArrayList<String>();
        for (var style:RoadStyle.values()) names.add(style.name());
        for (var importance:RouteImportance.values()) names.add(importance.name());
        names.add("IMPERIAL");
        for (String name:names) best.put(name,null);
        for (var s:stretches) {
            var known=best.get(s.what());
            if (known==null || distance(s,spawn)<distance(known,spawn)) best.put(s.what(),s);
        }
        for (var e:best.entrySet()) {
            var s=e.getValue();
            if (s==null) { out.println("nearest "+e.getKey()+" none"); continue; }
            out.println("nearest "+e.getKey()+" "+xz(s.middle())+" distance="+distance(s,spawn)+" route="+s.route().route()+" rows="+s.rows());
        }
    }

    private static int distance(Stretch s,Point spawn) {
        var m=s.middle();
        return (int)Math.round(Math.sqrt((double)(m.x()-spawn.x())*(m.x()-spawn.x())+(double)(m.z()-spawn.z())*(m.z()-spawn.z())));
    }

    private static String end(Route.Terminal end) { return end.kind()+"@"+xz(end.point()); }
    private static String xz(Point p) { return p.x()+","+p.z(); }
    private static int bit(boolean b) { return b?1:0; }
}
