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

/**
 * One candidate between two pairs of crossroads. Its whole footprint belongs to a single chunk. With the road styles on,
 * a shelter in a desert or savanna is a caravan camp instead ({@code camp}, see {@link RoadSites}), and no stop stands
 * where a roadside inn may be built.
 */
record RoadsideStop(Point front,int y,boolean eastWest,int side,boolean shelter,String quarry,boolean camp,String wood,int cloth) {
    RoadsideStop(Point front,int y,boolean eastWest,int side,boolean shelter,String quarry) {
        this(front,y,eastWest,side,shelter,quarry,false,"",0);
    }

    private Point point(int u,int v) {
        return eastWest?new Point(front.x()+u,front.z()+v*side):new Point(front.x()+v*side,front.z()+u);
    }

    private int half() { return WaysidePlan.half(shelter); }
    private int back() { return WaysidePlan.back(shelter); }

    static RoadsideStop find(RoadTerrain terrain,List<Route> routes) {
        var chunk=terrain.level.getCenter();
        for (Route road:routes) {
            if (road.width()<4) continue;
            int mid=road.eastWest()?chunk.getMiddleBlockX():chunk.getMiddleBlockZ();
            int group=Math.floorDiv(mid,2*SPACING),t=stopStation(terrain.level.getSeed(),road,group);
            for (int candidate:new int[]{t,crossroads(terrain.level.getSeed(),road,true),crossroads(terrain.level.getSeed(),road,false)}) {
                if ((mid>>4)!=(candidate>>4) || !road.contains(candidate)) continue;
                if (candidate==t && road.fromStop(t)<=40) continue;
                if (RoadConfig.styles() && nearInn(terrain.level.getSeed(),terrain.network.tfc,road,candidate)) continue;
                var site=survey(terrain,road,candidate,Math.floorDiv(candidate,2*SPACING));
                if (site!=null && terrain.owns(site.front) && site.suitable(terrain,routes)) return site.styled(terrain,road,candidate);
            }
        }
        return null;
    }

    // A crossroads in open country often has a shelter or mounting steps on one of its roads, just past the signposts.
    private static int crossroads(long seed,Route road,boolean first) {
        var end=first?road.first():road.last();
        if (end.kind()!=Route.End.WAYPOINT || roll(seed^0x5a17L,road.route(),first?1:2,2)!=0) return Integer.MIN_VALUE/2;
        return first?road.start()+30:road.end()-30;
    }

    /**
     * Every row near t where a stop or another roadside site may stand. Fences, walls and milestones keep twelve rows
     * clear of each. With the road styles on this adds the rows of the inns, shrines, pass cairns and outpost warnings
     * of {@link RoadSites}.
     */
    static int[] stations(long seed,boolean tfc,Route road,int t) {
        int[] stops=stopStations(seed,road,t);
        if (!RoadConfig.styles()) return stops;
        int[] sites=RoadSites.reserved(seed,tfc,road);
        if (sites.length==0) return stops;
        int[] all=java.util.Arrays.copyOf(stops,stops.length+sites.length);
        System.arraycopy(sites,0,all,stops.length,sites.length);
        return all;
    }

    /** Every row near t where a shelter or mounting steps may stand. */
    static int[] stopStations(long seed,Route road,int t) {
        int group=Math.floorDiv(t,2*SPACING);
        return new int[]{stopStation(seed,road,group-1),stopStation(seed,road,group),stopStation(seed,road,group+1),
                crossroads(seed,road,true),crossroads(seed,road,false)};
    }

    // An inn may stand somewhere in this stretch; a shelter or steps here would crowd it. Inns can be switched off,
    // and TerraFirmaCraft worlds have none.
    private static boolean nearInn(long seed,boolean tfc,Route road,int t) {
        if (tfc || !RoadConfig.INNS.get()) return false;
        var chain=road.chain();
        int[] inn=RoadSites.innWindow(seed,chain);
        int i=chain.index(road);
        return inn!=null && i>=0 && Math.abs(chain.along(i,t)-inn[0])<=60;
    }

    // In a desert or savanna a shelter is a caravan camp: the same footprint, an awning and a campfire.
    private RoadsideStop styled(RoadTerrain terrain,Route road,int t) {
        if (!RoadConfig.styles()) return this;
        var look=terrain.character(road);
        var style=look.style(t);
        if (SiteDump.wanted()) SiteDump.note("stop "+SiteDump.xz(front)+" shelter="+(shelter?1:0)+" "+style);
        if (!shelter || !RoadConfig.CARAVAN_CAMPS.get() || !terrain.materials.usesLanterns()) return this;
        if (style!=RoadStyle.DESERT && style!=RoadStyle.SAVANNA && style!=RoadStyle.BADLANDS) return this;
        int cloth=roll(terrain.level.getSeed()^0xc10755L,front.x(),front.z(),16);
        SiteDump.note("planned CAMP "+SiteDump.xz(front)+" y="+y);
        return new RoadsideStop(front,y,eastWest,side,true,quarry,true,RoadSites.wood(style,look.region(t))+"|"+RoadSites.stone(style),cloth);
    }

    private static RoadsideStop survey(RoadTerrain terrain,Route road,int station,int group) {
        var lane=terrain.survey(road);
        long salt=terrain.level.getSeed()^(road.eastWest()?92867L:22993L);
        int preferred=roll(salt,road.route(),group,2)==0?-1:1;
        boolean shelter=roll(salt+31,road.route(),group,5)<2;
        // All neighbouring chunks select the same clearing from the pre-decoration survey.
        for (int delta:new int[]{0,-2,2}) {
            int t=station+delta;
            if (lane.raised(t) || lane.surveyedWet(t)) continue;
            int roadY=lane.grade(t);
            for (int side:new int[]{preferred,-preferred}) {
                Point front=lane.point(t,terrain.finish.edge(road,t,side)+2*side);
                int ground=terrain.surveyed(front),y=Column.top(ground);
                if (Column.wet(ground) || Math.abs(y-roadY)>1) continue;
                if (y+7>=RoadGame.maxY(terrain.level)) continue;
                var site=new RoadsideStop(front,y,road.eastWest(),side,shelter,terrain.quarry(front));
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
                if (Column.wet(terrain.surveyed(p))) return false;
            }
        }
        for (int u=-half();u<=half();u++) for (int v=0;v<=back();v++) {
            int ground=terrain.surveyed(point(u,v));
            if (Column.wet(ground) || Math.abs(Column.top(ground)-y)>1) return false;
        }
        return true;
    }

    private boolean suitable(RoadTerrain terrain,List<Route> routes) {
        for (int u=-half();u<=half();u++) for (int v=0;v<=back();v++) {
            Point p=point(u,v);
            if (terrain.protectedAt(p,y-2,y+6,false)) return false;
            for (Route road:routes) if (road.mayReach(p,6) && terrain.onRoad(road,p,0)) return false;
        }
        return true;
    }

    CompoundTag save() {
        var tag=new CompoundTag();
        tag.putInt("x",front.x()); tag.putInt("z",front.z()); tag.putInt("y",y);
        tag.putBoolean("ew",eastWest); tag.putInt("side",side); tag.putBoolean("shelter",shelter); tag.putString("quarry",quarry);
        if (camp) { tag.putBoolean("camp",true); tag.putString("wood",wood); tag.putInt("cloth",cloth); }
        return tag;
    }

    static RoadsideStop load(CompoundTag tag) {
        return new RoadsideStop(new Point(RoadGame.intOf(tag,"x"),RoadGame.intOf(tag,"z")),RoadGame.intOf(tag,"y"),RoadGame.boolOf(tag,"ew"),
                RoadGame.intOf(tag,"side"),RoadGame.boolOf(tag,"shelter"),RoadGame.stringOf(tag,"quarry"),
                RoadGame.boolOf(tag,"camp"),RoadGame.stringOf(tag,"wood"),RoadGame.intOf(tag,"cloth"));
    }

    private int ground(ServerLevel level,ChunkAccess chunk,Point p,int headroom) {
        if ((p.x()>>4)!=RoadGame.chunkX(chunk.getPos()) || (p.z()>>4)!=RoadGame.chunkZ(chunk.getPos())) return Integer.MIN_VALUE;
        var pos=new BlockPos.MutableBlockPos(p.x(),y,p.z());
        int top=y+headroom;
        for (int h=top;h>=y-1;h--) {
            var state=chunk.getBlockState(pos.setY(h));
            if (RoadBlocks.softCover(state)) continue;
            if (h>y+1 || state.hasBlockEntity() || !state.getFluidState().isEmpty() || state.is(RoadBlocks.ICE) || state.is(BlockTags.ICE)
                    || !state.is(RoadBlocks.GROUND) || !state.isFaceSturdy(level,pos,Direction.UP)) break;
            var below=pos.below();
            var footing=chunk.getBlockState(below);
            if (!footing.is(BlockTags.ICE) && footing.isFaceSturdy(level,below,Direction.UP)) return h;
            break;
        }
        return Integer.MIN_VALUE;
    }

    boolean finish(ServerLevel level,ChunkAccess chunk) {
        if (camp) {
            int split=wood.indexOf('|');
            boolean built=RoadSites.build(level,chunk,new RoadSites.Site(RoadSites.Kind.CAMP,front,y,eastWest,side,(cloth&1)==0?1:-1,cloth,
                    split<0?wood:wood.substring(0,split),split<0?"cobble":wood.substring(split+1),quarry));
            SiteDump.note((built?"built ":"skipped ")+"CAMP "+SiteDump.xz(front)+" y="+y);
            return built;
        }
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
        Direction away=RoadBlocks.direction(!eastWest,side);
        WaysidePlan.draw(shelter,(u,v,h,piece)->{
            BlockState state=switch (piece) {
                case BASE, STEP -> Blocks.COBBLESTONE.defaultBlockState();
                case LOW_STEP -> Blocks.COBBLESTONE_SLAB.defaultBlockState();
                case POST -> Blocks.SPRUCE_FENCE.defaultBlockState();
                case TIE -> RoadBlocks.timber(RoadBlocks.axis(eastWest));
                case CROSS_TIE -> RoadBlocks.timber(RoadBlocks.axis(!eastWest));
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
