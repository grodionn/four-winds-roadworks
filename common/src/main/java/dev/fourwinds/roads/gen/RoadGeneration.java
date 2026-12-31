package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadData;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.bridge.BridgeWorks;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.rammer.RoadLaying;
import dev.fourwinds.roads.roadside.RoadsideFurniture;
import dev.fourwinds.roads.roadside.RockFaces;
import dev.fourwinds.roads.structure.Riverside;
import dev.fourwinds.roads.structure.RoadSites;
import dev.fourwinds.roads.structure.RoadsideStop;
import dev.fourwinds.roads.structure.SiteDump;
import dev.fourwinds.roads.structure.Waysides;
import dev.fourwinds.roads.structure.WildScenes;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.travel.RoadPace;
import dev.fourwinds.roads.travel.Signpost;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * Entry point for automatic roads in the Overworld. The network chooses the routes.
 * Each chunk with a route gets its own work lists, discarded as soon as the chunk is built.
 * For roads laid by a player, start at {@link RoadLaying}.
 */
public final class RoadGeneration {
    /** Installed by the loader when it registers the generateFourWindsRoads game rule. */
    private static volatile Predicate<ServerLevel> rule = level -> true;

    public static void setRule(Predicate<ServerLevel> check) { rule = check; }

    public static boolean allowed(ServerLevel level) { return rule.test(level); }

    public static boolean place(WorldGenLevel world) {
        if (!(world instanceof WorldGenRegion level) || level.getLevel().dimension() != Level.OVERWORLD) return false;
        var chunk = RoadCompat.center(level);
        // Freeze the settings for this land even when roads are currently switched off.
        WorldSettings.explored(level.getLevel(), RoadGame.chunkX(chunk), RoadGame.chunkZ(chunk));
        if (!RoadConfig.ROADS.get() || !allowed(level.getLevel())) return false;

        try {
            return buildChunk(level, chunk);
        } catch (RuntimeException | LinkageError e) {
            // A failed road must not prevent Minecraft from generating the rest of the chunk.
            RoadLog.failed("The road in chunk " + RoadGame.chunkX(chunk) + ", " + RoadGame.chunkZ(chunk), e);
            return false;
        }
    }

    private static boolean buildChunk(WorldGenRegion level, ChunkPos chunk) {
        var target = level.getChunk(RoadGame.chunkX(chunk), RoadGame.chunkZ(chunk));
        // Checking has() first avoids attaching empty save data to every chunk in the world.
        if (RoadData.SURFACE.has(target) && RoadGame.boolOf(RoadData.SURFACE.get(target), "roadsPlaced")) return false;

        var network = RoadNetwork.of(level.getLevel());
        var routes = network.near(chunk);
        if (routes.isEmpty()) {
            return Waysides.beyond(level, network) || WildScenes.place(level, network);
        }

        var work = new RoadGeneration(new RoadTerrain(level, network), chunk, routes);
        work.planRoadbed();
        work.pave();
        boolean built = work.finishChunk();
        RoadData.SURFACE.get(target).putBoolean("roadsPlaced", true);
        return built;
    }

    private final RoadTerrain terrain;
    private final ChunkPos chunk;
    private final List<Route> routes;
    private final List<Signpost> signs;
    private final List<Route> trails;
    private final List<Waysides.Plot> waysides;
    private final RoadsideFurniture roadside;

    private final List<RoadCell> cells = new ArrayList<>();
    private final List<RoadVerges.Shoulder> shoulders = new ArrayList<>();
    private final List<RoadVerges.Wall> walls = new ArrayList<>();

    private RoadGeneration(RoadTerrain terrain, ChunkPos chunk, List<Route> routes) {
        this.terrain = terrain;
        this.chunk = chunk;
        this.routes = routes;
        var middle = new Point(RoadCompat.midX(chunk), RoadCompat.midZ(chunk));
        signs = Signpost.near(terrain, routes, middle);
        trails = routes.stream().filter(route -> nearPixieVillage(route, middle)).toList();
        waysides = Waysides.plan(terrain);
        roadside = new RoadsideFurniture(terrain, routes, signs, waysides);
    }

    /** Decide every shoulder, wall and floor before grading the ground under any of them. */
    private void planRoadbed() {
        var lanes = new RoadCell.Lanes(terrain, routes);
        for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
                var point = new Point(x, z);
                var cell = RoadCell.plan(terrain, lanes, point);
                if (!trails.isEmpty() && (cell == null || cell.route().width() <= 3) && villageTrail(point)) continue;
                if (cell != null)
                    cells.add(cell);
                else
                    planVerge(point);
            }
        }
    }

    private void planVerge(Point point) {
        var profile = terrain.network.profile;
        if (profile.bridges)
            BridgeWorks.cutwater(terrain, routes, point);
        else if (profile.buoys) BridgeWorks.buoy(terrain, routes, point);

        // A sign takes the wall's place and needs one clear block on the shoulder.
        var wall = RoadVerges.wall(terrain, routes, point);
        if (wall != null && !hasSign(point)) walls.add(wall);
        for (var sign : signs) {
            if (sign.p().gridStepsTo(point) <= 1) return;
        }
        var shoulder = RoadVerges.shoulder(terrain, routes, point);
        if (shoulder != null) shoulders.add(shoulder);
    }

    private boolean hasSign(Point point) {
        for (var sign : signs) {
            if (sign.p().equals(point)) return true;
        }
        return false;
    }

    private void pave() {
        for (var shoulder : shoulders)
            shoulder.build(terrain);
        for (var wall : walls)
            wall.build(terrain);
        for (var cell : cells) {
            if (!RoadPaving.build(terrain, cell)) continue;
            if (hasSign(cell.point())) continue;

            // Leave the gateway beam and braces intact during the later tree clearance pass.
            int room = roadside.gateway(cell.point()) ? 3 : cell.headroom();
            var floor = new BlockPos(cell.point().x(), cell.y(), cell.point().z());
            terrain.clearance.record(terrain.level, floor, room, cell.parapet());
            terrain.clearance.tread(terrain.level, floor);
        }
        if (SiteDump.wanted()) reportLandmarks();
        holdBackLava();
    }

    private boolean finishChunk() {
        RockFaces.dress(terrain, routes);
        for (var sign : signs)
            sign.clearSpace(terrain, routes);
        for (var sign : signs) {
            if (terrain.owns(sign.p())) sign.build(terrain);
        }

        Waysides.build(terrain, routes, waysides);
        boolean furnished = roadside.build();
        Riverside.dress(terrain, routes);
        if (terrain.network.profile.bridges) furnished |= BridgeWorks.fittings(terrain, routes);

        var stop = RoadsideStop.find(terrain, routes);
        RoadSites.plan(terrain, routes);
        RoadMix.fringe(terrain, routes, chunk.getMinBlockX(), chunk.getMinBlockZ());
        terrain.canopy.finish(terrain);
        terrain.clearance.save(terrain.level, stop);
        RoadPace.record(terrain.level, terrain.clearance.treads());
        return furnished || !waysides.isEmpty() || stop != null || !cells.isEmpty() || !signs.isEmpty()
                || !shoulders.isEmpty();
    }

    private void reportLandmarks() {
        var steps = cells.stream().filter(cell -> cell.rise() != 0 && !cell.raised()).toList();
        if (steps.size() >= 14) {
            var middle = steps.get(steps.size() / 2);
            SiteDump.note("climb " + SiteDump.xz(middle.point()) + " y=" + middle.y() + " "
                    + (steps.get(0).route().eastWest() ? "x" : "z") + " rise=" + middle.rise() + " tiles="
                    + steps.size());
        }
        for (var cell : cells) {
            if (cell.arcade() && terrain.ravine(cell.route(), cell.row()) != null) {
                SiteDump.note(
                        "ravine " + SiteDump.xz(cell.point()) + " y=" + cell.y() + " width=" + cell.route().width());
                break;
            }
        }
    }

    private static boolean nearPixieVillage(Route route, Point point) {
        return nearPixieStreet(route.first(), point) || nearPixieStreet(route.last(), point);
    }

    private static boolean nearPixieStreet(Route.Terminal end, Point point) {
        if (end.kind() != Route.End.PIXIES) return false;
        int chunksX = (point.x() >> 4) - (end.target().x() >> 4);
        int chunksZ = (point.z() >> 4) - (end.target().z() >> 4);
        return Math.abs(chunksX) <= 1 && Math.abs(chunksZ) <= 1;
    }

    /** Reserve the edge of a pixie street even where the three-block path itself stays unpaved. */
    private boolean villageTrail(Point point) {
        for (var route : trails) {
            if (!nearPixieVillage(route, point)) continue;
            int along = route.along(point);
            if (!route.contains(along)) continue;
            int offset = point.across(route.eastWest()) - route.center(along);
            if (Math.abs(offset) > 1 + RoadVerges.WIDTH) continue;
            if (Math.abs(offset) <= 1) {
                int ground = terrain.surveyed(point);
                if (!Column.wet(ground)) {
                    var pos = new BlockPos(point.x(), Column.top(ground), point.z());
                    var material = offset == 0 ? RoadCompat.DIRT_PATH : Blocks.COARSE_DIRT;
                    terrain.clearance.trail(terrain.level, pos, terrain.materials.state(material.defaultBlockState()));
                }
            }
            return true;
        }
        return false;
    }

    // Lava beside the road would flow across it on the first tick. Treat it as if it met water.
    private void holdBackLava() {
        var pos = new BlockPos.MutableBlockPos();
        var visited = new HashSet<Long>();
        for (var cell : cells) {
            for (int dx = -3; dx <= 3; dx++) {
                for (int dz = -3; dz <= 3; dz++) {
                    int x = cell.point().x() + dx;
                    int z = cell.point().z() + dz;
                    for (int y = cell.y() - 1; y <= cell.y() + 3; y++) {
                        pos.set(x, y, z);
                        if (!visited.add(pos.asLong())) continue;
                        var fluid = terrain.level.getFluidState(pos);
                        if (!fluid.is(FluidTags.LAVA)) continue;
                        var point = new Point(x, z);
                        if (terrain.protectedAt(point, y, y, false)) continue;
                        terrain.put(point, y, fluid.isSource() ? Blocks.OBSIDIAN : Blocks.COBBLESTONE);
                    }
                }
            }
        }
    }
}
