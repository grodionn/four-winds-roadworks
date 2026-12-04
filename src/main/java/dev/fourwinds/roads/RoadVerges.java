package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Blocks;
import static dev.fourwinds.roads.RoadLayout.*;

/** The ground beside the road: banks graded to meet it, and walls where water or a steep bank needs one. */
final class RoadVerges {
    static final int WIDTH=6, EMBANKMENT=8;

    record Shoulder(Point p,RoadTerrain.RoadColumn ground,int y) {
        void build(RoadTerrain terrain) { terrain.blendShoulder(p,ground,y); }
    }

    record Wall(Point p,int bottom,int top,boolean retaining) {
        void build(RoadTerrain terrain) {
            if (retaining) terrain.faceBank(p,bottom,top);
            else terrain.sealSide(p,bottom,top);
        }
    }

    private RoadVerges() {}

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
        if (y == ground.y() || terrain.protectedAt(p, Math.min(y,ground.y()) - 1, Math.max(y,ground.y()) + 2, false)) return null;
        return new Shoulder(p, ground, y);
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
                        bank=new Wall(p,y+1,Math.min(y+3,outer.y()-1),true);
                }
            }
        }
        return high<low ? bank : new Wall(p,low,high,false);
    }
}
