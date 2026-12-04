package dev.fourwinds.roads;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/** The surface of the road: what each tile is paved with, and the footing it lies on. */
final class RoadPaving {
    private RoadPaving() {}

    /** Lays one tile. Returns false where the natural ground is left as it was. */
    static boolean build(RoadTerrain terrain,RoadCell c) {
        long seed=terrain.level.getSeed();
        // With road styles on, the surface follows the road's style, importance and area (RoadSurface).
        var look=terrain.finish.styled && !c.raised()?new RoadSurface(terrain,c):null;
        int clearance=c.headroom();
        boolean track=c.route().width()<5 && !c.raised() && clearance==0 && !c.ground().water();
        int level=c.raised()?DRESSED_STONE:terrain.finish.level(c.route(),c.t(),c.offset());
        boolean worn=track && level<=TRODDEN;
        Tread tread=!worn?null:look!=null?look.tread(c.edgeTile()?0:1):track(seed,c.route(),c.t(),c.offset(),c.edgeTile()?0:1);
        // Keep the plants, roots and original cross-slope on an unworn verge. A shoulder on the
        // downhill side of a rock shelf does not need a column of imported stone under it.
        int fill=c.y()-c.ground().y();
        boolean grassy=RoadBlocks.softVerge(c.ground().state());
        boolean bank=fill>3 && fill<=RoadVerges.EMBANKMENT && grassy;
        if (!c.junction() && !c.raised() && clearance==0 && !c.ground().water() && c.edgeTile()
                && (fill>3 && !bank || tread==Tread.TURF && c.ground().y()<=c.y()+1)) {
            if (fill>=2 && fill<=4 && grassy) terrain.blendShoulder(c.p(),c.ground(),c.y()-1);
            return false;
        }
        boolean snowed=look!=null && look.snowed();
        if (!terrain.clear(c.p(),c.y(),c.ground().y(),clearance)) return false;
        if (clearance>0) {
            terrain.bed(c.p(),c.y(),c.t());
            terrain.sealRoof(c.p(),c.y()+clearance+1);
        }
        if (c.raised()) { BridgeWorks.build(terrain,c); return true; }
        var floor=new BlockPos(c.p().x(),c.y(),c.p().z());
        if (clearance==0 && !c.ground().water() && fill<=0) {
            var nativeFloor=terrain.level.getBlockState(floor);
            var underneath=terrain.level.getBlockState(floor.below());
            // The last course of a natural cave roof carries the road. Leave the limestone or
            // turf lip in place where cutting it would leave an earthen tread hanging in air.
            if ((underneath.isAir() || !underneath.getFluidState().isEmpty()) && RoadBlocks.naturalGround(nativeFloor)
                    && nativeFloor.isFaceSturdy(terrain.level,floor,Direction.UP)) return true;
        }
        Block footing = c.ground().state().is(BlockTags.SAND) ? Blocks.SANDSTONE : Blocks.COBBLESTONE;
        if (look!=null) footing=look.footing(footing);
        if (fill>=5 && terrain.crossesAboveStreet(c.p(),c.ground().y(),c.y())) {
            // The village street passes under the embankment. Keep its right of way open.
            terrain.put(c.p(),c.y()-1,Blocks.STONE_BRICKS);
        } else terrain.foundation(c.p(),c.ground(),c.y(),footing,track || bank);
        if (look!=null) return look.pave(level,track,worn,tread,footing,snowed);
        long salt=salt(seed,c.route());
        int patch=field(salt,c.t(),c.offset(),13,4);
        double drift=(field(salt+51,c.t(),0,21,4)-50)/110.0;
        double mid=c.width()==4?-.5:0;
        int leftRut=(int)Math.round(mid+drift-1);
        boolean wheel=rutted(seed,c.route(),c.t()) && straight(c.route(),c.t()) && (c.offset()==leftRut || c.offset()==leftRut+2);
        int age=wear(seed,c.route(),c.t());
        boolean bareRock=RoadBlocks.rockSurface(c.ground().state());
        boolean stoneBed=fill<=-2 || bareRock;
        // Beside a stone deck the setts continue in the deck's own stone, even across a sandy bank.
        boolean sandy=c.ground().state().is(BlockTags.SAND) && !(level>=PAVED && terrain.survey(c.route()).palette(c.t())!=null);
        Block paving;
        int grade=level;
        String soil=terrain.materials.localSoil(c.ground().state());
        if (c.rise()!=0) {
            int uphill=terrain.survey(c.route()).grade(c.t()+c.rise());
            // A lone change of level gets a half-height landing. Only sustained climbs need stair treads.
            // A flight takes one material across the road: earth on a lane, setts and then dressed stone toward a deck.
            grade=terrain.finish.level(c.route(),c.t(),0);
            boolean landing=uphill==c.y();
            if (sandy) paving=landing?Blocks.SANDSTONE_SLAB:Blocks.SANDSTONE_STAIRS;
            else if (grade>=DRESSED_STONE) paving=landing?Blocks.STONE_BRICK_SLAB:Blocks.STONE_BRICK_STAIRS;
            else if (grade>=GRAVELLED || !track || bareRock) {
                // A step of laid stones, some of them mossy, so the row across the road does not read as a kerb.
                boolean mossy=blotch(salt+229,c.t(),c.offset())>70;
                paving=landing?(mossy?Blocks.MOSSY_COBBLESTONE_SLAB:Blocks.COBBLESTONE_SLAB)
                        :(mossy?Blocks.MOSSY_COBBLESTONE_STAIRS:Blocks.COBBLESTONE_STAIRS);
            }
            else paving=landing?RoadGame.EARTH_SLAB:RoadGame.EARTH_STAIRS;
        } else if (worn) {
            if (c.junction() && tread==Tread.TURF) tread=Tread.EARTH;
            if (tread==Tread.TURF && RoadBlocks.turf(c.ground().state())) {
                // The grass crown between the ruts is the meadow's own turf, carried through a cutting or over a fill.
                if (RoadApi.replaceable(terrain.level.getBlockState(floor.below()))) terrain.put(c.p(),c.y()-1,footing);
                if (c.ground().y()!=c.y() || terrain.level.getBlockState(floor)!=c.ground().state())
                    terrain.level.setBlock(floor,c.ground().state(),2);
                return true;
            }
            if (sandy) paving=c.ground().state().is(Blocks.RED_SAND)?Blocks.RED_SAND:Blocks.SAND;
            else if (bareRock) paving=tread==Tread.GRAVEL?Blocks.GRAVEL:Blocks.COBBLESTONE;
            else paving=tread==Tread.GRAVEL?Blocks.GRAVEL:tread==Tread.PATH?Blocks.DIRT_PATH:Blocks.COARSE_DIRT;
        } else {
            grade=Math.max(level,GRAVELLED);
            if (grade==GRAVELLED && !c.junction() && !stoneBed && !sandy && !wheel && c.edgeTile() && patch<24 && grassy && c.ground().y()==c.y()) {
                if (soil!=null) terrain.clearance.soilFinish(terrain.level,floor,c.ground().y(),c.ground().state(),c.ground().state());
                return true;
            }
            paving=paving(c,grade,sandy,stoneBed,wheel,patch,age,salt);
        }
        // Loose stone needs a bed, and a trodden tread over a cave pocket gets a stone course beneath it.
        if ((paving instanceof FallingBlock || paving==Blocks.DIRT_PATH || paving==Blocks.COARSE_DIRT)
                && RoadApi.replaceable(terrain.level.getBlockState(floor.below())))
            terrain.put(c.p(),c.y()-1,footing);
        // Setts and dressed stone beside a bridge are cut from the same rock as its deck.
        var deckStone=!sandy && grade>=PAVED?terrain.survey(c.route()).palette(c.t()):null;
        var light=RoadMaterials.withSoil((deckStone!=null?deckStone:terrain.materials).state(floorState(c,paving)),soil);
        terrain.level.setBlock(floor,light,2);
        if (soil!=null && (paving==Blocks.DIRT_PATH || paving==Blocks.COARSE_DIRT
                || paving==RoadGame.EARTH_STAIRS || paving==RoadGame.EARTH_SLAB)) {
            terrain.clearance.soilFinish(terrain.level,floor,c.ground().y(),light,light);
        }
        return true;
    }

    /** A step faces the way the road climbs. */
    static BlockState floorState(RoadCell c,Block block) {
        var state=block.defaultBlockState();
        return block instanceof StairBlock && c.rise()!=0?state.setValue(StairBlock.FACING,RoadBlocks.direction(c.route().eastWest(),c.rise())):state;
    }

    private static Block paving(RoadCell c,int grade,boolean sandy,boolean rock,boolean wheel,int patch,int age,long salt) {
        // Short staggered repairs, broad mineral patches and long wheel tracks have different scales.
        int course=Math.floorDiv(c.t()+Math.floorMod(c.offset(),2),3);
        int sett=roll(salt+71,course,c.offset(),100);
        if (sandy) {
            boolean red=c.ground().state().is(Blocks.RED_SAND);
            if (!rock && grade<DRESSED_STONE && (c.edgeTile() && !wheel || c.width()<5 && patch<46))
                return red?Blocks.RED_SAND:Blocks.SAND;
            return grade>=DRESSED_STONE || patch>65? (red?Blocks.CUT_RED_SANDSTONE:Blocks.CUT_SANDSTONE)
                    : (red?Blocks.RED_SANDSTONE:Blocks.SANDSTONE);
        }
        // Ashlar beside a bridge: a smooth kerb, laid blocks and the odd mossy or patched stone.
        if (grade>=DRESSED_STONE) {
            if (c.edgeTile()) return patch>86?Blocks.MOSSY_STONE_BRICKS:Blocks.POLISHED_ANDESITE;
            return sett<10?Blocks.MOSSY_STONE_BRICKS:sett<84?Blocks.STONE_BRICKS:Blocks.COBBLESTONE;
        }
        int mend=blotch(salt+223,c.t(),c.offset()),bare=blotch(salt+211,c.t(),c.offset());
        // A cobbled street: rough kerbstones and setts, mended here and there with a squarer stone and patched
        // with gravel where the upkeep has lapsed. Dressed blocks stay by the bridges, so a kerb never sets ashlar
        // against the gravel beyond it.
        if (grade==PAVED) {
            if (c.edgeTile()) return patch>78?Blocks.MOSSY_COBBLESTONE:Blocks.ANDESITE;
            if (age>62 && bare>72) return Blocks.GRAVEL;
            if (mend>84) return Blocks.ANDESITE;
            return sett<9 || rock && sett<20?Blocks.MOSSY_COBBLESTONE:Blocks.COBBLESTONE;
        }
        // Gravel lies over earth. Where it has worn through, the earth shows in a bare blotch, trodden smooth at
        // its heart, and here and there a hole has been filled with a cobble. Nothing lines up along the road.
        boolean lane=c.route().width()<5;
        int worn=bare+(age-50)/4;
        if (worn>86) return Blocks.DIRT_PATH;
        if (worn>(c.edgeTile()?52:68)) return Blocks.COARSE_DIRT;
        if (c.edgeTile()) return !lane && mend>82?Blocks.MOSSY_COBBLESTONE:Blocks.GRAVEL;
        if (lane) return mend>84 && sett<60?Blocks.COBBLESTONE:Blocks.GRAVEL;
        // A main road is metalled: broken stone packed into the gravel, thickest where it was last mended.
        return mend>58?(sett<14?Blocks.TUFF:Blocks.COBBLESTONE):Blocks.GRAVEL;
    }
}
