package dev.fourwinds.roads;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * How the builders dress a crossing that {@link BridgeSurvey} has fitted, when road styles are on: a covered timber
 * bridge in snowy country and deep forest, a timber trestle over a creek at the bottom of a ravine on a lesser road, a
 * ford through a shallow stream, and a keeper's booth beside one abutment of a long bridge on a main road. Each is
 * decided once per crossing, from the route plan, the undecorated ground and the road's {@link RouteCharacter}, so every
 * chunk the crossing touches builds the same thing. Where the crossing stays as it was, there is no dress at all.
 * Immutable; the booth's site is worked out on first use from the route survey alone.
 */
final class BridgeDress {
    enum Kind {
        /** The 0.3 deck: masonry on dressed piers, or a timber deck on pile bents. Only a booth is added. */
        CLASSIC,
        /** A timber house over the deck: walls with windows, a pitched roof, open portals and lanterns. */
        COVERED,
        /** A plank deck on log bents with girts and knee braces, high over a small stream. */
        TRESTLE,
        /** The road goes down through the water on a laid stone bed, with stepping stones beside it. */
        FORD
    }

    /** A booth: three rows along the road from {@code from}, three columns outward from {@code across}. */
    record Booth(int from,int across,int side,int floor) {}

    final Kind kind;
    /** The rows the dress covers: the deck's seats, or for a ford its first and last wet rows. */
    final int left,right;
    /** The deck level; for a ford the water surface. */
    final int y;
    /** Covered bridge: the rows under the roof, the deck's centre (it runs square to the rows) and its width. */
    final int coverFrom,coverTo,center,width;
    /** A trestle whose deck runs square to the rows can have a rail that joins along its whole length. */
    final boolean square;
    final RegionCharacter.Wood wood;
    /** Lantern rows of a covered bridge, stepping-stone rows of a ford. */
    private final int[] marks;
    /** The stepping stones' side of a ford; the side a booth prefers. */
    final int side;
    final boolean booth;
    final long salt;
    private volatile Booth site;
    private volatile boolean sited;

    private BridgeDress(Kind kind,int left,int right,int y,int coverFrom,int coverTo,int center,int width,boolean square,
                        RegionCharacter.Wood wood,int[] marks,int side,boolean booth,long salt) {
        this.kind=kind; this.left=left; this.right=right; this.y=y;
        this.coverFrom=coverFrom; this.coverTo=coverTo; this.center=center; this.width=width; this.square=square;
        this.wood=wood; this.marks=marks; this.side=side; this.booth=booth; this.salt=salt;
    }

    static BridgeDress classic(int left,int right,int y,long salt) {
        return new BridgeDress(Kind.CLASSIC,left,right,y,0,-1,0,0,false,RegionCharacter.Wood.SPRUCE,new int[0],side(salt),true,salt);
    }

    static BridgeDress trestle(int left,int right,int y,boolean square,RegionCharacter.Wood wood,long salt) {
        return new BridgeDress(Kind.TRESTLE,left,right,y,0,-1,0,0,square,wood,new int[0],side(salt),false,salt);
    }

    static BridgeDress ford(int first,int last,int water,long salt) {
        // Stones a stride apart, now and then one more or one less, so a walker keeps dry feet without a ruler line.
        var stones=new ArrayList<Integer>();
        for (int t=first+roll(salt,first,1,2),i=0;t<=last;i++) {
            stones.add(t);
            int r=roll(salt+5,t,i,100);
            t+=r<18?3:r<30?1:2;
        }
        return new BridgeDress(Kind.FORD,first,last,water,0,-1,0,0,false,RegionCharacter.Wood.SPRUCE,
                stones.stream().mapToInt(Integer::intValue).toArray(),side(salt),false,salt);
    }

    static BridgeDress covered(int left,int right,int y,int from,int to,int center,int width,RegionCharacter.Wood wood,
                               boolean booth,long salt) {
        // A lantern every five to nine rows, none at a portal, at least one under every roof.
        var lamps=new ArrayList<Integer>();
        for (int t=from+2+roll(salt+9,from,0,3);t<=to-2;t+=5+roll(salt+9,t,1,5)) lamps.add(t);
        if (lamps.isEmpty()) lamps.add((from+to)/2);
        return new BridgeDress(Kind.COVERED,left,right,y,from,to,center,width,true,wood,
                lamps.stream().mapToInt(Integer::intValue).toArray(),side(salt),booth,salt);
    }

    /** The same dress with a keeper's booth wanted at one abutment. */
    BridgeDress withBooth() {
        return new BridgeDress(kind,left,right,y,coverFrom,coverTo,center,width,square,wood,marks,side,true,salt);
    }

    private static int side(long salt) { return roll(salt+1,0,0,2)==0?-1:1; }

    boolean covers(int t) { return kind==Kind.COVERED && t>=coverFrom && t<=coverTo; }
    /** True for a row the crossing is built on. A ford is laid only where the water is. */
    boolean carries(int t) { return kind!=Kind.FORD || t>=left && t<=right; }
    private boolean marked(int t) { for (int m:marks) if (m==t) return true; return false; }

    @Override public boolean equals(Object o) {
        return o instanceof BridgeDress d && d.kind==kind && d.left==left && d.right==right && d.y==y && d.salt==salt;
    }
    @Override public int hashCode() { return (int)salt*31+left*17+right; }

    // ---- blocks ------------------------------------------------------------------------------------------

    // A wood the palette can place: in TerraFirmaCraft only the bound woods, spruce otherwise.
    private static Block wood(RoadMaterials palette,Block wanted,Block spruce) { return palette.supports(wanted)?wanted:spruce; }
    private Block planks(RoadMaterials p) { return wood(p,wood.planks(),Blocks.SPRUCE_PLANKS); }
    private Block stairs(RoadMaterials p) { return wood(p,wood.stairs(),Blocks.SPRUCE_STAIRS); }
    private Block slab(RoadMaterials p) { return wood(p,wood.slab(),Blocks.SPRUCE_SLAB); }
    private Block fence(RoadMaterials p) { return wood(p,wood.fence(),Blocks.SPRUCE_FENCE); }

    private static BlockState stair(Block block,Direction facing,boolean upsideDown) {
        return block.defaultBlockState().setValue(StairBlock.FACING,facing).setValue(StairBlock.HALF,upsideDown?Half.TOP:Half.BOTTOM);
    }

    /**
     * Places a block of the dress where only air, water, plants or a tree's crown stand. A trunk in the way is felled
     * whole, so no crown is left hanging; anything else (a village, the bank, another road) keeps its block.
     */
    private static boolean set(RoadTerrain terrain,Point p,int y,BlockState state,RoadMaterials palette) {
        var pos=new BlockPos(p.x(),y,p.z());
        if (!terrain.reachable(pos)) return false;
        var old=terrain.level.getBlockState(pos);
        if (old.hasBlockEntity() || terrain.protectedAt(p,y,y,false)) return false;
        if (old.is(BlockTags.LOGS)) Trees.fell(terrain,pos);
        else if (!(old.isAir() || RoadBlocks.canClear(old) || old.is(BlockTags.LEAVES) || RoadBlocks.water(old))) return false;
        terrain.put(p,y,state,palette);
        return true;
    }

    // ---- covered bridge ----------------------------------------------------------------------------------

    // Across the deck, how far a column lies from the ridge: the two middle columns of an even deck are both 0.
    private int ridgeDistance(int offset) { return width%2==0?(offset<0?-offset-1:offset):Math.abs(offset); }
    // The way a roof stair on this column faces: up the slope, toward the ridge. 0 on the ridge of an odd deck.
    private int towardRidge(int offset) { return width%2==0?(offset<0?1:-1):-Integer.signum(offset); }
    private int roofAt(int offset) { return y+4+(width+1)/2-ridgeDistance(offset); }

    /**
     * The house over one deck tile: a wall on each edge tile, three blocks high with windows and a plank top plate, and
     * a pitched roof of stairs over every tile, a slab on the ridge of an odd deck. Inside the clear height is five
     * blocks at the ridge, four at the portals, whose gables are boarded above the opening. Only planks, stairs,
     * slabs and lanterns stand above the deck: the tidying before lighting clears logs there.
     */
    void cover(RoadTerrain terrain,RoadCell c,RoadMaterials palette) {
        int t=c.t(),o=c.offset();
        boolean portal=t==coverFrom || t==coverTo;
        boolean wall=o==edge(width,-1) || o==edge(width,1);
        var board=planks(palette).defaultBlockState();
        int roof=roofAt(o);
        if (wall) {
            // A window is a gap at eye height, never in a portal frame.
            // A stud every fourth row splits the openings into windows of up to three blocks.
            boolean window=!portal && t!=coverFrom+1 && t!=coverTo-1 && Math.floorMod(t-coverFrom,4)!=0
                    && blotch(salt+(o<0?11:13),t,0)>40;
            for (int h=1;h<=4;h++) if (h!=2 || !window) set(terrain,c.p(),y+h,board,palette);
        } else if (portal) {
            for (int h=y+5;h<roof;h++) set(terrain,c.p(),h,board,palette);
        }
        int up=towardRidge(o);
        var top=up==0?slab(palette).defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM)
                :stair(stairs(palette),RoadBlocks.direction(!c.route().eastWest(),up),false);
        set(terrain,c.p(),roof,top,palette);
        if (!wall && !portal && marked(t) && terrain.materials.usesLanterns()
                && o==(width%2==0?(roll(salt+7,t,0,2)==0?-1:0):0))
            set(terrain,c.p(),roof-1,Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING,true),palette);
    }

    // The eaves: one stair beyond each wall, level with the top plate.
    private boolean eaves(RoadTerrain terrain,Route route,RoadMaterials palette) {
        boolean placed=false;
        for (int t=coverFrom;t<=coverTo;t++) for (int s=-1;s<=1;s+=2) {
            int o=s<0?edge(width,-1)-1:edge(width,1)+1;
            Point p=route.eastWest()?new Point(t,center+o):new Point(center+o,t);
            if (!terrain.owns(p)) continue;
            placed|=set(terrain,p,roofAt(o),stair(stairs(palette),RoadBlocks.direction(!route.eastWest(),towardRidge(o)),false),palette);
        }
        return placed;
    }

    // ---- trestle -----------------------------------------------------------------------------------------

    /**
     * One deck tile of a trestle: planks between two log edge beams with a fence rail, and under each bent a cap beam,
     * a girt every four blocks down and a knee brace under each beam beside a post. The posts at the edge tiles go
     * down to the ground as in 0.3.
     */
    static void trestle(RoadTerrain terrain,RoadCell c,BridgeBay bay,RoadMaterials palette,BridgeDress dress) {
        var survey=terrain.survey(c.route());
        boolean ew=c.route().eastWest();
        int t=c.t(),o=c.offset();
        boolean bent=bay.support(t);
        Block deckWood=dress!=null?dress.planks(palette):Blocks.SPRUCE_PLANKS;
        Block stairWood=dress!=null?dress.stairs(palette):Blocks.SPRUCE_STAIRS;
        BlockState surface;
        if (c.rise()!=0) surface=RoadPaving.floorState(c,stairWood);
        else if (bent && bay.right()-bay.left()>=5) surface=RoadBlocks.timber(RoadBlocks.axis(!ew));
        else if (c.edgeTile()) surface=RoadBlocks.timber(RoadBlocks.axis(ew));
        else surface=deckWood.defaultBlockState();
        terrain.put(c.p(),c.y(),surface,palette);
        if (c.parapet()) {
            // The rail joins along the deck. A deck that steps sideways keeps the slab coping of 0.3 instead.
            boolean square=dress!=null?dress.square:survey.center(t-1)==survey.center(t) && survey.center(t+1)==survey.center(t);
            BlockState rail;
            if (square) {
                Block fence=dress!=null?dress.fence(palette):Blocks.SPRUCE_FENCE;
                Direction back=RoadBlocks.direction(ew,-1),ahead=RoadBlocks.direction(ew,1);
                rail=fence.defaultBlockState().setValue(prop(back),railAt(survey,c,t-1)).setValue(prop(ahead),railAt(survey,c,t+1));
            } else rail=Blocks.SPRUCE_SLAB.defaultBlockState();
            terrain.put(c.p(),c.y()+1,rail,palette);
        }
        int lo=o,hi=o;
        while (survey.deckDepth(t,lo-1)>=0) lo--;
        while (survey.deckDepth(t,hi+1)>=0) hi++;
        boolean post=bent && (o==lo || o==hi);
        // Over a village street only the beams under the deck are built, as in 0.3.
        boolean street=terrain.crossesAboveStreet(c.p(),c.ground().y(),c.y());
        int bottom=RoadGame.minY(terrain.level);
        for (int d=1;c.y()-d>bottom;d++) {
            if (!bent && d>1 || !bent && !c.edgeTile() || street && d>1) break;
            var pos=new BlockPos(c.p().x(),c.y()-d,c.p().z());
            var original=terrain.level.getBlockState(pos);
            if (original.hasBlockEntity() || !(original.isAir() || RoadBlocks.water(original) || original.is(RoadBlocks.ICE)
                    || RoadBlocks.canClear(original)) || terrain.protectedAt(c.p(),pos.getY(),pos.getY(),c.route().entersStreet(t),c.streetVerge())) break;
            BlockState state=null;
            if (!bent) state=RoadBlocks.timber(RoadBlocks.axis(ew));
            else if (post) state=RoadBlocks.timber(d>1?Direction.Axis.Y:RoadBlocks.axis(!ew));
            else if ((d-1)%4==0) state=RoadBlocks.timber(RoadBlocks.axis(!ew));
            else if ((d-2)%4==0 && (o==lo+1 || o==hi-1)) {
                // Against the nearer post; on a three-block deck the lone brace swaps sides at each girt.
                int toward=o==lo+1 && o==hi-1?(((d-2)/4)%2==0?-1:1):o==lo+1?-1:1;
                state=stair(stairWood,RoadBlocks.direction(!ew,toward),true).setValue(StairBlock.WATERLOGGED,RoadBlocks.water(original));
            }
            if (state!=null) terrain.put(c.p(),pos.getY(),state,palette);
        }
    }

    private static net.minecraft.world.level.block.state.properties.BooleanProperty prop(Direction d) {
        return switch (d) { case NORTH -> FenceBlock.NORTH; case SOUTH -> FenceBlock.SOUTH; case EAST -> FenceBlock.EAST; default -> FenceBlock.WEST; };
    }

    // The neighbouring row has a rail in the same column: an edge tile of the same deck, at the same height.
    private static boolean railAt(RouteSurvey survey,RoadCell c,int t) {
        if (!survey.raised(t) || survey.grade(t)!=c.y()) return false;
        int offset=c.offset()+survey.center(c.t())-survey.center(t);
        int width=survey.built(t)!=null && !survey.built(t).timber()?5:c.route().width();
        return survey.deckDepth(t,offset)==0 && (width>=4 || offset<0);
    }

    // ---- ford --------------------------------------------------------------------------------------------

    /**
     * One tile of a ford: a bottom slab at the water surface, so the stream runs on over the road and a cart dips half
     * a block into it, on a bed of gravel and cobbles laid where the streambed was.
     */
    void ford(RoadTerrain terrain,RoadCell c) {
        var palette=terrain.materials;
        var ground=c.ground();
        boolean wet=ground.water() && !ground.state().is(RoadBlocks.ICE) && ground.y()==y;
        int mend=blotch(salt+3,c.t(),c.offset());
        var slab=(mend>64?Blocks.MOSSY_COBBLESTONE_SLAB:Blocks.COBBLESTONE_SLAB).defaultBlockState()
                .setValue(SlabBlock.TYPE,SlabType.BOTTOM).setValue(SlabBlock.WATERLOGGED,wet);
        terrain.put(c.p(),y,slab,palette);
        for (int d=1;d<=4;d++) {
            var pos=new BlockPos(c.p().x(),y-d,c.p().z());
            var old=terrain.level.getBlockState(pos);
            if (old.hasBlockEntity() || terrain.protectedAt(c.p(),y-d,y-d,false)) break;
            if (old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old)) { terrain.put(c.p(),y-d,Blocks.COBBLESTONE.defaultBlockState(),palette); continue; }
            if (RoadBlocks.naturalGround(old)) {
                boolean firm=RoadApi.solid(terrain.level.getBlockState(pos.below()));
                terrain.put(c.p(),y-d,(firm && blotch(salt+17,c.t(),c.offset())<58?Blocks.GRAVEL:Blocks.COBBLESTONE).defaultBlockState(),palette);
            }
            break;
        }
    }

    // Stepping stones in the water a block off one edge of the ford.
    private boolean stones(RoadTerrain terrain,Route route) {
        var survey=terrain.survey(route);
        boolean placed=false;
        for (int t:marks) {
            int off=side;
            while (survey.deckDepth(t,off)>=0) off+=side;
            Point p=survey.point(t,off);
            int surveyed=terrain.surveyed(p);
            if (!terrain.owns(p) || !Column.wet(surveyed) || Column.top(surveyed)!=y || terrain.protectedAt(p,y-3,y+1,false)) continue;
            int r=roll(salt+23,t,0,100);
            Block stone=r<40?Blocks.MOSSY_COBBLESTONE:r<75?Blocks.COBBLESTONE:Blocks.STONE;
            if (!set(terrain,p,y,stone.defaultBlockState(),terrain.materials)) continue;
            placed=true;
            for (int d=1;d<=3;d++) {
                var below=terrain.level.getBlockState(new BlockPos(p.x(),y-d,p.z()));
                if (!RoadBlocks.water(below) && !below.isAir()) break;
                terrain.put(p,y-d,Blocks.COBBLESTONE);
            }
        }
        return placed;
    }

    // ---- keeper's booth ----------------------------------------------------------------------------------

    // The booth stands within BOOTH_REACH rows of the abutment, on its own floor, which may sit a block into rising
    // ground or up to three blocks over falling ground, on a stone footing.
    private static final int BOOTH_ROWS=3, BOOTH_DEPTH=3, BOOTH_REACH=5, BOOTH_FOOTING=3;

    /**
     * Where the booth stands, or null: beside the road just off one abutment, on dry ground about level with the road,
     * clear of every carriageway, its near wall two blocks beyond the edge of the lane (three on an imperial highway,
     * whose ditch takes the second). Worked out from the route survey and the undecorated ground alone, so every chunk
     * finds the same site; a village there is checked when it is built.
     */
    Booth site(RoadTerrain terrain,Route route) {
        if (sited) return site;
        Booth found=null;
        var survey=terrain.survey(route);
        int gap=terrain.character(route).imperial()?3:2;
        int firstEnd=roll(salt+2,0,0,2)==0?-1:1;
        search:
        for (int end:new int[]{firstEnd,-firstEnd}) for (int shift=1;shift<=BOOTH_REACH;shift++) for (int s:new int[]{side,-side}) {
            int seat=end<0?left:right;
            int from=end<0?seat-shift-BOOTH_ROWS+1:seat+shift;
            int mid=from+1;
            if (!route.contains(from) || !route.contains(from+BOOTH_ROWS-1)) continue;
            int across=survey.center(mid)+s*(Math.abs(terrain.finish.laneEdge(route,mid,s))+gap);
            int high=Integer.MIN_VALUE,low=Integer.MAX_VALUE;
            boolean ok=true;
            for (int t=from;t<from+BOOTH_ROWS && ok;t++) {
                if (survey.raised(t) || survey.surveyedWet(t)) { ok=false; break; }
                int edge=survey.center(t)+terrain.finish.laneEdge(route,t,s);
                if ((across-edge)*s<gap) { ok=false; break; }
                for (int b=0;b<BOOTH_DEPTH && ok;b++) {
                    Point p=route.eastWest()?new Point(t,across+s*b):new Point(across+s*b,t);
                    int ground=terrain.surveyed(p);
                    if (Column.wet(ground)) ok=false;
                    high=Math.max(high,Column.top(ground));
                    low=Math.min(low,Column.top(ground));
                    // The roads near the booth itself, not those of the chunk asking: every chunk must find the same site.
                    for (Route other:terrain.network.near(new ChunkPos(p.x()>>4,p.z()>>4)))
                        if (other.mayReach(p,8) && terrain.onRoad(other,p,other==route?0:1)) ok=false;
                }
            }
            if (!ok) continue;
            int grade=survey.grade(mid),floor=Math.min(high,grade+1);
            if (floor<grade-1 || high>floor+1 || low<floor-BOOTH_FOOTING) continue;
            found=new Booth(from,across,s,floor);
            break search;
        }
        site=found;
        sited=true;
        if (dumping()) {
            String where=found==null?"none":boothPoint(route,found,1,1).x()+","+boothPoint(route,found,1,1).z()+" floor="+found.floor();
            dump("booth:"+route.route()+":"+left+":"+right,"booth route="+route.route()+" deck="+left+".."+right+" at="+where);
        }
        return found;
    }

    private static boolean ownsPart(RoadTerrain terrain,Route route,Booth booth) {
        for (int a=0;a<BOOTH_ROWS;a++) for (int b=0;b<BOOTH_DEPTH;b++) if (terrain.owns(boothPoint(route,booth,a,b))) return true;
        return false;
    }

    // Every chunk that holds part of the booth can see the whole of it, so they all agree.
    private static boolean inVillage(RoadTerrain terrain,Route route,Booth booth) {
        for (int a=0;a<BOOTH_ROWS;a++) for (int b=0;b<BOOTH_DEPTH;b++)
            if (terrain.protectedAt(boothPoint(route,booth,a,b),booth.floor()-3,booth.floor()+6,false)) return true;
        return false;
    }

    private static Point boothPoint(Route route,Booth booth,int a,int b) {
        int t=booth.from()+a,c=booth.across()+booth.side()*b;
        return route.eastWest()?new Point(t,c):new Point(c,t);
    }

    /**
     * A plank hut, its doorway toward the road, a window in the back and a gable roof along the road; a lantern hangs
     * inside. It stands on its own floor laid at the ground, with a stone footing where the ground dips. It has no
     * logs: felling a tree beside it, here or from the next chunk, follows logs and would take a log post with it.
     */
    private boolean buildBooth(RoadTerrain terrain,Route route,Booth booth,RoadMaterials palette) {
        boolean ew=route.eastWest(),placed=false;
        int f=booth.floor(),s=booth.side();
        var board=planks(palette).defaultBlockState();
        for (int a=0;a<BOOTH_ROWS;a++) for (int b=0;b<BOOTH_DEPTH;b++) {
            Point p=boothPoint(route,booth,a,b);
            if (!terrain.owns(p)) continue;
            placed=true;
            // Clear the room, then the floor and its footing.
            for (int h=1;h<=5;h++) {
                var pos=new BlockPos(p.x(),f+h,p.z());
                var old=terrain.level.getBlockState(pos);
                if (old.is(BlockTags.LOGS)) Trees.fell(terrain,pos);
                else if (!old.isAir() && !old.hasBlockEntity() && (RoadBlocks.canClear(old) || RoadBlocks.naturalGround(old)))
                    terrain.level.setBlock(pos,Blocks.AIR.defaultBlockState(),2);
            }
            terrain.put(p,f,board,palette);
            for (int d=1;d<=BOOTH_FOOTING;d++) {
                var below=terrain.level.getBlockState(new BlockPos(p.x(),f-d,p.z()));
                if (below.hasBlockEntity() || RoadApi.solid(below) && below.getFluidState().isEmpty()) break;
                terrain.put(p,f-d,Blocks.COBBLESTONE.defaultBlockState(),palette);
            }
            boolean corner=(a==0 || a==BOOTH_ROWS-1) && (b==0 || b==BOOTH_DEPTH-1);
            boolean door=b==0 && a==1, inside=a==1 && b==1;
            for (int h=1;h<=3;h++) {
                BlockState state=null;
                if (corner) state=board;
                else if (door) state=h==3?board:null;
                else if (!inside) {
                    // A window in the back wall and in one gable end.
                    boolean window=h==2 && (b==BOOTH_DEPTH-1 || a==(roll(salt+19,0,0,2)==0?0:BOOTH_ROWS-1));
                    state=window?fence(palette).defaultBlockState().setValue(prop(RoadBlocks.direction(ew,-1)),b==BOOTH_DEPTH-1)
                            .setValue(prop(RoadBlocks.direction(ew,1)),b==BOOTH_DEPTH-1)
                            .setValue(prop(RoadBlocks.direction(!ew,-1)),b!=BOOTH_DEPTH-1)
                            .setValue(prop(RoadBlocks.direction(!ew,1)),b!=BOOTH_DEPTH-1):board;
                }
                if (state!=null) terrain.put(p,f+h,state,palette);
            }
            // The roof: a stair over each long wall facing up to a plank ridge with a slab on top.
            BlockState roof;
            if (b==1) {
                terrain.put(p,f+4,board,palette);
                roof=slab(palette).defaultBlockState().setValue(SlabBlock.TYPE,SlabType.BOTTOM);
                terrain.put(p,f+5,roof,palette);
            } else {
                int up=b==0?s:-s;
                terrain.put(p,f+4,stair(stairs(palette),RoadBlocks.direction(!ew,up),false),palette);
            }
            if (inside && terrain.materials.usesLanterns())
                terrain.put(p,f+3,Blocks.LANTERN.defaultBlockState().setValue(LanternBlock.HANGING,true),palette);
        }
        return placed;
    }

    // ---- after the road is laid ----------------------------------------------------------------------------

    /** Builds the parts of the dress that stand off the deck in this chunk: eaves, stepping stones and the booth. */
    boolean fittings(RoadTerrain terrain,Route route,List<Route> routes,RoadMaterials palette) {
        boolean placed=false;
        if (kind==Kind.COVERED) placed|=eaves(terrain,route,palette);
        if (kind==Kind.FORD) placed|=stones(terrain,route);
        if (booth) {
            var at=site(terrain,route);
            if (at!=null && ownsPart(terrain,route,at) && !inVillage(terrain,route,at)) placed|=buildBooth(terrain,route,at,palette);
        }
        return placed;
    }

    // ---- development aid -----------------------------------------------------------------------------------

    private static final String DUMP=System.getProperty("fourwinds.dumpBridges");
    private static final Set<String> DUMPED=ConcurrentHashMap.newKeySet();

    static boolean dumping() { return DUMP!=null; }

    /** -Dfourwinds.dumpBridges=file appends one line per crossing fitted, once each. */
    static void dump(String key,String line) {
        if (DUMP==null || !DUMPED.add(key)) return;
        synchronized (DUMPED) {
            try {
                Files.writeString(Path.of(DUMP),line+System.lineSeparator(),StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE,StandardOpenOption.APPEND);
            } catch (IOException e) {
                RoadLog.failed("Writing the bridge dump",e);
            }
        }
    }
}
