package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import static dev.fourwinds.roads.RoadLayout.*;

/** One candidate between two pairs of crossroads. Its whole footprint belongs to a single chunk. */
record RoadsideStop(Point front,int y,boolean eastWest,int side,boolean shelter,String quarry) {
    private Point point(int u,int v) {
        return eastWest?new Point(front.x()+u,front.z()+v*side):new Point(front.x()+v*side,front.z()+u);
    }
    private int half() { return WaysidePlan.half(shelter); }
    private int back() { return WaysidePlan.back(shelter); }
    static RoadsideStop find(RoadTerrain terrain,List<Path> paths) {
        var chunk=terrain.level.getCenter();
        for (Path path:paths) {
            if (!(path instanceof Route road) || road.width()<4) continue;
            int mid=road.eastWest()?chunk.getMiddleBlockX():chunk.getMiddleBlockZ();
            int group=Math.floorDiv(mid,2*SPACING),t=station(terrain.level.getSeed(),road,group);
            for (int candidate:new int[]{t,crossroads(terrain.level.getSeed(),road,true),crossroads(terrain.level.getSeed(),road,false)}) {
                if ((mid>>4)!=(candidate>>4) || !road.contains(candidate)) continue;
                if (candidate==t && road.fromStop(t)<=40) continue;
                var site=survey(terrain,road,candidate,Math.floorDiv(candidate,2*SPACING));
                if (site!=null && (site.front.x()>>4)==RoadGame.chunkX(chunk) && (site.front.z()>>4)==RoadGame.chunkZ(chunk) && site.suitable(terrain,paths)) return site;
            }
        }
        return null;
    }

    // A crossroads in open country often has a shelter or mounting steps on one of its roads, just past the signposts.
    static int crossroads(long seed,Route road,boolean first) {
        var end=first?road.first():road.last();
        if (end.kind()!=Route.End.WAYPOINT || roll(seed^0x5a17L,road.route(),first?1:2,2)!=0) return Integer.MIN_VALUE/2;
        return first?road.start()+30:road.end()-30;
    }
    /** One wayside stop candidate per two hundred blocks or so of road, at the same rows for every chunk. */
    static int station(long seed,Path road,int group) {
        long salt=seed^(road.eastWest()?14387L:19471L);
        int half=roll(salt,road.route(),group,2);
        return group*2*SPACING+half*SPACING+(3+roll(salt+89,road.route(),group,5))*16+7;
    }

    static int[] stations(long seed,Path road,int t) {
        int group=Math.floorDiv(t,2*SPACING);
        int a=road instanceof Route r?crossroads(seed,r,true):Integer.MIN_VALUE/2,b=road instanceof Route r?crossroads(seed,r,false):Integer.MIN_VALUE/2;
        return new int[]{station(seed,road,group-1),station(seed,road,group),station(seed,road,group+1),a,b};
    }

    private static RoadsideStop survey(RoadTerrain terrain,Route road,int station,int group) {
        var channel=terrain.survey(road);
        long salt=terrain.level.getSeed()^(road.eastWest()?92867L:22993L);
        int preferred=roll(salt,road.route(),group,2)==0?-1:1;
        boolean shelter=roll(salt+31,road.route(),group,5)<2;
        // All neighbouring chunks select the same clearing from the pre-decoration survey.
        for (int delta:new int[]{0,-2,2}) {
            int t=station+delta;
            if (channel.built(t)!=null || channel.viaduct(t)!=null || channel.surveyedWet(t) || terrain.tunnels.at(road,t)!=null) continue;
            int roadY=RoadFeature.surface(terrain,road,channel.point(t,0));
            for (int side:new int[]{preferred,-preferred}) {
                Point front=channel.point(t,terrain.finish.edge(road,t,side)+2*side);
                int ground=ShoreTerrain.surface(terrain.level,front);
                if (ground==Integer.MIN_VALUE || (ground&1)!=0 || Math.abs((ground>>1)-roadY)>1) continue;
                int y=ground>>1;
                if (y+7>=RoadGame.maxY(terrain.level)) continue;
                var site=new RoadsideStop(front,y,road.eastWest(),side,shelter,ShoreTerrain.quarry(terrain.level,front));
                Point a=site.point(-site.half(),0),b=site.point(site.half(),site.back());
                if ((a.x()>>4)!=(b.x()>>4) || (a.z()>>4)!=(b.z()>>4)) continue;
                if (site.levelGround(terrain)) return site;
            }
        }
        return null;
    }
    private boolean levelGround(RoadTerrain terrain) {
        if (y<=terrain.level.getSeaLevel()+4) {
            for (Direction dir:Direction.Plane.HORIZONTAL) {
                var p=new Point(front.x()+8*dir.getStepX(),front.z()+8*dir.getStepZ());
                int s=ShoreTerrain.surface(terrain.level,p);
                if (s==Integer.MIN_VALUE || (s&1)!=0) return false;
            }
        }
        for (int u=-half();u<=half();u++) for (int v=0;v<=back();v++) {
            Point p=point(u,v);
            int ground=ShoreTerrain.surface(terrain.level,p);
            if (ground==Integer.MIN_VALUE || (ground&1)!=0 || Math.abs((ground>>1)-y)>1) return false;
        }
        return true;
    }
    private boolean suitable(RoadTerrain terrain,List<Path> paths) {
        for (int u=-half();u<=half();u++) for (int v=0;v<=back();v++) {
            Point p=point(u,v);
            if (terrain.protectedAt(p,y-2,y+6,false)) return false;
            for (Path path:paths) {
                int t=p.along(path.eastWest());
                if (!path.contains(t)) continue;
                if (Math.abs(path.center(t)-p.across(path.eastWest()))<=BridgeAlignment.MAX_SHIFT+6 &&
                        terrain.finish.depth(path,t,p.across(path.eastWest())-terrain.survey(path).center(t))>=0) return false;
            }
        }
        return true;
    }
    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putInt("x",front.x()); tag.putInt("z",front.z()); tag.putInt("y",y);
        tag.putBoolean("ew",eastWest); tag.putInt("side",side); tag.putBoolean("shelter",shelter); tag.putString("quarry",quarry);
        return tag;
    }
    static RoadsideStop load(CompoundTag tag) {
        return new RoadsideStop(new Point(RoadGame.intOf(tag,"x"),RoadGame.intOf(tag,"z")),RoadGame.intOf(tag,"y"),RoadGame.boolOf(tag,"ew"),
                RoadGame.intOf(tag,"side"),RoadGame.boolOf(tag,"shelter"),RoadGame.stringOf(tag,"quarry"));
    }
    private static boolean softCover(BlockState state) {
        if (state.hasBlockEntity() || !state.getFluidState().isEmpty() || state.is(BlockTags.LOGS) || state.is(BlockTags.LEAVES)) return false;
        var id=RoadApi.blockId(state.getBlock());
        return state.isAir() || RoadApi.replaceable(state) || RoadApi.plant(state)
                || id.getNamespace().equals("tfc") && (id.getPath().startsWith("groundcover/") || id.getPath().startsWith("plant/")
                || id.getPath().startsWith("rock/loose/") || id.getPath().startsWith("rock/mossy_loose/") || id.getPath().startsWith("wood/twig/"));
    }
    private int ground(ServerLevel level,ChunkAccess chunk,Point p,int headroom) {
        if ((p.x()>>4)!=RoadGame.chunkX(chunk.getPos()) || (p.z()>>4)!=RoadGame.chunkZ(chunk.getPos()) || CoastalPier.reserved(chunk,p.x(),p.z())) return Integer.MIN_VALUE;
        var pos=new BlockPos.MutableBlockPos(p.x(),y,p.z());
        int top=y+headroom;
        for (int h=top;h>=y-1;h--) {
            var state=chunk.getBlockState(pos.setY(h));
            if (softCover(state)) continue;
            if (h>y+1 || state.hasBlockEntity() || !state.getFluidState().isEmpty() || state.is(RoadTerrain.ICE) || state.is(BlockTags.ICE)
                    || !state.is(RoadTerrain.GROUND) || !state.isFaceSturdy(level,pos,Direction.UP)) break;
            var below=pos.below();
            var footing=chunk.getBlockState(below);
            if (!footing.is(BlockTags.ICE) && footing.isFaceSturdy(level,below,Direction.UP)) return h;
            break;
        }
        return Integer.MIN_VALUE;
    }
    boolean finish(ServerLevel level,ChunkAccess chunk) {
        int half=half(),back=back();
        // The last neighbouring tree has already grown. Validate before the first write.
        for (int u=-half;u<=half;u++) for (int v=0;v<=back;v++) {
            int h=ground(level,chunk,point(u,v),WaysidePlan.headroom(shelter,v));
            if (h==Integer.MIN_VALUE) return false;
        }
        var stone=RoadMaterials.construction(RoadMaterials.isTfc(level),quarry);
        for (int u=-half;u<=half;u++) for (int v=0;v<=back;v++) {
            if (!WaysidePlan.floor(shelter,u,v)) continue;
            Point p=point(u,v);
            for (int i=y+1;i<=y+WaysidePlan.headroom(shelter,v);i++) {
                var pos=new BlockPos(p.x(),i,p.z());
                if (!chunk.getBlockState(pos).isAir()) RoadGame.setBlock(chunk,pos,Blocks.AIR.defaultBlockState());
            }
            boolean base=WaysidePlan.footing(shelter,u,v) || !shelter && v==1;
            var soil=new BlockPos(p.x(),y,p.z());
            String local=RoadMaterials.soil(chunk.getBlockState(soil.below()));
            var surface=stone.state((base?Blocks.COBBLESTONE:Blocks.DIRT_PATH).defaultBlockState());
            RoadGame.setBlock(chunk,soil,RoadMaterials.withSoil(surface,local));
        }
        Direction away=eastWest?(side>0?Direction.SOUTH:Direction.NORTH):(side>0?Direction.EAST:Direction.WEST);
        WaysidePlan.draw(shelter,(u,v,h,piece)->{
            BlockState state=switch (piece) {
                case BASE, STEP -> Blocks.COBBLESTONE.defaultBlockState();
                case LOW_STEP -> Blocks.COBBLESTONE_SLAB.defaultBlockState();
                case POST -> Blocks.SPRUCE_FENCE.defaultBlockState();
                case TIE -> TunnelWorks.timber(eastWest?Direction.Axis.X:Direction.Axis.Z);
                case CROSS_TIE -> TunnelWorks.timber(eastWest?Direction.Axis.Z:Direction.Axis.X);
                case SEAT, ROOF_IN, ROOF_OUT -> Blocks.SPRUCE_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING,piece==WaysidePlan.Piece.ROOF_OUT?away.getOpposite():away);
                case RIDGE -> Blocks.SPRUCE_SLAB.defaultBlockState();
            };
            put(chunk,stone,u,v,h,state);
        });
        return true;
    }
    private void put(ChunkAccess chunk,RoadMaterials stone,int u,int v,int h,BlockState state) {
        Point p=point(u,v);
        RoadGame.setBlock(chunk,new BlockPos(p.x(),y+h,p.z()),stone.state(state));
    }
}
