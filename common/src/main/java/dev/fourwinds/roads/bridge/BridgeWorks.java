package dev.fourwinds.roads.bridge;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.BridgeBay;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadCell;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadPaving;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.route.RouteImportance;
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

public final class BridgeWorks {
    private BridgeWorks() {}

    /** One floating marker per bay. Keep the centre line open for boats and never replace water or ice. */
    public static void buoy(RoadTerrain terrain, List<Route> routes, Point p) {
        for (Route route : routes) {
            int t = route.along(p);
            if (!route.contains(t) || !route.mayReach(p, 4)) continue;
            var survey = terrain.survey(route);
            var span = survey.span(t);
            if (span == null || !survey.reachesLand(t) || survey.offset(p) != 2) continue;
            var bay = span.bay();
            if (t != bay.left() + (bay.right() - bay.left()) / 2) continue;
            var water = terrain.column(p);
            int y = water.y() + 1;
            if (!water.water() || water.sea() || !RoadBlocks.water(water.state())
                    || y + 1 >= RoadGame.maxY(terrain.level) || terrain.protectedAt(p, y, y + 1, false))
                continue;
            var pos = new BlockPos(p.x(), y, p.z());
            if (!terrain.level.getBlockState(pos).isAir() || !terrain.level.getBlockState(pos.above()).isAir())
                continue;
            boolean lit = terrain.materials.usesLanterns();
            terrain.put(p, y, lit ? BlockIds.or("red_wool", Blocks.OAK_PLANKS) : Blocks.OAK_PLANKS);
            terrain.put(p, y + 1, lit ? Blocks.LANTERN : Blocks.OAK_FENCE);
            return;
        }
    }

    public static void cutwater(RoadTerrain terrain, List<Route> routes, Point p) {
        for (Route route : routes) {
            if (!route.mayReach(p, 4)) continue;
            int t = route.along(p);
            var survey = terrain.survey(route);
            var span = survey.span(t);
            if (span == null || span.timber() || !span.bay().support(t) || !survey.reachesLand(t)) continue;
            // A projecting nose would be wider than these piers.
            if ((span.dress() == null || span.dress().look != null) && StoneBridge.on(terrain.materials)) continue;
            int offset = p.across(route.eastWest()) - span.center();
            if (survey.deckDepth(t, offset) != -1) continue;
            var bed = terrain.column(p);
            if (!bed.water() || bed.sea() || span.y() - bed.y() < 4) continue;
            for (int y = span.y() - 3; y >= RoadGame.minY(terrain.level); y--) {
                var pos = new BlockPos(p.x(), y, p.z());
                var old = terrain.level.getBlockState(pos);
                if (RoadCompat.hasBlockEntity(old)
                        || !(old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old))
                        || terrain.protectedAt(p, y, y, false))
                    break;
                var nose = y == span.y() - 3 ? Blocks.STONE_BRICK_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, RoadBlocks.direction(!route.eastWest(), -Integer.signum(offset)))
                        : (y <= bed.y() ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS).defaultBlockState();
                terrain.put(p, y, nose, span.palette());
            }
        }
    }

    /** Widen the parapet above each stone pier to leave room for a pedestrian to step aside. */
    private static void refuge(RoadTerrain terrain, RoadCell c, RoadMaterials palette) {
        if (!RoadConfig.NEW_BUILDINGS.get() || !RoadConfig.styles()
                || terrain.character(c.route()).importance() != RouteImportance.MAIN)
            return;
        var survey = terrain.survey(c.route());
        int t = c.row(), side = survey.deckDepth(t, c.offset() + 1) < 0 ? 1 : -1, out = c.offset() + side;
        if (survey.deckDepth(t, out) >= 0) return;
        // Where the deck steps sideways the column may be the carriageway of the next row: no refuge there.
        for (int d = -1; d <= 1; d += 2)
            if (survey.raised(t + d) && survey.deckDepth(t + d, out + survey.center(t) - survey.center(t + d)) >= 1)
                return;
        Point p = survey.point(t, out);
        if (!terrain.owns(p)) return;
        // The column must be open from the parapet down to firm ground within the height of the pier.
        int ground = Integer.MIN_VALUE;
        for (int y = c.y() + 1; y >= c.y() - 24; y--) {
            var old = terrain.level.getBlockState(new BlockPos(p.x(), y, p.z()));
            boolean open = !RoadCompat.hasBlockEntity(old)
                    && (old.isAir() || RoadBlocks.water(old) || RoadBlocks.canClear(old))
                    && !terrain.protectedAt(p, y, y, false);
            if (open) continue;
            if (y >= c.y()) return;
            ground = y;
            break;
        }
        if (ground == Integer.MIN_VALUE) return;
        for (int y = ground + 1; y <= c.y(); y++) {
            boolean wet = RoadBlocks.water(terrain.level.getBlockState(new BlockPos(p.x(), y, p.z())));
            Block course = wet ? Blocks.MOSSY_STONE_BRICKS
                    : y == c.y() - 1 ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICKS;
            terrain.put(p, y, course.defaultBlockState(), palette);
        }
        terrain.put(p, c.y() + 1, Blocks.STONE_BRICK_SLAB.defaultBlockState(), palette);
    }

    public static void build(RoadTerrain terrain, RoadCell c) {
        BridgeDress dress = c.bridge() ? c.span().dress() : null;
        if (dress != null && dress.kind == BridgeDress.Kind.FORD) {
            dress.ford(terrain, c);
            return;
        }
        BridgeLook look = dress == null ? null : dress.look;
        if (look != null && !look.stone()) {
            look.deck(terrain, c, c.span().palette());
            return;
        }
        var mini = c.bridge() ? null : terrain.mini(c.route(), c.row());
        if (mini != null) {
            mini.deck(terrain, c);
            return;
        }
        BridgeBay bay = c.bridge() ? c.span().bay() : terrain.survey(c.route()).viaduct(c.row());
        RoadMaterials palette = c.bridge() ? c.span().palette() : terrain.materials.construction("andesite");
        boolean timber = c.bridge() ? c.span().timber() : c.route().width() < 5;
        if (!c.bridge() && timber && BridgeLook.on()) {
            BridgeLook.gully(terrain, c);
            return;
        }
        if (dress != null && dress.kind == BridgeDress.Kind.TRESTLE
                || !c.bridge() && timber && trestleGully(terrain, c.route())) {
            BridgeDress.trestle(terrain, c, bay, palette, dress);
            return;
        }
        if (!timber && (look != null || dress == null) && StoneBridge.on(palette)) {
            StoneBridge.build(terrain, c, bay, look);
            return;
        }
        boolean covered = dress != null && dress.covers(c.row());
        boolean bent = timber ? bay.support(c.row()) : bay.masonryPier(c.row());
        boolean low = look != null && look.low();
        if (low) bent = bay.support(c.row());
        Block crown = !low && !timber && !bent && c.bridge() && bay.soffit(c.row()) == 1 ? crown(terrain, c, bay)
                : null;
        Block tread = timber ? (c.rise() == 0 ? Blocks.SPRUCE_PLANKS : Blocks.SPRUCE_STAIRS)
                : (c.rise() == 0 ? Blocks.STONE_BRICKS : Blocks.STONE_BRICK_STAIRS);
        boolean bearing = bay.support(c.row()) && bay.right() - bay.left() >= 5;
        BlockState surface = RoadPaving.floorState(c, tread);
        if (bearing && c.rise() == 0) {
            surface = timber ? RoadBlocks.timber(RoadBlocks.axis(!c.route().eastWest()))
                    : Blocks.POLISHED_ANDESITE.defaultBlockState();
        }
        // The edge of a small stone bridge is a full block, so the deck's half steps never show a gap at its side.
        if (look != null && look.type == BridgeLook.Type.STONE_HUMP)
            surface = (look.slab(c.row()) && !c.edgeTile() ? Blocks.STONE_BRICK_SLAB
                    : bearing ? Blocks.POLISHED_ANDESITE : Blocks.STONE_BRICKS).defaultBlockState();
        if (look != null && palette.usesLanterns()) surface = look.stone(surface, c.point(), c.y());
        if (!timber && !c.edgeTile() && RoadMix.tfc(terrain) && palette.supports(surface.getBlock()))
            terrain.level.setBlock(new BlockPos(c.point().x(), c.y(), c.point().z()),
                    palette.roadBlock(surface.getBlock(), palette.state(surface)), 2);
        else
            terrain.put(c.point(), c.y(), surface, palette);
        if (look != null && c.parapet()) {
            look.parapet(terrain, c, bearing, palette);
        } else if (c.parapet() && (dress == null || !dress.clearApproach(c.row()))) {
            Block cap = timber ? Blocks.SPRUCE_SLAB : bearing ? Blocks.CHISELED_STONE_BRICKS : Blocks.STONE_BRICK_SLAB;
            if (RoadConfig.NEW_BUILDINGS.get() && RoadConfig.styles()) {
                if (timber && bearing)
                    cap = Blocks.STRIPPED_SPRUCE_LOG;
                else if (!BridgeLook.on() && !timber && !bearing && c.bridge() && bay.soffit(c.row()) == 1)
                    cap = Blocks.COBBLESTONE_SLAB;
            }
            terrain.put(c.point(), c.y() + 1, cap.defaultBlockState(), palette);
            if (!timber && c.bridge() && bay.masonryPier(c.row())) refuge(terrain, c, palette);
        }
        int depth = timber
                ? (bent && c.edgeTile() ? c.y() - RoadGame.minY(terrain.level) : bent || c.edgeTile() ? 1 : 0)
                : bent ? c.y() - RoadGame.minY(terrain.level)
                        : low ? BridgeLook.shoulder(bay, c.row()) : bay.soffit(c.row());
        boolean street = terrain.crossesAboveStreet(c.point(), c.ground().y(), c.y());
        if (street) depth = Math.min(depth, 1);
        if (covered && !timber && !bent && !street && StoneBridge.on(palette)) {
            StoneBridge.span(terrain, c, bay, terrain.character(c.route()).style(c.row()),
                    terrain.level.getSeed() ^ c.route().route() * 0x9e3779b97f4a7c15L,
                    c.ground().water() ? c.ground().y() : Integer.MIN_VALUE / 4);
            depth = 0;
        }
        for (int d = 1; d <= depth; d++) {
            var pos = new BlockPos(c.point().x(), c.y() - d, c.point().z());
            var original = terrain.level.getBlockState(pos);
            boolean wet = RoadBlocks.water(original);
            if (RoadCompat.hasBlockEntity(original)
                    || !(original.isAir() || wet || original.is(RoadBlocks.ICE) || RoadBlocks.canClear(original))
                    || terrain.protectedAt(c.point(), pos.getY(), pos.getY(), c.route().entersStreet(c.row()),
                            c.streetVerge()))
                break;
            BlockState state;
            if (timber) {
                state = RoadBlocks.timber(d > 1 ? Direction.Axis.Y : RoadBlocks.axis(bent != c.route().eastWest()));
            } else if (crown != null && d == 1) {
                // Use stairs where the underside of the arch starts to drop.
                var shoulder = RoadBlocks.direction(c.route().eastWest(),
                        bay.soffit(c.row() - 1) > 1 || bay.masonryPier(c.row() - 1) ? -1 : 1);
                state = (crown == Blocks.STONE_BRICK_SLAB
                        ? crown.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.TOP)
                                .setValue(SlabBlock.WATERLOGGED, wet)
                        : crown.defaultBlockState().setValue(StairBlock.HALF, Half.TOP)
                                .setValue(StairBlock.FACING, shoulder)
                                .setValue(StairBlock.WATERLOGGED, wet));
            } else if (!bent && d == depth && (low || bay.bevel(c.row()))) {
                var spring = RoadBlocks.direction(c.route().eastWest(),
                        c.row() - bay.left() < bay.right() - c.row() ? -1 : 1);
                state = Blocks.STONE_BRICK_STAIRS.defaultBlockState().setValue(StairBlock.HALF, Half.TOP)
                        .setValue(StairBlock.FACING, spring).setValue(StairBlock.WATERLOGGED, wet);
            } else if (look == null && dressedFace(c, palette) && !bent && d == depth && depth > 1) {
                state = Blocks.POLISHED_ANDESITE.defaultBlockState();
            } else if (look == null && dressedFace(c, palette) && d == 1 && palette.supports(Blocks.SMOOTH_STONE)) {
                state = Blocks.SMOOTH_STONE.defaultBlockState();
            } else {
                state = ashlar(c, pos, wet).defaultBlockState();
            }
            terrain.put(c.point(), pos.getY(),
                    look != null && palette.usesLanterns() ? look.stone(state, c.point(), pos.getY()) : state, palette);
        }
        if (covered) dress.cover(terrain, c, palette);
    }

    /** Return null to keep the full block when a short or flat arch has no room for a stepped crown. */
    private static Block crown(RoadTerrain terrain, RoadCell c, BridgeBay bay) {
        if (!RoadConfig.styles() || terrain.character(c.route()).importance() != RouteImportance.MAIN) return null;
        int t = c.row();
        boolean lowBack = bay.soffit(t - 1) > 1 || bay.masonryPier(t - 1),
                lowAhead = bay.soffit(t + 1) > 1 || bay.masonryPier(t + 1);
        if (lowBack && lowAhead) return null;
        if (lowBack || lowAhead) {
            // A shoulder only where the crown beyond it is at least two blocks long.
            int dir = lowBack ? 1 : -1;
            return bay.soffit(t + dir) == 1 && !bay.masonryPier(t + dir) && bay.soffit(t + 2 * dir) == 1
                    && !bay.masonryPier(t + 2 * dir)
                            ? Blocks.STONE_BRICK_STAIRS
                            : null;
        }
        // A crown slab needs a stepped arch around it, not a flat bay between close piers.
        return bay.soffit(bay.left() + 2) > 1 || bay.soffit(bay.right() - 1) > 1 ? Blocks.STONE_BRICK_SLAB : null;
    }

    private static boolean dressedFace(RoadCell c, RoadMaterials palette) {
        return RoadConfig.NEW_BUILDINGS.get() && c.bridge() && c.edgeTile()
                && palette.supports(Blocks.POLISHED_ANDESITE);
    }

    private static boolean trestleGully(RoadTerrain terrain, Route route) {
        if (!RoadConfig.styles()) return false;
        var importance = terrain.character(route).importance();
        return importance == RouteImportance.ORDINARY || importance == RouteImportance.MINOR;
    }

    /**
     * A roof or booth can extend into a chunk with no deck tiles.
     * Find crossings from the survey before placing those extra blocks.
     */
    public static boolean fittings(RoadTerrain terrain, List<Route> routes) {
        if (!RoadConfig.styles()) return false;
        var chunk = RoadCompat.center(terrain.level);
        var done = new HashSet<BridgeDress>();
        boolean placed = false;
        for (Route route : routes) {
            int lo = route.eastWest() ? chunk.getMinBlockX() : chunk.getMinBlockZ();
            var survey = terrain.survey(route);
            // A booth stands at most a few rows beyond the abutment it belongs to.
            for (int t = Math.max(route.start(), lo - FITTING_REACH); t <= Math.min(route.end(),
                    lo + 15 + FITTING_REACH); t++) {
                var span = survey.span(t);
                if (span == null || span.dress() == null || !done.add(span.dress())) continue;
                placed |= span.dress().fittings(terrain, route, routes, span.palette());
            }
            if (BridgeLook.on()) placed |= BridgeLook.gullies(terrain, route) | MiniBridge.fittings(terrain, route);
        }
        return placed;
    }

    private static final int FITTING_REACH = 8;

    // The arch exposes every side of the pier, so use dressed stone all the way through.
    private static Block ashlar(RoadCell c, BlockPos pos, boolean wet) {
        int weather = roll(c.route().route() * 0x9e3779b97f4a7c15L ^ pos.getY(), c.point().x(), c.point().z(), 100);
        if (wet) return weather < 75 ? Blocks.MOSSY_STONE_BRICKS : Blocks.STONE_BRICKS;
        if (!c.ground().water() && pos.getY() == c.ground().y() + 1) return Blocks.POLISHED_ANDESITE;
        boolean splash = pos.getY() <= c.ground().y() + 3;
        if (weather < (splash ? 30 : 6)) return Blocks.MOSSY_STONE_BRICKS;
        return weather >= 95 ? Blocks.CRACKED_STONE_BRICKS : Blocks.STONE_BRICKS;
    }
}
