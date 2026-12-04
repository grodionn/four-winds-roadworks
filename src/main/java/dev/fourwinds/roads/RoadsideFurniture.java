package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.WallSide;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Field boundaries, milestones and village gates beside the open road. Every piece is planned from the
 * pre-decoration survey, so neighbouring chunks agree on where a fence runs and which posts it joins.
 */
final class RoadsideFurniture {
    private enum Kind { OAK_FENCE, SPRUCE_FENCE, WALL, HEDGE }
    private record Boundary(Kind kind,int ground) {}
    private record Fixture(Point p,int y,BlockState state,RoadMaterials stone) {}
    private record Post(Point p,int across,int ground) {}
    private static final int CELL=24, MILE=128, GATE_SET=5;
    private final RoadTerrain terrain;
    private final List<Route> routes;
    private final long seed;
    private final Map<Point,Boundary> boundaries=new HashMap<>();
    private final List<Fixture> fixtures=new ArrayList<>();
    private final Set<Point> gateways=new HashSet<>();
    private final int minX,minZ,maxX,maxZ;

    RoadsideFurniture(RoadTerrain terrain,List<Route> routes) {
        this.terrain=terrain;
        this.routes=routes;
        seed=terrain.level.getSeed();
        var chunk=terrain.level.getCenter();
        minX=chunk.getMinBlockX();minZ=chunk.getMinBlockZ();maxX=chunk.getMaxBlockX();maxZ=chunk.getMaxBlockZ();
        for (Route route:routes) {
            if (route.first().kind()==Route.End.PIXIES || route.last().kind()==Route.End.PIXIES) continue;
            boolean ew=route.eastWest();
            int lo=(ew?chunk.getMinBlockX():chunk.getMinBlockZ())-2,hi=(ew?chunk.getMaxBlockX():chunk.getMaxBlockZ())+2;
            for (int side=-1;side<=1;side+=2) fence(route,side,lo,hi);
            if (route.width()>=4) milestones(route,lo,hi);
            if (route.first().kind()==Route.End.VILLAGE) gate(route,true);
            if (route.last().kind()==Route.End.VILLAGE) gate(route,false);
        }
    }

    /** Carriageway tiles under a gate beam keep a lower headroom when the road is tidied before lighting. */
    boolean gateway(Point p) { return gateways.contains(p); }

    // Plan only around this chunk. The margin lets a post see whether its neighbour joins it.
    private boolean near(Point p,int margin) {
        return p.x()>=minX-margin && p.x()<=maxX+margin && p.z()>=minZ-margin && p.z()<=maxZ+margin;
    }

    // ---- planning -------------------------------------------------------------------------------------

    private void fence(Route route,int side,int lo,int hi) {
        var lane=terrain.survey(route);
        Post last=null;
        Kind lastKind=null;
        for (int t=lo;t<=hi;t++) {
            Kind kind=segment(route,t,side);
            Post post=kind==null || !rural(route,t)?null:post(route,t,side,kind);
            if (post==null) { last=null; continue; }
            boundaries.put(post.p(),new Boundary(kind,post.ground()));
            // A stepped line needs one more post on the outside of the bend to stay joined.
            if (last!=null && lastKind==kind && Math.abs(post.across()-last.across())==1) {
                boolean outward=(post.across()-last.across())*side>0;
                Point corner=outward?lane.point(t-1,post.across()):lane.point(t,last.across());
                int row=outward?t-1:t;
                Integer ground=near(corner,2)?level(corner,grade(route,row)):null;
                if (ground!=null && !crowded(route,corner) && soil(corner,kind)) boundaries.put(corner,new Boundary(kind,ground));
            }
            last=post;
            lastKind=kind;
        }
    }

    private Post post(Route route,int t,int side,Kind kind) {
        var lane=terrain.survey(route);
        int grade=grade(route,t);
        // One verge column stays open between the carriageway and the boundary.
        int across=terrain.finish.laneEdge(route,t,side)+2*side;
        Point p=lane.point(t,across);
        if (!near(p,2)) return null;
        Integer ground=level(p,grade);
        if (ground==null || level(lane.point(t,across-side),grade)==null || crowded(route,p) || !soil(p,kind)) return null;
        return new Post(p,across,ground);
    }

    // Boundaries come in runs of a few dozen blocks with ragged ends, and their kind changes from run to run.
    private Kind segment(Route route,int t,int side) {
        int id=route.route();
        long salt=seed^(id*0x632be59bd9b4e019L)^(route.eastWest()?60013L:70001L)^(side>0?0x5bd1e995L:0);
        int phase=roll(salt,id,side,CELL);
        int cell=Math.floorDiv(t+phase,CELL),at=Math.floorMod(t+phase,CELL);
        if (at<roll(salt+13,cell,side,6) || at>CELL-1-roll(salt+17,cell,side,6)) return null;
        int pick=roll(salt+7,cell,side,100);
        int fences=route.width()<=3?40:route.width()<5?30:20;
        int walls=route.width()<=3?10:route.width()<5?20:25;
        int hedges=route.width()<=3?25:route.width()<5?15:10;
        Kind wood=roll(salt+23,cell,side,3)==0?Kind.SPRUCE_FENCE:Kind.OAK_FENCE;
        if (pick<fences) return wood;
        if (pick<fences+walls) return Kind.WALL;
        // TerraFirmaCraft leaves need a living tree. Its lanes get a timber fence instead.
        if (pick<fences+walls+hedges) return terrain.materials.usesLanterns()?Kind.HEDGE:Kind.SPRUCE_FENCE;
        return null;
    }

    private void milestones(Route road,int lo,int hi) {
        long salt=seed^(road.route()*0x632be59bd9b4e019L)^(road.eastWest()?81239L:91019L);
        int phase=roll(salt,road.route(),3,MILE);
        var lane=terrain.survey(road);
        for (int t=lo;t<=hi;t++) {
            if (Math.floorMod(t-phase,MILE)!=0 || !rural(road,t)) continue;
            int side=roll(salt+1,road.route(),Math.floorDiv(t-phase,MILE),2)==0?-1:1;
            Point p=lane.point(t,terrain.finish.laneEdge(road,t,side)+side);
            if (!near(p,0)) continue;
            Integer ground=level(p,grade(road,t));
            if (ground==null || crowded(road,p) || boundaries.containsKey(p)) continue;
            var stone=terrain.materials.construction(terrain.quarry(p));
            fixtures.add(new Fixture(p,ground+1,Blocks.STONE_BRICK_WALL.defaultBlockState().setValue(WallBlock.UP,true),stone));
        }
    }

    // A timber gate a few blocks before the first street: two posts, a beam with a ridge of boards and knee braces.
    private void gate(Route spur,boolean first) {
        if (spur.length()<14+GATE_SET) return;
        int t=first?spur.start()+GATE_SET:spur.end()-GATE_SET;
        var lane=terrain.survey(spur);
        if (!near(lane.point(t,0),8)) return;
        for (int d=-3;d<=3;d++) if (lane.raised(t+d)) return;
        int grade=grade(spur,t);
        int left=terrain.finish.edge(spur,t,-1)-1,right=terrain.finish.edge(spur,t,1)+1;
        int[] feet=new int[2];
        for (int i=0;i<2;i++) {
            Point p=lane.point(t,i==0?left:right);
            // A post can stand a little below the lane. It is simply longer.
            int surveyed=terrain.surveyed(p),foot=Column.top(surveyed);
            if (Column.wet(surveyed) || foot>grade+1 || foot<grade-3
                    || crowded(spur,p) || terrain.protectedAt(p,grade-3,grade+7,true)) return;
            feet[i]=foot;
        }
        for (int off=left+1;off<right;off++) if (terrain.protectedAt(lane.point(t,off),grade+1,grade+7,true)) return;
        Direction.Axis across=RoadBlocks.axis(!spur.eastWest());
        var wood=terrain.materials;
        for (int i=0;i<2;i++) {
            Point p=lane.point(t,i==0?left:right);
            for (int y=feet[i]+1;y<=grade+4;y++) fixtures.add(new Fixture(p,y,RoadBlocks.timber(Direction.Axis.Y),wood));
        }
        for (int off=left;off<=right;off++) {
            Point p=lane.point(t,off);
            fixtures.add(new Fixture(p,grade+5,RoadBlocks.timber(across),wood));
            fixtures.add(new Fixture(p,grade+6,Blocks.SPRUCE_SLAB.defaultBlockState(),wood));
            if (off>left && off<right) gateways.add(p);
        }
        for (int side=-1;side<=1;side+=2) {
            Direction toPost=RoadBlocks.direction(!spur.eastWest(),side);
            fixtures.add(new Fixture(lane.point(t,side<0?left+1:right-1),grade+4,Blocks.SPRUCE_STAIRS.defaultBlockState()
                    .setValue(StairBlock.HALF,Half.TOP).setValue(StairBlock.FACING,toPost),wood));
        }
        if (terrain.materials.usesLanterns())
            fixtures.add(new Fixture(lane.point(t,(left+right)/2),grade+4,
                    Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING,true),wood));
    }

    // Open country only: no bridge approach, crossroads, turning or wayside stop close by.
    private boolean rural(Route route,int t) {
        if (!route.contains(t) || terrain.survey(route).anchored(t)) return false;
        var lane=terrain.survey(route);
        for (int d=-4;d<=4;d++) if (lane.raised(t+d)) return false;
        // Leave room for the signposts, the gate and the crossroads at either end, and for a wayside stop.
        if (route.fromStop(t)<=24) return false;
        for (int station:RoadsideStop.stations(seed,route,t)) if (Math.abs(t-station)<=12) return false;
        return true;
    }

    private int grade(Route route,int t) { return terrain.survey(route).grade(t); }

    // The original ground beside the road, if it is dry and within a block of the road surface.
    private Integer level(Point p,int grade) {
        int surveyed=terrain.surveyed(p),top=Column.top(surveyed);
        return Column.wet(surveyed) || Math.abs(top-grade)>1?null:top;
    }

    // Keep clear of every carriageway, its sign and the next route's verge.
    private boolean crowded(Route owner,Point p) {
        for (Route route:routes)
            if (route.mayReach(p,8) && terrain.onRoad(route,p,route==owner?0:2)) return true;
        return false;
    }

    // Timber and hedges stand in soil. A dry-stone wall can also run over bare rock, but nothing is built on sand.
    private boolean soil(Point p,Kind kind) {
        var ground=terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea() || ground.state().is(BlockTags.SAND)) return false;
        return kind==Kind.WALL || RoadBlocks.softVerge(ground.state());
    }

    // ---- building -------------------------------------------------------------------------------------

    boolean build() {
        boolean placed=false;
        for (var entry:boundaries.entrySet()) {
            Point p=entry.getKey();
            if (!terrain.owns(p)) continue;
            var piece=entry.getValue();
            if (!standing(p,piece.ground())) continue;
            BlockState state=switch (piece.kind()) {
                case OAK_FENCE, SPRUCE_FENCE -> fence(p,piece);
                case WALL -> wall(p,piece);
                case HEDGE -> Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT,true);
            };
            var palette=piece.kind()==Kind.WALL?terrain.materials.construction(terrain.quarry(p)):terrain.materials;
            terrain.put(p,piece.ground()+1,state,palette);
            if (piece.kind()==Kind.HEDGE && roll(seed+29,p.x(),p.z(),5)<2 && terrain.level.isEmptyBlock(new BlockPos(p.x(),piece.ground()+2,p.z())))
                terrain.put(p,piece.ground()+2,state,palette);
            placed=true;
        }
        for (var fixture:fixtures) {
            Point p=fixture.p();
            if (!terrain.owns(p)) continue;
            var pos=new BlockPos(p.x(),fixture.y(),p.z());
            var old=terrain.level.getBlockState(pos);
            if (old.hasBlockEntity() || !(old.isAir() || RoadBlocks.canClear(old) || RoadBlocks.naturalGround(old))) continue;
            terrain.put(p,fixture.y(),fixture.state(),fixture.stone());
            placed=true;
        }
        return placed;
    }

    // The boundary sits on firm, natural ground with nothing but plants above it.
    private boolean standing(Point p,int ground) {
        if (!canStand(p,ground)) return false;
        var pos=new BlockPos(p.x(),ground,p.z());
        var above=terrain.level.getBlockState(pos.above());
        if (above.getBlock() instanceof DoublePlantBlock && terrain.level.getBlockState(pos.above(2)).is(above.getBlock()))
            terrain.level.setBlock(pos.above(2),Blocks.AIR.defaultBlockState(),2);
        return true;
    }

    private boolean canStand(Point p,int ground) {
        var pos=new BlockPos(p.x(),ground,p.z());
        var floor=terrain.level.getBlockState(pos);
        if (floor.hasBlockEntity() || !RoadBlocks.naturalGround(floor) || !floor.isFaceSturdy(terrain.level,pos,Direction.UP)
                || terrain.protectedAt(p,ground,ground+3,false)) return false;
        var above=terrain.level.getBlockState(pos.above());
        return !above.hasBlockEntity() && !above.is(BlockTags.LOGS) && (above.isAir() || RoadBlocks.canClear(above));
    }

    // A rail or wall only reaches toward a neighbour that will stand. One on a village street, beside a building
    // or under a tree is never built, so the line ends at a post instead of pointing into the gap.
    private boolean joins(Point p,Boundary piece,Direction side) {
        var at=new Point(p.x()+side.getStepX(),p.z()+side.getStepZ());
        var next=boundaries.get(at);
        if (next==null || next.ground()!=piece.ground() || !canStand(at,next.ground())) return false;
        return piece.kind()==Kind.WALL?next.kind()==Kind.WALL
                :next.kind()==Kind.OAK_FENCE || next.kind()==Kind.SPRUCE_FENCE;
    }

    private BlockState fence(Point p,Boundary piece) {
        var state=(piece.kind()==Kind.OAK_FENCE?Blocks.OAK_FENCE:Blocks.SPRUCE_FENCE).defaultBlockState();
        return state.setValue(FenceBlock.NORTH,joins(p,piece,Direction.NORTH)).setValue(FenceBlock.SOUTH,joins(p,piece,Direction.SOUTH))
                .setValue(FenceBlock.EAST,joins(p,piece,Direction.EAST)).setValue(FenceBlock.WEST,joins(p,piece,Direction.WEST));
    }

    // A dry-stone wall: mossy where it is old, with a raised stone wherever the line turns or ends.
    private BlockState wall(Point p,Boundary piece) {
        boolean n=joins(p,piece,Direction.NORTH),s=joins(p,piece,Direction.SOUTH),e=joins(p,piece,Direction.EAST),w=joins(p,piece,Direction.WEST);
        boolean straight=n && s && !e && !w || e && w && !n && !s;
        var block=roll(seed+31,p.x(),p.z(),100)<35?Blocks.MOSSY_COBBLESTONE_WALL:Blocks.COBBLESTONE_WALL;
        return block.defaultBlockState().setValue(WallBlock.UP,!straight)
                .setValue(BlockStateProperties.NORTH_WALL,side(n)).setValue(BlockStateProperties.SOUTH_WALL,side(s))
                .setValue(BlockStateProperties.EAST_WALL,side(e)).setValue(BlockStateProperties.WEST_WALL,side(w));
    }

    private static WallSide side(boolean joined) { return joined?WallSide.LOW:WallSide.NONE; }
}
