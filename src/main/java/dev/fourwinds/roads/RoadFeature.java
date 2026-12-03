package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import static dev.fourwinds.roads.RoadLayout.*;

/** Builds the roads of the chunk being decorated. The feature registered with the game calls {@link #place}. */
final class RoadFeature {
    private record Cell(Point p, Path path, int t, int offset, int width, boolean edgeTile, int y, int rise,
                        RoadTerrain.RoadColumn ground, boolean bridge, boolean junction, boolean arcade, boolean streetVerge, BridgeSurvey.Span span,
                        TunnelWorks.Row bore) {
        boolean parapet() {
            return (bridge || arcade) && edgeTile && !junction && bore==null && (width>=4 || offset<0);
        }
        int headroom() {
            if (bore!=null) return bore.headroom(depth(width,offset));
            if (!bridge && !arcade && ground.water() && ground.y()>y) return RoadTerrain.TUNNEL_HEIGHT;
            return 0;
        }
    }
    private record Marker(Point p, int y, Route route, boolean toLast) {}
    private record Shoulder(Point p, RoadTerrain.RoadColumn ground, int y) {}
    private record RoadsideWall(Point p,int bottom,int top,boolean retaining) {}
    private static final int VERGE_WIDTH = 6, EMBANKMENT = 8;

    private RoadFeature() {}

    static boolean place(net.minecraft.world.level.WorldGenLevel world) {
        if (!(world instanceof WorldGenRegion level) || level.getLevel().dimension() != Level.OVERWORLD) return false;
        var chunk = level.getCenter();
        // An error here would fail the whole chunk, so a road that cannot be built is left out instead.
        try { return build(level,chunk); }
        catch (RuntimeException | LinkageError e) {
            RoadLog.failed("The road in chunk "+RoadGame.chunkX(chunk)+", "+RoadGame.chunkZ(chunk),e);
            return false;
        }
    }

    private static boolean build(WorldGenRegion level,net.minecraft.world.level.ChunkPos chunk) {
        var owner=level.getChunk(RoadGame.chunkX(chunk),RoadGame.chunkZ(chunk));
        var survey=RoadData.SURFACE.get(owner);
        if (RoadGame.boolOf(survey,"roadsPlaced")) return false;
        long seed = level.getSeed();
        Point middle = new Point(chunk.getMiddleBlockX(), chunk.getMiddleBlockZ());
        var network=RoadNetwork.of(level.getLevel());
        var routes=network.near(chunk);
        // Most of the world lies off the roads. Such a chunk costs one lookup.
        if (routes.isEmpty()) return false;
        var paths = new ArrayList<Path>(routes);
        var terrain = new RoadTerrain(level,network);
        terrain.tunnels.routes(paths);
        var cells = new ArrayList<Cell>();
        var markers = new ArrayList<Marker>();
        var shoulders = new ArrayList<Shoulder>();
        var walls = new ArrayList<RoadsideWall>();
        var jambs=new ArrayList<TunnelWorks.Flank>();
        for (Route route:routes) for (boolean first:new boolean[]{true,false}) {
            var end=first?route.first():route.last();
            if (end.kind()==Route.End.LANDMARK || end.kind()==Route.End.PIXIES || end.kind()==Route.End.JUNCTION) continue;
            if (route.point(first?route.start():route.end(),0).distanceTo(middle)>48) continue;
            var sign=signSite(terrain,route,first,paths);
            if (sign!=null) markers.add(sign);
        }
        var ownedSigns=markers.stream().filter(m->(m.p.x()>>4)==RoadGame.chunkX(chunk) && (m.p.z()>>4)==RoadGame.chunkZ(chunk)).toList();
        var villageTrails=routes.stream().filter(r->pixieEnd(r,middle)!=null).toList();
        var clearance=terrain.clearance;
        var roadside=new RoadsideFurniture(terrain,paths);
        for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
            for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
                if (CoastalPier.reserved(owner,x,z)) continue;
                var p = new Point(x, z);
                Cell cell = plan(terrain, paths, p);
                if (!villageTrails.isEmpty() && (cell==null || cell.path.width()<=3) && villageTrail(terrain,p,villageTrails,clearance)) continue;
                boolean flanked=false;
                if (cell != null) cells.add(cell);
                else {
                    cutwater(terrain,paths,p);
                    var flank=terrain.tunnels.flank(paths,p);
                    if (flank!=null) { jambs.add(flank); flanked=true; }
                    else {
                        var wall=roadsideWall(terrain,paths,p);
                        if (wall!=null) walls.add(wall);
                    }
                }
                if (cell==null && !flanked && markers.stream().noneMatch(m->m.p.distanceTo(p)<=1)) {
                    Shoulder shoulder = shoulder(terrain, paths, p);
                    if (shoulder != null) shoulders.add(shoulder);
                }
            }
        }

        for (Shoulder s : shoulders) terrain.blendShoulder(s.p, s.ground, s.y);
        for (RoadsideWall wall : walls) {
            if (wall.retaining) terrain.faceBank(wall.p,wall.bottom,wall.top);
            else terrain.sealSide(wall.p,wall.bottom,wall.top);
        }
        for (var flank:jambs) terrain.tunnels.build(flank,clearance);
        for (Cell cell : cells) {
            if (build(terrain,cell,seed)
                    && markers.stream().noneMatch(m -> m.p.equals(cell.p))) {
                // Under a village gate the beam and its braces stay when the road is tidied before lighting.
                int room=roadside.gateway(cell.p)?3:cell.headroom();
                clearance.record(level,new BlockPos(cell.p.x(),cell.y,cell.p.z()),room,cell.parapet());
            }
        }
        holdBackLava(terrain,cells);
        for (Marker marker:markers) for (int x=marker.p.x()-1;x<=marker.p.x()+1;x++) for (int z=marker.p.z()-1;z<=marker.p.z()+1;z++) {
            if ((x>>4)!=RoadGame.chunkX(chunk) || (z>>4)!=RoadGame.chunkZ(chunk)) continue;
            Point p=new Point(x,z);
            clearance.signSpace(level,new BlockPos(x,marker.y+2,z));
            if (p.equals(marker.p) || paths.stream().anyMatch(path->inside(terrain,path,p))) continue;
            var ground=terrain.column(p);
            if (ground.valid() && Math.abs(ground.y()-marker.y)<=1 && !terrain.protectedAt(p,ground.y(),ground.y()+4,true)
                    && terrain.clear(p,ground.y(),ground.y(),3))
                clearance.record(level,new BlockPos(x,ground.y(),z),3,false);
        }
        for (Marker marker:ownedSigns) {
            var g=terrain.column(marker.p);
            if (g.valid() && !g.water() && !g.sea() && Math.abs(g.y()-marker.y)<=1 && !CoastalPier.reserved(owner,marker.p.x(),marker.p.z())
                    && !terrain.protectedAt(marker.p,marker.y-1,marker.y+4,true)) mark(terrain,marker);
        }
        boolean furnished=roadside.build();
        var stop=RoadsideStop.find(terrain,paths);
        clearance.save(level,stop);
        survey.putBoolean("roadsPlaced",true);
        return furnished || stop!=null || !cells.isEmpty() || !markers.isEmpty() || !shoulders.isEmpty();
    }

    /** The pixie village a route ends in, when this point lies within a chunk of its street. */
    static Route.Terminal pixieEnd(Route route,Point p) {
        for (var end:new Route.Terminal[]{route.first(),route.last()}) {
            if (end.kind()!=Route.End.PIXIES) continue;
            if (Math.abs((p.x()>>4)-(end.target().x()>>4))<=1 && Math.abs((p.z()>>4)-(end.target().z()>>4))<=1) return end;
        }
        return null;
    }

    /** True for the last stretch of a route that runs into a village street, where it may join the street. */
    static boolean entering(Path path,int t) {
        if (!(path instanceof Route route)) return false;
        return route.first().opensIntoStreet() && Math.abs(t-route.start())<=16
                || route.last().opensIntoStreet() && Math.abs(t-route.end())<=16;
    }

    private static boolean villageTrail(RoadTerrain terrain,Point p,List<Route> trails,RoadClearance clearance) {
        for (var route:trails) {
            if (pixieEnd(route,p)==null) continue;
            int t=p.along(route.eastWest());
            if (!route.contains(t)) continue;
            int offset=p.across(route.eastWest())-route.center(t);
            if (Math.abs(offset)>1+VERGE_WIDTH) continue;
            if (Math.abs(offset)<=1) {
                int ground=ShoreTerrain.surface(terrain.level,p);
                if ((ground&1)==0) {
                    var pos=new BlockPos(p.x(),ground>>1,p.z());
                    var material=offset==0?Blocks.DIRT_PATH:Blocks.COARSE_DIRT;
                    clearance.trail(terrain.level,pos,terrain.materials.state(material.defaultBlockState()));
                }
            }
            return true;
        }
        return false;
    }

    private static Shoulder shoulder(RoadTerrain terrain, List<Path> paths, Point p) {
        Path nearest = null;
        int distance = VERGE_WIDTH + 1, edgeOffset = 0;
        for (Path path : paths) {
            int t = p.along(path.eastWest());
            if (!path.contains(t)) continue;
            if (Math.abs(p.across(path.eastWest())-path.center(t))>BridgeAlignment.MAX_SHIFT+2+VERGE_WIDTH) continue;
            int offset = p.across(path.eastWest()) - terrain.survey(path).center(t);
            int d = -terrain.finish.depth(path,t,offset);
            if (d <= 0) return null;
            if (d < distance) {
                distance = d;
                nearest = path;
                edgeOffset = terrain.finish.edge(path,t,Integer.signum(offset));
            }
        }
        if (nearest == null) return null;
        int t = p.along(nearest.eastWest());
        Point edge = terrain.survey(nearest).point(t, edgeOffset);
        var ground = terrain.column(p);
        var roadEdge = terrain.column(edge);
        var spine=terrain.column(terrain.survey(nearest).point(t,0));
        if (!ground.valid() || !roadEdge.valid() || ground.water() || roadEdge.water() || ground.sea() || roadEdge.sea()
                || spine.water() || spine.sea() || !ground.state().is(RoadTerrain.GROUND)) return null;
        int deck = surface(terrain, nearest, edge);
        int surveyed=ShoreTerrain.surface(terrain.level,edge);
        if (surveyed==Integer.MIN_VALUE || (surveyed&1)!=0) return null;
        int edgeCut=(surveyed>>1)-deck;
        if (edgeCut < -EMBANKMENT || edgeCut>9 || terrain.survey(nearest).built(t)!=null
                || terrain.survey(nearest).viaduct(t)!=null
                || terrain.tunnels.at(nearest,t)!=null) return null;
        boolean soil=RoadTerrain.softVerge(ground.state()) || ground.state().is(BlockTags.SAND)
                || ground.state().is(Blocks.GRAVEL) || RoadMaterials.quarry(ground.state())!=null && !RoadTerrain.rockSurface(ground.state());
        int y=RoadLayout.bankHeight(distance,ground.y(),deck,soil);
        int fill=deck-ground.y();
        // Across a hollow the road runs on an earth bank. Its sides fall one in one, and a little steeper
        // where it is high, so the toe always meets the meadow within the verge.
        if (soil && fill>4 && fill<=EMBANKMENT)
            y=Math.max(ground.y(),deck-Math.max(distance,(distance*fill+VERGE_WIDTH-1)/VERGE_WIDTH));
        if (nearest.width()<5) {
            // On a gentle cross-slope a lane leaves its verge alone. In a real cutting it gets the same
            // batter as a main road, so the bank does not stand as a wall beside the track.
            if (y>ground.y() && distance>3 && fill<=3) return null;
            if (y<ground.y() && edgeCut<2) y=distance<=2?Math.max(y,ground.y()-1):ground.y();
        }
        if (y == ground.y() || terrain.protectedAt(p, Math.min(y,ground.y()) - 1, Math.max(y,ground.y()) + 2, false)) return null;
        return new Shoulder(p, ground, y);
    }

    private static Cell plan(RoadTerrain terrain, List<Path> paths, Point p) {
        Path selected = null;
        BridgeSurvey.Span span=null;
        int bestDepth = Integer.MIN_VALUE, hits = 0, selectedOffset = 0;
        boolean arcade=false;
        int bestStructure=-1;
        for (Path path : paths) {
            int t = p.along(path.eastWest());
            if (!path.contains(t)) continue;
            int across=p.across(path.eastWest());
            if (Math.abs(across-path.center(t))>BridgeAlignment.MAX_SHIFT+4) continue;
            var survey=terrain.survey(path);
            var crossing=survey.built(t);
            if (crossing!=null || survey.surveyedWet(t)) {
                // Test the wet row itself, including when this tile is its landward abutment.
                int river=survey.span(t)!=null || survey.surveyedWet(t)?t:survey.span(t-1)!=null?t-1:t+1;
                if (!survey.reachesLand(river)) {
                    if (survey.span(t)!=null || survey.surveyedWet(t) || terrain.column(p).water()) continue;
                    crossing=null;
                }
            }
            int off = across-survey.center(t);
            if (Math.abs(off) > 4) continue;
            boolean elevated=crossing==null && survey.viaduct(t)!=null;
            int remaining = crossing!=null || elevated?survey.deckDepth(t,off):terrain.finish.depth(path,t,off);
            if (remaining<0 && path.width()<5 && survey.landingTrack(t,off)) remaining=0;
            if (remaining < 0) continue;
            hits++;
            // A side lane can open the parapet, but the main deck continues through the turning.
            int structure=crossing!=null?(crossing.timber()?2:3):elevated?1:0;
            if (structure>bestStructure || structure==bestStructure && remaining>bestDepth) {
                bestStructure=structure; bestDepth=remaining; selected=path; selectedOffset=off; span=crossing; arcade=elevated;
            }
        }
        if (selected == null) return null;
        int t = p.along(selected.eastWest());
        var ground = terrain.column(p);
        // A viaduct on a dry coastal ledge still needs its seaward wheel track and parapet.
        // The surveyed centre below must remain on land.
        if (!ground.valid() || span==null && !arcade && ground.sea()) return null;
        Point center=terrain.survey(selected).point(t,0);
        var spine = terrain.column(center);
        if (span==null && spine.sea() || CoastalPier.reserved(terrain.level.getChunk(center.x()>>4,center.z()>>4),center.x(),center.z())) return null;
        int y = surface(terrain,selected,p);
        boolean bridge=span!=null;
        if (y < RoadGame.minY(terrain.level) + 1 || y + 6 >= RoadGame.maxY(terrain.level)) return null;
        boolean riverbed=bridge && (selected.width()!=5 || terrain.survey(selected).span(t)!=null);
        var bore=riverbed || arcade ? null : terrain.tunnels.at(selected,t);
        if (bore!=null && !bore.covered()) bore=null;
        boolean tunnel=bore!=null || ground.water() && ground.y()>y;
        int bottom=tunnel?y-1:Math.min(y-2,ground.y()),top=bore!=null?y+10:tunnel?y+RoadTerrain.TUNNEL_HEIGHT+1:Math.max(y+6,ground.y());
        // Taiga street templates include unbuilt grass banks on both sides of the actual village path.
        boolean naturalBank=ground.state().is(Blocks.GRASS_BLOCK) || ground.state().is(Blocks.PODZOL);
        boolean streetVerge=(bridge || arcade) && terrain.openStreetVerge(p,ground,y);
        if ((ground.state().is(Blocks.DIRT_PATH) && !tunnel || terrain.protectedAt(p,bottom,top,entering(selected,t),
                naturalBank || streetVerge || tunnel && ground.y()>=top+1))
                && !terrain.crossesAboveStreet(p,bottom,y)) return null;
        int rise = 0;
        if (hits == 1) {
            int dx=selected.eastWest()?1:0, dz=selected.eastWest()?0:1;
            int next = surface(terrain,selected,new Point(p.x()+dx,p.z()+dz));
            int prev = surface(terrain,selected,new Point(p.x()-dx,p.z()-dz));
            // Place a stair in the higher floor tile, with its low half facing the approach.
            if (prev < y && next >= y) rise = 1;
            else if (next < y && prev >= y) rise = -1;
            // Let the outer wheel track and grass meet the downhill verge at its own level. Paving stays level.
            if (bore==null && !bridge && !arcade && prev==y && next==y && selected.width()>=4 && bestDepth==0
                    && terrain.finish.quality(selected,t)<PAVED*FADE
                    && ground.y()==y-1 && !ground.water() && RoadTerrain.softVerge(ground.state())) y--;
        }
        int width=bridge && !span.timber() ? 5 : bridge || arcade ? selected.width() : terrain.finish.width(selected,t);
        return new Cell(p, selected, t, selectedOffset, width,bestDepth==0,
                y, rise, ground, bridge, hits > 1,arcade,streetVerge,span,bore);
    }

    private static boolean inside(RoadTerrain terrain,Path path,Point p) {
        int t=p.along(path.eastWest());
        return path.contains(t) && terrain.finish.depth(path,t,p.across(path.eastWest())-terrain.survey(path).center(t))>=0;
    }

    // A signpost stands a few blocks along the road from where it leaves a crossroads or a village, on a
    // flat patch beside the verge, and points back along the road to wherever it leads.
    // A lava pool beside the road would flow over it as soon as the chunk ticks. Lava within three blocks of the
    // finished road sets as it would under water: a source turns to obsidian, a flow to cobblestone.
    private static void holdBackLava(RoadTerrain terrain,List<Cell> cells) {
        var pos=new BlockPos.MutableBlockPos();
        var done=new java.util.HashSet<Long>();
        for (Cell cell:cells) for (int dx=-3;dx<=3;dx++) for (int dz=-3;dz<=3;dz++) for (int y=cell.y-1;y<=cell.y+3;y++) {
            pos.set(cell.p.x()+dx,y,cell.p.z()+dz);
            if (!done.add(pos.asLong())) continue;
            var fluid=terrain.level.getFluidState(pos);
            if (!fluid.is(net.minecraft.tags.FluidTags.LAVA)) continue;
            Point p=new Point(pos.getX(),pos.getZ());
            if (terrain.protectedAt(p,y,y,false)) continue;
            terrain.put(p,y,fluid.isSource()?Blocks.OBSIDIAN:Blocks.COBBLESTONE);
        }
    }

    private static Marker signSite(RoadTerrain terrain,Route route,boolean first,List<Path> paths) {
        var lane=terrain.survey(route);
        int origin=first?route.start():route.end(),inward=first?1:-1;
        Marker plinth=null;
        for (int reach:new int[]{9,11,13,16,20}) {
            int t=origin+reach*inward;
            if (!route.contains(t) || lane.built(t)!=null || lane.viaduct(t)!=null) continue;
            int grade=lane.grade(t);
            for (int side:new int[]{-1,1}) {
                Point p=lane.point(t,terrain.finish.edge(route,t,side)+side);
                boolean clear=true;
                for (Path other:paths) {
                    int ot=p.along(other.eastWest());
                    if (other.contains(ot) && terrain.finish.depth(other,ot,p.across(other.eastWest())-terrain.survey(other).center(ot))>=-1) { clear=false; break; }
                }
                if (!clear) continue;
                int low=Integer.MAX_VALUE,high=Integer.MIN_VALUE;
                for (int dx=-1;dx<=1;dx++) for (int dz=-1;dz<=1;dz++) {
                    int observed=ShoreTerrain.surface(terrain.level,new Point(p.x()+dx,p.z()+dz));
                    if ((observed&1)!=0) { low=Integer.MIN_VALUE;continue; }
                    low=Math.min(low,observed>>1);high=Math.max(high,observed>>1);
                }
                int base=ShoreTerrain.surface(terrain.level,p)>>1;
                if (low>=grade-1 && high<=grade+1 && high-low<=1) return new Marker(p,base,route,first);
                // A flat, dry shelf below the road can carry one extra course under the post.
                if (plinth==null && low==grade-2 && high<=grade-1 && base==low) plinth=new Marker(p,base+1,route,first);
            }
        }
        return plinth;
    }

    private static RoadsideWall roadsideWall(RoadTerrain terrain,List<Path> paths,Point p) {
        int low=Integer.MAX_VALUE, high=Integer.MIN_VALUE;
        RoadsideWall bank=null;
        for (Path path : paths) {
            int t=p.along(path.eastWest());
            if (Math.abs(p.across(path.eastWest())-path.center(t))>BridgeAlignment.MAX_SHIFT+4) continue;
            int distance=terrain.finish.depth(path,t,p.across(path.eastWest())-terrain.survey(path).center(t));
            if (distance>=0 && path.contains(t)) return null;
            if (distance < -1) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                Point neighbor=new Point(p.x()+side.getStepX(),p.z()+side.getStepZ());
                if (!inside(terrain,path,neighbor)) continue;
                var ground=terrain.column(neighbor);
                if (!ground.valid() || ground.sea()) continue;
                int y=surface(terrain,path,neighbor);
                if (ground.needsTunnel(y)) {
                    low=Math.min(low,y);
                    high=Math.max(high,y+RoadTerrain.TUNNEL_HEIGHT+1);
                } else if (path.width()==5) {
                    var outer=terrain.column(p);
                    if (outer.valid() && !outer.water() && outer.y()>=y+2 && outer.y()<=y+6)
                        bank=new RoadsideWall(p,y+1,Math.min(y+3,outer.y()-1),true);
                }
            }
        }
        return high<low ? bank : new RoadsideWall(p,low,high,false);
    }

    static int surface(RoadTerrain terrain,Path path,Point p) {
        return terrain.survey(path).grade(p.along(path.eastWest()));
    }

    private static boolean build(RoadTerrain terrain, Cell c, long seed) {
        int clearance=c.headroom();
        boolean track=c.path.width()<5 && !c.bridge && !c.arcade && clearance==0 && !c.ground.water();
        int level=c.bridge || c.arcade?DRESSED_STONE:terrain.finish.level(c.path,c.t,c.offset);
        boolean worn=track && level<=TRODDEN;
        Tread tread=worn?track(seed,c.path,c.t,c.offset,c.edgeTile()?0:1):null;
        // Keep the plants, roots and original cross-slope on an unworn verge. A shoulder on the
        // downhill side of a rock shelf does not need a column of imported stone under it.
        boolean bank=c.y-c.ground.y()>3 && c.y-c.ground.y()<=EMBANKMENT && RoadTerrain.softVerge(c.ground.state());
        if (!c.junction && !c.bridge && !c.arcade && clearance==0 && !c.ground.water() && c.edgeTile()
                && (c.y-c.ground.y()>3 && !bank || tread==Tread.TURF && c.ground.y()<=c.y+1)) {
            int fill=c.y-c.ground.y();
            if (fill>=2 && fill<=4 && RoadTerrain.softVerge(c.ground.state()))
                terrain.blendShoulder(c.p,c.ground,c.y-1);
            return false;
        }
        if (!terrain.clear(c.p,c.y,c.ground.y(),clearance)) return false;
        if (clearance>0) {
            if (!c.bridge && !c.arcade) terrain.tunnels.bed(c.p,c.y,c.t);
            if (c.bore!=null) terrain.tunnels.roof(c.p,c.path,c.bore,c.offset);
            else terrain.sealRoof(c.p,c.y+clearance+1);
        }
        if (c.bridge || c.arcade) { crossing(terrain,c); return true; }
        var floor=new BlockPos(c.p.x(),c.y,c.p.z());
        if (clearance==0 && !c.ground.water() && c.y<=c.ground.y()) {
            var nativeFloor=terrain.level.getBlockState(floor);
            var underneath=terrain.level.getBlockState(floor.below());
            // The last course of a natural cave roof carries the road. Leave the limestone or
            // turf lip in place where cutting it would leave an earthen tread hanging in air.
            if ((underneath.isAir() || !underneath.getFluidState().isEmpty()) && RoadTerrain.naturalGround(nativeFloor)
                    && nativeFloor.isFaceSturdy(terrain.level,floor,Direction.UP)) return true;
        }
        Block footing = c.ground.state().is(BlockTags.SAND) ? Blocks.SANDSTONE : Blocks.COBBLESTONE;
        if (c.y>=c.ground.y()+5 && terrain.crossesAboveStreet(c.p,c.ground.y(),c.y)) {
            // The village street passes under the embankment. Keep its right of way open.
            terrain.put(c.p,c.y-1,Blocks.STONE_BRICKS);
        } else terrain.foundation(c.p,c.ground,c.y,footing,track || bank);
        int route=c.path.route();
        long salt=seed ^ (route*0x9e3779b97f4a7c15L) ^ (c.path.eastWest()?4637L:7607L);
        int patch=field(salt,c.t,c.offset,13,4);
        double drift=(field(salt+51,c.t,0,21,4)-50)/110.0;
        double mid=c.width==4?-.5:0;
        int leftRut=(int)Math.round(mid+drift-1);
        boolean wheel=rutted(seed,c.path,c.t) && straight(c.path,c.t) && (c.offset==leftRut || c.offset==leftRut+2);
        int age=wear(seed,c.path,c.t);
        boolean stoneBed=c.ground.y()>=c.y+2 || RoadTerrain.rockSurface(c.ground.state());
        boolean bareRock=RoadTerrain.rockSurface(c.ground.state());
        // Beside a stone deck the setts continue in the deck's own stone, even across a sandy bank.
        boolean sandy=c.ground.state().is(BlockTags.SAND) && !(level>=PAVED && terrain.finish.palette(c.path,c.t)!=null);
        boolean grassy=RoadTerrain.softVerge(c.ground.state());
        Block paving;
        int grade=level;
        String soil=terrain.materials.localSoil(c.ground.state());
        if (c.rise!=0) {
            int f=c.path.eastWest()?c.rise:0,g=c.path.eastWest()?0:c.rise;
            int uphill=surface(terrain,c.path,new Point(c.p.x()+f,c.p.z()+g));
            // A lone change of level gets a half-height landing. Only sustained climbs need stair treads.
            // A flight takes one material across the road: earth on a lane, setts and then dressed stone toward a deck.
            grade=terrain.finish.level(c.path,c.t,0);
            boolean landing=uphill==c.y;
            if (sandy) paving=landing?Blocks.SANDSTONE_SLAB:Blocks.SANDSTONE_STAIRS;
            else if (grade>=DRESSED_STONE) paving=landing?Blocks.STONE_BRICK_SLAB:Blocks.STONE_BRICK_STAIRS;
            else if (grade>=GRAVELLED || !track || bareRock) {
                // A step of laid stones, some of them mossy, so the row across the road does not read as a kerb.
                boolean mossy=blotch(salt+229,c.t,c.offset)>70;
                paving=landing?(mossy?Blocks.MOSSY_COBBLESTONE_SLAB:Blocks.COBBLESTONE_SLAB)
                        :(mossy?Blocks.MOSSY_COBBLESTONE_STAIRS:Blocks.COBBLESTONE_STAIRS);
            }
            else paving=landing?RoadGame.EARTH_SLAB:RoadGame.EARTH_STAIRS;
        } else if (worn) {
            if (c.junction && tread==Tread.TURF) tread=Tread.EARTH;
            if (tread==Tread.TURF && RoadTerrain.turf(c.ground.state())) {
                // The grass crown between the ruts is the meadow's own turf, carried through a cutting or over a fill.
                if (RoadApi.replaceable(terrain.level.getBlockState(floor.below()))) terrain.put(c.p,c.y-1,footing);
                if (c.ground.y()!=c.y || terrain.level.getBlockState(floor)!=c.ground.state())
                    terrain.level.setBlock(floor,c.ground.state(),2);
                return true;
            }
            if (sandy) paving=c.ground.state().is(Blocks.RED_SAND)?Blocks.RED_SAND:Blocks.SAND;
            else if (bareRock) paving=tread==Tread.GRAVEL?Blocks.GRAVEL:Blocks.COBBLESTONE;
            else paving=tread==Tread.GRAVEL?Blocks.GRAVEL:tread==Tread.PATH?Blocks.DIRT_PATH:Blocks.COARSE_DIRT;
        } else {
            grade=Math.max(level,GRAVELLED);
            if (grade==GRAVELLED && !c.junction && !stoneBed && !sandy && !wheel && c.edgeTile() && patch<24 && grassy && c.ground.y()==c.y) {
                if (soil!=null) terrain.clearance.soilFinish(terrain.level,floor,c.ground.y(),c.ground.state(),c.ground.state());
                return true;
            }
            paving=paving(c,grade,sandy,stoneBed,wheel,patch,age,salt);
        }
        // Loose stone needs a bed, and a trodden tread over a cave pocket gets a stone course beneath it.
        if ((paving instanceof FallingBlock || paving==Blocks.DIRT_PATH || paving==Blocks.COARSE_DIRT)
                && RoadApi.replaceable(terrain.level.getBlockState(floor.below())))
            terrain.put(c.p,c.y-1,footing);
        // Setts and dressed stone beside a bridge are cut from the same rock as its deck.
        var deckStone=!sandy && grade>=PAVED?terrain.finish.palette(c.path,c.t):null;
        var light=RoadMaterials.withSoil((deckStone!=null?deckStone:terrain.materials).state(floorState(c,paving)),soil);
        terrain.level.setBlock(floor,light,2);
        if (soil!=null && (paving==Blocks.DIRT_PATH || paving==Blocks.COARSE_DIRT
                || paving==RoadGame.EARTH_STAIRS || paving==RoadGame.EARTH_SLAB)) {
            terrain.clearance.soilFinish(terrain.level,floor,c.ground.y(),light,light);
        }
        return true;
    }

    private static BlockState floorState(Cell c,Block block) {
        var state=block.defaultBlockState();
        return block instanceof StairBlock && c.rise!=0?state.setValue(StairBlock.FACING,direction(c.path.eastWest(),c.rise)):state;
    }

    private static Block paving(Cell c,int grade,boolean sandy,boolean rock,boolean wheel,int patch,int age,long salt) {
        // Short staggered repairs, broad mineral patches and long wheel tracks have different scales.
        int course=Math.floorDiv(c.t+Math.floorMod(c.offset,2),3);
        int sett=roll(salt+71,course,c.offset,100);
        if (sandy) {
            boolean red=c.ground.state().is(Blocks.RED_SAND);
            if (!rock && grade<DRESSED_STONE && (c.edgeTile() && !wheel || c.width<5 && patch<46))
                return red?Blocks.RED_SAND:Blocks.SAND;
            return grade>=DRESSED_STONE || patch>65? (red?Blocks.CUT_RED_SANDSTONE:Blocks.CUT_SANDSTONE)
                    : (red?Blocks.RED_SANDSTONE:Blocks.SANDSTONE);
        }
        // Ashlar beside a bridge: a smooth kerb, laid blocks and the odd mossy or patched stone.
        if (grade>=DRESSED_STONE) {
            if (c.edgeTile()) return patch>86?Blocks.MOSSY_STONE_BRICKS:Blocks.POLISHED_ANDESITE;
            return sett<10?Blocks.MOSSY_STONE_BRICKS:sett<84?Blocks.STONE_BRICKS:Blocks.COBBLESTONE;
        }
        int mend=blotch(salt+223,c.t,c.offset),bare=blotch(salt+211,c.t,c.offset);
        // A cobbled street: rough kerbstones and setts, mended here and there with a squarer stone and patched
        // with gravel where the upkeep has lapsed. Dressed blocks stay by the bridges, so a kerb never sets ashlar
        // against the gravel beyond it.
        if (grade==PAVED) {
            if (c.edgeTile()) return patch>78?Blocks.MOSSY_COBBLESTONE:Blocks.ANDESITE;
            if (age>62 && bare>72) return Blocks.GRAVEL;
            if (mend>84) return Blocks.ANDESITE;
            return sett<9 || rock && sett<20?Blocks.MOSSY_COBBLESTONE:Blocks.COBBLESTONE;
        }
        // Gravel lies over earth. Where it has worn through, the earth shows in a bare blotch, trodden smooth at
        // its heart, and here and there a hole has been filled with a cobble. Nothing lines up along the road.
        boolean lane=c.path.width()<5;
        int worn=bare+(age-50)/4;
        if (worn>86) return Blocks.DIRT_PATH;
        if (worn>(c.edgeTile()?52:68)) return Blocks.COARSE_DIRT;
        if (c.edgeTile()) return !lane && mend>82?Blocks.MOSSY_COBBLESTONE:Blocks.GRAVEL;
        if (lane) return mend>84 && sett<60?Blocks.COBBLESTONE:Blocks.GRAVEL;
        // A main road is metalled: broken stone packed into the gravel, thickest where it was last mended.
        return mend>58?(sett<14?Blocks.TUFF:Blocks.COBBLESTONE):Blocks.GRAVEL;
    }

    private static Direction direction(boolean eastWest, int sign) {
        return eastWest ? (sign > 0 ? Direction.EAST : Direction.WEST) : (sign > 0 ? Direction.SOUTH : Direction.NORTH);
    }

    private static void cutwater(RoadTerrain terrain,List<Path> paths,Point p) {
        for (Path path:paths) {
            int t=p.along(path.eastWest());
            if (Math.abs(p.across(path.eastWest())-path.center(t))>BridgeAlignment.MAX_SHIFT+4) continue;
            var span=terrain.survey(path).span(t);
            if (span==null || span.timber() || !span.bay().support(t) || !terrain.survey(path).reachesLand(t)) continue;
            int offset=p.across(path.eastWest())-span.center();
            if (terrain.survey(path).deckDepth(t,offset)!=-1) continue;
            var bed=terrain.column(p);
            if (!bed.water() || bed.sea() || span.y()-bed.y()<4) continue;
            for (int y=span.y()-3;y>=RoadGame.minY(terrain.level);y--) {
                var pos=new BlockPos(p.x(),y,p.z());
                var old=terrain.level.getBlockState(pos);
                if (old.hasBlockEntity() || !(old.isAir() || old.getFluidState().is(RoadTerrain.WATER) || RoadTerrain.canClear(old))
                        || terrain.protectedAt(p,y,y,false)) break;
                var nose=y==span.y()-3?Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING,direction(!path.eastWest(),-Integer.signum(offset)))
                        : (y<=bed.y()?Blocks.MOSSY_STONE_BRICKS:Blocks.STONE_BRICKS).defaultBlockState();
                terrain.put(p,y,nose,span.palette());
            }
        }
    }

    private static void crossing(RoadTerrain terrain,Cell c) {
        BridgeBay bay=c.bridge?c.span.bay():terrain.survey(c.path).viaduct(c.t);
        RoadMaterials palette=c.bridge?c.span.palette():terrain.materials.construction("andesite");
        boolean timber=c.bridge?c.span.timber():c.path.width()<5;
        boolean bent=timber?bay.support(c.t):bay.masonryPier(c.t);
        Block tread=timber?(c.rise==0?Blocks.SPRUCE_PLANKS:Blocks.SPRUCE_STAIRS)
                :(c.rise==0?Blocks.STONE_BRICKS:Blocks.STONE_BRICK_STAIRS);
        boolean bearing=bay.support(c.t) && bay.right()-bay.left()>=5;
        BlockState surface=floorState(c,tread);
        if (bearing && c.rise==0) {
            // A transverse sill marks each pile bent. Masonry has a dressed course over each pier.
            surface=timber?TunnelWorks.timber(c.path.eastWest()?Direction.Axis.Z:Direction.Axis.X)
                    :Blocks.POLISHED_ANDESITE.defaultBlockState();
        }
        terrain.put(c.p,c.y,surface,palette);
        if (c.parapet()) {
            Block cap=timber?Blocks.SPRUCE_SLAB:bearing?Blocks.CHISELED_STONE_BRICKS:Blocks.STONE_BRICK_SLAB;
            terrain.put(c.p,c.y+1,cap.defaultBlockState(),palette);
        }
        int depth=timber?(bent && c.edgeTile()?c.y-RoadGame.minY(terrain.level):bent || c.edgeTile()?1:0)
                :bent?c.y-RoadGame.minY(terrain.level):bay.soffit(c.t);
        if (terrain.crossesAboveStreet(c.p,c.ground.y(),c.y)) depth=Math.min(depth,1);
        for (int d=1;d<=depth;d++) {
            var pos=new BlockPos(c.p.x(),c.y-d,c.p.z());
            var original=terrain.level.getBlockState(pos);
            boolean wet=original.getFluidState().is(RoadTerrain.WATER);
            if (original.hasBlockEntity() || !(original.isAir() || wet || original.is(RoadTerrain.ICE) || RoadTerrain.canClear(original))
                    || terrain.protectedAt(c.p,pos.getY(),pos.getY(),entering(c.path,c.t),c.streetVerge)) break;
            BlockState state;
            if (timber) {
                Direction.Axis longitudinal=c.path.eastWest()?Direction.Axis.X:Direction.Axis.Z;
                Direction.Axis transverse=c.path.eastWest()?Direction.Axis.Z:Direction.Axis.X;
                var axis=d>1?Direction.Axis.Y:bent?transverse:longitudinal;
                state=Blocks.STRIPPED_SPRUCE_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis);
            } else if (!bent && d==depth && bay.bevel(c.t)) {
                var spring=direction(c.path.eastWest(),c.t-bay.left()<bay.right()-c.t?-1:1);
                state=Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.HALF,Half.TOP)
                        .setValue(StairBlock.FACING,spring).setValue(StairBlock.WATERLOGGED,wet);
            } else {
                state=ashlar(c,pos,wet).defaultBlockState();
            }
            terrain.put(c.p,pos.getY(),state,palette);
        }
    }

    // Every face of a pier shows in an arch, so it is dressed stone right through rather than a rubble core.
    // The courses standing in the river are green with moss, the footing on dry ground is a smooth plinth,
    // and here and there a block above has cracked or gathered moss.
    private static Block ashlar(Cell c,BlockPos pos,boolean wet) {
        int weather=roll(c.path.route()*0x9e3779b97f4a7c15L^pos.getY(),c.p.x(),c.p.z(),100);
        if (wet) return weather<75?Blocks.MOSSY_STONE_BRICKS:Blocks.STONE_BRICKS;
        if (!c.ground.water() && pos.getY()==c.ground.y()+1) return Blocks.POLISHED_ANDESITE;
        boolean splash=pos.getY()<=c.ground.y()+3;
        if (weather<(splash?30:6)) return Blocks.MOSSY_STONE_BRICKS;
        return weather>=95?Blocks.CRACKED_STONE_BRICKS:Blocks.STONE_BRICKS;
    }

    private static void mark(RoadTerrain terrain, Marker m) {
        var ground = terrain.column(m.p);
        if (!terrain.clear(m.p, m.y, ground.y())) return;
        if (ground.y()<m.y) terrain.put(m.p,m.y-1,Blocks.COBBLESTONE);
        terrain.put(m.p, m.y, Blocks.MOSSY_COBBLESTONE);
        // The board's own post is a round log. It is set in a stone stub, as a plank fence under it would not match.
        terrain.put(m.p, m.y + 1, Blocks.MOSSY_COBBLESTONE_WALL);
        var pos = new BlockPos(m.p.x(), m.y + 2, m.p.z());
        var route=m.route;
        Direction frontNormal = route.eastWest() ? Direction.NORTH : Direction.WEST;
        terrain.put(m.p, pos.getY(), Blocks.OAK_SIGN.defaultBlockState()
                .setValue(StandingSignBlock.ROTATION,frontNormal.get2DDataValue()*4));
        // The board names the far end of the road and how far it is as the crow flies.
        var end=m.toLast?route.last():route.first();
        int remaining=(m.toLast?route.end():route.start())-m.p.along(route.eastWest());
        int dx=end.target().x()-m.p.x(), dz=end.target().z()-m.p.z();
        Direction to = Math.abs(remaining) >= 3 ? direction(route.eastWest(), remaining)
                : Math.abs(dx) >= Math.abs(dz) ? direction(true, dx) : direction(false, dz);
        long distance = Math.round(Math.hypot(dx,dz));
        List<Component> front = turnSign(end,to,frontNormal.getOpposite(),distance);
        List<Component> back = turnSign(end,to,frontNormal,distance);
        // A protochunk's sign has no Level yet. Store its vanilla NBT for promotion to a live block entity.
        var tag = RoadMaterials.entityTag(pos,terrain.level.getBlockState(pos),terrain.level);
        RoadApi.writeSign(terrain.level, tag, front, back);
        terrain.level.getChunk(pos).setBlockEntityNbt(tag);
    }

    private static final java.util.Set<String> NAMED=java.util.Set.of("village","pixies","crossing","pillager_outpost",
            "desert_pyramid","jungle_pyramid","swamp_hut","igloo","mansion");

    private static List<Component> turnSign(Route.Terminal end, Direction to, Direction viewer, long distance) {
        String arrow = to == viewer ? "\u2191" : to == viewer.getOpposite() ? "\u2193" : to == viewer.getClockWise() ? "\u2192" : "\u2190";
        Component line = arrow.equals("\u2192") ? words(to.getName()).copy().append(" \u2192")
                : RoadGame.literal(arrow+" ").append(words(to.getName()));
        String place=NAMED.contains(end.label())?end.label():"landmark";
        return List.of(words(place), line, words("distance",distance));
    }

    private static List<Component> crossing(String ahead, String behind, String sides) {
        return List.of(words("crossing"), RoadGame.literal("↑ ").append(words(ahead)),
                words(sides), RoadGame.literal("↓ ").append(words(behind)));
    }

    private static Component words(String key, Object... args) {
        return RoadGame.translated("sign.fourwindsroadworks." + key, args);
    }
}
