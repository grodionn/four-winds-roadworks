package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.MushroomBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * The roadside of the road styles, beyond the field boundaries of {@link RoadsideFurniture}: winter poles, desert
 * cairns, stumps and log piles in the woods, hay and troughs by the fields, plants on the verge, the avenue of trees and
 * the lamps before a village, its name board, boundary stones where an area begins, and the dressed milestones of the
 * imperial highways. Built only with {@link RoadConfig#styles} on.
 *
 * <p>Every piece lies wholly inside the chunk being decorated and is planned there from the route plan, the
 * pre-decoration survey and the chunk's own biomes, so it never depends on which neighbours exist. A piece is built
 * whole or not at all: a pole, a cairn, a pile of logs, a tree and its crown. The pieces of one chunk claim their
 * ground in a fixed order, so they never stand on one another.
 */
final class RoadsideDressing {
    /** One block of a piece. {@code palette} null places it as it is. A {@code crown} leaf gives way to leaves already there. */
    private record Part(Point p,int y,BlockState state,RoadMaterials palette,boolean crown) {}
    /** Ground a piece stands on, its top block at {@code ground}. {@code soil}: earth a tree could grow in. */
    private record Foot(Point p,int ground,boolean soil,boolean approach) {}
    private record Sign(Point p,int y,List<Component> front,List<Component> back) {}
    private record Piece(List<Part> parts,List<Foot> feet,Sign sign) {}
    private record Plant(Point p,int grade,BlockState state) {}
    /** The wood of posts, boards and gates: the area's habit, or the country's own timber. */
    record Timber(Block log,Block slab,Block stairs,Block fence,Block sign) {}

    private static final int POLE=12, CAIRN=45, AVENUE=7, LAMP=5;
    private final RoadsideFurniture furniture;
    private final RoadTerrain terrain;
    private final long seed;
    private final boolean tfc;
    private final List<Signpost> signs;
    private final List<Piece> pieces=new ArrayList<>();
    private final List<Plant> plants=new ArrayList<>();
    private final Set<Point> claimed=new HashSet<>();
    private final Map<Long,RoadsideFlora> floras=new HashMap<>();

    RoadsideDressing(RoadsideFurniture furniture,List<Signpost> signs) {
        this.furniture=furniture;
        this.terrain=furniture.terrain;
        this.seed=furniture.seed;
        this.signs=signs;
        tfc=!terrain.materials.usesLanterns();
    }

    // ---- planning -------------------------------------------------------------------------------------

    /** Plans the pieces of one route in the rows {@code from..to}, the rows of this chunk. */
    void plan(Route route,int from,int to) {
        var look=terrain.character(route);
        int stone=boundaryStone(route,look,from,to);
        markers(route,look,from,to,stone);
        avenue(route,look,from,to);
        woods(route,look,from,to);
        fields(route,look,from,to);
        verge(route,look,from,to);
    }

    private long salt(Route route,long kind) {
        return seed^(route.route()*0x9e3779b97f4a7c15L)^(route.eastWest()?0x51afd7edL:0x2f9a1b3dL)^(kind*0xc2b2ae3d27d4eb4fL);
    }

    private boolean owns(Point p) { return terrain.owns(p); }

    private boolean free(Point p) { return !claimed.contains(p) && !furniture.boundaryAt(p); }

    private void claim(Point p,boolean around) {
        claimed.add(p);
        if (around) for (Direction d:Direction.Plane.HORIZONTAL) claimed.add(new Point(p.x()+d.getStepX(),p.z()+d.getStepZ()));
    }

    private boolean nearSign(Point p,int distance) {
        for (var sign:signs) if (sign.p().distanceTo(p)<=distance) return true;
        return false;
    }

    private boolean nearStation(Route route,int t,int rows) {
        for (int station:RoadsideStop.stations(seed,terrain.network.tfc,route,t)) if (Math.abs(t-station)<=rows) return true;
        return false;
    }

    private boolean raised(Route route,int t,int rows) {
        var lane=terrain.survey(route);
        for (int d=-rows;d<=rows;d++) if (lane.raised(t+d)) return true;
        return false;
    }

    /** Rows along the road to the nearer village at either end of it, or MAX_VALUE when neither end is one. */
    private static int toVillage(RouteCharacter look,int t) {
        var road=look.road();
        int s=look.alongRoad(t),best=Integer.MAX_VALUE;
        if (road.head().kind()==Route.End.VILLAGE) best=s;
        if (road.tail().kind()==Route.End.VILLAGE) best=Math.min(best,road.length()-1-s);
        return best;
    }

    // 0 for the village at the head of the road, 1 for the one at its tail.
    private static int villageEnd(RouteCharacter look,int t) {
        var road=look.road();
        if (road.head().kind()!=Route.End.VILLAGE) return 1;
        if (road.tail().kind()!=Route.End.VILLAGE) return 0;
        int s=look.alongRoad(t);
        return s<=road.length()-1-s?0:1;
    }

    // The plants of the biome at p, which must lie in this chunk: the region has no biomes for chunks it lacks.
    private RoadsideFlora flora(Point p,int y) {
        if (!owns(p)) return RoadsideFlora.OTHER;
        long key=Column.key(p.x()>>2,p.z()>>2);
        var known=floras.get(key);
        if (known==null) {
            known=RoadsideFlora.of(terrain.level.getNoiseBiome(p.x()>>2,y>>2,p.z()>>2));
            floras.put(key,known);
        }
        return known;
    }

    private boolean earth(Point p) {
        var ground=terrain.column(p);
        return ground.valid() && !ground.water() && !ground.sea() && RoadBlocks.softVerge(ground.state()) && !ground.state().is(BlockTags.SAND);
    }

    /** The point {@code k} columns out from the edge of the carriageway. */
    private Point verge(Route route,int t,int side,int k) {
        return terrain.survey(route).point(t,terrain.finish.laneEdge(route,t,side)+k*side);
    }

    // ---- boundary stones --------------------------------------------------------------------------------

    // Where a main or ordinary road enters a new area, a single stone marks the border, near the row the foundation
    // names. Every chunk that sees the border finds the same spot from the plan, so there is one stone per crossing.
    private int boundaryStone(Route route,RouteCharacter look,int from,int to) {
        if (look.importance()!=RouteImportance.MAIN && look.importance()!=RouteImportance.ORDINARY) return Integer.MIN_VALUE;
        int border=Integer.MIN_VALUE;
        for (int t=from-8;t<=to+8 && border==Integer.MIN_VALUE;t++) if (look.regionBorder(t)) border=t;
        if (border==Integer.MIN_VALUE) return border;
        var lane=terrain.survey(route);
        long salt=salt(route,0xb0d);
        int first=roll(salt,border,0,2)==0?-1:1;
        for (int d:new int[]{0,1,-1,2,-2,3,-3,4,-4}) {
            int t=border+d;
            if (!route.contains(t) || route.fromStop(t)<=12 || raised(route,t,2) || furniture.mileRow(route,t)) continue;
            for (int side:new int[]{first,-first}) {
                int across=terrain.finish.edge(route,t,side)+side;
                if (across==furniture.boundaryColumn(route,t,side)) continue;
                Point p=lane.point(t,across);
                Integer ground=furniture.level(p,furniture.grade(route,t));
                if (ground==null || furniture.crowded(route,p)) continue;
                if (owns(p) && free(p)) {
                    var stone=terrain.materials.construction(terrain.quarry(p));
                    add(List.of(new Part(p,ground+1,Blocks.CHISELED_STONE_BRICKS.defaultBlockState(),stone,false),
                            new Part(p,ground+2,Blocks.STONE_BRICK_SLAB.defaultBlockState(),stone,false)),
                        List.of(new Foot(p,ground,false,false)),null);
                    claim(p,true);
                }
                return t;
            }
        }
        return border;
    }

    // ---- winter poles and desert cairns -----------------------------------------------------------------

    private void markers(Route route,RouteCharacter look,int from,int to,int stone) {
        long salt=salt(route,0x901e);
        for (int cell=Math.floorDiv(from-4,POLE);cell<=Math.floorDiv(to,POLE);cell++) {
            int t=cell*POLE+roll(salt,cell,0,4);
            if (t<from || t>to || look.style(t)!=RoadStyle.SNOWY) continue;
            int side=((cell+roll(salt+1,Math.floorDiv(cell,3),0,2))&1)==0?-1:1;
            Point p=marker(route,t,side,1,stone);
            if (p==null) continue;
            int ground=furniture.level(p,furniture.grade(route,t));
            var palette=terrain.materials;
            var parts=new ArrayList<Part>();
            int height=2+(roll(salt+2,cell,0,5)<2?1:0);
            for (int h=1;h<=height;h++) parts.add(new Part(p,ground+h,Blocks.SPRUCE_FENCE.defaultBlockState(),palette,false));
            if (roll(salt+3,cell,0,4)==0) parts.add(new Part(p,ground+height+1,Blocks.SPRUCE_SLAB.defaultBlockState(),palette,false));
            add(parts,List.of(new Foot(p,ground,false,false)),null);
            claim(p,true);
        }
        salt=salt(route,0xca1);
        for (int cell=Math.floorDiv(from-16,CAIRN);cell<=Math.floorDiv(to,CAIRN);cell++) {
            int t=cell*CAIRN+roll(salt,cell,0,16);
            if (t<from || t>to) continue;
            RoadStyle style=look.style(t);
            if (style!=RoadStyle.DESERT && style!=RoadStyle.BADLANDS) continue;
            int side=((cell+roll(salt+1,Math.floorDiv(cell,3),0,2))&1)==0?-1:1;
            boolean imperial=look.imperial();
            Point p=marker(route,t,side,imperial || roll(salt+2,cell,0,2)==0?1:2,stone);
            if (p==null) continue;
            cairn(route,t,side,p,furniture.level(p,furniture.grade(route,t)),style==RoadStyle.BADLANDS,roll(salt+3,cell,0,100));
        }
    }

    // A spot on the verge for a marker: k columns beyond the trodden edge, in open country, on dry level ground.
    private Point marker(Route route,int t,int side,int k,int stone) {
        if (!furniture.rural(route,t) || stone!=Integer.MIN_VALUE && Math.abs(t-stone)<=2 || furniture.mileRow(route,t)) return null;
        Point p=terrain.survey(route).point(t,terrain.finish.edge(route,t,side)+k*side);
        if (!owns(p) || !free(p)) return null;
        Integer ground=furniture.level(p,furniture.grade(route,t));
        return ground==null || furniture.crowded(route,p)?null:p;
    }

    // A small pile of sandstone, waist to chest high so it shows against the sand: a block capped with a slab, a
    // block with a narrower stone on it, a wall capped with a slab, or a block with a fallen slab beside it.
    private void cairn(Route route,int t,int side,Point p,int ground,boolean red,int shape) {
        var palette=terrain.materials;
        Block block=red?Blocks.RED_SANDSTONE:Blocks.SANDSTONE,slab=red?Blocks.RED_SANDSTONE_SLAB:Blocks.SANDSTONE_SLAB;
        Block wall=red?Blocks.RED_SANDSTONE_WALL:Blocks.SANDSTONE_WALL;
        if (!palette.supports(slab)) { block=Blocks.SANDSTONE; slab=Blocks.SANDSTONE_SLAB; }
        if (!palette.supports(wall) && shape>=40 && shape<85) shape=0;
        var parts=new ArrayList<Part>();
        var feet=new ArrayList<Foot>();
        feet.add(new Foot(p,ground,false,false));
        var post=wall.defaultBlockState().setValue(WallBlock.UP,true);
        if (shape<40) {
            parts.add(new Part(p,ground+1,block.defaultBlockState(),palette,false));
            parts.add(new Part(p,ground+2,slab.defaultBlockState(),palette,false));
        } else if (shape<65) {
            parts.add(new Part(p,ground+1,block.defaultBlockState(),palette,false));
            parts.add(new Part(p,ground+2,post,palette,false));
        } else if (shape<85) {
            parts.add(new Part(p,ground+1,post,palette,false));
            parts.add(new Part(p,ground+2,slab.defaultBlockState(),palette,false));
        } else {
            Point beside=terrain.survey(route).point(t,terrain.survey(route).offset(p)+side);
            Integer low=furniture.level(beside,furniture.grade(route,t));
            parts.add(new Part(p,ground+1,block.defaultBlockState(),palette,false));
            if (low!=null && low==ground && owns(beside) && free(beside) && !furniture.crowded(route,beside)) {
                parts.add(new Part(beside,ground+1,slab.defaultBlockState(),palette,false));
                feet.add(new Foot(beside,ground,false,false));
                claim(beside,false);
            } else parts.add(new Part(p,ground+2,slab.defaultBlockState(),palette,false));
        }
        add(parts,feet,null);
        claim(p,true);
    }

    // ---- milestones -------------------------------------------------------------------------------------

    /**
     * A milestone in this chunk, if the road's style has one of its own: dressed stone with a plate of distances on an
     * imperial highway, a broken one on a forgotten road. False leaves today's milestone.
     */
    boolean milestone(Route road,int t,int side,Point p,int ground,RoadMaterials stone) {
        var look=terrain.character(road);
        if (look.imperial()) {
            var area=look.region(t);
            Block dressed=area.kerb().dressed();
            if (!stone.supports(dressed)) dressed=Blocks.POLISHED_ANDESITE;
            var timber=timber(look,t);
            Direction facing=RoadBlocks.direction(road.eastWest(),1);
            var sign=timber.sign().defaultBlockState().setValue(StandingSignBlock.ROTATION,facing.get2DDataValue()*4);
            add(List.of(new Part(p,ground+1,dressed.defaultBlockState(),stone,false),new Part(p,ground+2,sign,terrain.materials,false)),
                List.of(new Foot(p,ground,false,false)),mileSign(road,p,ground+2));
            claim(p,true);
            return true;
        }
        if (look.importance()==RouteImportance.ANCIENT) {
            // The post has fallen: its broken foot stands, the shaft lies in the grass beside it.
            Point fallen=terrain.survey(road).point(t,terrain.survey(road).offset(p)+side);
            Block shaft=stone.supports(Blocks.MOSSY_STONE_BRICK_SLAB)?Blocks.MOSSY_STONE_BRICK_SLAB:Blocks.STONE_BRICK_SLAB;
            var parts=new ArrayList<Part>();
            var feet=new ArrayList<Foot>();
            parts.add(new Part(p,ground+1,Blocks.MOSSY_COBBLESTONE_WALL.defaultBlockState().setValue(WallBlock.UP,true),stone,false));
            feet.add(new Foot(p,ground,false,false));
            Integer low=furniture.level(fallen,furniture.grade(road,t));
            if (low!=null && low==ground && owns(fallen) && free(fallen) && !furniture.crowded(road,fallen)) {
                parts.add(new Part(fallen,ground+1,shaft.defaultBlockState(),stone,false));
                feet.add(new Foot(fallen,ground,false,false));
            }
            add(parts,feet,null);
            claim(p,true);
            return true;
        }
        return false;
    }

    // Both faces give the distance, as the crow flies like a signpost, to the places at either end of the road. The
    // face turned toward travellers going one way names first what lies ahead of them.
    private Sign mileSign(Route road,Point p,int y) {
        var chain=road.chain();
        int i=chain.index(road);
        boolean reversed=i>=0 && chain.reversed(i);
        var low=reversed?chain.tail():chain.head();
        var high=reversed?chain.head():chain.tail();
        return new Sign(p,y,distances(low,high,p),distances(high,low,p));
    }

    private static List<Component> distances(Route.Terminal ahead,Route.Terminal behind,Point p) {
        return List.of(RoadGame.literal("↑ ").append(words(name(ahead))),words("distance",distance(ahead,p)),
                RoadGame.literal("↓ ").append(words(name(behind))),words("distance",distance(behind,p)));
    }

    private static String name(Route.Terminal end) {
        return switch (end.label()) {
            case "village", "pixies", "crossing", "pillager_outpost", "desert_pyramid", "jungle_pyramid", "temple", "swamp_hut",
                 "igloo", "mansion", "tavern" -> end.label();
            default -> "landmark";
        };
    }

    private static long distance(Route.Terminal end,Point p) {
        return Math.round(Math.hypot(end.target().x()-p.x(),end.target().z()-p.z()));
    }

    private static Component words(String key,Object... args) { return RoadGame.translated("sign.fourwindsroadworks."+key,args); }

    // ---- the village end ----------------------------------------------------------------------------------

    /**
     * The board with the village's name, on a post beside the road a little outside the gate, facing the traveller
     * coming in. It stands whether or not the gate could be built.
     */
    void nameBoard(Route spur,boolean first,int gateSet) {
        if (spur.length()<14+gateSet) return;
        int out=first?1:-1;
        int preferred=roll(seed^0x4e414d45L,spur.route(),first?1:2,2)==0?-1:1;
        var lane=terrain.survey(spur);
        // The first spot that suits, from the plan alone, so every chunk picks the same one; the chunk it lies in
        // builds it.
        for (int row=gateSet+2;row<=gateSet+6;row++) {
            int t=(first?spur.start():spur.end())+out*row;
            if (!spur.contains(t) || raised(spur,t,2)) continue;
            for (int side:new int[]{preferred,-preferred}) for (int k:new int[]{2,1,3}) {
                int across=terrain.finish.edge(spur,t,side)+k*side;
                if (across==furniture.boundaryColumn(spur,t,side)) continue;
                Point p=lane.point(t,across);
                if (furniture.boundaryAt(p) || nearSign(p,1)) continue;
                Integer ground=furniture.level(p,furniture.grade(spur,t));
                if (ground==null || furniture.crowded(spur,p)) continue;
                if (owns(p) && free(p)) board(spur,first,t,p,ground,out);
                return;
            }
        }
    }

    private void board(Route spur,boolean first,int t,Point p,int ground,int out) {
        var look=terrain.character(spur);
        var timber=timber(look,t);
        Direction facing=RoadBlocks.direction(spur.eastWest(),out);
        var board=timber.sign().defaultBlockState().setValue(StandingSignBlock.ROTATION,facing.get2DDataValue()*4);
        // The first line is plain text, so the client does not take the board for a waypost.
        var end=first?spur.first():spur.last();
        var lines=List.<Component>of(RoadGame.literal(""),words(name(end)),RoadGame.literal(""),RoadGame.literal(""));
        add(List.of(new Part(p,ground+1,timber.fence().defaultBlockState(),terrain.materials,false),
                new Part(p,ground+2,board,terrain.materials,false)),
            List.of(new Foot(p,ground,false,true)),new Sign(p,ground+2,lines,lines));
        claim(p,true);
    }

    /** The timber of posts and boards in row t: the country's own wood, else the area's habit. */
    Timber timber(RouteCharacter look,int t) {
        var area=look.region(t).timber();
        Timber wood=switch (look.style(t)) {
            case SAVANNA -> new Timber(Blocks.STRIPPED_ACACIA_LOG,Blocks.ACACIA_SLAB,Blocks.ACACIA_STAIRS,Blocks.ACACIA_FENCE,Blocks.ACACIA_SIGN);
            case JUNGLE -> new Timber(Blocks.STRIPPED_JUNGLE_LOG,Blocks.JUNGLE_SLAB,Blocks.JUNGLE_STAIRS,Blocks.JUNGLE_FENCE,Blocks.JUNGLE_SIGN);
            case CHERRY -> new Timber(BlockIds.or("minecraft:stripped_cherry_log",area.strippedLog()),BlockIds.or("minecraft:cherry_slab",area.slab()),
                    BlockIds.or("minecraft:cherry_stairs",area.stairs()),BlockIds.or("minecraft:cherry_fence",area.fence()),
                    BlockIds.or("minecraft:cherry_sign",area.sign()));
            default -> new Timber(area.strippedLog(),area.slab(),area.stairs(),area.fence(),area.sign());
        };
        // TerraFirmaCraft has only some of the woods; spruce stands in for the rest, and oak for the board.
        var palette=terrain.materials;
        return new Timber(palette.supports(wood.log())?wood.log():Blocks.STRIPPED_SPRUCE_LOG,
                palette.supports(wood.slab())?wood.slab():Blocks.SPRUCE_SLAB,
                palette.supports(wood.stairs())?wood.stairs():Blocks.SPRUCE_STAIRS,
                palette.supports(wood.fence())?wood.fence():Blocks.SPRUCE_FENCE,
                palette.supports(wood.sign())?wood.sign():Blocks.OAK_SIGN);
    }

    // The last stretch before a village: trees planted on both sides at uneven spacing, of mixed age, with gaps, and
    // nearer the gate a few lamps on posts on one side.
    private void avenue(Route route,RouteCharacter look,int from,int to) {
        if (tfc || !RoadConfig.AVENUES.get()) return;
        var road=look.road();
        if (road.head().kind()!=Route.End.VILLAGE && road.tail().kind()!=Route.End.VILLAGE) return;
        long roadSalt=seed^(road.leg(0).route()*0x2545f4914f6cdd1dL);
        for (int t=from;t<=to;t++) {
            if (!route.contains(t)) continue;
            int d=toVillage(look,t);
            if (d>80) continue;
            int end=villageEnd(look,t);
            int reach=40+roll(roadSalt,end,7,41);
            if (d>=26 && d<=reach) for (int side=-1;side<=1;side+=2) tree(route,look,t,d,side,roadSalt+end);
            if (d>=7 && d<=22) {
                int side=roll(roadSalt,end,11,2)==0?-1:1;
                int cell=Math.floorDiv(d,LAMP);
                if (d==cell*LAMP+roll(roadSalt+3,end,cell,3) && roll(roadSalt+5,end,cell,4)!=0) lamp(route,look,t,side);
            }
        }
    }

    private void tree(Route route,RouteCharacter look,int t,int d,int side,long salt) {
        salt^=side>0?0x7f4a7c15L:0x1b873593L;
        int cell=Math.floorDiv(d,AVENUE);
        if (d!=cell*AVENUE+roll(salt,cell,1,3) || roll(salt+1,cell,2,100)<22) return;
        if (raised(route,t,4) || nearStation(route,t,10)) return;
        int across=furniture.boundaryColumn(route,t,side)+side*(1+(roll(salt+2,cell,3,100)<40?1:0));
        var lane=terrain.survey(route);
        Point trunk=lane.point(t,across);
        boolean young=roll(salt+3,cell,4,100)<30;
        int reach=young?1:2;
        // The whole crown lies in this chunk, so no chunk border can cut it.
        int lx=trunk.x()&15,lz=trunk.z()&15;
        if (!owns(trunk) || lx<reach || lx>15-reach || lz<reach || lz>15-reach) return;
        int grade=furniture.grade(route,t);
        Integer ground=furniture.level(trunk,grade);
        if (ground==null || !free(trunk) || furniture.crowded(route,trunk) || !earth(trunk)) return;
        // Not in a cutting or on a bank: the verge between the road and the trunk lies level with the road.
        for (int off=terrain.finish.laneEdge(route,t,side)+side;off!=across;off+=side)
            if (furniture.level(lane.point(t,off),grade)==null) return;
        var wood=flora(trunk,ground).avenueWood(look.style(t),roll(salt+4,cell,5,100));
        if (wood==null) return;
        var parts=new ArrayList<Part>();
        int height=RoadsideTrees.height(wood,young,roll(salt+5,cell,6,6));
        RoadsideTrees.grow(wood,young,height,salt+cell,(dx,dy,dz,distance)->{
            Point q=new Point(trunk.x()+dx,trunk.z()+dz);
            int y=ground+dy;
            if (distance==0) { parts.add(new Part(q,y,wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y),null,false)); return; }
            // Nothing hangs over a carriageway or its worn edge, so the road keeps its headroom.
            for (Route other:furniture.routes) if (other.mayReach(q,4) && terrain.onRoad(other,q,1)) return;
            var leaves=wood.leaves().defaultBlockState();
            if (leaves.hasProperty(LeavesBlock.PERSISTENT)) leaves=leaves.setValue(LeavesBlock.PERSISTENT,false);
            if (leaves.hasProperty(LeavesBlock.DISTANCE)) leaves=leaves.setValue(LeavesBlock.DISTANCE,Math.min(7,distance));
            parts.add(new Part(q,y,leaves,null,true));
        });
        add(parts,List.of(new Foot(trunk,ground,true,false)),null);
        claim(trunk,true);
    }

    private void lamp(Route route,RouteCharacter look,int t,int side) {
        if (raised(route,t,2)) return;
        Point p=terrain.survey(route).point(t,furniture.boundaryColumn(route,t,side));
        if (!owns(p) || !free(p) || nearSign(p,2)) return;
        Integer ground=furniture.level(p,furniture.grade(route,t));
        if (ground==null || furniture.crowded(route,p)) return;
        var fence=timber(look,t).fence().defaultBlockState();
        add(List.of(new Part(p,ground+1,fence,terrain.materials,false),new Part(p,ground+2,fence,terrain.materials,false),
                new Part(p,ground+3,Blocks.LANTERN.defaultBlockState(),null,false)),
            List.of(new Foot(p,ground,false,true)),null);
        claim(p,true);
    }

    // ---- the woods ----------------------------------------------------------------------------------------

    // Where the road was cut through woodland, the stumps of the felled trees stand on the verge, now and then with
    // moss or a mushroom on top, and the odd pile of logs waits beside the road.
    private void woods(Route route,RouteCharacter look,int from,int to) {
        if (tfc) return;
        for (int side=-1;side<=1;side+=2) {
            long salt=salt(route,side>0?0x57a3:0x57a4);
            for (int cell=Math.floorDiv(from,12);cell<=Math.floorDiv(to,12);cell++) {
                int t=cell*12+roll(salt,cell,0,12);
                if (t<from || t>to || !furniture.rural(route,t)) continue;
                boolean deep=look.style(t)==RoadStyle.DEEP_FOREST;
                // A dark old wood has many; an ordinary wood the odd one.
                if (roll(salt+1,cell,0,100)>=(deep?55:18)) continue;
                int k=1+roll(salt+2,cell,0,3);
                if (look.imperial() && k==2) k=3;
                Point p=verge(route,t,side,k);
                if (!owns(p) || !free(p) || furniture.crowded(route,p)) continue;
                Integer ground=furniture.level(p,furniture.grade(route,t));
                if (ground==null || !earth(p)) continue;
                var flora=flora(p,ground);
                if (!flora.woodland && !deep) continue;
                var wood=flora.wildWood(roll(salt+3,cell,0,100));
                if (wood==null) continue;
                var parts=new ArrayList<Part>();
                parts.add(new Part(p,ground+1,wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS,Direction.Axis.Y),null,false));
                int top=roll(salt+4,cell,0,100);
                boolean dark=flora==RoadsideFlora.DARK || flora==RoadsideFlora.PALE;
                if (dark && top<30) parts.add(new Part(p,ground+2,(top<20?Blocks.BROWN_MUSHROOM:Blocks.RED_MUSHROOM).defaultBlockState(),null,false));
                else if (top<45) parts.add(new Part(p,ground+2,Blocks.MOSS_CARPET.defaultBlockState(),null,false));
                add(parts,List.of(new Foot(p,ground,true,false)),null);
                claim(p,true);
            }
            // A pile of logs, a few rows long, lying along the road on level ground: the first of a few spots near
            // the chosen row that suits.
            for (int cell=Math.floorDiv(from-3,96);cell<=Math.floorDiv(to,96);cell++) {
                int t=cell*96+roll(salt+5,cell,0,96);
                if (t<from || t>to) continue;
                boolean deep=look.style(t)==RoadStyle.DEEP_FOREST;
                if (roll(salt+6,cell,0,100)>=(deep?45:25)) continue;
                int rows=2+roll(salt+7,cell,0,2),width=2+roll(salt+8,cell,0,2),shape=roll(salt+9,cell,0,100);
                // Only a chunk that holds a cell of one of the spots weighs them; the others lie beside it, so it
                // reads no ground further away than its neighbours.
                if (!pileTouches(route,look,t,side,rows,width)) continue;
                for (int shift:PILE_SHIFTS) {
                    int at=t+shift;
                    if (!route.contains(at) || !furniture.rural(route,at)) continue;
                    int across=terrain.finish.laneEdge(route,at,side)+(look.imperial()?3:2)*side;
                    if (logPile(route,look,at,side,across,rows,width,shape)>=0) break;
                }
            }
        }
    }

    private static final int[] PILE_SHIFTS={0,3,-3,6,-6};

    // True when a cell of one of the spots tried for a log pile at row t lies in this chunk.
    private boolean pileTouches(Route route,RouteCharacter look,int t,int side,int rows,int width) {
        var lane=terrain.survey(route);
        for (int shift:PILE_SHIFTS) {
            int at=t+shift;
            if (!route.contains(at)) continue;
            int across=terrain.finish.laneEdge(route,at,side)+(look.imperial()?3:2)*side;
            int crossing=lane.point(at,across).across(route.eastWest());
            for (int r=0;r<rows;r++) for (int c=0;c<width;c++) {
                int row=at+r;
                if (owns(route.eastWest()?new Point(row,crossing+c*side):new Point(crossing+c*side,row))) return true;
            }
        }
        return false;
    }

    // -1: the spot does not suit, try the next; 0: it suits but lies partly outside this chunk, so this chunk
    // tries no other (the chunk it lies in builds it, and no two chunks ever pick different spots); 1: built.
    private int logPile(Route route,RouteCharacter look,int t,int side,int across,int rows,int width,int shape) {
        var lane=terrain.survey(route);
        Point base=lane.point(t,across);
        Integer ground=furniture.level(base,furniture.grade(route,t));
        if (ground==null) return -1;
        int crossing=base.across(route.eastWest());
        var cells=new ArrayList<Point>();
        boolean mine=true;
        for (int r=0;r<rows;r++) for (int c=0;c<width;c++) {
            int row=t+r;
            Point q=route.eastWest()?new Point(row,crossing+c*side):new Point(crossing+c*side,row);
            if (!route.contains(row) || furniture.crowded(route,q) || !earth(q)) return -1;
            Integer level=furniture.level(q,furniture.grade(route,row));
            if (level==null || level.intValue()!=ground) return -1;
            mine&=owns(q);
            cells.add(q);
        }
        if (!mine) return 0;
        var flora=flora(base,ground);
        var wood=flora.woodland || look.style(t)==RoadStyle.DEEP_FOREST?flora.wildWood(shape):null;
        if (wood==null) return -1;
        for (var q:cells) if (!free(q)) return -1;
        var log=wood.log().defaultBlockState().setValue(RotatedPillarBlock.AXIS,RoadBlocks.axis(route.eastWest()));
        int topAt=shape<50?0:width-1;
        boolean top=shape%3!=0;
        var feet=new ArrayList<Foot>();
        var parts=new ArrayList<Part>();
        for (int i=0;i<cells.size();i++) {
            var q=cells.get(i);
            feet.add(new Foot(q,ground,false,false));
            parts.add(new Part(q,ground+1,log,null,false));
            if (top && i%width==topAt) parts.add(new Part(q,ground+2,log,null,false));
        }
        add(parts,feet,null);
        for (var q:cells) claim(q,false);
        return 1;
    }

    // ---- by the fields ----------------------------------------------------------------------------------

    // Close to a village, and all along a savanna road, the odd bale of hay or a water trough stands just inside a
    // field fence.
    private void fields(Route route,RouteCharacter look,int from,int to) {
        if (look.importance()==RouteImportance.ANCIENT) return;
        var lane=terrain.survey(route);
        for (int side=-1;side<=1;side+=2) {
            long salt=salt(route,side>0?0xfa1:0xfa2);
            for (int cell=Math.floorDiv(from,12);cell<=Math.floorDiv(to,12);cell++) {
                int t=cell*12+roll(salt,cell,0,12);
                if (t<from || t>to || !route.contains(t)) continue;
                boolean savanna=look.style(t)==RoadStyle.SAVANNA;
                if (!savanna && toVillage(look,t)>160) continue;
                int fence=furniture.boundaryColumn(route,t,side);
                if (!furniture.fenceAt(lane.point(t,fence))) continue;
                int pick=roll(salt+1,cell,0,100);
                if (pick<(savanna?30:22)) hay(route,t,side,fence,roll(salt+2,cell,0,100));
                else if (pick<(savanna?55:38) && !tfc) trough(route,t,side,fence,1+roll(salt+3,cell,0,3));
            }
        }
    }

    // One to three bales: one, two side by side along the fence, or two with a third on top.
    private void hay(Route route,int t,int side,int fence,int shape) {
        int count=shape<40?1:shape<75?2:3;
        int across=fence+side*(1+shape%2);
        var lane=terrain.survey(route);
        int crossing=lane.point(t,across).across(route.eastWest());
        Integer ground=null;
        var parts=new ArrayList<Part>();
        var feet=new ArrayList<Foot>();
        for (int r=0;r<Math.min(count,2);r++) {
            int row=t+r;
            Point q=route.eastWest()?new Point(row,crossing):new Point(crossing,row);
            if (!route.contains(row) || !owns(q) || !free(q) || furniture.crowded(route,q) || !earth(q)) return;
            Integer level=furniture.level(q,furniture.grade(route,row));
            if (level==null || ground!=null && level.intValue()!=ground) return;
            ground=level;
            Direction.Axis axis=roll(seed+r,q.x(),q.z(),3)==0?Direction.Axis.Y:RoadBlocks.axis(roll(seed+7,q.x(),q.z(),2)==0);
            feet.add(new Foot(q,ground,false,false));
            parts.add(new Part(q,ground+1,Blocks.HAY_BLOCK.defaultBlockState().setValue(RotatedPillarBlock.AXIS,axis),null,false));
            if (count==3 && r==0) parts.add(new Part(q,ground+2,Blocks.HAY_BLOCK.defaultBlockState()
                    .setValue(RotatedPillarBlock.AXIS,RoadBlocks.axis(route.eastWest())),null,false));
        }
        add(parts,feet,null);
        for (var foot:feet) claim(foot.p(),false);
    }

    // A short row of cauldrons full of water, just inside the fence.
    private void trough(Route route,int t,int side,int fence,int length) {
        var lane=terrain.survey(route);
        int crossing=lane.point(t,fence+side).across(route.eastWest());
        Integer ground=null;
        var parts=new ArrayList<Part>();
        var feet=new ArrayList<Foot>();
        var water=Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL,3);
        for (int r=0;r<length;r++) {
            int row=t+r;
            Point q=route.eastWest()?new Point(row,crossing):new Point(crossing,row);
            if (!route.contains(row) || !owns(q) || !free(q) || furniture.crowded(route,q) || !earth(q)) return;
            Integer level=furniture.level(q,furniture.grade(route,row));
            if (level==null || ground!=null && level.intValue()!=ground) return;
            ground=level;
            feet.add(new Foot(q,ground,false,false));
            parts.add(new Part(q,ground+1,water,null,false));
        }
        add(parts,feet,null);
        for (var foot:feet) claim(foot.p(),false);
    }

    // ---- verge plants -------------------------------------------------------------------------------------

    // Ragged patches of the country's own plants on the soil of the verge, never on the road or in a village.
    private void verge(Route route,RouteCharacter look,int from,int to) {
        if (tfc || !RoadConfig.VERGE_PLANTS.get()) return;
        long salt=salt(route,0x91a);
        for (int t=from;t<=to;t++) {
            if (!furniture.rural(route,t)) continue;
            int grade=furniture.grade(route,t);
            for (int side=-1;side<=1;side+=2) for (int k=1;k<=4;k++) {
                if (blotch(salt+side,t,k)<74) continue;
                Point p=verge(route,t,side,k);
                if (!owns(p) || !free(p) || furniture.crowded(route,p) || nearSign(p,1)) continue;
                var flora=flora(p,grade);
                if (!flora.green() || roll(salt+3,p.x(),p.z(),100)>=flora.density()) continue;
                // A patch is mostly one plant, with a few others among it.
                boolean patch=roll(salt+4,p.x(),p.z(),100)<65;
                var state=patch?flora.plant(salt+5,Math.floorDiv(t,6),side*8+k/3):flora.plant(salt+6,p.x(),p.z());
                if (state!=null) plants.add(new Plant(p,grade,state));
            }
        }
    }

    // ---- building -------------------------------------------------------------------------------------

    private void add(List<Part> parts,List<Foot> feet,Sign sign) { pieces.add(new Piece(parts,feet,sign)); }

    boolean build() {
        boolean placed=false;
        for (var piece:pieces) placed|=place(piece);
        for (var plant:plants) placed|=plant(plant);
        return placed;
    }

    private boolean stands(Foot foot) {
        var level=terrain.level;
        var pos=new BlockPos(foot.p().x(),foot.ground(),foot.p().z());
        var floor=level.getBlockState(pos);
        if (floor.hasBlockEntity() || !RoadBlocks.naturalGround(floor) || !floor.isFaceSturdy(level,pos,Direction.UP)
                || foot.soil() && !RoadBlocks.softVerge(floor)
                || terrain.protectedAt(foot.p(),foot.ground(),foot.ground()+3,foot.approach())) return false;
        var above=level.getBlockState(pos.above());
        return !above.hasBlockEntity() && !above.is(BlockTags.LOGS) && (above.isAir() || RoadBlocks.canClear(above));
    }

    private boolean place(Piece piece) {
        var level=terrain.level;
        for (var foot:piece.feet()) if (!stands(foot)) return false;
        boolean approach=!piece.feet().isEmpty() && piece.feet().get(0).approach();
        var skip=new boolean[piece.parts().size()];
        for (int i=0;i<skip.length;i++) {
            var part=piece.parts().get(i);
            var pos=new BlockPos(part.p().x(),part.y(),part.p().z());
            if (!terrain.reachable(pos) || !terrain.owns(part.p()) || terrain.protectedAt(part.p(),part.y(),part.y(),approach)) return false;
            var old=level.getBlockState(pos);
            if (old.isAir()) continue;
            if (old.hasBlockEntity() || !old.getFluidState().isEmpty()) return false;
            if (part.crown() && old.is(BlockTags.LEAVES)) { skip[i]=true; continue; }
            if (old.is(BlockTags.LOGS) || old.is(BlockTags.LEAVES) || !RoadBlocks.canClear(old)) return false;
        }
        for (int i=0;i<skip.length;i++) {
            if (skip[i]) continue;
            var part=piece.parts().get(i);
            var pos=new BlockPos(part.p().x(),part.y(),part.p().z());
            var old=level.getBlockState(pos);
            // A tall plant goes whole, so no half of it is left in the air.
            if (old.getBlock() instanceof DoublePlantBlock) for (var other:new BlockPos[]{pos.above(),pos.below()})
                if (level.getBlockState(other).is(old.getBlock())) level.setBlock(other,Blocks.AIR.defaultBlockState(),2);
            if (part.palette()==null) level.setBlock(pos,part.state(),2);
            else terrain.put(part.p(),part.y(),part.state(),part.palette());
        }
        if (piece.sign()!=null) {
            var sign=piece.sign();
            var pos=new BlockPos(sign.p().x(),sign.y(),sign.p().z());
            // A protochunk's sign has no Level yet. Store its vanilla NBT for promotion to a live block entity.
            var tag=RoadMaterials.entityTag(pos,level.getBlockState(pos),level);
            RoadApi.writeSign(level,tag,sign.front(),sign.back());
            level.getChunk(pos).setBlockEntityNbt(tag);
        }
        return true;
    }

    // A plant goes only on bare soil, sand or rock with open air above it, never over one that grows there already.
    private boolean plant(Plant plant) {
        var level=terrain.level;
        Point p=plant.p();
        var pos=new BlockPos.MutableBlockPos(p.x(),plant.grade()+3,p.z());
        int floor=Integer.MIN_VALUE;
        for (int y=plant.grade()+3;y>=plant.grade()-3;y--) {
            var state=level.getBlockState(pos.setY(y));
            if (state.isAir()) continue;
            if (!state.hasBlockEntity() && RoadBlocks.naturalGround(state) && state.isFaceSturdy(level,pos,Direction.UP)) floor=y;
            break;
        }
        if (floor==Integer.MIN_VALUE || terrain.protectedAt(p,floor,floor+2,false)) return false;
        var ground=level.getBlockState(pos.setY(floor));
        var at=pos.setY(floor+1).immutable();
        // Open to the sky but for leaves: never inside a bank raised over the verge, nor in a hollow under an overhang.
        if (!level.getBlockState(at).isAir() || at.getY()<level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,p.x(),p.z())) return false;
        var state=plant.state();
        // A mushroom's own test asks for shade the light engine has not worked out yet; the dark wood gives it.
        boolean fits=state.getBlock() instanceof MushroomBlock?RoadBlocks.softVerge(ground):state.canSurvive(level,at);
        if (!fits) return false;
        level.setBlock(at,state,2);
        return true;
    }
}
