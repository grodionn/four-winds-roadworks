package dev.fourwinds.roads;

import dev.fourwinds.roads.SiteDrawing.Facing;
import dev.fourwinds.roads.SiteDrawing.Part;
import dev.fourwinds.roads.SiteDrawing.Piece;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import static dev.fourwinds.roads.RoadLayout.Point;

/**
 * The roadside sites' drawings, checked without the game: every door and bed is whole, the inn's roof closes over its
 * room, no flame stands beside anything that burns, no part floats, every well's water is held in stone, every
 * building fits in a chunk; and a pass is found only where a road climbs to a real top.
 */
final class SiteCheck {
    private SiteCheck() {}

    static void check() {
        for (int a=SiteDrawing.INN_MIN_SETBACK;a<=SiteDrawing.INN_MAX_SETBACK;a++) {
            var inn=SiteDrawing.inn(a);
            common("inn "+a,inn);
            closedRoom(inn,a);
        }
        for (int v=0;v<4;v++) common("well "+v,SiteDrawing.well((v&1)!=0,(v&2)!=0));
        for (int v=0;v<4;v++) common("shrine "+v,SiteDrawing.shrine((v&1)!=0,(v&2)!=0));
        common("cairn",SiteDrawing.cairn());
        common("camp",SiteDrawing.camp());
        common("board",SiteDrawing.board());
        int[] camp=SiteDrawing.bounds(SiteDrawing.camp());
        // The camp takes the place of a shelter, so it keeps to the shelter's footprint.
        assert camp[0]>=-WaysidePlan.half(true) && camp[1]<=WaysidePlan.half(true) && camp[2]>=0 && camp[3]<=WaysidePlan.back(true);
        checkPasses();
    }

    private static int[] step(Facing f) {
        return switch (f) {
            case U_POS -> new int[]{1,0};
            case U_NEG -> new int[]{-1,0};
            case V_POS -> new int[]{0,1};
            case V_NEG -> new int[]{0,-1};
            case NONE -> new int[]{0,0};
        };
    }

    private static Part at(Map<Long,Part> map,int u,int v,int h) { return map.get(SiteDrawing.key(u,v,h)); }

    private static void common(String name,List<Part> parts) {
        var map=SiteDrawing.byPosition(parts);
        // The building fits in one chunk; its yard may reach into the next.
        int[] b=SiteDrawing.bounds(parts.stream().filter(p->!p.yard()).toList());
        assert b[1]-b[0]<16 && b[3]-b[2]<16:name+" does not fit in a chunk";
        for (var p:parts) {
            switch (p.piece()) {
                case DOOR_LOW -> {
                    var up=at(map,p.u(),p.v(),p.h()+1);
                    assert up!=null && up.piece()==Piece.DOOR_HIGH && up.facing()==p.facing():name+": door without its upper half";
                }
                case DOOR_HIGH -> {
                    var down=at(map,p.u(),p.v(),p.h()-1);
                    assert down!=null && down.piece()==Piece.DOOR_LOW:name+": door without its lower half";
                }
                case BED_FOOT -> {
                    int[] s=step(p.facing());
                    var head=at(map,p.u()+s[0],p.v()+s[1],p.h());
                    assert p.facing()!=Facing.NONE && head!=null && head.piece()==Piece.BED_HEAD && head.facing()==p.facing():name+": half a bed";
                }
                case BED_HEAD -> {
                    int[] s=step(p.facing());
                    var foot=at(map,p.u()-s[0],p.v()-s[1],p.h());
                    assert foot!=null && foot.piece()==Piece.BED_FOOT:name+": half a bed";
                }
                case CAMPFIRE, CANDLE -> {
                    for (int[] d:new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                        var near=at(map,p.u()+d[0],p.v()+d[1],p.h()+d[2]);
                        assert near==null || !SiteDrawing.flammable(near.piece()):name+": fire beside "+near.piece();
                    }
                    assert p.piece()==Piece.CANDLE || at(map,p.u(),p.v(),p.h()+1)==null:name+": campfire smoke under a block";
                    var bed=at(map,p.u(),p.v(),p.h()-1);
                    assert bed!=null && !SiteDrawing.flammable(bed.piece()):name+": fire not on stone";
                }
                case LANTERN -> {
                    var below=at(map,p.u(),p.v(),p.h()-1);
                    assert below!=null && SiteDrawing.full(below.piece()):name+": lantern standing on nothing";
                }
                case HANGING_LANTERN -> {
                    var above=at(map,p.u(),p.v(),p.h()+1);
                    assert above!=null && (above.piece()==Piece.ROOF || SiteDrawing.full(above.piece())):name+": lantern hanging from nothing";
                }
                case SIGN -> {
                    int[] s=step(p.facing());
                    var behind=at(map,p.u()-s[0],p.v()-s[1],p.h());
                    assert behind!=null && SiteDrawing.full(behind.piece()):name+": sign on nothing";
                }
                case WATER -> {
                    for (int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}) {
                        var side=at(map,p.u()+d[0],p.v()+d[1],p.h());
                        assert side!=null && (side.piece()==Piece.WATER || side.piece()==Piece.STONE || side.piece()==Piece.DRESSED)
                                :name+": water can run off";
                    }
                    var below=at(map,p.u(),p.v(),p.h()-1);
                    assert p.h()==0 || below!=null && SiteDrawing.full(below.piece()):name+": water over a gap";
                }
                default -> {}
            }
            if (p.yard()) assert p.h()<=1:name+": yard part above the ground";
        }
        // Nothing floats: every part reaches the ground (h 0 or 1, which the builder carries on the ground) through
        // the parts it touches.
        var reached=new HashSet<Long>();
        var queue=new ArrayDeque<Part>();
        for (var p:parts) if (p.h()<=1 && reached.add(SiteDrawing.key(p.u(),p.v(),p.h()))) queue.add(p);
        while (!queue.isEmpty()) {
            var p=queue.poll();
            for (int[] d:new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                var next=at(map,p.u()+d[0],p.v()+d[1],p.h()+d[2]);
                if (next!=null && reached.add(SiteDrawing.key(next.u(),next.v(),next.h()))) queue.add(next);
            }
        }
        for (var p:parts) assert reached.contains(SiteDrawing.key(p.u(),p.v(),p.h())):name+": "+p+" floats";
    }

    // From inside the inn's room no empty block leads out: the walls, door, windows, gables and roof close it.
    private static void closedRoom(List<Part> parts,int a) {
        var map=SiteDrawing.byPosition(parts);
        int[] b=SiteDrawing.bounds(parts);
        var seen=new HashSet<Long>();
        var queue=new ArrayDeque<int[]>();
        queue.add(new int[]{0,a+2,1});
        seen.add(SiteDrawing.key(0,a+2,1));
        int room=0;
        while (!queue.isEmpty()) {
            int[] c=queue.poll();
            room++;
            assert c[0]>b[0] && c[0]<b[1] && c[1]>b[2] && c[1]<b[3] && c[2]>0 && c[2]<10:"the inn's room is open at "+c[0]+","+c[1]+","+c[2];
            for (int[] d:new int[][]{{1,0,0},{-1,0,0},{0,1,0},{0,-1,0},{0,0,1},{0,0,-1}}) {
                int u=c[0]+d[0],v=c[1]+d[1],h=c[2]+d[2];
                var part=at(map,u,v,h);
                if (part!=null && part.piece()!=Piece.LANTERN) continue;
                if (seen.add(SiteDrawing.key(u,v,h))) queue.add(new int[]{u,v,h});
            }
        }
        // Five by four blocks, three high, and the loft under the roof.
        assert room>=60 && room<=90:"the inn's room holds "+room+" blocks";
        var door=at(map,0,a,1);
        assert door!=null && door.piece()==Piece.DOOR_LOW && door.facing()==Facing.V_POS:"the inn's door faces the road";
        // The path reaches the door step, in front of the porch.
        var step=at(map,0,a-2,0);
        assert step!=null && step.piece()==Piece.DOORSTEP;
    }

    // A pass is the top of a real climb on both sides; a hill road that climbs and stays up has none.
    private static void checkPasses() {
        var hump=road(new int[]{0,300,500,700,999},new int[]{64,66,90,65,64});
        int[] tops=RoadPasses.find(hump.chain());
        assert tops.length==1 && Math.abs(tops[0]-500)<=8:java.util.Arrays.toString(tops);
        assert RoadPasses.find(road(new int[]{0,500,999},new int[]{64,90,110}).chain()).length==0;
        assert RoadPasses.find(road(new int[]{0,300,500,700,999},new int[]{64,64,72,64,64}).chain()).length==0;
        assert RoadPasses.find(road(new int[]{0,999},new int[]{70,70}).chain()).length==0;
        // Two passes far apart are both found.
        var twin=road(new int[]{0,200,350,500,700,850,999},new int[]{64,64,85,64,64,88,64});
        assert RoadPasses.find(twin.chain()).length==2:java.util.Arrays.toString(RoadPasses.find(twin.chain()));
    }

    private static Route road(int[] stations,int[] elevations) {
        int length=stations[stations.length-1]+1;
        var centers=new int[length];
        var a=new Route.Terminal(Route.End.VILLAGE,new Point(0,0),64,new Point(0,0),"village");
        var b=new Route.Terminal(Route.End.VILLAGE,new Point(length-1,0),64,new Point(length-1,0),"village");
        return new Route(17,Route.Tier.LANE,true,0,centers,stations,elevations,a,b);
    }
}
