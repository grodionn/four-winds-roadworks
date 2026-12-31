package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.terrain.Column;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.chunk.ChunkAccess;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plan one stop inside a single chunk. Reserve potential inn sites first. A caravan camp uses the same
 * footprint as a shelter.
 */
public record RoadsideStop(Point front, int y, boolean eastWest, int side, boolean shelter, String quarry, boolean camp,
        String wood, int cloth) {
    RoadsideStop(Point front, int y, boolean eastWest, int side, boolean shelter, String quarry) {
        this(front, y, eastWest, side, shelter, quarry, false, "", 0);
    }

    private Point point(int u, int v) {
        return eastWest ? new Point(front.x() + u, front.z() + v * side)
                : new Point(front.x() + v * side, front.z() + u);
    }

    private int half() { return WaysidePlan.half(shelter); }

    private boolean framed() { return shelter && RoadConfig.NEW_BUILDINGS.get(); }

    /** The framed roof needs one extra block of headroom at the ridge. */
    private int headroom(int v) {
        return WaysidePlan.headroom(shelter, v) + (framed() && v == 3 ? 1 : 0);
    }

    private int back() { return WaysidePlan.back(shelter); }

    public static RoadsideStop find(RoadTerrain terrain, List<Route> routes) {
        var chunk = RoadCompat.center(terrain.level);
        for (Route road : routes) {
            if (road.width() < 4) continue;
            int mid = road.eastWest() ? RoadCompat.midX(chunk) : RoadCompat.midZ(chunk);
            int group = Math.floorDiv(mid, 2 * SPACING), t = stopStation(terrain.level.getSeed(), road, group);
            for (int candidate : new int[]{t, crossroads(terrain.level.getSeed(), road, true),
                    crossroads(terrain.level.getSeed(), road, false)}) {
                if ((mid >> 4) != (candidate >> 4) || !road.contains(candidate)) continue;
                if (candidate == t && road.fromStop(t) <= 40) continue;
                if (RoadConfig.styles() && nearInn(terrain.level.getSeed(), terrain.network.tfc, road, candidate))
                    continue;
                var site = survey(terrain, road, candidate, Math.floorDiv(candidate, 2 * SPACING));
                if (site != null && terrain.owns(site.front) && site.suitable(terrain, routes))
                    return site.styled(terrain, road, candidate);
            }
        }
        return null;
    }

    private static int crossroads(long seed, Route road, boolean first) {
        var end = first ? road.first() : road.last();
        if (end.kind() != Route.End.WAYPOINT || roll(seed ^ 0x5a17L, road.route(), first ? 1 : 2, 2) != 0)
            return Integer.MIN_VALUE / 2;
        return first ? road.start() + 30 : road.end() - 30;
    }

    /**
     * Keep fences, walls and milestones twelve rows clear of these sites. Include potential inns even if the
     * final site check can still reject them.
     */
    public static int[] stations(long seed, boolean tfc, Route road, int t) {
        int[] stops = stopStations(seed, road, t);
        if (!RoadConfig.styles()) return stops;
        int[] sites = RoadSites.reserved(seed, tfc, road);
        if (sites.length == 0) return stops;
        int[] all = java.util.Arrays.copyOf(stops, stops.length + sites.length);
        System.arraycopy(sites, 0, all, stops.length, sites.length);
        return all;
    }

    public static int[] stopStations(long seed, Route road, int t) {
        int group = Math.floorDiv(t, 2 * SPACING);
        return new int[]{stopStation(seed, road, group - 1), stopStation(seed, road, group),
                stopStation(seed, road, group + 1),
                crossroads(seed, road, true), crossroads(seed, road, false)};
    }

    private static boolean nearInn(long seed, boolean tfc, Route road, int t) {
        if (tfc) return false;
        var chain = road.chain();
        int[] inn = RoadSites.innWindow(seed, chain);
        int i = chain.index(road);
        return inn != null && i >= 0 && Math.abs(chain.along(i, t) - inn[0]) <= 60 && RoadSites.innOn(chain, inn[0]);
    }

    private RoadsideStop styled(RoadTerrain terrain, Route road, int t) {
        if (!RoadConfig.styles()) return this;
        var look = terrain.character(road);
        var style = look.style(t);
        if (SiteDump.wanted())
            SiteDump.note("stop " + SiteDump.xz(front) + " shelter=" + (shelter ? 1 : 0) + " " + style);
        if (!shelter || !terrain.materials.usesLanterns() || !RoadConfig.CARAVAN_CAMPS.near(front.x(), front.z(), 24))
            return this;
        if (style != RoadStyle.DESERT && style != RoadStyle.SAVANNA && style != RoadStyle.BADLANDS) return this;
        int cloth = roll(terrain.level.getSeed() ^ 0xc10755L, front.x(), front.z(), 16);
        SiteDump.note("planned CAMP " + SiteDump.xz(front) + " y=" + y);
        return new RoadsideStop(front, y, eastWest, side, true, quarry, true,
                RoadSites.wood(style, look.region(t)) + "|" + RoadSites.stone(style), cloth);
    }

    private static RoadsideStop survey(RoadTerrain terrain, Route road, int station, int group) {
        var lane = terrain.survey(road);
        long salt = terrain.level.getSeed() ^ (road.eastWest() ? 92867L : 22993L);
        int preferred = roll(salt, road.route(), group, 2) == 0 ? -1 : 1;
        boolean shelter = roll(salt + 31, road.route(), group, 5) < 2;
        // All neighbouring chunks select the same clearing from the pre-decoration survey.
        for (int delta : new int[]{0, -2, 2}) {
            int t = station + delta;
            if (lane.raised(t) || lane.surveyedWet(t)) continue;
            int roadY = lane.grade(t);
            for (int side : new int[]{preferred, -preferred}) {
                Point front = lane.point(t, terrain.finish.edge(road, t, side) + 2 * side);
                int ground = terrain.surveyed(front), y = Column.top(ground);
                if (Column.wet(ground) || Math.abs(y - roadY) > 1) continue;
                if (y + 7 >= RoadGame.maxY(terrain.level)) continue;
                var site = new RoadsideStop(front, y, road.eastWest(), side, shelter, terrain.quarry(front));
                Point a = site.point(-site.half(), 0), b = site.point(site.half(), site.back());
                if ((a.x() >> 4) != (b.x() >> 4) || (a.z() >> 4) != (b.z() >> 4)) continue;
                if (site.levelGround(terrain)) return site;
            }
        }
        return null;
    }

    private boolean levelGround(RoadTerrain terrain) {
        if (terrain.falls(point(-half(), 0), point(half(), back()))) return false;
        if (y <= terrain.level.getSeaLevel() + 4) {
            for (Direction dir : Direction.Plane.HORIZONTAL) {
                var p = new Point(front.x() + 8 * dir.getStepX(), front.z() + 8 * dir.getStepZ());
                if (Column.wet(terrain.surveyed(p))) return false;
            }
        }
        for (int u = -half(); u <= half(); u++)
            for (int v = 0; v <= back(); v++) {
                int ground = terrain.surveyed(point(u, v));
                if (Column.wet(ground) || Math.abs(Column.top(ground) - y) > 1) return false;
            }
        return true;
    }

    private boolean suitable(RoadTerrain terrain, List<Route> routes) {
        for (int u = -half(); u <= half(); u++)
            for (int v = 0; v <= back(); v++) {
                Point p = point(u, v);
                if (terrain.protectedAt(p, y - 2, y + 6, false)) return false;
                for (Route road : routes)
                    if (road.mayReach(p, 6) && terrain.onRoad(road, p, 0)) return false;
            }
        return true;
    }

    public CompoundTag save() {
        var tag = new CompoundTag();
        tag.putInt("x", front.x());
        tag.putInt("z", front.z());
        tag.putInt("y", y);
        tag.putBoolean("ew", eastWest);
        tag.putInt("side", side);
        tag.putBoolean("shelter", shelter);
        tag.putString("quarry", quarry);
        if (camp) {
            tag.putBoolean("camp", true);
            tag.putString("wood", wood);
            tag.putInt("cloth", cloth);
        }
        return tag;
    }

    public static RoadsideStop load(CompoundTag tag) {
        return new RoadsideStop(new Point(RoadGame.intOf(tag, "x"), RoadGame.intOf(tag, "z")), RoadGame.intOf(tag, "y"),
                RoadGame.boolOf(tag, "ew"),
                RoadGame.intOf(tag, "side"), RoadGame.boolOf(tag, "shelter"), RoadGame.stringOf(tag, "quarry"),
                RoadGame.boolOf(tag, "camp"), RoadGame.stringOf(tag, "wood"), RoadGame.intOf(tag, "cloth"));
    }

    private int ground(ServerLevel level, ChunkAccess chunk, Point p, int headroom) {
        if ((p.x() >> 4) != RoadGame.chunkX(chunk.getPos()) || (p.z() >> 4) != RoadGame.chunkZ(chunk.getPos()))
            return Integer.MIN_VALUE;
        var pos = new BlockPos.MutableBlockPos(p.x(), y, p.z());
        int top = y + headroom;
        for (int h = top; h >= y - 1; h--) {
            var state = chunk.getBlockState(RoadCompat.atY(pos, h));
            if (RoadBlocks.softCover(state)) continue;
            if (h > y + 1 || RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty()
                    || state.is(RoadBlocks.ICE) || state.is(BlockTags.ICE)
                    || !state.is(RoadBlocks.GROUND) || !state.isFaceSturdy(level, pos, Direction.UP))
                break;
            var below = pos.below();
            var footing = chunk.getBlockState(below);
            if (!footing.is(BlockTags.ICE) && footing.isFaceSturdy(level, below, Direction.UP)) return h;
            break;
        }
        return Integer.MIN_VALUE;
    }

    public boolean finish(ServerLevel level, ChunkAccess chunk) {
        if (camp) {
            int split = wood.indexOf('|');
            boolean built = RoadSites.build(level, chunk,
                    new RoadSites.Site(RoadSites.Kind.CAMP, front, y, eastWest, side, (cloth & 1) == 0 ? 1 : -1, cloth,
                            split < 0 ? wood : wood.substring(0, split),
                            split < 0 ? "cobble" : wood.substring(split + 1), quarry));
            SiteDump.note((built ? "built " : "skipped ") + "CAMP " + SiteDump.xz(front) + " y=" + y);
            return built;
        }
        // Late surface decoration can leave a stop one block below its verge.
        // Fit to the actual ground, within the same chunk and the surveyed headroom.
        int half = half(), back = back();
        boolean canLift = RoadConfig.NEW_BUILDINGS.get() && y + 7 < RoadGame.maxY(level);
        int raised = 0;
        boolean thresholdHigh = false;
        for (int u = -half; u <= half; u++)
            for (int v = 0; v <= back; v++) {
                Point p = point(u, v);
                int h = ground(level, chunk, p, headroom(v));
                if (h == Integer.MIN_VALUE) return false;
                if (h < y) canLift = false;
                if (h > y) {
                    raised++;
                    if (u == 0 && v == 0) thresholdHigh = true;
                }
                if (canLift) {
                    var above = chunk.getBlockState(new BlockPos(p.x(), y + headroom(v) + 1, p.z()));
                    if (!RoadBlocks.softCover(above)) canLift = false;
                }
            }
        if (canLift && WaysidePlan.lift(shelter, raised, thresholdHigh))
            return new RoadsideStop(front, y + 1, eastWest, side, shelter, quarry).place(level, chunk);
        return place(level, chunk);
    }

    private boolean place(ServerLevel level, ChunkAccess chunk) {
        int half = half(), back = back();
        boolean tfc = RoadMaterials.isTfc(level);
        var stone = RoadMaterials.construction(tfc, quarry);
        boolean modern = RoadConfig.NEW_BUILDINGS.get();
        for (int u = -half; u <= half; u++)
            for (int v = 0; v <= back; v++) {
                if (!(modern ? WaysidePlan.framedFloor(shelter, u, v) : WaysidePlan.floor(shelter, u, v))) continue;
                Point p = point(u, v);
                for (int i = y + 1; i <= y + headroom(v); i++) {
                    var pos = new BlockPos(p.x(), i, p.z());
                    if (!chunk.getBlockState(pos).isAir())
                        RoadGame.setBlock(chunk, pos, Blocks.AIR.defaultBlockState());
                }
                boolean base = WaysidePlan.footing(shelter, u, v) || !shelter && v == 1;
                var soil = new BlockPos(p.x(), y, p.z());
                String local = RoadMaterials.soil(chunk.getBlockState(soil.below()));
                // A dark path across black mollisol can look like an open pit.
                // Use local paving under a TFC shelter and at the mounting block.
                Block paving = base ? Blocks.COBBLESTONE : modern && tfc ? Blocks.STONE_BRICKS : RoadCompat.DIRT_PATH;
                var surface = stone.state(paving.defaultBlockState());
                RoadGame.setBlock(chunk, soil, RoadMaterials.withSoil(surface, local));
            }
        if (framed()) {
            drawFramed(chunk, stone, tfc);
            return true;
        }
        Direction away = RoadBlocks.direction(!eastWest, side);
        WaysidePlan.draw(shelter, (u, v, h, piece) -> {
            BlockState state = switch (piece) {
                case BASE -> Blocks.COBBLESTONE.defaultBlockState();
                case STEP ->
                    (RoadConfig.NEW_BUILDINGS.get() ? Blocks.STONE_BRICKS : Blocks.COBBLESTONE).defaultBlockState();
                case LOW_STEP ->
                    (RoadConfig.NEW_BUILDINGS.get() && h > 1 ? Blocks.STONE_BRICK_SLAB : Blocks.COBBLESTONE_SLAB)
                            .defaultBlockState();
                case POST -> Blocks.SPRUCE_FENCE.defaultBlockState();
                case TIE -> RoadBlocks.timber(RoadBlocks.axis(eastWest));
                case CROSS_TIE -> RoadBlocks.timber(RoadBlocks.axis(!eastWest));
                case SEAT, ROOF_IN, ROOF_OUT -> Blocks.SPRUCE_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, piece == WaysidePlan.Piece.ROOF_OUT ? away.getOpposite() : away);
                case RIDGE -> Blocks.SPRUCE_SLAB.defaultBlockState();
            };
            put(chunk, stone, u, v, h, state);
        });
        return true;
    }

    /**
     * The framed shelter must fit the original plot. Fall back to the older materials for blocks missing from
     * the TerraFirmaCraft palette.
     */
    private void drawFramed(ChunkAccess chunk, RoadMaterials stone, boolean tfc) {
        Direction away = RoadBlocks.direction(!eastWest, side), toward = away.getOpposite();
        Direction plusU = eastWest ? Direction.EAST : Direction.SOUTH;
        var alongU = RoadBlocks.axis(eastWest);
        boolean lighter = !tfc && RoadConfig.styles() && RoadConfig.VERGE_DETAILS.near(front.x(), front.z(), 8);
        var upright = lighter ? Blocks.STRIPPED_SPRUCE_LOG : Blocks.STRIPPED_DARK_OAK_LOG;
        BlockState post = pick(stone, upright.defaultBlockState(), RoadBlocks.timber(Direction.Axis.Y));
        BlockState tie = pick(stone,
                Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, alongU),
                RoadBlocks.timber(alongU));
        BlockState cross = pick(stone,
                Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS,
                        RoadBlocks.axis(!eastWest)),
                RoadBlocks.timber(RoadBlocks.axis(!eastWest)));
        BlockState stairs = pick(stone, Blocks.DARK_OAK_STAIRS.defaultBlockState(),
                Blocks.SPRUCE_STAIRS.defaultBlockState());
        BlockState ridge = pick(stone, Blocks.DARK_OAK_PLANKS.defaultBlockState(),
                Blocks.SPRUCE_PLANKS.defaultBlockState());
        BlockState cap = pick(stone, Blocks.DARK_OAK_SLAB.defaultBlockState(), Blocks.SPRUCE_SLAB.defaultBlockState());
        BlockState foot = pick(stone, Blocks.STONE_BRICKS.defaultBlockState(), Blocks.COBBLESTONE.defaultBlockState());
        for (int u = -3; u <= 3; u++) {
            BlockState tiles = Math.abs(u) == 3 ? stairs : Blocks.SPRUCE_STAIRS.defaultBlockState();
            put(chunk, stone, u, 1, 3, cap.setValue(SlabBlock.TYPE, SlabType.TOP));
            put(chunk, stone, u, 2, 4, tiles.setValue(StairBlock.FACING, away));
            if (Math.abs(u) == 3)
                put(chunk, stone, u, 3, 4, stairs.setValue(StairBlock.FACING, u < 0 ? plusU : plusU.getOpposite()));
            else {
                put(chunk, stone, u, 3, 5, ridge);
                put(chunk, stone, u, 3, 6, cap);
            }
            put(chunk, stone, u, 4, 4, tiles.setValue(StairBlock.FACING, toward));
            put(chunk, stone, u, 5, 3, cap.setValue(SlabBlock.TYPE, SlabType.TOP));
            for (int v = 2; v <= 4; v += 2)
                put(chunk, stone, u, v, 3, tie);
        }
        for (int u = -2; u <= 2; u += 4) {
            Direction in = u < 0 ? plusU : plusU.getOpposite();
            for (int v = 2; v <= 4; v += 2) {
                put(chunk, stone, u, v, 1, foot);
                put(chunk, stone, u, v, 2, post);
                put(chunk, stone, u + (u < 0 ? -1 : 1), v, 2,
                        stairs.setValue(StairBlock.FACING, in).setValue(StairBlock.HALF, Half.TOP));
            }
            put(chunk, stone, u, 3, 3, cross);
            put(chunk, stone, u, 3, 4, post);
        }
        var seat = lighter ? Blocks.OAK_STAIRS : Blocks.SPRUCE_STAIRS;
        for (int u = -1; u <= 1; u++)
            put(chunk, stone, u, 4, 1, seat.defaultBlockState().setValue(StairBlock.FACING, away));
        if (!tfc && RoadConfig.ROAD_LIGHTS.near(front.x(), front.z(), 8)) {
            Block chain = BlockIds.first("minecraft:iron_chain", "minecraft:chain");
            if (chain != null) {
                put(chunk, stone, 0, 3, 4, chain.defaultBlockState());
                put(chunk, stone, 0, 3, 3, RoadCompat.hangingLantern());
            }
        }
    }

    private static BlockState pick(RoadMaterials stone, BlockState framed, BlockState old) {
        return stone.supports(framed.getBlock()) ? framed : old;
    }

    private void put(ChunkAccess chunk, RoadMaterials stone, int u, int v, int h, BlockState state) {
        Point p = point(u, v);
        RoadGame.setBlock(chunk, new BlockPos(p.x(), y + h, p.z()), stone.state(state));
    }
}
