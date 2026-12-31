package dev.fourwinds.roads.gen;

import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.RoadVersion;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.terrain.Column;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ButtonBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

final class RoadVerges {
    static final int WIDTH = 6, EMBANKMENT = 8;

    /** A change to the ground beside the road, planned before any of the chunk is graded. */
    interface Shoulder {
        void build(RoadTerrain terrain);
    }

    record Bank(Point p, RoadTerrain.RoadColumn ground, int y, boolean styled) implements Shoulder {
        @Override
        public void build(RoadTerrain terrain) {
            boolean snow = styled
                    && terrain.level.getBlockState(new BlockPos(p.x(), ground.y() + 1, p.z())).is(Blocks.SNOW);
            terrain.blendShoulder(p, ground, y);
            if (snow && terrain.level.getBlockState(new BlockPos(p.x(), y, p.z())) == ground.state())
                snow(terrain, p, y);
        }
    }

    /** Loose material on the turf beyond the kerb. The strip is not part of the road. */
    record Worn(Point p, RoadTerrain.RoadColumn ground, Block material) implements Shoulder {
        @Override
        public void build(RoadTerrain terrain) {
            var pos = new BlockPos(p.x(), ground.y(), p.z());
            var level = terrain.level;
            if (level.getBlockState(pos) != ground.state() || !level.isEmptyBlock(pos.above())) return;
            if (material == Blocks.GRAVEL
                    && !level.getBlockState(pos.below()).isFaceSturdy(level, pos.below(), Direction.UP))
                return;
            terrain.put(p, ground.y(), material);
        }
    }

    record Wall(Point p, int bottom, int top, boolean retaining, Block stone) {
        void build(RoadTerrain terrain) {
            if (retaining)
                terrain.faceBank(p, bottom, top, stone);
            else
                terrain.sealSide(p, bottom, top);
        }
    }

    private RoadVerges() {}

    private static void snow(RoadTerrain terrain, Point p, int y) {
        var pos = new BlockPos(p.x(), y + 1, p.z());
        var snow = Blocks.SNOW.defaultBlockState();
        if (terrain.level.getBlockState(pos).isAir() && snow.canSurvive(terrain.level, pos))
            terrain.level.setBlock(pos, snow, 2);
    }

    static Shoulder shoulder(RoadTerrain terrain, List<Route> routes, Point p) {
        Route nearest = null;
        int distance = WIDTH + 1, edgeOffset = 0;
        for (Route route : routes) {
            int t = route.along(p);
            if (!route.contains(t) || !route.mayReach(p, 2 + WIDTH)) continue;
            int offset = terrain.survey(route).offset(p);
            int d = -terrain.finish.depth(route, t, offset);
            if (d <= 0) return null;
            if (d < distance) {
                distance = d;
                nearest = route;
                edgeOffset = terrain.finish.edge(route, t, Integer.signum(offset));
            }
        }
        if (nearest == null) return null;
        int t = nearest.along(p);
        var survey = terrain.survey(nearest);
        Point edge = survey.point(t, edgeOffset);
        var ground = terrain.column(p);
        var roadEdge = terrain.column(edge);
        var spine = terrain.column(survey.point(t, 0));
        if (!ground.valid() || !roadEdge.valid() || ground.water() || roadEdge.water() || ground.sea() || roadEdge.sea()
                || spine.water() || spine.sea() || !ground.state().is(RoadBlocks.GROUND))
            return null;
        int deck = survey.grade(t), surveyed = terrain.surveyed(edge);
        if (Column.wet(surveyed)) return null;
        int edgeCut = Column.top(surveyed) - deck;
        if (edgeCut < -EMBANKMENT || edgeCut > 9 || survey.raised(t)) return null;
        boolean soil = RoadBlocks.softVerge(ground.state()) || ground.state().is(BlockTags.SAND)
                || ground.state().is(Blocks.GRAVEL)
                || RoadMaterials.quarry(ground.state()) != null && !RoadBlocks.rockSurface(ground.state());
        // Only dress the dry, grassy margins of an imperial road. The usual banks carry the road
        // at its mouths, across water and past buildings. A stone facing keeps its own height.
        boolean highway = distance <= 4 && terrain.finish.styled && RoadBlocks.softVerge(ground.state())
                && nearest.fromStop(t) > 8 && terrain.finish.rows(nearest).imperial
                && !survey.surveyedWet(t) && !survey.raised(t - 1) && !survey.raised(t + 1);
        int y = highway ? highwayBank(distance, ground.y(), deck) : bankHeight(distance, ground.y(), deck, soil);
        int fill = deck - ground.y();
        // Steepen high banks enough to reach the original ground within the verge.
        if (soil && fill > 4 && fill <= EMBANKMENT)
            y = Math.max(ground.y(), deck - Math.max(distance, (distance * fill + WIDTH - 1) / WIDTH));
        if (nearest.width() < 5) {
            // Leave gentle cross-slopes alone on lanes. In a deep cut, grade the bank to avoid a vertical wall.
            if (y > ground.y() && distance > 3 && fill <= 3) return null;
            if (y < ground.y() && edgeCut < 2) y = distance <= 2 ? Math.max(y, ground.y() - 1) : ground.y();
        }
        if (y == ground.y()) {
            if (!highway || distance > 2 || y != deck || terrain.network.tfc
                    || !(ground.state().is(Blocks.GRASS_BLOCK) || ground.state().is(Blocks.DIRT)))
                return null;
            var wear = highwayVerge(salt(terrain.level.getSeed(), nearest), t, Integer.signum(edgeOffset), distance);
            if (wear == Tread.TURF || terrain.protectedAt(p, y - 1, y + 1, false)) return null;
            return new Worn(p, ground, wear == Tread.GRAVEL ? Blocks.GRAVEL : Blocks.COARSE_DIRT);
        }
        if (terrain.protectedAt(p, Math.min(y, ground.y()) - 1, Math.max(y, ground.y()) + 2, false)) return null;
        return new Bank(p, ground, y, terrain.finish.styled);
    }

    /**
     * This pass runs after plants and structures. Only lower bare turf on solid dirt so we don't break an
     * attachment or open a stream bank.
     */
    static void lowerLip(RoadTerrain terrain, Point p, BlockPos floor, BlockState turf) {
        var level = terrain.level;
        if (!level.getBlockState(floor).is(Blocks.DIRT)
                || terrain.protectedAt(p, floor.getY() - 1, floor.getY() + 3, false))
            return;
        var support = level.getBlockState(floor.below());
        if (!support.is(Blocks.DIRT) && !support.is(Blocks.STONE)) return;
        var cover = level.getBlockState(floor.above(2));
        if (!cover.isAir() && !cover.is(RoadVersion.SHORT_GRASS) && !cover.is(Blocks.FERN)) return;
        if (!level.isEmptyBlock(floor.above(3))) return;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            var adjacent = new Point(p.x() + side.getStepX(), p.z() + side.getStepZ());
            if (!RoadMargins.stableSide(floor.getY(), terrain.surveyed(adjacent))) return;
            // Also check the actual blocks for a cave opening, late water or an attached object.
            var next = floor.relative(side);
            var base = level.getBlockState(next);
            // A neighbouring patch may already be a path, with a slightly lower top but a solid base.
            if (!base.getFluidState().isEmpty() || !base.isFaceSturdy(level, next, Direction.DOWN)) return;
            var lip = level.getBlockState(next.above());
            if (!lip.getFluidState().isEmpty() || !level.getBlockState(next.above(2)).getFluidState().isEmpty()) return;
            // Loose pieces rest on their own ground. A wall button or torch could be fixed to this lip.
            if (!lip.isAir() && !lip.is(Blocks.GRASS_BLOCK) && !lip.is(Blocks.DIRT)
                    && !lip.is(RoadVersion.SHORT_GRASS) && !lip.is(Blocks.FERN)
                    && !(lip.getBlock() instanceof SlabBlock) && !(lip.getBlock() instanceof TrapDoorBlock)
                    && !(lip.getBlock() instanceof ButtonBlock && BlockBits.with(lip, "face", "floor") == lip))
                return;
        }
        // The usual grading checks the cap again and moves grass and ferns down with it.
        terrain.blendShoulder(p, new RoadTerrain.RoadColumn(floor.getY() + 1, turf, false, false), floor.getY());
    }

    static Wall wall(RoadTerrain terrain, List<Route> routes, Point p) {
        int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        Wall bank = null;
        for (Route route : routes) {
            if (!route.mayReach(p, 4)) continue;
            int t = route.along(p);
            int distance = terrain.finish.depth(route, t, terrain.survey(route).offset(p));
            if (distance >= 0 && route.contains(t)) return null;
            if (distance < -1) continue;
            for (Direction side : Direction.Plane.HORIZONTAL) {
                Point neighbor = new Point(p.x() + side.getStepX(), p.z() + side.getStepZ());
                if (!terrain.onRoad(route, neighbor, 0)) continue;
                var ground = terrain.column(neighbor);
                if (!ground.valid() || ground.sea()) continue;
                int y = terrain.grade(route, neighbor);
                if (ground.needsTunnel(y)) {
                    low = Math.min(low, y);
                    high = Math.max(high, y + RoadTerrain.TUNNEL_HEIGHT + 1);
                } else if (route.width() == 5) {
                    var outer = terrain.column(p);
                    if (outer.valid() && !outer.water() && outer.y() >= y + 2 && outer.y() <= y + 6)
                        bank = new Wall(p, y + 1, Math.min(y + 3, outer.y() - 1), true, facing(terrain, route, t));
                }
            }
        }
        return high < low ? bank : new Wall(p, low, high, false, Blocks.COBBLESTONE);
    }

    private static Block facing(RoadTerrain terrain, Route route, int t) {
        if (!terrain.finish.styled) return Blocks.COBBLESTONE;
        var style = terrain.finish.rows(route).style(t);
        if (style == RoadStyle.DESERT) return Blocks.SANDSTONE;
        if (style == RoadStyle.BADLANDS) return Blocks.RED_SANDSTONE;
        return Blocks.COBBLESTONE;
    }
}
