package dev.fourwinds.roads;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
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
        BridgeBay bay=c.bridge()?c.span().bay():terrain.survey(c.route()).viaduct(c.t());
        RoadMaterials palette=c.bridge()?c.span().palette():terrain.materials.construction("andesite");
        boolean timber=c.bridge()?c.span().timber():c.route().width()<5;
        boolean bent=timber?bay.support(c.t()):bay.masonryPier(c.t());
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
        if (c.parapet()) {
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
            } else if (!bent && d==depth && bay.bevel(c.t())) {
                var spring=RoadBlocks.direction(c.route().eastWest(),c.t()-bay.left()<bay.right()-c.t()?-1:1);
                state=Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.HALF,Half.TOP)
                        .setValue(StairBlock.FACING,spring).setValue(StairBlock.WATERLOGGED,wet);
            } else {
                state=ashlar(c,pos,wet).defaultBlockState();
            }
            terrain.put(c.p(),pos.getY(),state,palette);
        }
    }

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
