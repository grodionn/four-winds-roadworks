package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.*;

/** Builds the roads of the chunk being decorated. The feature registered with the game calls {@link #place}. */
final class RoadFeature {
    /**
     * A loader's own switch for a world, asked with {@link RoadConfig#ROADS} before a chunk's roads are built: the
     * game rule {@code generateFourWindsRoads}, set by {@link RoadTools#init}. Every world builds roads when none is set.
     */
    static volatile java.util.function.Predicate<net.minecraft.server.level.ServerLevel> allowed=level->true;

    private RoadFeature() {}

    static boolean place(WorldGenLevel world) {
        if (!(world instanceof WorldGenRegion level) || level.getLevel().dimension()!=Level.OVERWORLD) return false;
        var chunk=RoadCompat.center(level);
        // Before any setting is read: from now on, this land keeps the settings it is built with.
        WorldSettings.explored(level.getLevel(),RoadGame.chunkX(chunk),RoadGame.chunkZ(chunk));
        if (!RoadConfig.ROADS.get() || !allowed.test(level.getLevel())) return false;
        // An error here would fail the whole chunk, so a road that cannot be built is left out instead.
        try { return build(level,chunk); }
        catch (RuntimeException | LinkageError e) {
            RoadLog.failed("The road in chunk "+RoadGame.chunkX(chunk)+", "+RoadGame.chunkZ(chunk),e);
            return false;
        }
    }

    private static boolean build(WorldGenRegion level,ChunkPos chunk) {
        // get() creates a persistent attachment. Most chunks have no road and need no tag.
        var target=level.getChunk(RoadGame.chunkX(chunk),RoadGame.chunkZ(chunk));
        if (RoadData.SURFACE.has(target) && RoadGame.boolOf(RoadData.SURFACE.get(target),"roadsPlaced")) return false;
        var network=RoadNetwork.of(level.getLevel());
        var routes=network.near(chunk);
        // Most of the world lies off the roads. Such a chunk costs one lookup.
        if (routes.isEmpty()) return false;
        var terrain=new RoadTerrain(level,network);
        Point middle=new Point(RoadCompat.midX(chunk),RoadCompat.midZ(chunk));
        var signs=Signpost.near(terrain,routes,middle);
        var trails=routes.stream().filter(route->pixieEnd(route,middle)!=null).toList();
        var roadside=new RoadsideFurniture(terrain,routes,signs);
        // Plan the whole chunk before grading any of it, so every tile sees the ground as it was.
        var cells=new ArrayList<RoadCell>();
        var shoulders=new ArrayList<RoadVerges.Shoulder>();
        var walls=new ArrayList<RoadVerges.Wall>();
        for (int z=chunk.getMinBlockZ();z<=chunk.getMaxBlockZ();z++) for (int x=chunk.getMinBlockX();x<=chunk.getMaxBlockX();x++) {
            var p=new Point(x,z);
            var cell=RoadCell.plan(terrain,routes,p);
            if (!trails.isEmpty() && (cell==null || cell.route().width()<=3) && villageTrail(terrain,p,trails)) continue;
            if (cell!=null) { cells.add(cell); continue; }
            BridgeWorks.cutwater(terrain,routes,p);
            var wall=RoadVerges.wall(terrain,routes,p);
            // A signpost takes the place of a retaining wall beside the road edge.
            if (wall!=null && signs.stream().noneMatch(sign->sign.p().equals(p))) walls.add(wall);
            if (!signs.isEmpty() && signs.stream().anyMatch(sign->sign.p().distanceTo(p)<=1)) continue;
            var shoulder=RoadVerges.shoulder(terrain,routes,p);
            if (shoulder!=null) shoulders.add(shoulder);
        }

        for (var shoulder:shoulders) shoulder.build(terrain);
        for (var wall:walls) wall.build(terrain);
        for (var cell:cells) {
            if (!RoadPaving.build(terrain,cell) || !signs.isEmpty() && signs.stream().anyMatch(sign->sign.p().equals(cell.p()))) continue;
            // Under a village gate the beam and its braces stay when the road is tidied before lighting.
            int room=roadside.gateway(cell.p())?3:cell.headroom();
            var floor=new BlockPos(cell.p().x(),cell.y(),cell.p().z());
            terrain.clearance.record(level,floor,room,cell.parapet());
            terrain.clearance.tread(level,floor);
        }
        holdBackLava(terrain,cells);
        for (var sign:signs) sign.clearSpace(terrain,routes);
        for (var sign:signs) if (terrain.owns(sign.p())) sign.build(terrain);
        boolean furnished=roadside.build();
        furnished|=BridgeWorks.fittings(terrain,routes);
        var stop=RoadsideStop.find(terrain,routes);
        RoadSites.plan(terrain,routes);
        terrain.canopy.finish(terrain);
        terrain.clearance.save(level,stop);
        RoadPace.record(level,terrain.clearance.treads());
        RoadData.SURFACE.get(target).putBoolean("roadsPlaced",true);
        return furnished || stop!=null || !cells.isEmpty() || !signs.isEmpty() || !shoulders.isEmpty();
    }

    /** The pixie village a route ends in, when this point lies within a chunk of its street. */
    private static Route.Terminal pixieEnd(Route route,Point p) {
        for (var end:new Route.Terminal[]{route.first(),route.last()}) {
            if (end.kind()!=Route.End.PIXIES) continue;
            if (Math.abs((p.x()>>4)-(end.target().x()>>4))<=1 && Math.abs((p.z()>>4)-(end.target().z()>>4))<=1) return end;
        }
        return null;
    }

    private static boolean villageTrail(RoadTerrain terrain,Point p,List<Route> trails) {
        for (var route:trails) {
            if (pixieEnd(route,p)==null) continue;
            int t=route.along(p);
            if (!route.contains(t)) continue;
            int offset=p.across(route.eastWest())-route.center(t);
            if (Math.abs(offset)>1+RoadVerges.WIDTH) continue;
            if (Math.abs(offset)<=1) {
                int ground=terrain.surveyed(p);
                if (!Column.wet(ground)) {
                    var pos=new BlockPos(p.x(),Column.top(ground),p.z());
                    var material=offset==0?RoadCompat.DIRT_PATH:Blocks.COARSE_DIRT;
                    terrain.clearance.trail(terrain.level,pos,terrain.materials.state(material.defaultBlockState()));
                }
            }
            return true;
        }
        return false;
    }

    // A lava pool beside the road would flow over it as soon as the chunk ticks. Lava within three blocks of the
    // finished road sets as it would under water: a source turns to obsidian, a flow to cobblestone.
    private static void holdBackLava(RoadTerrain terrain,List<RoadCell> cells) {
        var pos=new BlockPos.MutableBlockPos();
        var done=new HashSet<Long>();
        for (RoadCell cell:cells) for (int dx=-3;dx<=3;dx++) for (int dz=-3;dz<=3;dz++) for (int y=cell.y()-1;y<=cell.y()+3;y++) {
            pos.set(cell.p().x()+dx,y,cell.p().z()+dz);
            if (!done.add(pos.asLong())) continue;
            var fluid=terrain.level.getFluidState(pos);
            if (!fluid.is(FluidTags.LAVA)) continue;
            Point p=new Point(pos.getX(),pos.getZ());
            if (terrain.protectedAt(p,y,y,false)) continue;
            terrain.put(p,y,fluid.isSource()?Blocks.OBSIDIAN:Blocks.COBBLESTONE);
        }
    }
}
