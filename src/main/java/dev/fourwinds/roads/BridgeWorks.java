package dev.fourwinds.roads;

import java.util.HashSet;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import static dev.fourwinds.roads.RoadLayout.*;

/** Builds bridges and viaducts: decks, arches, piers and cutwaters. */
final class BridgeWorks {
    private BridgeWorks() {}

    /** The pointed nose on the upstream and downstream side of a river pier. */
    static void cutwater(RoadTerrain terrain,List<Route> routes,Point p) {
        for (Route route:routes) {
            if (!route.mayReach(p,4)) continue;
            int t=route.along(p);
            var survey=terrain.survey(route);
            var span=survey.span(t);
            if (span==null || span.timber() || !span.bay().support(t) || !survey.reachesLand(t)) continue;
            int offset=p.across(route.eastWest())-span.center();
            if (survey.deckDepth(t,offset)!=-1) continue;
            var bed=terrain.column(p);
            if (!bed.water() || bed.sea() || span.y()-bed.y()<4) continue;
            for (int y=span.y()-3;y>=RoadGame.minY(terrain.level);y--) {
                var pos=new BlockPos(p.x(),y,p.z());
                var old=terrain.level.getBlockState(pos);
                if (old.hasBlockEntity() || !(old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old))
                        || terrain.protectedAt(p,y,y,false)) break;
                var nose=y==span.y()-3?Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING,RoadBlocks.direction(!route.eastWest(),-Integer.signum(offset)))
                        : (y<=bed.y()?Blocks.MOSSY_STONE_BRICKS:Blocks.STONE_BRICKS).defaultBlockState();
                terrain.put(p,y,nose,span.palette());
            }
        }
    }

    /** One tile of deck with everything that carries it. */
    static void build(RoadTerrain terrain,RoadCell c) {
        BridgeDress dress=c.bridge()?c.span().dress():null;
        if (dress!=null && dress.kind==BridgeDress.Kind.FORD) { dress.ford(terrain,c); return; }
        BridgeBay bay=c.bridge()?c.span().bay():terrain.survey(c.route()).viaduct(c.t());
        RoadMaterials palette=c.bridge()?c.span().palette():terrain.materials.construction("andesite");
        boolean timber=c.bridge()?c.span().timber():c.route().width()<5;
        if (dress!=null && dress.kind==BridgeDress.Kind.TRESTLE || !c.bridge() && timber && trestleGully(terrain,c.route())) {
            BridgeDress.trestle(terrain,c,bay,palette,dress);
            return;
        }
        boolean covered=dress!=null && dress.covers(c.t());
        boolean bent=timber?bay.support(c.t()):bay.masonryPier(c.t());
        Block crown=!timber && !bent && c.bridge() && bay.soffit(c.t())==1?crown(terrain,c,bay):null;
        Block tread=timber?(c.rise()==0?Blocks.SPRUCE_PLANKS:Blocks.SPRUCE_STAIRS)
                :(c.rise()==0?Blocks.STONE_BRICKS:Blocks.STONE_BRICK_STAIRS);
        boolean bearing=bay.support(c.t()) && bay.right()-bay.left()>=5;
        BlockState surface=RoadPaving.floorState(c,tread);
        if (bearing && c.rise()==0) {
            // A transverse sill marks each pile bent. Masonry has a dressed course over each pier.
            surface=timber?RoadBlocks.timber(RoadBlocks.axis(!c.route().eastWest()))
                    :Blocks.POLISHED_ANDESITE.defaultBlockState();
        }
        terrain.put(c.p(),c.y(),surface,palette);
        if (c.parapet() && !covered) {
            Block cap=timber?Blocks.SPRUCE_SLAB:bearing?Blocks.CHISELED_STONE_BRICKS:Blocks.STONE_BRICK_SLAB;
            terrain.put(c.p(),c.y()+1,cap.defaultBlockState(),palette);
        }
        int depth=timber?(bent && c.edgeTile()?c.y()-RoadGame.minY(terrain.level):bent || c.edgeTile()?1:0)
                :bent?c.y()-RoadGame.minY(terrain.level):bay.soffit(c.t());
        if (terrain.crossesAboveStreet(c.p(),c.ground().y(),c.y())) depth=Math.min(depth,1);
        for (int d=1;d<=depth;d++) {
            var pos=new BlockPos(c.p().x(),c.y()-d,c.p().z());
            var original=terrain.level.getBlockState(pos);
            boolean wet=RoadBlocks.water(original);
            if (original.hasBlockEntity() || !(original.isAir() || wet || original.is(RoadBlocks.ICE) || RoadBlocks.canClear(original))
                    || terrain.protectedAt(c.p(),pos.getY(),pos.getY(),c.route().entersStreet(c.t()),c.streetVerge())) break;
            BlockState state;
            if (timber) {
                // A cap beam lies across each pile bent and stringers run along the deck between them.
                state=RoadBlocks.timber(d>1?Direction.Axis.Y:RoadBlocks.axis(bent!=c.route().eastWest()));
            } else if (crown!=null && d==1) {
                // The crown of an arch on a main road: a slab, or a stair at each shoulder, so the soffit curves.
                var shoulder=RoadBlocks.direction(c.route().eastWest(),bay.soffit(c.t()-1)>1 || bay.masonryPier(c.t()-1)?-1:1);
                state=(crown==Blocks.STONE_BRICK_SLAB?crown.defaultBlockState().setValue(SlabBlock.TYPE,SlabType.TOP)
                        .setValue(SlabBlock.WATERLOGGED,wet)
                        :crown.defaultBlockState().setValue(StairBlock.HALF,Half.TOP).setValue(StairBlock.FACING,shoulder)
                        .setValue(StairBlock.WATERLOGGED,wet));
            } else if (!bent && d==depth && bay.bevel(c.t())) {
                var spring=RoadBlocks.direction(c.route().eastWest(),c.t()-bay.left()<bay.right()-c.t()?-1:1);
                state=Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.HALF,Half.TOP)
                        .setValue(StairBlock.FACING,spring).setValue(StairBlock.WATERLOGGED,wet);
            } else {
                state=ashlar(c,pos,wet).defaultBlockState();
            }
            terrain.put(c.p(),pos.getY(),state,palette);
        }
        if (covered) dress.cover(terrain,c,palette);
    }

    /**
     * With road styles, the block under the deck at the crown of a stone arch on a main road: a top slab where the crown
     * runs on, an upside-down stair at a shoulder where the arch steps down toward a pier, and null (the dressed block of
     * 0.3) for a crown too short to curve or a bay with no step at all.
     */
    private static Block crown(RoadTerrain terrain,RoadCell c,BridgeBay bay) {
        if (!RoadConfig.styles() || terrain.character(c.route()).importance()!=RouteImportance.MAIN) return null;
        int t=c.t();
        boolean lowBack=bay.soffit(t-1)>1 || bay.masonryPier(t-1),lowAhead=bay.soffit(t+1)>1 || bay.masonryPier(t+1);
        if (lowBack && lowAhead) return null;
        if (lowBack || lowAhead) {
            // A shoulder only where the crown beyond it is at least two blocks long.
            int dir=lowBack?1:-1;
            return bay.soffit(t+dir)==1 && !bay.masonryPier(t+dir) && bay.soffit(t+2*dir)==1 && !bay.masonryPier(t+2*dir)
                    ?Blocks.STONE_BRICK_STAIRS:null;
        }
        // A crown slab needs a stepped arch around it, not a flat bay between close piers.
        return bay.soffit(bay.left()+2)>1 || bay.soffit(bay.right()-1)>1?Blocks.STONE_BRICK_SLAB:null;
    }

    // With road styles, a timber viaduct over a dry gully on a lesser road is a trestle.
    private static boolean trestleGully(RoadTerrain terrain,Route route) {
        if (!RoadConfig.styles()) return false;
        var importance=terrain.character(route).importance();
        return importance==RouteImportance.ORDINARY || importance==RouteImportance.MINOR;
    }

    /**
     * With road styles, what stands off the decks of this chunk's crossings once the road is laid: the eaves of a
     * covered bridge, a ford's stepping stones and a keeper's booth. Each crossing is found from its own survey, so
     * every chunk it touches builds its share. Returns true when anything was placed.
     */
    static boolean fittings(RoadTerrain terrain,List<Route> routes) {
        if (!RoadConfig.styles()) return false;
        var chunk=terrain.level.getCenter();
        var done=new HashSet<BridgeDress>();
        boolean placed=false;
        for (Route route:routes) {
            int lo=route.eastWest()?chunk.getMinBlockX():chunk.getMinBlockZ();
            var survey=terrain.survey(route);
            // A booth stands at most a few rows beyond the abutment it belongs to.
            for (int t=Math.max(route.start(),lo-FITTING_REACH);t<=Math.min(route.end(),lo+15+FITTING_REACH);t++) {
                var span=survey.span(t);
                if (span==null || span.dress()==null || !done.add(span.dress())) continue;
                placed|=span.dress().fittings(terrain,route,routes,span.palette());
            }
        }
        return placed;
    }

    private static final int FITTING_REACH=8;

    // Every face of a pier shows in an arch, so it is dressed stone right through rather than a rubble core.
    // The courses standing in the river are green with moss, the footing on dry ground is a smooth plinth,
    // and here and there a block above has cracked or gathered moss.
    private static Block ashlar(RoadCell c,BlockPos pos,boolean wet) {
        int weather=roll(c.route().route()*0x9e3779b97f4a7c15L^pos.getY(),c.p().x(),c.p().z(),100);
        if (wet) return weather<75?Blocks.MOSSY_STONE_BRICKS:Blocks.STONE_BRICKS;
        if (!c.ground().water() && pos.getY()==c.ground().y()+1) return Blocks.POLISHED_ANDESITE;
        boolean splash=pos.getY()<=c.ground().y()+3;
        if (weather<(splash?30:6)) return Blocks.MOSSY_STONE_BRICKS;
        return weather>=95?Blocks.CRACKED_STONE_BRICKS:Blocks.STONE_BRICKS;
    }
}
