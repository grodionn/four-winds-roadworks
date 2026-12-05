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
 *
 * <p>With the road styles on ({@link RoadConfig#styles}), the boundaries follow the country and the builders' habits of
 * the area, savanna fences close into paddocks, imperial highways get dressed milestones with distances, a village
 * gate gets a name board, and {@link RoadsideDressing} adds the rest of the roadside.
 */
final class RoadsideFurniture {
    /** A boundary: a timber fence, a dry-stone wall, a hedge, or a short stub of sandstone wall in the desert. */
    enum Kind { FENCE, WALL, HEDGE, STUB }
    /** A run of boundary: what it is built of. {@code area} picks the wall stone; null builds today's cobble. */
    private record Run(Kind kind,Block block,RegionCharacter area,boolean low,boolean paddock) {}
    private record Boundary(Kind kind,int ground,Block block,RegionCharacter area,boolean low) {}
    private record Fixture(Point p,int y,BlockState state,RoadMaterials stone) {}
    private record Post(Point p,int across,int ground) {}
    private static final int CELL=24, MILE=128, GATE_SET=5;
    final RoadTerrain terrain;
    final List<Route> routes;
    final long seed;
    private final boolean styled;
    private final Map<Point,Boundary> boundaries=new HashMap<>();
    private final List<Fixture> fixtures=new ArrayList<>();
    private final Set<Point> gateways=new HashSet<>();
    private final RoadsideDressing dressing;
    private final int minX,minZ,maxX,maxZ;

    RoadsideFurniture(RoadTerrain terrain,List<Route> routes) { this(terrain,routes,List.of()); }

    /** {@code signs}: the signposts in and beside this chunk, which the lamps before a village keep clear of. */
    RoadsideFurniture(RoadTerrain terrain,List<Route> routes,List<Signpost> signs) {
        this.terrain=terrain;
        this.routes=routes;
        seed=terrain.level.getSeed();
        styled=RoadConfig.styles();
        var chunk=terrain.level.getCenter();
        minX=chunk.getMinBlockX();minZ=chunk.getMinBlockZ();maxX=chunk.getMaxBlockX();maxZ=chunk.getMaxBlockZ();
        dressing=styled?new RoadsideDressing(this,signs):null;
        for (Route route:routes) {
            if (route.first().kind()==Route.End.PIXIES || route.last().kind()==Route.End.PIXIES) continue;
            boolean ew=route.eastWest();
            int lo=(ew?chunk.getMinBlockX():chunk.getMinBlockZ())-2,hi=(ew?chunk.getMaxBlockX():chunk.getMaxBlockZ())+2;
            for (int side=-1;side<=1;side+=2) fence(route,side,lo,hi);
            if (route.width()>=4) milestones(route,lo,hi);
            if (route.first().kind()==Route.End.VILLAGE) gate(route,true);
            if (route.last().kind()==Route.End.VILLAGE) gate(route,false);
        }
        if (dressing!=null) for (Route route:routes) {
            if (route.first().kind()==Route.End.PIXIES || route.last().kind()==Route.End.PIXIES) continue;
            boolean ew=route.eastWest();
            dressing.plan(route,ew?chunk.getMinBlockX():chunk.getMinBlockZ(),ew?chunk.getMaxBlockX():chunk.getMaxBlockZ());
        }
    }

    /** Carriageway tiles under a gate beam keep a lower headroom when the road is tidied before lighting. */
    boolean gateway(Point p) { return gateways.contains(p); }

    // Plan only around this chunk. The margin lets a post see whether its neighbour joins it.
    boolean near(Point p,int margin) {
        return p.x()>=minX-margin && p.x()<=maxX+margin && p.z()>=minZ-margin && p.z()<=maxZ+margin;
    }

    // ---- planning -------------------------------------------------------------------------------------

    private void fence(Route route,int side,int lo,int hi) {
        var lane=terrain.survey(route);
        Post last=null;
        Run lastRun=null;
        for (int t=lo;t<=hi;t++) {
            Run run=segment(route,t,side);
            boolean open=run!=null && rural(route,t);
            Post post=open?post(route,t,side,run.kind()):null;
            // A savanna fence turns away from the road where it ends, closing the corner of a paddock. The arm is
            // worked out from the plan alone, even when its first post lies beyond this chunk's margin.
            if (open && run.paddock()) {
                boolean end=!run.equals(segment(route,t+1,side)),start=!run.equals(segment(route,t-1,side));
                Post anchor=end || start?(post!=null?post:anchor(route,t,side)):null;
                if (anchor!=null && end) paddock(route,t,side,run,anchor,1);
                if (anchor!=null && start) paddock(route,t,side,run,anchor,-1);
            }
            if (post==null) { last=null; continue; }
            boundaries.put(post.p(),boundary(run,post.ground()));
            // A stepped line needs one more post on the outside of the bend to stay joined.
            if (last!=null && lastRun.kind()==run.kind() && lastRun.block()==run.block() && Math.abs(post.across()-last.across())==1) {
                boolean outward=(post.across()-last.across())*side>0;
                Point corner=outward?lane.point(t-1,post.across()):lane.point(t,last.across());
                int row=outward?t-1:t;
                Integer ground=near(corner,2)?level(corner,grade(route,row)):null;
                if (ground!=null && !crowded(route,corner) && soil(corner,run.kind())) boundaries.put(corner,boundary(run,ground));
            }
            last=post;
            lastRun=run;
        }
    }

    private static Boundary boundary(Run run,int ground) { return new Boundary(run.kind(),ground,run.block(),run.area(),run.low()); }

    // A few posts going straight out from the last post of a run, on the level, as long as the ground allows. The
    // arm stops at the first post that cannot stand, so it never leaves a lone post in a field.
    private void paddock(Route route,int t,int side,Run run,Post end,int towards) {
        long salt=seed^(route.route()*0x2545f4914f6cdd1dL)^(side>0?0x6a09e667L:0x3c6ef372L);
        if (roll(salt,t,towards,100)>=65) return;
        int length=2+roll(salt+1,t,towards,4);
        var lane=terrain.survey(route);
        int grade=grade(route,t);
        for (int k=1;k<=length;k++) {
            Point p=lane.point(t,end.across()+k*side);
            if (!inRegion(p)) return;
            Integer ground=level(p,grade);
            if (ground==null || ground!=end.ground() || crowded(route,p) || !soil(p,Kind.FENCE)) return;
            if (near(p,2)) boundaries.put(p,boundary(run,ground));
        }
    }

    // The last post of a run, wherever it lies within the blocks this chunk can see.
    private Post anchor(Route route,int t,int side) {
        var lane=terrain.survey(route);
        int grade=grade(route,t);
        int across=boundaryColumn(route,t,side);
        Point p=lane.point(t,across);
        if (!inRegion(p)) return null;
        Integer ground=level(p,grade);
        if (ground==null || level(lane.point(t,across-side),grade)==null || crowded(route,p) || !soil(p,Kind.FENCE)) return null;
        return new Post(p,across,ground);
    }

    /** True for a point in the chunk being decorated or one of its eight neighbours, the blocks this feature can read. */
    boolean inRegion(Point p) {
        var chunk=terrain.level.getCenter();
        return Math.abs((p.x()>>4)-RoadGame.chunkX(chunk))<=1 && Math.abs((p.z()>>4)-RoadGame.chunkZ(chunk))<=1;
    }

    /** The column beside the road that field boundaries follow: one verge column stays open, two on an imperial road. */
    int boundaryColumn(Route route,int t,int side) {
        int gap=styled && terrain.character(route).imperial()?3:2;
        return terrain.finish.laneEdge(route,t,side)+gap*side;
    }

    private Post post(Route route,int t,int side,Kind kind) {
        var lane=terrain.survey(route);
        int grade=grade(route,t);
        // One verge column stays open between the carriageway and the boundary.
        int across=boundaryColumn(route,t,side);
        Point p=lane.point(t,across);
        if (!near(p,2)) return null;
        Integer ground=level(p,grade);
        if (ground==null || level(lane.point(t,across-side),grade)==null || crowded(route,p) || !soil(p,kind)) return null;
        return new Post(p,across,ground);
    }

    // Boundaries come in runs of a few dozen blocks with ragged ends, and their kind changes from run to run.
    private Run segment(Route route,int t,int side) {
        int id=route.route();
        long salt=seed^(id*0x632be59bd9b4e019L)^(route.eastWest()?60013L:70001L)^(side>0?0x5bd1e995L:0);
        int phase=roll(salt,id,side,CELL);
        int cell=Math.floorDiv(t+phase,CELL),at=Math.floorMod(t+phase,CELL);
        if (at<roll(salt+13,cell,side,6) || at>CELL-1-roll(salt+17,cell,side,6)) return null;
        int pick=roll(salt+7,cell,side,100);
        int wide=route.width()<=3?0:route.width()<5?1:2;
        int fences=route.width()<=3?40:route.width()<5?30:20;
        int walls=route.width()<=3?10:route.width()<5?20:25;
        int hedges=route.width()<=3?25:route.width()<5?15:10;
        int woodRoll=roll(salt+23,cell,side,3);
        if (styled) return styledSegment(route,salt,cell,phase,at,pick,wide,woodRoll,fences,walls,hedges);
        Block wood=woodRoll==0?Blocks.SPRUCE_FENCE:Blocks.OAK_FENCE;
        if (pick<fences) return new Run(Kind.FENCE,wood,null,false,false);
        if (pick<fences+walls) return new Run(Kind.WALL,null,null,false,false);
        // TerraFirmaCraft leaves need a living tree. Its lanes get a timber fence instead.
        if (pick<fences+walls+hedges) return terrain.materials.usesLanterns()?new Run(Kind.HEDGE,Blocks.OAK_LEAVES,null,false,false)
                :new Run(Kind.FENCE,Blocks.SPRUCE_FENCE,null,false,false);
        return null;
    }

    // The mix and the materials of a run follow the country at its middle and the habits of the area.
    private Run styledSegment(Route route,long salt,int cell,int phase,int at,int pick,int wide,int woodRoll,int fences,int walls,int hedges) {
        var look=terrain.character(route);
        if (look.importance()==RouteImportance.ANCIENT) return null;
        int mid=cell*CELL-phase+CELL/2;
        RoadStyle style=look.style(mid);
        RegionCharacter area=look.region(mid);
        boolean lanterns=terrain.materials.usesLanterns();
        Block wood=area.fence(woodRoll),hedge=Blocks.OAK_LEAVES;
        boolean low=false,paddock=false;
        switch (style) {
            case SAVANNA -> {
                fences=new int[]{45,40,35}[wide]; walls=3; hedges=0;
                wood=Blocks.ACACIA_FENCE;
                paddock=look.importance()==RouteImportance.MAIN || look.importance()==RouteImportance.ORDINARY;
            }
            case SNOWY, DEEP_FOREST -> {
                fences=new int[]{30,25,20}[wide]; walls=new int[]{4,5,6}[wide]; hedges=0;
                wood=woodRoll==0?Blocks.DARK_OAK_FENCE:Blocks.SPRUCE_FENCE;
            }
            case CHERRY -> {
                fences=new int[]{35,30,25}[wide]; walls=new int[]{8,12,15}[wide]; hedges=8;
                wood=BlockIds.or("minecraft:cherry_fence",Blocks.BIRCH_FENCE);
                hedge=BlockIds.or("minecraft:cherry_leaves",Blocks.OAK_LEAVES);
            }
            case JUNGLE -> {
                fences=new int[]{25,20,15}[wide]; walls=3; hedges=10;
                wood=BlockIds.or("minecraft:bamboo_fence",Blocks.JUNGLE_FENCE);
                hedge=Blocks.JUNGLE_LEAVES;
            }
            case WETLAND -> { fences=6; walls=0; hedges=new int[]{18,15,12}[wide]; low=true; }
            case DESERT, BADLANDS -> {
                // Bare country: now and then the stub of an old sandstone wall, a few blocks long.
                if (pick>=8 || !lanterns) return null;
                int from=7+roll(salt+19,cell,0,8),length=2+roll(salt+29,cell,0,3);
                if (at<from || at>=from+length) return null;
                return new Run(Kind.STUB,style==RoadStyle.BADLANDS?Blocks.RED_SANDSTONE_WALL:Blocks.SANDSTONE_WALL,null,false,false);
            }
            default -> {}
        }
        // TerraFirmaCraft has only some of the woods.
        if (!terrain.materials.supports(wood)) wood=woodRoll==0?Blocks.SPRUCE_FENCE:Blocks.OAK_FENCE;
        if (pick<fences) return new Run(Kind.FENCE,wood,area,false,paddock);
        if (pick<fences+walls) return new Run(Kind.WALL,null,area,false,false);
        if (pick<fences+walls+hedges) return lanterns?new Run(Kind.HEDGE,hedge,area,low,false)
                :new Run(Kind.FENCE,Blocks.SPRUCE_FENCE,area,false,false);
        return null;
    }

    /** The row phase of a road's milestones, every {@link #MILE} rows. */
    int milePhase(Route road) {
        long salt=seed^(road.route()*0x632be59bd9b4e019L)^(road.eastWest()?81239L:91019L);
        return roll(salt,road.route(),3,MILE);
    }

    /** True when a milestone may stand in row t of this road. */
    boolean mileRow(Route road,int t) { return road.width()>=4 && Math.floorMod(t-milePhase(road),MILE)==0; }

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
            if (styled && dressing.milestone(road,t,side,p,ground,stone)) continue;
            fixtures.add(new Fixture(p,ground+1,Blocks.STONE_BRICK_WALL.defaultBlockState().setValue(WallBlock.UP,true),stone));
        }
    }

    // A timber gate a few blocks before the first street: two posts, a beam with a ridge of boards and knee braces.
    private void gate(Route spur,boolean first) {
        if (styled) dressing.nameBoard(spur,first,GATE_SET);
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
        // With the road styles the gate is built of the area's timber, or the country's own.
        var timber=styled?dressing.timber(terrain.character(spur),t):null;
        Block slab=timber==null?Blocks.SPRUCE_SLAB:timber.slab(),stairs=timber==null?Blocks.SPRUCE_STAIRS:timber.stairs();
        for (int i=0;i<2;i++) {
            Point p=lane.point(t,i==0?left:right);
            for (int y=feet[i]+1;y<=grade+4;y++) fixtures.add(new Fixture(p,y,post(timber,Direction.Axis.Y),wood));
        }
        for (int off=left;off<=right;off++) {
            Point p=lane.point(t,off);
            fixtures.add(new Fixture(p,grade+5,post(timber,across),wood));
            fixtures.add(new Fixture(p,grade+6,slab.defaultBlockState(),wood));
            if (off>left && off<right) gateways.add(p);
        }
        for (int side=-1;side<=1;side+=2) {
            Direction toPost=RoadBlocks.direction(!spur.eastWest(),side);
            fixtures.add(new Fixture(lane.point(t,side<0?left+1:right-1),grade+4,stairs.defaultBlockState()
                    .setValue(StairBlock.HALF,Half.TOP).setValue(StairBlock.FACING,toPost),wood));
        }
        if (terrain.materials.usesLanterns())
            fixtures.add(new Fixture(lane.point(t,(left+right)/2),grade+4,
                    Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING,true),wood));
    }

    private static BlockState post(RoadsideDressing.Timber timber,Direction.Axis axis) {
        return timber==null?RoadBlocks.timber(axis):timber.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis);
    }

    // Open country only: no bridge approach, crossroads, turning or wayside stop close by.
    boolean rural(Route route,int t) {
        if (!route.contains(t) || terrain.survey(route).anchored(t)) return false;
        var lane=terrain.survey(route);
        for (int d=-4;d<=4;d++) if (lane.raised(t+d)) return false;
        // Leave room for the signposts, the gate and the crossroads at either end, and for a wayside stop.
        if (route.fromStop(t)<=24) return false;
        for (int station:RoadsideStop.stations(seed,terrain.network.tfc,route,t)) if (Math.abs(t-station)<=12) return false;
        return true;
    }

    int grade(Route route,int t) { return terrain.survey(route).grade(t); }

    // The original ground beside the road, if it is dry and within a block of the road surface.
    Integer level(Point p,int grade) {
        int surveyed=terrain.surveyed(p),top=Column.top(surveyed);
        return Column.wet(surveyed) || Math.abs(top-grade)>1?null:top;
    }

    // Keep clear of every carriageway, its sign and the next route's verge.
    boolean crowded(Route owner,Point p) {
        for (Route route:routes)
            if (route.mayReach(p,8) && (terrain.onRoad(route,p,route==owner?0:2) || terrain.finish.ditchedAt(route,p)))
                return true;  // an imperial ditch (styles on only) can reach the first verge column on a diagonal
        return false;
    }

    /** True where a field boundary, a corner post or a paddock post is planned. */
    boolean boundaryAt(Point p) { return boundaries.containsKey(p); }

    /** True where the boundary at p is a timber fence. */
    boolean fenceAt(Point p) {
        var b=boundaries.get(p);
        return b!=null && b.kind()==Kind.FENCE;
    }

    // Timber and hedges stand in soil. A dry-stone wall can also run over bare rock, but nothing is built on sand,
    // except the stub of a sandstone wall in the desert.
    private boolean soil(Point p,Kind kind) {
        var ground=terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea()) return false;
        if (kind==Kind.STUB) return true;
        if (ground.state().is(BlockTags.SAND)) return false;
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
                case FENCE -> fence(p,piece);
                case WALL, STUB -> wall(p,piece);
                case HEDGE -> piece.block().defaultBlockState().setValue(LeavesBlock.PERSISTENT,true);
            };
            var palette=piece.kind()==Kind.WALL?terrain.materials.construction(terrain.quarry(p)):terrain.materials;
            terrain.put(p,piece.ground()+1,state,palette);
            if (piece.kind()==Kind.HEDGE && !piece.low() && roll(seed+29,p.x(),p.z(),5)<2
                    && terrain.level.isEmptyBlock(new BlockPos(p.x(),piece.ground()+2,p.z())))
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
        if (dressing!=null) placed|=dressing.build();
        return placed;
    }

    // The boundary sits on firm, natural ground with nothing but plants above it.
    boolean standing(Point p,int ground) {
        if (!canStand(p,ground)) return false;
        var pos=new BlockPos(p.x(),ground,p.z());
        var above=terrain.level.getBlockState(pos.above());
        if (above.getBlock() instanceof DoublePlantBlock && terrain.level.getBlockState(pos.above(2)).is(above.getBlock()))
            terrain.level.setBlock(pos.above(2),Blocks.AIR.defaultBlockState(),2);
        return true;
    }

    boolean canStand(Point p,int ground) {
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
        if (next==null || next.ground()!=piece.ground() || !(styled?built(at,next.ground()) || canStand(at,next.ground())
                :canStand(at,next.ground()))) return false;
        return piece.kind()==Kind.WALL || piece.kind()==Kind.STUB?next.kind()==Kind.WALL || next.kind()==Kind.STUB
                :next.kind()==Kind.FENCE;
    }

    // A neighbour built already, in this chunk or the next, stands: both posts of a pair then join each other
    // whichever is built first. (0.3.1 asked only canStand, which a built post fails, so its rails were one-sided.)
    private boolean built(Point p,int ground) {
        var block=terrain.level.getBlockState(new BlockPos(p.x(),ground+1,p.z())).getBlock();
        return block instanceof FenceBlock || block instanceof WallBlock;
    }

    private BlockState fence(Point p,Boundary piece) {
        var state=piece.block().defaultBlockState();
        return state.setValue(FenceBlock.NORTH,joins(p,piece,Direction.NORTH)).setValue(FenceBlock.SOUTH,joins(p,piece,Direction.SOUTH))
                .setValue(FenceBlock.EAST,joins(p,piece,Direction.EAST)).setValue(FenceBlock.WEST,joins(p,piece,Direction.WEST));
    }

    // A dry-stone wall: mossy where it is old, with a raised stone wherever the line turns or ends.
    private BlockState wall(Point p,Boundary piece) {
        boolean n=joins(p,piece,Direction.NORTH),s=joins(p,piece,Direction.SOUTH),e=joins(p,piece,Direction.EAST),w=joins(p,piece,Direction.WEST);
        boolean straight=n && s && !e && !w || e && w && !n && !s;
        int moss=roll(seed+31,p.x(),p.z(),100);
        var block=piece.kind()==Kind.STUB?piece.block():piece.area()!=null?piece.area().wall(moss)
                :moss<35?Blocks.MOSSY_COBBLESTONE_WALL:Blocks.COBBLESTONE_WALL;
        return block.defaultBlockState().setValue(WallBlock.UP,!straight)
                .setValue(BlockStateProperties.NORTH_WALL,side(n)).setValue(BlockStateProperties.SOUTH_WALL,side(s))
                .setValue(BlockStateProperties.EAST_WALL,side(e)).setValue(BlockStateProperties.WEST_WALL,side(w));
    }

    private static WallSide side(boolean joined) { return joined?WallSide.LOW:WallSide.NONE; }
}
