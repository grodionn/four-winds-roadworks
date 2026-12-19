package dev.fourwinds.roads;

import dev.fourwinds.roads.Places.Hub;
import dev.fourwinds.roads.Places.Kind;
import dev.fourwinds.roads.RoadLayout.Point;
import java.util.LinkedHashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.trading.MerchantOffers;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * The road map: a finished, locked vanilla map that the wandering trader and cartographers sell. It is drawn in the
 * map's own colours straight from the plan of the network, so it shows roads nobody has explored yet and loads no
 * chunk: parchment, hatched water, trunk roads thick, lanes thin, tracks dotted, crossroads as dots, villages as small
 * houses.
 *
 * <p>The offer is made with the rest of the trades ({@code updateTrades}, from a mixin on every version). The map is
 * handed over at once as plain parchment, and the roads are drawn on a thread of their own and put on the map on the
 * server thread when they are ready, since planning the roads round a spot nobody has been near takes a while.
 */
public final class RoadMaps {
    /** A new map: the item to sell, and its data to paint. */
    public record Made(ItemStack stack,MapItemSavedData data) {}

    private static final ExecutorService PAINTER=Executors.newSingleThreadExecutor(task -> {
        var thread=new Thread(task,"Four Winds road maps");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final int USES=4, XP=5;
    /** Map colours, as the game numbers them: its colour id times four plus a shade (0 dark, 1 middle, 2 light). */
    private static final byte PAPER=colour(2,1), WATER=colour(12,1), COAST=colour(12,0), TRUNK=colour(26,0),
            LANE=colour(13,0), TRACK=colour(10,0), CROSSROADS=colour(29,0), ROOF=colour(28,0), WALL=colour(26,1);

    private RoadMaps() {}

    private static byte colour(int id,int shade) { return (byte)(id*4+shade); }

    /** Called when a wandering trader makes up his trades. */
    public static void trader(Entity trader,MerchantOffers offers) {
        if (RoadConfig.ROAD_MAPS.get() && RoadConfig.ROAD_MAP_FROM_TRADER.get()) offer(trader,offers);
    }

    /** Called when a villager makes up the trades of a level; only a cartographer at the chosen level sells the map. */
    public static void cartographer(Entity villager,int level,MerchantOffers offers) {
        if (RoadConfig.ROAD_MAPS.get() && RoadConfig.ROAD_MAP_FROM_CARTOGRAPHER.get()
                && level==RoadConfig.ROAD_MAP_CARTOGRAPHER_LEVEL.get()) offer(villager,offers);
    }

    private static void offer(Entity seller,MerchantOffers offers) {
        if (!(ToolApi.level(seller) instanceof ServerLevel level) || level.dimension()!=Level.OVERWORLD || !RoadConfig.ROADS.get()) return;
        int scale=RoadConfig.ROAD_MAP_SCALE.get();
        int x=Mth.floor(seller.getX()),z=Mth.floor(seller.getZ());
        var made=ToolApi.roadMap(level,x,z,scale,RoadGame.translated("item.fourwindsroadworks.road_map"));
        java.util.Arrays.fill(made.data().colors,PAPER);
        made.data().setDirty();
        offers.add(ToolApi.mapOffer(RoadConfig.ROAD_MAP_PRICE.get(),made.stack(),USES,XP));
        int size=128<<scale;
        int centerX=Mth.floor((x+64.0)/size)*size+size/2-64,centerZ=Mth.floor((z+64.0)/size)*size+size/2-64;
        var server=level.getServer();
        var data=made.data();
        PAINTER.execute(() -> {
            if (server.isShutdown()) return;
            byte[] colours;
            try {
                colours=paint(RoadNetwork.of(level),centerX,centerZ,scale);
            } catch (RuntimeException e) {
                return;   // the map stays plain parchment
            }
            if (server.isShutdown()) return;
            server.execute(() -> {
                System.arraycopy(colours,0,data.colors,0,colours.length);
                ToolApi.mapPainted(data);
            });
        });
    }

    /** The 128 by 128 colours of a road map round this centre. Reads only the plan and the generator's estimate. */
    static byte[] paint(RoadNetwork network,int centerX,int centerZ,int scale) {
        int span=1<<scale,size=128*span,minX=centerX-size/2,minZ=centerZ-size/2;
        var out=new byte[128*128];
        var wet=new boolean[128*128];
        for (int pz=0;pz<128;pz++) for (int px=0;px<128;px++)
            wet[px+pz*128]=network.ground.wet(minX+px*span+span/2,minZ+pz*span+span/2);
        // A puddle the size of one pixel is left off: on a map a speck of blue reads as noise, not as water. A river
        // a pixel wide stays, as each of its pixels has wet neighbours along it.
        var drawn=wet.clone();
        for (int pz=0;pz<128;pz++) for (int px=0;px<128;px++) {
            int i=px+pz*128,around=0;
            if (!wet[i]) continue;
            for (int dz=-1;dz<=1;dz++) for (int dx=-1;dx<=1;dx++) {
                int x=px+dx,z=pz+dz;
                if ((dx!=0 || dz!=0) && x>=0 && x<128 && z>=0 && z<128 && wet[x+z*128]) around++;
            }
            if (around<2) drawn[i]=false;
        }
        wet=drawn;
        for (int pz=0;pz<128;pz++) for (int px=0;px<128;px++) {
            int i=px+pz*128;
            if (!wet[i]) { out[i]=PAPER; continue; }
            boolean shore=px>0 && !wet[i-1] || px<127 && !wet[i+1] || pz>0 && !wet[i-128] || pz<127 && !wet[i+128];
            // The coast drawn as a line, open water as diagonal hatching on the parchment.
            out[i]=shore?COAST:Math.floorMod(px+pz,3)==0?WATER:PAPER;
        }
        // Lower ranks first, so a trunk road is drawn over the lane that joins it.
        var routes=new LinkedHashSet<Route>();
        for (int tx=Math.floorDiv(minX,RoadNetwork.TILE);tx<=Math.floorDiv(minX+size-1,RoadNetwork.TILE);tx++)
            for (int tz=Math.floorDiv(minZ,RoadNetwork.TILE);tz<=Math.floorDiv(minZ+size-1,RoadNetwork.TILE);tz++)
                routes.addAll(network.routesFor(tx,tz));
        for (Route.Tier tier:new Route.Tier[]{Route.Tier.TRACK,Route.Tier.LANE,Route.Tier.TRUNK})
            for (Route route:routes) if (route.tier()==tier) draw(out,route,minX,minZ,span);
        int middleX=centerX,middleZ=centerZ;
        for (Hub hub:network.places.hubs(new Point(middleX,middleZ),size)) {
            int px=Math.floorDiv(hub.center().x()-minX,span),pz=Math.floorDiv(hub.center().z()-minZ,span);
            if (hub.kind()==Kind.WAYPOINT) for (int dz=0;dz<2;dz++) for (int dx=0;dx<2;dx++) set(out,px+dx-1,pz+dz-1,CROSSROADS);
            else if (hub.kind()==Kind.VILLAGE) house(out,px,pz);
        }
        return out;
    }

    private static void draw(byte[] out,Route route,int minX,int minZ,int span) {
        boolean ew=route.eastWest();
        for (int t=route.start();t<=route.end();t++) {
            int c=route.center(t);
            int x=ew?t:c,z=ew?c:t;
            int px=Math.floorDiv(x-minX,span),pz=Math.floorDiv(z-minZ,span);
            switch (route.tier()) {
                case TRUNK -> {
                    set(out,px,pz,TRUNK);
                    // Thick: the next pixel across the road too.
                    if (ew) set(out,px,pz+1,TRUNK); else set(out,px+1,pz,TRUNK);
                }
                case LANE -> set(out,px,pz,LANE);
                case TRACK -> { if (Math.floorMod(Math.floorDiv(t,span),3)!=2) set(out,px,pz,TRACK); }
            }
        }
    }

    // A small house: a red roof over a brown wall.
    private static void house(byte[] out,int px,int pz) {
        set(out,px,pz-2,ROOF);
        for (int dx=-1;dx<=1;dx++) set(out,px+dx,pz-1,ROOF);
        for (int dx=-1;dx<=1;dx++) set(out,px+dx,pz,WALL);
        set(out,px-1,pz+1,WALL);
        set(out,px+1,pz+1,WALL);
    }

    private static void set(byte[] out,int px,int pz,byte colour) {
        if (px>=0 && px<128 && pz>=0 && pz<128) out[px+pz*128]=colour;
    }
}
