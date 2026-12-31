package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.bridge.BridgeWorks;
import dev.fourwinds.roads.rammer.ToolLoader;
import dev.fourwinds.roads.terrain.Column;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FallingBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/** Builds the foundation and walking surface for one planned tile. */
public final class RoadPaving {
    private static final int HOLLOW = 6;
    private static final int ARCH_SPACING = 11;

    private RoadPaving() {}

    /** True when the tile should count as road, even if a natural floor already supports it. */
    static boolean build(RoadTerrain terrain, RoadCell cell) {
        long seed = terrain.level.getSeed();
        var look = terrain.finish.styled && !cell.raised() ? new RoadSurface(terrain, cell) : null;
        int clearance = cell.headroom();
        boolean track = cell.route().width() < 5 && !cell.raised() && clearance == 0 && !cell.ground().water();
        int level = cell.raised() ? DRESSED_STONE : terrain.finish.level(cell.route(), cell.row(), cell.offset());
        var override = terrain.network.profile.paving(terrain, cell);
        boolean worn = override == null && track && level <= TRODDEN;
        Tread tread = null;
        if (worn) {
            int depth = cell.edgeTile() ? 0 : 1;
            tread = look == null ? track(seed, cell.route(), cell.row(), cell.offset(), depth) : look.tread(depth);
        }

        int fill = cell.y() - cell.ground().y();
        boolean grassy = RoadBlocks.softVerge(cell.ground().state());
        boolean bank = fill > 3 && fill <= RoadVerges.EMBANKMENT && grassy;
        if (leaveVerge(cell, clearance, fill, bank, tread)) {
            if (fill >= 2 && fill <= 4 && grassy) terrain.blendShoulder(cell.point(), cell.ground(), cell.y() - 1);
            return false;
        }

        boolean snowed = look != null && look.snowed();
        if (!terrain.clear(cell.point(), cell.y(), cell.ground().y(), clearance)) return false;
        if (clearance > 0) {
            terrain.bed(cell.point(), cell.y(), cell.row());
            terrain.sealRoof(cell.point(), cell.y() + clearance + 1);
        }
        if (cell.raised()) {
            BridgeWorks.build(terrain, cell);
            return true;
        }

        var floor = new BlockPos(cell.point().x(), cell.y(), cell.point().z());
        if (clearance == 0 && !cell.ground().water() && fill <= 0 && caveRoof(terrain, floor)) return true;
        Block footing = cell.ground().state().is(BlockTags.SAND) ? Blocks.SANDSTONE : Blocks.COBBLESTONE;
        if (look != null) footing = look.footing(footing);
        support(terrain, cell, fill, footing, track || bank);

        // An explicit block in the world settings takes precedence over the local palette, including TFC.
        if (override != null) {
            terrain.level.setBlock(floor, override, 2);
            return true;
        }
        if (look != null) return look.pave(level, track, worn, tread, footing, snowed);
        paveOriginal(terrain, cell, floor, footing, seed, level, track, tread, grassy);
        return true;
    }

    // Keep grass and roots on an unworn verge. Avoid a pillar of stone under the downhill edge.
    private static boolean leaveVerge(RoadCell cell, int clearance, int fill, boolean bank, Tread tread) {
        if (cell.junction() || cell.raised() || clearance > 0 || cell.ground().water() || !cell.edgeTile()) return false;
        if (fill > 3 && !bank) return true;
        return tread == Tread.TURF && cell.ground().y() <= cell.y() + 1;
    }

    private static boolean caveRoof(RoadTerrain terrain, BlockPos floor) {
        var surface = terrain.level.getBlockState(floor);
        var below = terrain.level.getBlockState(floor.below());
        boolean exposed = below.isAir() || !below.getFluidState().isEmpty();
        return exposed && RoadBlocks.naturalGround(surface) && surface.isFaceSturdy(terrain.level, floor, Direction.UP);
    }

    private static void support(RoadTerrain terrain, RoadCell cell, int fill, Block footing, boolean earth) {
        var ground = cell.ground();
        if (fill > 0 && ground.water() && !ground.sea() && RoadBlocks.water(ground.state())
                && ToolLoader.modLoaded("streamsreflowing")) {
            // Streams can carve a channel after the route survey. Even plain water can be part of it.
            if (fill > 1) {
                var below = new BlockPos(cell.point().x(), cell.y() - 1, cell.point().z());
                if (!RoadCompat.hasBlockEntity(terrain.level.getBlockState(below)))
                    terrain.put(cell.point(), below.getY(), footing);
            }
        } else if (fill >= 5 && terrain.crossesAboveStreet(cell.point(), cell.ground().y(), cell.y())) {
            // A village street passes under this embankment.
            terrain.put(cell.point(), cell.y() - 1, Blocks.STONE_BRICKS);
        } else if (fill >= HOLLOW && BridgeLook.on() && (!cell.ground().water() || carved(terrain, cell))) {
            hollow(terrain, cell, footing);
        } else {
            terrain.foundation(cell.point(), cell.ground(), cell.y(), footing, earth);
        }
    }

    // A late ravine or cave mouth has solid ground in the survey and a much lower floor in the chunk.
    private static boolean carved(RoadTerrain terrain, RoadCell cell) {
        int surveyed = terrain.surveyed(cell.point());
        return !Column.wet(surveyed) && Column.top(surveyed) - cell.ground().y() >= HOLLOW - 1;
    }

    private static void hollow(RoadTerrain terrain, RoadCell cell, Block footing) {
        int start = cell.row() - Math.floorMod(cell.row(), ARCH_SPACING);
        var bay = new BridgeBay(start, start + ARCH_SPACING);
        int depth;
        if (carved(terrain, cell)) depth = 2;
        else if (bay.masonryPier(cell.row())) depth = cell.y() - cell.ground().y() - 1;
        else depth = Math.max(2, bay.soffit(cell.row()));

        for (int distance = 1; distance <= depth; distance++) {
            int y = cell.y() - distance;
            if (y <= cell.ground().y() || terrain.protectedAt(cell.point(), y, y, false)) return;
            terrain.put(cell.point(), y, footing);
        }
    }

    /** Surface rules for worlds without road styles. */
    private static void paveOriginal(RoadTerrain terrain, RoadCell cell, BlockPos floor, Block footing,
                                     long seed, int level, boolean track, Tread tread, boolean grassy) {
        long salt = salt(seed, cell.route());
        int row = cell.row();
        int offset = cell.offset();
        int patch = field(salt, row, offset, 13, 4);
        int leftRut = leftWheelOffset(salt, row, cell.width());
        boolean wheel = rutted(seed, cell.route(), row) && straight(cell.route(), row)
                && (offset == leftRut || offset == leftRut + 2);
        int age = wear(seed, cell.route(), row);
        boolean bareRock = RoadBlocks.rockSurface(cell.ground().state());
        boolean stoneBed = cell.y() - cell.ground().y() <= -2 || bareRock;
        boolean sandy = cell.ground().state().is(BlockTags.SAND)
                && !(level >= PAVED && terrain.survey(cell.route()).palette(row) != null);
        int grade = level;
        String soil = terrain.materials.localSoil(cell.ground().state());
        Block material;
        if (cell.rise() != 0) {
            // A flight of steps takes the material of the centre tile across the whole row.
            grade = terrain.finish.level(cell.route(), row, 0);
            material = step(cell, sandy, grade, track, bareRock, salt);
        } else if (tread != null) {
            if (cell.junction() && tread == Tread.TURF) tread = Tread.EARTH;
            if (tread == Tread.TURF && RoadBlocks.turf(cell.ground().state())) {
                carryTurf(terrain, cell, floor, footing);
                return;
            }
            material = wornTrack(cell, tread, sandy, bareRock);
        } else {
            grade = Math.max(level, GRAVELLED);
            boolean leaveGrass = grade == GRAVELLED && !cell.junction() && !stoneBed && !sandy && !wheel
                    && cell.edgeTile() && patch < 24 && grassy && cell.ground().y() == cell.y();
            if (leaveGrass) {
                if (soil != null) {
                    var grass = cell.ground().state();
                    terrain.clearance.soilFinish(terrain.level, floor, cell.ground().y(), grass, grass);
                }
                return;
            }
            material = paving(cell, grade, sandy, stoneBed, wheel, patch, age, salt);
        }
        placeSurface(terrain, cell, floor, footing, material, sandy, grade, soil);
    }

    private static Block step(RoadCell cell, boolean sandy, int grade, boolean track, boolean bareRock, long salt) {
        boolean slab = cell.half();
        if (sandy) return slab ? Blocks.SANDSTONE_SLAB : Blocks.SANDSTONE_STAIRS;
        if (grade >= DRESSED_STONE) return slab ? Blocks.STONE_BRICK_SLAB : Blocks.STONE_BRICK_STAIRS;
        if (grade < GRAVELLED && track && !bareRock) return slab ? RoadGame.EARTH_SLAB : RoadGame.EARTH_STAIRS;

        boolean mossy = blotch(salt + 229, cell.row(), cell.offset()) > 70;
        if (slab) return mossy ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.COBBLESTONE_SLAB;
        return mossy ? Blocks.MOSSY_COBBLESTONE_STAIRS : Blocks.COBBLESTONE_STAIRS;
    }

    private static void carryTurf(RoadTerrain terrain, RoadCell cell, BlockPos floor, Block footing) {
        if (RoadApi.replaceable(terrain.level.getBlockState(floor.below()))) {
            terrain.put(cell.point(), cell.y() - 1, footing);
        }
        if (cell.ground().y() != cell.y() || terrain.level.getBlockState(floor) != cell.ground().state()) {
            terrain.level.setBlock(floor, cell.ground().state(), 2);
        }
    }

    private static Block wornTrack(RoadCell cell, Tread tread, boolean sandy, boolean bareRock) {
        if (sandy) return cell.ground().state().is(Blocks.RED_SAND) ? Blocks.RED_SAND : Blocks.SAND;
        if (tread == Tread.GRAVEL) return Blocks.GRAVEL;
        if (bareRock) return Blocks.COBBLESTONE;
        return tread == Tread.PATH ? RoadCompat.DIRT_PATH : Blocks.COARSE_DIRT;
    }

    private static void placeSurface(RoadTerrain terrain, RoadCell cell, BlockPos floor, Block footing,
                                     Block material, boolean sandy, int grade, String soil) {
        boolean dirt = material == RoadCompat.DIRT_PATH || material == Blocks.COARSE_DIRT;
        if ((material instanceof FallingBlock || dirt) && RoadApi.replaceable(terrain.level.getBlockState(floor.below()))) {
            terrain.put(cell.point(), cell.y() - 1, footing);
        }
        // Carry the stone of a bridge onto its paved approaches.
        var deckStone = !sandy && grade >= PAVED ? terrain.survey(cell.route()).palette(cell.row()) : null;
        var palette = deckStone != null ? deckStone : terrain.materials;
        var state = RoadMaterials.withSoil(palette.state(floorState(cell, material)), soil);
        terrain.level.setBlock(floor, state, 2);
        if (soil != null && (dirt || material == RoadGame.EARTH_STAIRS || material == RoadGame.EARTH_SLAB)) {
            terrain.clearance.soilFinish(terrain.level, floor, cell.ground().y(), state, state);
        }
    }

    /** A step faces the way the road climbs. */
    public static BlockState floorState(RoadCell cell, Block block) {
        var state = block.defaultBlockState();
        if (!(block instanceof StairBlock) || cell.rise() == 0) return state;
        return state.setValue(StairBlock.FACING, RoadBlocks.direction(cell.route().eastWest(), cell.rise()));
    }

    // Patch size, stone pattern and wear are seeded separately so repairs do not repeat in bands.
    private static Block paving(RoadCell cell, int grade, boolean sandy, boolean rock, boolean wheel,
                                int patch, int age, long salt) {
        int course = Math.floorDiv(cell.row() + Math.floorMod(cell.offset(), 2), 3);
        int sett = roll(salt + 71, course, cell.offset(), 100);
        if (sandy) {
            boolean red = cell.ground().state().is(Blocks.RED_SAND);
            boolean loose = cell.edgeTile() && !wheel || cell.width() < 5 && patch < 46;
            if (!rock && grade < DRESSED_STONE && loose) return red ? Blocks.RED_SAND : Blocks.SAND;
            if (grade >= DRESSED_STONE || patch > 65) return red ? Blocks.CUT_RED_SANDSTONE : Blocks.CUT_SANDSTONE;
            return red ? Blocks.RED_SANDSTONE : Blocks.SANDSTONE;
        }
        if (grade >= DRESSED_STONE) {
            if (cell.edgeTile()) return patch > 86 ? Blocks.MOSSY_STONE_BRICKS : Blocks.POLISHED_ANDESITE;
            if (sett < 10) return Blocks.MOSSY_STONE_BRICKS;
            return sett < 84 ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE;
        }

        int mend = blotch(salt + 223, cell.row(), cell.offset());
        int bare = blotch(salt + 211, cell.row(), cell.offset());
        if (grade == PAVED) {
            if (cell.edgeTile()) return patch > 78 ? Blocks.MOSSY_COBBLESTONE : Blocks.ANDESITE;
            if (age > 62 && bare > 72) return Blocks.GRAVEL;
            if (mend > 84) return Blocks.ANDESITE;
            return sett < 9 || rock && sett < 20 ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE;
        }

        // Earth shows through the gravel first at the edge. Main roads also have broken stone in the gravel.
        boolean lane = cell.route().width() < 5;
        int worn = bare + (age - 50) / 4;
        if (worn > 86) return RoadCompat.DIRT_PATH;
        if (worn > (cell.edgeTile() ? 52 : 68)) return Blocks.COARSE_DIRT;
        if (cell.edgeTile()) return !lane && mend > 82 ? Blocks.MOSSY_COBBLESTONE : Blocks.GRAVEL;
        if (lane) return mend > 84 && sett < 60 ? Blocks.COBBLESTONE : Blocks.GRAVEL;
        if (mend <= 58) return Blocks.GRAVEL;
        return sett < 14 ? RoadCompat.TUFF : Blocks.COBBLESTONE;
    }
}
