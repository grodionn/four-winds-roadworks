package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout.Point;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.network.Places.Hub;
import dev.fourwinds.roads.network.Places.Kind;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.rammer.ToolApi;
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
 * Sell a locked vanilla map immediately. Draw the plan on a worker, then copy the pixels on the server thread.
 * Unexplored terrain only needs generator estimates.
 */
public final class RoadMaps {
    public record Made(ItemStack stack, MapItemSavedData data) {}

    private static final ExecutorService PAINTER = Executors.newSingleThreadExecutor(task -> {
        var thread = new Thread(task, "Four Winds road maps");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        return thread;
    });
    private static final int USES = 4, XP = 5;
    // Vanilla stores the colour in the upper six bits and the shade in the low two.
    private static final byte PAPER = colour(2, 1), WATER = colour(12, 1), COAST = colour(12, 0), TRUNK = colour(26, 0),
            LANE = colour(13, 0), TRACK = colour(10, 0), CROSSROADS = colour(29, 0), ROOF = colour(28, 0),
            WALL = colour(26, 1);

    private RoadMaps() {}

    private static byte colour(int id, int shade) { return (byte) (id * 4 + shade); }

    public static void trader(Entity trader, MerchantOffers offers) {
        if (RoadConfig.ROAD_MAPS.get() && RoadConfig.ROAD_MAP_FROM_TRADER.get()) offer(trader, offers);
    }

    public static void cartographer(Entity villager, int level, MerchantOffers offers) {
        if (RoadConfig.ROAD_MAPS.get() && RoadConfig.ROAD_MAP_FROM_CARTOGRAPHER.get()
                && level == RoadConfig.ROAD_MAP_CARTOGRAPHER_LEVEL.get())
            offer(villager, offers);
    }

    private static void offer(Entity seller, MerchantOffers offers) {
        if (!(ToolApi.level(seller) instanceof ServerLevel level) || level.dimension() != Level.OVERWORLD
                || !RoadConfig.ROADS.get())
            return;
        int scale = RoadConfig.ROAD_MAP_SCALE.get();
        int x = Mth.floor(seller.getX()), z = Mth.floor(seller.getZ());
        var made = ToolApi.roadMap(level, x, z, scale, RoadGame.translated("item.fourwindsroadworks.road_map"));
        java.util.Arrays.fill(made.data().colors, PAPER);
        made.data().setDirty();
        offers.add(ToolApi.mapOffer(RoadConfig.ROAD_MAP_PRICE.get(), made.stack(), USES, XP));
        int size = 128 << scale;
        // Align to the vanilla map grid.
        // Its boundaries are offset by 64 blocks, including west and north of spawn.
        int centerX = Mth.floor((x + 64.0) / size) * size + size / 2 - 64,
                centerZ = Mth.floor((z + 64.0) / size) * size + size / 2 - 64;
        var server = level.getServer();
        var data = made.data();
        PAINTER.execute(() -> {
            if (server.isShutdown()) return;
            byte[] colours;
            try {
                colours = paint(RoadNetwork.of(level), centerX, centerZ, scale);
            } catch (RuntimeException e) {
                return; // the map stays plain parchment
            }
            if (server.isShutdown()) return;
            server.execute(() -> {
                System.arraycopy(colours, 0, data.colors, 0, colours.length);
                ToolApi.mapPainted(data);
            });
        });
    }

    static byte[] paint(RoadNetwork network, int centerX, int centerZ, int scale) {
        int span = 1 << scale, size = 128 * span, minX = centerX - size / 2, minZ = centerZ - size / 2;
        var out = new byte[128 * 128];
        var wet = new boolean[128 * 128];
        for (int pz = 0; pz < 128; pz++)
            for (int px = 0; px < 128; px++)
                wet[px + pz * 128] = network.ground.wet(minX + px * span + span / 2, minZ + pz * span + span / 2);
        // Ignore isolated wet pixels. A one-pixel-wide river still has wet neighbours along its length.
        var drawn = wet.clone();
        for (int pz = 0; pz < 128; pz++)
            for (int px = 0; px < 128; px++) {
                int i = px + pz * 128, around = 0;
                if (!wet[i]) continue;
                for (int dz = -1; dz <= 1; dz++)
                    for (int dx = -1; dx <= 1; dx++) {
                        int x = px + dx, z = pz + dz;
                        if ((dx != 0 || dz != 0) && x >= 0 && x < 128 && z >= 0 && z < 128 && wet[x + z * 128])
                            around++;
                    }
                if (around < 2) drawn[i] = false;
            }
        wet = drawn;
        for (int pz = 0; pz < 128; pz++)
            for (int px = 0; px < 128; px++) {
                int i = px + pz * 128;
                if (!wet[i]) {
                    out[i] = PAPER;
                    continue;
                }
                boolean shore = px > 0 && !wet[i - 1] || px < 127 && !wet[i + 1] || pz > 0 && !wet[i - 128]
                        || pz < 127 && !wet[i + 128];
                out[i] = shore ? COAST : Math.floorMod(px + pz, 3) == 0 ? WATER : PAPER;
            }
        // Lower ranks first, so a trunk road is drawn over the lane that joins it.
        var routes = new LinkedHashSet<Route>();
        for (int tx = Math.floorDiv(minX, RoadNetwork.TILE); tx <= Math.floorDiv(minX + size - 1,
                RoadNetwork.TILE); tx++)
            for (int tz = Math.floorDiv(minZ, RoadNetwork.TILE); tz <= Math.floorDiv(minZ + size - 1,
                    RoadNetwork.TILE); tz++)
                routes.addAll(network.routesFor(tx, tz));
        for (Route.Tier tier : new Route.Tier[]{Route.Tier.TRACK, Route.Tier.LANE, Route.Tier.TRUNK})
            for (Route route : routes)
                if (route.tier() == tier) draw(out, route, minX, minZ, span);
        int middleX = centerX, middleZ = centerZ;
        for (Hub hub : network.places.hubs(new Point(middleX, middleZ), size)) {
            int px = Math.floorDiv(hub.center().x() - minX, span), pz = Math.floorDiv(hub.center().z() - minZ, span);
            if (hub.kind() == Kind.WAYPOINT)
                for (int dz = 0; dz < 2; dz++)
                    for (int dx = 0; dx < 2; dx++)
                        set(out, px + dx - 1, pz + dz - 1, CROSSROADS);
            else if (hub.kind() == Kind.VILLAGE) house(out, px, pz);
        }
        return out;
    }

    private static void draw(byte[] out, Route route, int minX, int minZ, int span) {
        boolean ew = route.eastWest();
        for (int t = route.start(); t <= route.end(); t++) {
            int c = route.center(t);
            int x = ew ? t : c, z = ew ? c : t;
            int px = Math.floorDiv(x - minX, span), pz = Math.floorDiv(z - minZ, span);
            switch (route.tier()) {
                case TRUNK -> {
                    set(out, px, pz, TRUNK);
                    if (ew)
                        set(out, px, pz + 1, TRUNK);
                    else
                        set(out, px + 1, pz, TRUNK);
                }
                case LANE -> set(out, px, pz, LANE);
                case TRACK -> {
                    if (Math.floorMod(Math.floorDiv(t, span), 3) != 2) set(out, px, pz, TRACK);
                }
            }
        }
    }

    private static void house(byte[] out, int px, int pz) {
        set(out, px, pz - 2, ROOF);
        for (int dx = -1; dx <= 1; dx++)
            set(out, px + dx, pz - 1, ROOF);
        for (int dx = -1; dx <= 1; dx++)
            set(out, px + dx, pz, WALL);
        set(out, px - 1, pz + 1, WALL);
        set(out, px + 1, pz + 1, WALL);
    }

    private static void set(byte[] out, int px, int pz, byte colour) {
        if (px >= 0 && px < 128 && pz >= 0 && pz < 128) out[px + pz * 128] = colour;
    }
}
