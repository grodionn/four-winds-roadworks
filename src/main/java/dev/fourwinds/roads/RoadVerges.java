package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/** The ground beside the road: banks graded to meet it, and walls where water or a steep bank needs one. */
final class RoadVerges {
    static final int WIDTH=6, EMBANKMENT=8;

    /** A change to the ground beside the road, planned before any of the chunk is graded. */
    interface Shoulder {
        void build(RoadTerrain terrain);
    }

    /** A bank graded to meet the road. With road styles on, snow that lay on it is laid again on the new bank. */
    record Bank(Point p,RoadTerrain.RoadColumn ground,int y,boolean styled) implements Shoulder {
        @Override public void build(RoadTerrain terrain) {
            boolean snow=styled && terrain.level.getBlockState(new BlockPos(p.x(),ground.y()+1,p.z())).is(Blocks.SNOW);
            terrain.blendShoulder(p,ground,y);
            if (snow && terrain.level.getBlockState(new BlockPos(p.x(),y,p.z()))==ground.state()) snow(terrain,p,y);
        }
    }

    /**
     * A dry ditch beside an imperial highway, one block deep: the turf (or, in patches, coarse earth) sinks one block
     * and whatever small plant or snow grew on it goes down with it. Planned only where the ground and what lies
     * around it allow it ({@link #ditch}).
     */
    record Ditch(Point p,RoadTerrain.RoadColumn ground,boolean coarse) implements Shoulder {
        @Override public void build(RoadTerrain terrain) {
            var level=terrain.level;
            var top=new BlockPos(p.x(),ground.y(),p.z());
            if (level.getBlockState(top)!=ground.state()) return;
            var above=level.getBlockState(top.above());
            boolean snow=above.is(Blocks.SNOW);
            BlockState plant=!snow && keepsPlant(above)?above:null;
            if (above.getBlock() instanceof DoublePlantBlock && level.getBlockState(top.above(2)).is(above.getBlock()))
                level.setBlock(top.above(2),Blocks.AIR.defaultBlockState(),2);
            if (!above.isAir()) level.setBlock(top.above(),Blocks.AIR.defaultBlockState(),2);
            level.setBlock(top,Blocks.AIR.defaultBlockState(),2);
            BlockState bottom=ground.state();
            if (coarse && terrain.materials.supports(Blocks.COARSE_DIRT))
                bottom=RoadMaterials.withSoil(terrain.materials.state(Blocks.COARSE_DIRT.defaultBlockState()),terrain.materials.localSoil(ground.state()));
            level.setBlock(top.below(),bottom,2);
            if (snow) snow(terrain,p,ground.y()-1);
            else if (plant!=null && plant.canSurvive(level,top)) level.setBlock(top,plant,2);
        }

        private static boolean keepsPlant(BlockState state) {
            return state.is(RoadVersion.SHORT_GRASS) || state.is(Blocks.FERN) || state.is(BlockTags.SMALL_FLOWERS);
        }
    }

    record Wall(Point p,int bottom,int top,boolean retaining,Block stone) {
        void build(RoadTerrain terrain) {
            if (retaining) terrain.faceBank(p,bottom,top,stone);
            else terrain.sealSide(p,bottom,top);
        }
    }

    private RoadVerges() {}

    // A layer of snow on the new surface at y, where it can lie.
    private static void snow(RoadTerrain terrain,Point p,int y) {
        var pos=new BlockPos(p.x(),y+1,p.z());
        var snow=Blocks.SNOW.defaultBlockState();
        if (terrain.level.getBlockState(pos).isAir() && snow.canSurvive(terrain.level,pos)) terrain.level.setBlock(pos,snow,2);
    }

    /** How far the bank at a point has to rise or fall to meet the road, or null where it stays as it is. */
    static Shoulder shoulder(RoadTerrain terrain,List<Route> routes,Point p) {
        Route nearest=null;
        int distance = WIDTH + 1, edgeOffset = 0;
        for (Route route:routes) {
            int t=route.along(p);
            if (!route.contains(t) || !route.mayReach(p,2+WIDTH)) continue;
            int offset=terrain.survey(route).offset(p);
            int d=-terrain.finish.depth(route,t,offset);
            if (d <= 0) return null;
            if (d < distance) {
                distance = d;
                nearest=route;
                edgeOffset = terrain.finish.edge(route,t,Integer.signum(offset));
            }
        }
        if (nearest == null) return null;
        int t=nearest.along(p);
        var survey=terrain.survey(nearest);
        Point edge=survey.point(t, edgeOffset);
        if (terrain.finish.styled) {
            // An imperial ditch is decided from the plan, the survey and this column alone. The road's edge and spine
            // may lie in the next chunk, built or not yet, so their blocks are not read for it.
            var rows=terrain.finish.rows(nearest);
            if (rows.imperial && rows.ditched(t,survey.offset(p))) {
                var ground=terrain.column(p);
                int deck=survey.grade(t),surveyed=terrain.surveyed(edge);
                if (!ground.valid() || ground.water() || ground.sea() || !ground.state().is(RoadBlocks.GROUND)
                        || ground.y()!=deck || Column.wet(surveyed) || Column.wet(terrain.surveyed(survey.point(t,0)))
                        || Column.top(surveyed)-deck<-EMBANKMENT || Column.top(surveyed)-deck>9 || survey.raised(t)) return null;
                return ditch(terrain,nearest,p,ground,deck);
            }
        }
        var ground = terrain.column(p);
        var roadEdge = terrain.column(edge);
        var spine=terrain.column(survey.point(t,0));
        if (!ground.valid() || !roadEdge.valid() || ground.water() || roadEdge.water() || ground.sea() || roadEdge.sea()
                || spine.water() || spine.sea() || !ground.state().is(RoadBlocks.GROUND)) return null;
        int deck=survey.grade(t),surveyed=terrain.surveyed(edge);
        if (Column.wet(surveyed)) return null;
        int edgeCut=Column.top(surveyed)-deck;
        if (edgeCut<-EMBANKMENT || edgeCut>9 || survey.raised(t)) return null;
        boolean soil=RoadBlocks.softVerge(ground.state()) || ground.state().is(BlockTags.SAND)
                || ground.state().is(Blocks.GRAVEL) || RoadMaterials.quarry(ground.state())!=null && !RoadBlocks.rockSurface(ground.state());
        int y=RoadLayout.bankHeight(distance,ground.y(),deck,soil);
        int fill=deck-ground.y();
        // Across a hollow the road runs on an earth bank. Its sides fall one in one, and a little steeper
        // where it is high, so the toe always meets the meadow within the verge.
        if (soil && fill>4 && fill<=EMBANKMENT)
            y=Math.max(ground.y(),deck-Math.max(distance,(distance*fill+WIDTH-1)/WIDTH));
        if (nearest.width()<5) {
            // On a gentle cross-slope a lane leaves its verge alone. In a real cutting it gets the same
            // batter as a main road, so the bank does not stand as a wall beside the track.
            if (y>ground.y() && distance>3 && fill<=3) return null;
            if (y<ground.y() && edgeCut<2) y=distance<=2?Math.max(y,ground.y()-1):ground.y();
        }
        // A verge at the road's own level stays as it is, unless an imperial highway has its ditch there.
        if (y == ground.y()) return terrain.finish.styled?ditch(terrain,nearest,p,ground,deck):null;
        if (terrain.protectedAt(p, Math.min(y,ground.y()) - 1, Math.max(y,ground.y()) + 2, false)) return null;
        return new Bank(p, ground, y, terrain.finish.styled);
    }

    /**
     * The ditch an imperial highway has at a point, or null. Where its ditch runs is planned along the road from the
     * route and the undecorated ground ({@link RoadFinish.Rows#ditched}); here the point itself must be dry turf or earth
     * on firm ground, with nothing standing on it but small plants or snow, and no water or hollow beside it.
     */
    private static Shoulder ditch(RoadTerrain terrain,Route route,Point p,RoadTerrain.RoadColumn ground,int deck) {
        var rows=terrain.finish.rows(route);
        if (!rows.imperial || ground.y()!=deck) return null;
        int t=route.along(p),offset=rows.survey.offset(p),side=Integer.signum(offset);
        if (!rows.ditched(t,offset)) return null;
        var state=ground.state();
        if (!RoadBlocks.softVerge(state) || state.is(BlockTags.SAND) || RoadCompat.hasBlockEntity(state)) return null;
        var level=terrain.level;
        var top=new BlockPos(p.x(),ground.y(),p.z());
        var bottom=level.getBlockState(top.below());
        var bed=level.getBlockState(top.below(2));
        if (!RoadBlocks.naturalGround(bottom) || RoadCompat.hasBlockEntity(bottom) || !bottom.isFaceSturdy(level,top.below(),Direction.UP)
                || !bed.isFaceSturdy(level,top.below(2),Direction.UP)) return null;
        var above=level.getBlockState(top.above());
        if (!above.isAir() && (RoadCompat.hasBlockEntity(above) || Trees.woody(above) || above.is(BlockTags.LEAVES)
                || !RoadBlocks.canClear(above))) return null;
        // Water beside it: read in this chunk only. A neighbour may or may not have decorated yet (a spring, a
        // waterlogged block), so a column there counts by the plan alone, which already keeps ditches off wet rows.
        for (var face:Direction.Plane.HORIZONTAL) {
            var beside=top.relative(face);
            if (!terrain.owns(new Point(beside.getX(),beside.getZ()))) continue;
            for (int dy=-1;dy<=1;dy++) if (!level.getFluidState(beside.above(dy)).isEmpty()) return null;
        }
        // The banks of the ditch: the verge on one side and the field on the other stand firm at the road's level. A
        // bank that is part of the ditch itself (where the ditch steps sideways) is planned, not read, and a bank in
        // another chunk was checked by the plan alone, since that chunk may already have dug its own part.
        var across=RoadBlocks.direction(!route.eastWest(),1);
        for (int s=-1;s<=1;s+=2) {
            var bank=top.relative(across,s);
            if (rows.ditched(t,offset+s) || !terrain.owns(new Point(bank.getX(),bank.getZ()))) continue;
            if (level.getBlockState(bank).isAir() || !level.getFluidState(bank).isEmpty()) return null;
        }
        if (terrain.protectedAt(p,ground.y()-2,ground.y()+2,false)) return null;
        boolean coarse=blotch(terrain.level.getSeed()^(route.route()*0x9e3779b97f4a7c15L)^(side>0?6271L:8191L),t,0)>68;
        return new Ditch(p,ground,coarse);
    }

    /** The wall at a point beside the road that holds back water or a steep bank, or null. */
    static Wall wall(RoadTerrain terrain,List<Route> routes,Point p) {
        int low=Integer.MAX_VALUE, high=Integer.MIN_VALUE;
        Wall bank=null;
        for (Route route:routes) {
            if (!route.mayReach(p,4)) continue;
            int t=route.along(p);
            int distance=terrain.finish.depth(route,t,terrain.survey(route).offset(p));
            if (distance>=0 && route.contains(t)) return null;
            if (distance<-1) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                Point neighbor=new Point(p.x()+side.getStepX(),p.z()+side.getStepZ());
                if (!terrain.onRoad(route,neighbor,0)) continue;
                var ground=terrain.column(neighbor);
                if (!ground.valid() || ground.sea()) continue;
                int y=terrain.grade(route,neighbor);
                if (ground.needsTunnel(y)) {
                    low=Math.min(low,y);
                    high=Math.max(high,y+RoadTerrain.TUNNEL_HEIGHT+1);
                } else if (route.width()==5) {
                    var outer=terrain.column(p);
                    if (outer.valid() && !outer.water() && outer.y()>=y+2 && outer.y()<=y+6)
                        bank=new Wall(p,y+1,Math.min(y+3,outer.y()-1),true,facing(terrain,route,t));
                }
            }
        }
        return high<low ? bank : new Wall(p,low,high,false,Blocks.COBBLESTONE);
    }

    // The stone a bank is faced with: cobbles, or with road styles on, sandstone in sand country.
    private static Block facing(RoadTerrain terrain,Route route,int t) {
        if (!terrain.finish.styled) return Blocks.COBBLESTONE;
        var style=terrain.finish.rows(route).style(t);
        if (style==RoadStyle.DESERT) return Blocks.SANDSTONE;
        if (style==RoadStyle.BADLANDS) return Blocks.RED_SANDSTONE;
        return Blocks.COBBLESTONE;
    }
}
