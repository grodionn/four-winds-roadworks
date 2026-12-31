package dev.fourwinds.roads.structure;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLayout;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RegionCharacter;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.route.RouteChain;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.structure.SiteDrawing.Part;
import dev.fourwinds.roads.structure.SiteDrawing.Piece;
import dev.fourwinds.roads.terrain.Column;
import dev.fourwinds.roads.travel.RoadPasses;
import dev.fourwinds.roads.travel.Signpost;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoorHingeSide;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.WallSide;
import net.minecraft.world.level.chunk.ChunkAccess;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Plan sites on the original terrain. One chunk owns the building, but paths and planting can cross into a
 * neighbour. Place signs during decoration. Recheck the building against real blocks in {@link #finish}, after
 * nearby trees have grown and before lighting.
 */
public final class RoadSites {
    enum Kind { INN, WELL, SHRINE, CAIRN, CAMP }

    private static final int INN_LENGTH = 500, INN_STEP = 4, INN_TRIES = 6, INN_REACH = INN_STEP * INN_TRIES + 8,
            INN_SPACING = 240;
    private static final int SHRINE_LENGTH = 420, SHRINE_FROM_ENDS = 150, SHRINE_TRIES = 3, SHRINE_STEP = 5,
            SHRINE_CLEAR = 40;
    private static final int PASS_STEP = RoadPasses.STEP, PASS_TRIES = 3;
    private static final int WARN_NEAR = 40, WARN_FAR = 80;
    // Use the small well if the full layout or its paving won't fit.
    static final int PLAIN_WELL = 4;
    private static final String[] CLOTH = {"white", "yellow", "orange", "red", "brown", "light_gray", "lime"};
    private static final String[] CANVAS = {"white", "yellow", "orange", "red", "brown", "light_gray", "green"};
    private static final String[] BEDS = {"red", "blue", "green", "brown", "cyan", "yellow", "white"};
    private static final String[] FLOWERS = {"poppy", "dandelion", "cornflower", "oxeye_daisy", "azure_bluet",
            "allium"};
    private static final int BOARD_REACH = 16;
    private static final Site[] NONE = {};

    /** One site: the corner of its frame, its level, and which way its u and v run in the world. */
    record Site(Kind kind, Point front, int y, boolean eastWest, int side, int flip, int variant, String wood,
            String stone, String quarry) {
        Point point(int u, int v) {
            return eastWest ? new Point(front.x() + u * flip, front.z() + v * side)
                    : new Point(front.x() + v * side, front.z() + u * flip);
        }

        /** A point of the building, whose chunk builds it. Yard parts may lie in the next chunk. */
        Point home() {
            for (var part : drawing())
                if (!part.yard()) return point(part.u(), part.v());
            return front;
        }

        List<Part> drawing() {
            return switch (kind) {
                case INN -> framed() ? SiteDrawing.innFramed(variant, shape()) : SiteDrawing.inn(variant);
                case WELL -> !framed() ? SiteDrawing.well((variant & 1) != 0, (variant & 2) != 0)
                        : (variant & PLAIN_WELL) != 0 ? SiteDrawing.wellTight((variant & 1) != 0)
                                : SiteDrawing.wellFramed((variant & 1) != 0, (variant & 2) != 0);
                case SHRINE -> framed() ? SiteDrawing.shrineFramed((variant & 1) != 0, (variant & 2) != 0)
                        : SiteDrawing.shrine((variant & 1) != 0, (variant & 2) != 0);
                case CAIRN -> framed() ? SiteDrawing.cairnFramed(shape()) : SiteDrawing.cairn();
                case CAMP -> framed() ? SiteDrawing.campFramed() : SiteDrawing.camp();
            };
        }

        Site plain() {
            return new Site(kind, front, y, eastWest, side, flip, variant | PLAIN_WELL, wood, stone, quarry);
        }

        boolean framed() { return RoadConfig.NEW_BUILDINGS.get(); }

        String canvas() {
            return framed() ? CANVAS[Math.floorMod(variant + shape(), CANVAS.length)]
                    : CLOTH[Math.floorMod(variant, CLOTH.length)];
        }

        int shape() {
            // Inn candidates advance four rows at a time. Mix both coordinates
            // before picking the stable length and whether to add a cross gable.
            if (kind == Kind.INN) return roll(0x208dL, front.x(), front.z(), 4);
            return Math.floorMod(front.x() * 31 + front.z() * 17 + y * 7, 16);
        }

        Direction direction(SiteDrawing.Facing facing) {
            return switch (facing) {
                case U_POS -> along(flip);
                case U_NEG -> along(-flip);
                case V_POS -> RoadBlocks.direction(!eastWest, side);
                case V_NEG -> RoadBlocks.direction(!eastWest, -side);
                case NONE -> Direction.UP;
            };
        }

        private Direction along(int sign) { return RoadBlocks.direction(eastWest, sign); }

        int[] step(Direction d) {
            int dx = d.getStepX(), dz = d.getStepZ();
            return eastWest ? new int[]{dx * flip, dz * side} : new int[]{dz * flip, dx * side};
        }

        CompoundTag save() {
            var tag = new CompoundTag();
            tag.putString("kind", kind.name());
            tag.putInt("x", front.x());
            tag.putInt("z", front.z());
            tag.putInt("y", y);
            tag.putBoolean("ew", eastWest);
            tag.putInt("side", side);
            tag.putInt("flip", flip);
            tag.putInt("variant", variant);
            tag.putString("wood", wood);
            tag.putString("stone", stone);
            tag.putString("quarry", quarry == null ? "" : quarry);
            return tag;
        }

        static Site load(CompoundTag tag) {
            Kind kind;
            try {
                kind = Kind.valueOf(RoadGame.stringOf(tag, "kind"));
            } catch (IllegalArgumentException e) {
                return null;
            }
            String quarry = RoadGame.stringOf(tag, "quarry");
            return new Site(kind, new Point(RoadGame.intOf(tag, "x"), RoadGame.intOf(tag, "z")),
                    RoadGame.intOf(tag, "y"),
                    RoadGame.boolOf(tag, "ew"), RoadGame.intOf(tag, "side"), RoadGame.intOf(tag, "flip"),
                    RoadGame.intOf(tag, "variant"),
                    RoadGame.stringOf(tag, "wood"), RoadGame.stringOf(tag, "stone"), quarry.isEmpty() ? null : quarry);
        }
    }

    private record Warning(Point p, int y, Direction faces) {}

    private record Board(Site frame, int y) {}

    private record Crossroads(Site well, Board board) {}

    private record Plans(Cache<RouteChain, Site[]> inns, Cache<RouteChain, Site[]> shrines,
            Cache<RouteChain, Site[]> cairns,
            Cache<RouteChain, Optional<Warning>> warnings, Cache<Point, Crossroads> crossroads) {}

    private static final Map<RoadNetwork, Plans> WORLDS = new WeakHashMap<>();
    private static final Cache<RouteChain, int[]> PASSES = CacheBuilder.newBuilder().weakKeys().maximumSize(4096)
            .build();

    private RoadSites() {}

    private static Plans plans(RoadNetwork network) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(network, n -> new Plans(chainCache(), chainCache(), chainCache(),
                    CacheBuilder.newBuilder().weakKeys().maximumSize(4096).build(),
                    CacheBuilder.newBuilder().maximumSize(2048).build()));
        }
    }

    private static <V> Cache<RouteChain, V> chainCache() {
        return CacheBuilder.newBuilder().weakKeys().maximumSize(4096).build();
    }

    // Read each setting for the whole site.
    // If one corner has already been explored, the rest must use the same settings.

    private static final int SITE_SIDE = 48, CROSSROADS_REACH = 40;
    // Include all candidate positions and enough room for the yard when reserving an inn.
    private static final int INN_BOX = 72;

    public static boolean on(RoadConfig.Flag flag, RouteChain road, int s, int reach) {
        if (!flag.varies()) return flag.get();
        int[] b = box(road, s, reach);
        return flag.at(b[0], b[1], b[2], b[3]);
    }

    static boolean innOn(RouteChain road, int centre) { return on(RoadConfig.INNS, road, centre, INN_BOX); }

    static boolean campsOn(RouteChain road, int centre) { return on(RoadConfig.CARAVAN_CAMPS, road, centre, INN_BOX); }

    private static boolean shrineOn(RouteChain road, int shrine) {
        return on(RoadConfig.SHRINES, road, shrine, SHRINE_TRIES * SHRINE_STEP + 16);
    }

    private static boolean warningOn(RouteChain road, int warning) {
        return on(RoadConfig.OUTPOST_WARNINGS, road, warning, 24);
    }

    // The cairns of a road are planned together, so they share one switch over the land of every pass.
    private static boolean cairnsOn(RouteChain road, int[] passes) {
        var flag = RoadConfig.PASS_CAIRNS;
        if (!flag.varies() || passes.length == 0) return flag.get();
        int[] all = null;
        for (int pass : passes) {
            int[] b = box(road, pass, PASS_TRIES * PASS_STEP + 16);
            all = all == null ? b
                    : new int[]{Math.min(all[0], b[0]), Math.min(all[1], b[1]), Math.max(all[2], b[2]),
                            Math.max(all[3], b[3])};
        }
        return flag.at(all[0], all[1], all[2], all[3]);
    }

    /**
     * Return min X, min Z, max X, max Z from the route plan.
     * Use the same bounds in every chunk that touches the site.
     */
    static int[] box(RouteChain road, int s, int reach) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int last = road.length() - 1;
        int from = Math.max(0, Math.min(last, s - reach)), to = Math.max(0, Math.min(last, s + reach));
        for (int u = from; u <= to; u = u == to ? to + 1 : Math.min(to, u + 8)) {
            int i = road.legAt(u);
            var leg = road.leg(i);
            int t = road.row(i, u), c = leg.center(t);
            int x = leg.eastWest() ? t : c, z = leg.eastWest() ? c : t;
            minX = Math.min(minX, x);
            maxX = Math.max(maxX, x);
            minZ = Math.min(minZ, z);
            maxZ = Math.max(maxZ, z);
        }
        if (minX > maxX) {
            var a = road.head().target();
            minX = maxX = a.x();
            minZ = maxZ = a.z();
        }
        return new int[]{minX - SITE_SIDE, minZ - SITE_SIDE, maxX + SITE_SIDE, maxZ + SITE_SIDE};
    }

    /**
     * Reserve the whole inn search window before placing fences or milestones. A failed site can't change the
     * spacing in a neighbouring chunk.
     */
    static int[] reserved(long seed, boolean tfc, Route leg) {
        if (!RoadConfig.styles()) return new int[0];
        var road = leg.chain();
        int i = road.index(leg);
        if (i < 0) return new int[0];
        var rows = new ArrayList<Integer>();
        // Each reserved row protects twelve rows on each side. Cover the inn and its yard out to INN_REACH.
        int[] inn = tfc ? null : innWindow(seed, road);
        if (inn != null && !innOn(road, inn[0])) inn = null;
        if (inn != null)
            for (int d = -INN_REACH + 12; d < INN_REACH; d += 20)
                addRow(rows, road, i, inn[0] + Math.min(d, INN_REACH - 12));
        int shrine = shrineCentre(seed, road);
        if (shrine >= 0 && !shrineOn(road, shrine)) shrine = -1;
        if (shrine >= 0) {
            addRow(rows, road, i, shrine - 8);
            addRow(rows, road, i, shrine + 8);
        }
        int[] passes = passes(road);
        if (cairnsOn(road, passes))
            for (int pass : passes) {
                addRow(rows, road, i, pass - 8);
                addRow(rows, road, i, pass + 8);
            }
        int warning = warningCentre(seed, road);
        if (warning >= 0 && !warningOn(road, warning)) warning = -1;
        if (warning >= 0) {
            addRow(rows, road, i, warning - 6);
            addRow(rows, road, i, warning + 6);
        }
        int[] out = new int[rows.size()];
        for (int k = 0; k < out.length; k++)
            out[k] = rows.get(k);
        return out;
    }

    private static void addRow(List<Integer> rows, RouteChain road, int leg, int s) {
        if (s < 0 || s >= road.length() || road.along(leg, road.row(leg, s)) != s) return;
        rows.add(road.row(leg, s));
    }

    /** Place signs now. Clear trees and record the buildings for {@link #finish}. */
    public static void plan(RoadTerrain terrain, List<Route> routes) {
        if (!RoadConfig.styles() || routes.isEmpty()) return;
        if (SiteDump.wanted()) SiteDump.write(terrain.network);
        var plans = plans(terrain.network);
        var chunk = RoadCompat.center(terrain.level);
        var seen = new HashSet<RouteChain>();
        var sites = new ArrayList<Site>();
        for (Route route : routes) {
            var road = route.chain();
            if (!seen.add(road)) continue;
            gather(terrain, plans, road, chunk, sites).ifPresent(w -> {
                if (terrain.owns(w.p())) buildWarning(terrain, w);
            });
        }
        for (Point crossing : crossroadsNear(routes, chunk)) {
            var here = Caches.once(plans.crossroads(), crossing, () -> crossroadsPlan(terrain, crossing));
            if (here.well() != null) sites.add(here.well());
            if (here.board() != null && terrain.owns(here.board().frame().front())) buildBoard(terrain, here.board());
        }
        for (var site : sites) {
            if (site == null) continue;
            // Neighbouring chunks place only the parts of the yard they own.
            boolean building = terrain.owns(site.home());
            if (!building && !ownsYard(terrain, site)) continue;
            if (!prepare(terrain, site, building)) {
                if (building)
                    SiteDump.note("unprepared " + site.kind() + " " + SiteDump.xz(site.front()) + " y=" + site.y());
                continue;
            }
            var tag = site.save();
            if (!building) tag.putBoolean("yard", true);
            terrain.clearance.site(tag);
            if (building) SiteDump.note("planned " + site.kind() + " " + SiteDump.xz(site.front()) + " y=" + site.y());
        }
    }

    private static Optional<Warning> gather(RoadTerrain terrain, Plans plans, RouteChain road, ChunkPos chunk,
            List<Site> sites) {
        long seed = terrain.network.seed;
        int[] inn = innWindow(seed, road);
        if (inn != null && touches(road, inn[0], INN_REACH + 12, chunk) && innOn(road, inn[0]))
            for (var site : Caches.once(plans.inns(), road, () -> innPlan(terrain, road, inn[0])))
                sites.add(site);
        int shrine = shrineCentre(seed, road);
        if (shrine >= 0 && touches(road, shrine, SHRINE_TRIES * SHRINE_STEP + 8, chunk) && shrineOn(road, shrine))
            for (var site : Caches.once(plans.shrines(), road, () -> shrinePlan(terrain, road, shrine)))
                sites.add(site);
        int[] passes = passes(road);
        if (cairnsOn(road, passes))
            for (int pass : passes)
                if (touches(road, pass, PASS_TRIES * PASS_STEP + 8, chunk)) {
                    for (var site : Caches.once(plans.cairns(), road, () -> cairnPlan(terrain, road)))
                        sites.add(site);
                    break;
                }
        int warning = warningCentre(seed, road);
        return warning >= 0 && touches(road, warning, 16, chunk) && warningOn(road, warning)
                ? Caches.once(plans.warnings(), road, () -> warningPlan(terrain, road, warning))
                : Optional.empty();
    }

    /** Bounds of the candidate sites, expanded by one block on all sides. */
    public static List<int[]> grounds(RoadTerrain terrain, List<Route> routes) {
        var out = new ArrayList<int[]>();
        if (!RoadConfig.styles()) return out;
        var plans = plans(terrain.network);
        var chunk = RoadCompat.center(terrain.level);
        var seen = new HashSet<RouteChain>();
        var sites = new ArrayList<Site>();
        for (Route route : routes)
            if (seen.add(route.chain()))
                gather(terrain, plans, route.chain(), chunk, sites).ifPresent(w -> out.add(land(w.p(), w.p())));
        for (var site : sites) {
            if (site == null) continue;
            int[] b = SiteDrawing.bounds(site.drawing());
            out.add(land(site.point(b[0], b[2]), site.point(b[1], b[3])));
        }
        return out;
    }

    private static int[] land(Point a, Point b) {
        return new int[]{Math.min(a.x(), b.x()) - 2, Math.min(a.z(), b.z()) - 2, Math.max(a.x(), b.x()) + 2,
                Math.max(a.z(), b.z()) + 2};
    }

    private static boolean ownsYard(RoadTerrain terrain, Site site) {
        for (var part : site.drawing())
            if (part.yard() && terrain.owns(site.point(part.u(), part.v()))) return true;
        return false;
    }

    private static boolean touches(RouteChain road, int s, int reach, ChunkPos chunk) {
        for (int d = -reach; d <= reach; d += 8) {
            int at = RoadLayout.clamp(s + d, 0, road.length() - 1);
            int i = road.legAt(at);
            var leg = road.leg(i);
            var p = leg.point(road.row(i, at), 0);
            if (Math.abs((p.x() >> 4) - RoadGame.chunkX(chunk)) <= 2
                    && Math.abs((p.z() >> 4) - RoadGame.chunkZ(chunk)) <= 2)
                return true;
        }
        return false;
    }

    private static boolean prepare(RoadTerrain terrain, Site site, boolean building) {
        var parts = site.drawing();
        int top = 0;
        for (var part : parts)
            top = Math.max(top, part.h());
        var columns = new HashSet<Long>();
        for (var part : parts) {
            Point p = site.point(part.u(), part.v());
            if (!terrain.owns(p) || !building && !part.yard() || !columns.add(Column.key(part.u(), part.v()))) continue;
            if (terrain.protectedAt(p, site.y() - 3, site.y() + top + 1, false)) return false;
        }
        // Fell trees while the neighbouring chunks are still accessible.
        // Include the inn yard and the path to the well.
        if (site.kind() == Kind.INN || site.kind() == Kind.WELL) {
            int[] b = SiteDrawing.bounds(parts);
            int round = site.kind() == Kind.WELL ? 2 : 1, first = site.kind() == Kind.WELL ? -5 : Math.max(0, b[2] - 1);
            for (int u = b[0] - round; u <= b[1] + round; u++)
                for (int v = first; v <= b[3] + round; v++) {
                    Point p = site.point(u, v);
                    if (terrain.owns(p)) columns.add(Column.key(u, v));
                }
        }
        var pos = new BlockPos.MutableBlockPos();
        var felled = new ArrayList<Point>();
        for (long column : columns) {
            Point p = site.point((int) (column >> 32), (int) column);
            for (int h = 0; h <= top + 1; h++) {
                pos.set(p.x(), site.y() + h, p.z());
                if (!Trees.woody(terrain.level.getBlockState(pos))) continue;
                Trees.fell(terrain, pos.immutable());
                felled.add(p);
            }
        }
        for (Point p : felled)
            for (int h = site.y() + 1; h >= site.y() - 4; h--) {
                var state = terrain.level.getBlockState(pos.set(p.x(), h, p.z()));
                if (state.isAir()) continue;
                if (state.is(Blocks.DIRT) && terrain.level.getBlockState(pos.above()).isAir())
                    terrain.level.setBlock(pos.immutable(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
                break;
            }
        return true;
    }

    static int[] innWindow(long seed, RouteChain road) {
        int length = road.length();
        if (length < INN_LENGTH) return null;
        var importance = RouteImportance.of(road);
        if (importance != RouteImportance.MAIN && importance != RouteImportance.ORDINARY) return null;
        long salt = seed ^ 0x1aa7c0ffee5L ^ ((long) road.leg(0).route() * 0x9e3779b97f4a7c15L);
        int jitter = length / 8;
        int s = length / 2 - jitter + roll(salt, length, 1, 2 * jitter + 1);
        return new int[]{RoadLayout.clamp(s, INN_REACH + 40, length - INN_REACH - 40)};
    }

    private static Site[] innPlan(RoadTerrain terrain, RouteChain road, int centre) {
        if (terrain.network.tfc) return NONE;
        long seed = terrain.network.seed;
        SiteDump.reset();
        if (outranked(terrain.network, seed, road, centre)) {
            SiteDump.note("none INN " + SiteDump.xz(at(road, centre)) + " outranked");
            return NONE;
        }
        long salt = seed ^ 0x2b1e5ca7eL ^ ((long) road.leg(0).route() * 0x632be59bd9b4e019L);
        int preferred = roll(salt, 1, 2, 2) == 0 ? -1 : 1, turn = roll(salt, 3, 4, 2) == 0 ? -1 : 1;
        for (int k = 0; k <= 2 * INN_TRIES; k++) {
            int s = centre + (k + 1) / 2 * INN_STEP * (k % 2 == 0 ? -1 : 1);
            int i = road.legAt(s);
            var leg = road.leg(i);
            int t = road.row(i, s);
            if (leg.fromEnd(t) < 24) continue;
            var look = terrain.character(leg);
            var style = look.style(t);
            boolean desert = style == RoadStyle.DESERT || style == RoadStyle.BADLANDS;
            if (desert && !campsOn(road, centre)) continue;
            String wood = wood(style, look.region(t));
            String stone = stone(style);
            int colour = roll(salt, s, 5, CLOTH.length);
            int far = desert ? SiteDrawing.INN_MIN_SETBACK + 4 : SiteDrawing.INN_MAX_SETBACK;
            for (int a = SiteDrawing.INN_MIN_SETBACK; a <= far; a++)
                for (int side : new int[]{preferred, -preferred})
                    for (int flip : new int[]{turn, -turn}) {
                        var site = desert
                                ? frame(terrain, leg, t, side, flip, Kind.CAMP, colour, wood, stone,
                                        a - SiteDrawing.INN_MIN_SETBACK)
                                : frame(terrain, leg, t, side, flip, Kind.INN, a, wood, stone, 0);
                        if (site == null) continue;
                        var placed = yardWell(terrain, leg, site, t, desert ? 5 : 6, desert ? 2 : a + 1, desert);
                        return placed == null ? new Site[]{site} : new Site[]{site, placed};
                    }
        }
        SiteDump.why("INN", at(road, centre));
        return NONE;
    }

    // Try nearby offsets when the preferred well position overlaps the house.
    private static Site yardWell(RoadTerrain terrain, Route leg, Site house, int t, int u, int v, boolean desert) {
        var taken = new HashSet<Point>();
        for (var part : house.drawing())
            taken.add(house.point(part.u(), part.v()));
        for (int form = 0; form < 2; form++)
            for (int[] by : WELL_STEPS) {
                var well = new Site(Kind.WELL, house.point(u + by[0], v + by[1]), 0, house.eastWest(), house.side(),
                        house.flip(),
                        desert ? 1 : 0, house.wood(), house.stone(), house.quarry());
                if (!well.framed() && (form > 0 || by != WELL_STEPS[0])) return null;
                var tried = form == 0 ? well : well.plain();
                if (by != WELL_STEPS[0]
                        && tried.drawing().stream().anyMatch(part -> taken.contains(tried.point(part.u(), part.v()))))
                    continue;
                var placed = level(terrain, leg, tried, t, 1);
                if (placed != null) return placed;
            }
        return null;
    }

    private static final int[][] WELL_STEPS = {{0, 0}, {0, 1}, {0, -1}, {1, 0}, {1, 1}, {1, -1}, {2, 0}, {0, 2},
            {2, 1}};

    /**
     * Nearby roads may compete for a single inn. Compare importance, length and finally route ID so both chunks
     * choose the same winner.
     */
    private static boolean outranked(RoadNetwork network, long seed, RouteChain road, int s) {
        Point here = at(road, s);
        var rivals = new HashMap<Integer, RouteChain>();
        int reach = INN_SPACING / 16 + 1;
        for (int dx = -reach; dx <= reach; dx += 3)
            for (int dz = -reach; dz <= reach; dz += 3)
                for (Route route : network.near(new ChunkPos((here.x() >> 4) + dx, (here.z() >> 4) + dz)))
                    rivals.putIfAbsent(route.chain().leg(0).route(), route.chain());
        int id = road.leg(0).route();
        var importance = RouteImportance.of(road);
        for (var rival : rivals.values()) {
            int rivalId = rival.leg(0).route();
            if (rivalId == id) continue;
            int[] window = innWindow(seed, rival);
            if (window == null || at(rival, window[0]).gridStepsTo(here) >= INN_SPACING) continue;
            var other = RouteImportance.of(rival);
            int order = other != importance ? Integer.compare(other.ordinal(), importance.ordinal())
                    : rival.length() != road.length() ? Integer.compare(road.length(), rival.length())
                            : Integer.compare(rivalId, id);
            if (order < 0) return true;
        }
        return false;
    }

    private static Point at(RouteChain road, int s) {
        int i = road.legAt(s);
        return road.leg(i).point(road.row(i, s), 0);
    }

    private static Site frame(RoadTerrain terrain, Route leg, int t, int side, int flip, Kind kind, int variant,
            String wood, String stone, int offset) {
        var lane = terrain.survey(leg);
        for (int d = -9; d <= 9; d++)
            if (lane.raised(t + d) || lane.surveyedWet(t + d)) return SiteDump.no("raised");
        Point front = lane.point(t, terrain.finish.edge(leg, t, side) + (2 + offset) * side);
        var site = new Site(kind, front, 0, leg.eastWest(), side, flip, variant, wood, stone, terrain.quarry(front));
        return level(terrain, leg, site, t, kind == Kind.INN ? 3 : 1);
    }

    /**
     * Level the building at the highest surveyed point. Allow a footing up to {@code fall} blocks deep. Only
     * the yard can cross a chunk boundary.
     */
    private static Site level(RoadTerrain terrain, Route leg, Site site, int t, int fall) {
        var parts = site.drawing();
        var columns = new HashMap<Long, Boolean>();
        for (var part : parts)
            if (part.piece() != Piece.LEAD)
                columns.merge(Column.key(part.u(), part.v()), part.yard(), (a, b) -> a && b);
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        Point first = null;
        // Keep the building, doorstep and hitching rail together. If the owning chunk rejects the site, its
        // neighbour mustn't be left with a stray step or rail. Paths and flowers can cross the border.
        for (var part : parts) {
            if (part.loose()) continue;
            Point p = site.point(part.u(), part.v());
            if (first == null) first = p;
            if ((p.x() >> 4) != (first.x() >> 4) || (p.z() >> 4) != (first.z() >> 4)) return SiteDump.no("chunk");
        }
        for (var column : columns.entrySet()) {
            Point p = site.point((int) (column.getKey() >> 32), (int) (long) column.getKey());
            int ground = terrain.surveyed(p);
            if (Column.wet(ground)) return SiteDump.no("wet");
            if (terrain.falls(p)) return SiteDump.no("waterfall");
            if (column.getValue()) continue;
            high = Math.max(high, Column.top(ground));
            low = Math.min(low, Column.top(ground));
        }
        if (high == Integer.MIN_VALUE || high - low > fall || high + 10 >= RoadGame.maxY(terrain.level))
            return SiteDump.no("uneven");
        int y = high;
        for (var column : columns.entrySet()) {
            if (!column.getValue()) continue;
            int top = Column
                    .top(terrain.surveyed(site.point((int) (column.getKey() >> 32), (int) (long) column.getKey())));
            if (top < y - 3 || top > y + 1) return SiteDump.no("yard");
        }
        // The door step and the front of the site sit no more than a block below the floor.
        for (var part : parts)
            if (part.piece() == Piece.DOORSTEP) {
                int top = Column.top(terrain.surveyed(site.point(part.u(), part.v())));
                if (top < y - 1 || top > y + 1) return SiteDump.no("doorstep");
            }
        if (!clearOfRoads(terrain, leg, site, parts)) return null;
        return new Site(site.kind(), site.front(), y, site.eastWest(), site.side(), site.flip(), site.variant(),
                site.wood(), site.stone(), site.quarry());
    }

    private static boolean clearOfRoads(RoadTerrain terrain, Route leg, Site site, List<Part> parts) {
        var lane = terrain.survey(leg);
        var near = terrain.network.near(new ChunkPos(site.front().x() >> 4, site.front().z() >> 4));
        var done = new HashSet<Long>();
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        for (var part : parts) {
            if (part.piece() == Piece.LEAD || !done.add(Column.key(part.u(), part.v()))) continue;
            Point p = site.point(part.u(), part.v());
            int along = leg.along(p);
            lo = Math.min(lo, along);
            hi = Math.max(hi, along);
            for (Route other : near) {
                if (!other.mayReach(p, 8)) continue;
                int margin = other.equals(leg) ? (part.yard() ? 1 : 2) : 4;
                if (terrain.onRoad(other, p, margin)) return SiteDump.fails(other.equals(leg) ? "road" : "other road");
            }
        }
        if (lo <= hi)
            for (int r = lo - 1; r <= hi + 1; r++) {
                if (!leg.contains(r) || lane.raised(r)) return SiteDump.fails("beside raised");
                int edge = Column
                        .top(terrain.surveyed(lane.point(r, terrain.finish.edge(leg, r, site.side()) + 2 * site.side())));
                if (Math.abs(lane.grade(r) - edge) > 1) return SiteDump.fails("grade");
            }
        return true;
    }

    static int shrineCentre(long seed, RouteChain road) {
        int length = road.length();
        if (length < SHRINE_LENGTH || RouteImportance.of(road) == RouteImportance.ANCIENT) return -1;
        long salt = seed ^ 0x5a1e7c0deL ^ ((long) road.leg(0).route() * 0x9e3779b97f4a7c15L);
        if (roll(salt, length, 7, 100) >= 40) return -1;
        // A quarter of the way along from one end or the other, so it never meets the inn halfway.
        int quarter = length / 4 + roll(salt, length, 9, Math.max(1, length / 10)) - length / 20;
        int s = awayFromStops(seed, road, roll(salt, length, 11, 2) == 0 ? quarter : length - 1 - quarter,
                SHRINE_TRIES * SHRINE_STEP + SHRINE_CLEAR);
        if (s < SHRINE_FROM_ENDS || s > length - 1 - SHRINE_FROM_ENDS) return -1;
        int[] inn = innWindow(seed, road);
        if (inn != null && Math.abs(s - inn[0]) < INN_REACH + 60) return -1;
        for (int pass : passes(road))
            if (Math.abs(s - pass) < 100) return -1;
        return s;
    }

    private static Site[] shrinePlan(RoadTerrain terrain, RouteChain road, int centre) {
        long seed = terrain.network.seed;
        long salt = seed ^ 0x51e7b0a7L ^ ((long) road.leg(0).route() * 0x632be59bd9b4e019L);
        SiteDump.reset();
        int preferred = roll(salt, 5, 6, 2) == 0 ? -1 : 1;
        int flowers = 1 + roll(salt, 7, 8, 3);
        for (int k = 0; k <= 2 * SHRINE_TRIES; k++) {
            int s = centre + (k + 1) / 2 * SHRINE_STEP * (k % 2 == 0 ? -1 : 1);
            int i = road.legAt(s);
            var leg = road.leg(i);
            int t = road.row(i, s);
            if (leg.fromEnd(t) < 16 || nearStop(seed, leg, t, SHRINE_CLEAR)) continue;
            var style = terrain.character(leg).style(t);
            for (int side : new int[]{preferred, -preferred})
                for (int offset = 1; offset <= 2; offset++) {
                    var site = frame(terrain, leg, t, side, 1, Kind.SHRINE, flowers, "spruce", stone(style), offset);
                    if (site != null) return new Site[]{site};
                }
        }
        SiteDump.why("SHRINE", at(road, centre));
        return NONE;
    }

    /**
     * Shift the site away from stop stations. Exclude the site's own reservations to avoid a recursive lookup.
     */
    private static int awayFromStops(long seed, RouteChain road, int s, int reach) {
        if (s < 0 || s >= road.length()) return -1;
        int i = road.legAt(s);
        var leg = road.leg(i);
        int t = road.row(i, s);
        for (int station : RoadsideStop.stopStations(seed, leg, t)) {
            if (Math.abs(station - t) >= reach) continue;
            int moved = station + (t >= station ? reach : -reach);
            if (!leg.contains(moved) || nearStop(seed, leg, moved, reach)) return -1;
            return road.along(i, moved);
        }
        return s;
    }

    private static boolean nearStop(long seed, Route leg, int t, int distance) {
        for (int station : RoadsideStop.stopStations(seed, leg, t))
            if (Math.abs(station - t) < distance) return true;
        return false;
    }

    static int[] passes(RouteChain road) {
        return Caches.once(PASSES, road, () -> RoadPasses.find(road));
    }

    private static Site[] cairnPlan(RoadTerrain terrain, RouteChain road) {
        long seed = terrain.network.seed;
        var out = new ArrayList<Site>();
        for (int pass : passes(road)) {
            long salt = seed ^ 0xca1e5L ^ ((long) road.leg(0).route() * 0x9e3779b97f4a7c15L) ^ pass;
            int preferred = roll(salt, pass, 1, 2) == 0 ? -1 : 1;
            int flip = roll(salt, pass, 2, 2) == 0 ? -1 : 1;
            boolean found = false;
            SiteDump.reset();
            search: for (int k = 0; k <= 2 * PASS_TRIES; k++) {
                int s = pass + (k + 1) / 2 * PASS_STEP * (k % 2 == 0 ? -1 : 1);
                int i = road.legAt(s);
                var leg = road.leg(i);
                int t = road.row(i, s);
                if (leg.fromEnd(t) < 10) continue;
                var look = terrain.character(leg);
                var style = look.style(t);
                for (int offset = 0; offset <= 3; offset++)
                    for (int side : new int[]{preferred, -preferred})
                        for (int f : new int[]{flip, -flip}) {
                            var site = frame(terrain, leg, t, side, f, Kind.CAIRN, 0, wood(style, look.region(t)),
                                    stone(style), offset);
                            if (site != null) {
                                out.add(site);
                                found = true;
                                break search;
                            }
                        }
            }
            if (!found) SiteDump.why("CAIRN", at(road, pass));
        }
        return out.toArray(new Site[0]);
    }

    static int warningCentre(long seed, RouteChain road) {
        boolean head = outpost(road.head()), tail = outpost(road.tail());
        if (head == tail) return -1;
        int length = road.length();
        long salt = seed ^ 0x0b5e55edL ^ ((long) road.leg(0).route() * 0x632be59bd9b4e019L);
        int d = WARN_NEAR + roll(salt, length, 3, WARN_FAR - WARN_NEAR + 1);
        if (length < d + 30) return -1;
        return head ? d : length - 1 - d;
    }

    private static boolean outpost(Route.Terminal end) {
        return end.kind() == Route.End.LANDMARK && "pillager_outpost".equals(end.label());
    }

    private static Optional<Warning> warningPlan(RoadTerrain terrain, RouteChain road, int centre) {
        boolean toHead = outpost(road.head());
        for (int k = 0; k <= 8; k++) {
            int s = centre + (k + 1) / 2 * 2 * (k % 2 == 0 ? -1 : 1);
            int i = road.legAt(s);
            var leg = road.leg(i);
            int t = road.row(i, s);
            if (leg.fromEnd(t) < 8) continue;
            var lane = terrain.survey(leg);
            if (lane.raised(t) || lane.surveyedWet(t)) continue;
            int grade = lane.grade(t);
            var near = terrain.network.near(new ChunkPos(lane.point(t, 0).x() >> 4, lane.point(t, 0).z() >> 4));
            for (int side : new int[]{1, -1}) {
                Point p = lane.point(t, terrain.finish.edge(leg, t, side) + side);
                if (near.stream().anyMatch(other -> terrain.onRoad(other, p, other.equals(leg) ? 0 : 1))) continue;
                int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        int ground = terrain.surveyed(new Point(p.x() + dx, p.z() + dz));
                        if (Column.wet(ground)) {
                            low = Integer.MIN_VALUE;
                            continue;
                        }
                        low = Math.min(low, Column.top(ground));
                        high = Math.max(high, Column.top(ground));
                    }
                if (low < grade - 1 || high > grade + 1) continue;
                // Read by whoever walks toward the outpost: the board faces back along the road.
                boolean towardHigher = road.reversed(i) == toHead;
                Direction travel = RoadBlocks.direction(leg.eastWest(), towardHigher ? 1 : -1);
                return Optional.of(new Warning(p, Column.top(terrain.surveyed(p)), travel.getOpposite()));
            }
        }
        return Optional.empty();
    }

    private static void buildWarning(RoadTerrain terrain, Warning w) {
        Point p = w.p();
        int y = w.y();
        var ground = terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea() || Math.abs(ground.y() - y) > 1
                || terrain.protectedAt(p, y - 1, y + 4, true))
            return;
        var pos = new BlockPos(p.x(), y + 2, p.z());
        if (!terrain.clear(p, y, ground.y())) return;
        if (ground.y() < y) terrain.put(p, y - 1, Blocks.COBBLESTONE);
        terrain.put(p, y, Blocks.MOSSY_COBBLESTONE);
        terrain.put(p, y + 1, Blocks.MOSSY_COBBLESTONE_WALL);
        terrain.put(p, y + 2, Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION,
                w.faces().get2DDataValue() * 4));
        var tag = RoadMaterials.entityTag(pos, terrain.level.getBlockState(pos), terrain.level);
        RoadApi.writeSign(terrain.level, tag,
                List.of(words("warning.1"), words("warning.2"), words("warning.3"), words("warning.4")), List.of());
        terrain.level.getChunk(pos).setBlockEntityNbt(tag);
        terrain.clearance.signSpace(terrain.level, pos);
        SiteDump.note("sign warning " + SiteDump.xz(p) + " y=" + y);
    }

    private static void refused(Site frame, String reason) {
        SiteDump.note("none BOARD " + SiteDump.xz(frame.front()) + " build " + reason);
    }

    private static Component words(String key) { return RoadGame.translated("sign.fourwindsroadworks." + key); }

    private static List<Point> crossroadsNear(List<Route> routes, ChunkPos chunk) {
        var found = new ArrayList<Point>();
        for (Route route : routes)
            for (var end : new Route.Terminal[]{route.first(), route.last()}) {
                if (end.kind() != Route.End.WAYPOINT || found.contains(end.point())) continue;
                Point p = end.point();
                int dx = Math.max(0, Math.max(chunk.getMinBlockX() - p.x(), p.x() - chunk.getMaxBlockX()));
                int dz = Math.max(0, Math.max(chunk.getMinBlockZ() - p.z(), p.z() - chunk.getMaxBlockZ()));
                if (Math.max(dx, dz) <= 24) found.add(p);
            }
        return found;
    }

    /** Leave a two-block buffer around wells and one block around notice boards. */
    public static boolean nearCrossroadsSite(RoadTerrain terrain, Point centre, Point p) {
        if (!RoadConfig.styles()) return false;
        var here = Caches.once(plans(terrain.network).crossroads(), centre, () -> crossroadsPlan(terrain, centre));
        var well = here.well();
        if (well != null)
            for (var part : well.drawing())
                if (well.point(part.u(), part.v()).gridStepsTo(p) <= 2) return true;
        if (here.board() != null) {
            var frame = here.board().frame();
            for (var part : SiteDrawing.board())
                if (frame.point(part.u(), part.v()).gridStepsTo(p) <= 1) return true;
        }
        return false;
    }

    private static Crossroads crossroadsPlan(RoadTerrain terrain, Point centre) {
        long seed = terrain.network.seed;
        var near = terrain.network.near(new ChunkPos(centre.x() >> 4, centre.z() >> 4));
        var arms = new ArrayList<Route>();
        for (Route r : near)
            if (r.first().kind() == Route.End.WAYPOINT && r.first().point().equals(centre)
                    || r.last().kind() == Route.End.WAYPOINT && r.last().point().equals(centre))
                arms.add(r);
        if (arms.isEmpty()) return new Crossroads(null, null);
        var signs = Signpost.asBefore(terrain, near, centre);
        long salt = seed ^ 0xc055da7aL;
        Site well = null;
        if (roll(salt, centre.x(), centre.z(), 3) == 0
                && RoadConfig.CROSSROADS_WELLS.near(centre.x(), centre.z(), CROSSROADS_REACH)) {
            SiteDump.reset();
            well = wellPlan(terrain, centre, arms.get(0), near, signs, salt);
            if (well == null) SiteDump.why("WELL", centre);
        }
        Board board = null;
        if (!terrain.network.tfc && arms.size() >= 3 && roll(salt + 1, centre.x(), centre.z(), 100) < 65
                && RoadConfig.NOTICE_BOARDS.near(centre.x(), centre.z(), CROSSROADS_REACH)) {
            SiteDump.reset();
            board = boardPlan(terrain, centre, arms, near, signs, well, salt);
            if (board == null) SiteDump.why("BOARD", centre);
        }
        return new Crossroads(well, board);
    }

    private static Site wellPlan(RoadTerrain terrain, Point centre, Route arm, List<Route> near, List<Signpost> signs,
            long salt) {
        int first = roll(salt + 2, centre.x(), centre.z(), 4);
        var look = terrain.character(arm);
        int t = arm.along(centre);
        var style = look.style(t);
        String wood = wood(style, look.region(t)), stone = terrain.network.tfc ? "cobble" : stone(style);
        boolean desert = !terrain.network.tfc && (style == RoadStyle.DESERT || style == RoadStyle.BADLANDS);
        // Try all sites for a large well before falling back to a small one. Prefer level ground.
        for (int pass = 0; pass < 4; pass++)
            for (int distance = 6; distance <= 12; distance++)
                for (int q = 0; q < 4; q++)
                    for (boolean eastWest : new boolean[]{true, false}) {
                        int quadrant = (first + q) & 3;
                        int sx = (quadrant & 1) == 0 ? 1 : -1, sz = (quadrant & 2) == 0 ? 1 : -1;
                        Point front = new Point(centre.x() + sx * distance, centre.z() + sz * distance);
                        var site = new Site(Kind.WELL, front, 0, eastWest, eastWest ? sz : sx, eastWest ? sx : sz,
                                (desert ? 1 : 0) | 2, wood, stone, terrain.quarry(front));
                        if (pass > 1) {
                            if (!site.framed()) return null;
                            site = site.plain();
                        }
                        // A path and its flowers may lie in the next chunk and run up to the road.
                        var parts = site.drawing().stream().filter(part -> !part.loose()).toList();
                        if (!clearOf(terrain, site, parts, near, signs, null)) continue;
                        var levelled = flat(terrain, site, parts, pass & 1);
                        if (levelled != null) return levelled;
                    }
        return null;
    }

    private static boolean clearOf(RoadTerrain terrain, Site site, List<Part> parts, List<Route> near,
            List<Signpost> signs, Site other) {
        Point first = null;
        var otherCells = new HashSet<Point>();
        if (other != null)
            for (var part : other.drawing())
                otherCells.add(other.point(part.u(), part.v()));
        for (var part : parts) {
            Point p = site.point(part.u(), part.v());
            if (first == null) first = p;
            if ((p.x() >> 4) != (first.x() >> 4) || (p.z() >> 4) != (first.z() >> 4)) return SiteDump.fails("chunk");
            for (Route r : near)
                if (r.mayReach(p, 8) && terrain.onRoad(r, p, 3)) return SiteDump.fails("road");
            for (var sign : signs)
                if (sign.p().gridStepsTo(p) <= 2) return SiteDump.fails("signpost");
            for (Point q : otherCells)
                if (q.gridStepsTo(p) <= 2) return SiteDump.fails("other site");
        }
        return true;
    }

    private static Site flat(RoadTerrain terrain, Site site, List<Part> parts, int fall) {
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        for (var part : parts) {
            var p = site.point(part.u(), part.v());
            int ground = terrain.surveyed(p);
            if (Column.wet(ground)) return SiteDump.no("wet");
            if (terrain.falls(p)) return SiteDump.no("waterfall");
            high = Math.max(high, Column.top(ground));
            low = Math.min(low, Column.top(ground));
        }
        if (high - low > fall || high + 10 >= RoadGame.maxY(terrain.level)) return SiteDump.no("uneven");
        return new Site(site.kind(), site.front(), high, site.eastWest(), site.side(), site.flip(), site.variant(),
                site.wood(), site.stone(), site.quarry());
    }

    private static Board boardPlan(RoadTerrain terrain, Point centre, List<Route> arms, List<Route> near,
            List<Signpost> signs, Site well, long salt) {
        var sorted = new ArrayList<>(arms);
        sorted.sort((a, b) -> Integer.compare(a.route(), b.route()));
        int first = roll(salt + 3, centre.x(), centre.z(), sorted.size());
        var parts = boardDrawing();
        for (int k = 0; k < sorted.size(); k++) {
            var arm = sorted.get((first + k) % sorted.size());
            boolean atFirst = arm.first().point().equals(centre) && arm.first().kind() == Route.End.WAYPOINT;
            var lane = terrain.survey(arm);
            var look = terrain.character(arm);
            for (int reach = 5; reach <= BOARD_REACH; reach++) {
                int t = atFirst ? arm.start() + reach : arm.end() - reach;
                if (!arm.contains(t) || lane.raised(t) || lane.surveyedWet(t)) {
                    SiteDump.no("raised");
                    continue;
                }
                int grade = lane.grade(t);
                for (int side : new int[]{1, -1}) {
                    Point front = lane.point(t, terrain.finish.edge(arm, t, side) + 2 * side);
                    var frame = new Site(Kind.WELL, front, grade, arm.eastWest(), side, 1, 0,
                            wood(look.style(t), look.region(t)), "cobble", null);
                    int y = boardLevel(terrain, frame, parts, arm, near, signs, well, grade);
                    if (y == Integer.MIN_VALUE) continue;
                    return new Board(frame, y);
                }
            }
        }
        return null;
    }

    private static List<Part> boardDrawing() {
        return RoadConfig.NEW_BUILDINGS.get() ? SiteDrawing.boardFramed() : SiteDrawing.board();
    }

    private static boolean overhead(Part part) {
        return part.piece() == Piece.SIGN || part.piece() == Piece.HANGING_LANTERN || part.piece() == Piece.ROOF_UNDER
                || part.h() >= 4 && part.piece() != Piece.POST;
    }

    // Place the board on the highest ground under it, within one block of the road.
    // Return MIN_VALUE when it won't fit.
    private static int boardLevel(RoadTerrain terrain, Site frame, List<Part> parts, Route arm, List<Route> near,
            List<Signpost> signs, Site well, int grade) {
        Point first = null;
        int high = Integer.MIN_VALUE, low = Integer.MAX_VALUE;
        var wellCells = new HashSet<Point>();
        if (well != null)
            for (var part : well.drawing())
                wellCells.add(well.point(part.u(), part.v()));
        for (var part : parts) {
            Point p = frame.point(part.u(), part.v());
            if (first == null) first = p;
            if ((p.x() >> 4) != (first.x() >> 4) || (p.z() >> 4) != (first.z() >> 4)) return none("chunk");
            boolean sign = overhead(part);
            for (Route r : near) {
                if (!r.mayReach(p, 8)) continue;
                int margin = r.equals(arm) ? (sign ? 0 : 1) : (sign ? 1 : 2);
                if (terrain.onRoad(r, p, margin)) return none(r.equals(arm) ? "road" : "other road");
            }
            for (var s : signs)
                if (s.p().gridStepsTo(p) <= 1) return none("signpost");
            for (Point q : wellCells)
                if (q.gridStepsTo(p) <= 1) return none("well");
            if (sign) continue;
            int ground = terrain.surveyed(p);
            if (Column.wet(ground)) return none("ground");
            if (terrain.falls(p)) return none("waterfall");
            high = Math.max(high, Column.top(ground));
            low = Math.min(low, Column.top(ground));
        }
        if (high - low > 1 || Math.abs(high - grade) > 1) return none("ground");
        return high;
    }

    private static int none(String reason) {
        SiteDump.no(reason);
        return Integer.MIN_VALUE;
    }

    private static void buildBoard(RoadTerrain terrain, Board board) {
        var frame = board.frame();
        var parts = boardDrawing();
        int y = board.y();
        var timber = Timber.of(frame.wood(), terrain.materials);
        var woods = Woods.of(frame, terrain.materials);
        var stone = new Stone(frame.stone(), terrain.materials, terrain.level.getSeed());
        var drawing = SiteDrawing.byPosition(parts);
        var level = terrain.level;
        var grounds = new HashMap<Point, Integer>();
        for (var part : parts) {
            Point p = frame.point(part.u(), part.v());
            if (!terrain.owns(p) || terrain.protectedAt(p, y - 1, y + 5, true)) {
                refused(frame, "structure");
                return;
            }
            int from = y + part.h();
            if (!overhead(part)) {
                var ground = terrain.column(p);
                if (!ground.valid() || ground.water() || ground.sea() || Math.abs(ground.y() - y) > 1) {
                    refused(frame, "ground");
                    return;
                }
                grounds.put(p, ground.y());
                from = ground.y() + 1;
            }
            for (int h = from; h <= y + part.h(); h++) {
                var old = level.getBlockState(new BlockPos(p.x(), h, p.z()));
                if (!old.isAir()
                        && (!RoadBlocks.canClear(old) || old.is(BlockTags.LOGS) || RoadCompat.hasBlockEntity(old))) {
                    refused(frame, "blocked");
                    return;
                }
            }
        }
        for (var entry : grounds.entrySet()) {
            Point p = entry.getKey();
            for (int h = entry.getValue() + 1; h <= y + 4; h++) {
                var at = new BlockPos(p.x(), h, p.z());
                var old = level.getBlockState(at);
                if (!old.isAir() && RoadBlocks.canClear(old) && !old.is(BlockTags.LOGS))
                    level.setBlock(at, Blocks.AIR.defaultBlockState(), 2);
            }
        }
        for (var part : parts) {
            Point p = frame.point(part.u(), part.v());
            if ((part.piece() == Piece.POST || part.piece() == Piece.DRESSED || part.piece() == Piece.STONE_STAIRS)
                    && part.h() == 1)
                for (int h = grounds.get(p) + 1; h < y + 1; h++) {
                    BlockState base = part.piece() == Piece.POST ? woods.frame().post() : stone.footing(p, h);
                    level.setBlock(new BlockPos(p.x(), h, p.z()), base, 2);
                }
            if (part.piece() == Piece.SIGN) continue;
            // Use the same rotated pieces as the site drawings, including the braces and the lamp.
            BlockState block = state(frame, part, drawing, stone, woods, terrain.materials, terrain.network.tfc, p);
            if (block != null) terrain.decorate(new BlockPos(p.x(), y + part.h(), p.z()), block);
        }
        for (var part : parts) {
            if (part.piece() != Piece.SIGN) continue;
            Point p = frame.point(part.u(), part.v());
            var pos = new BlockPos(p.x(), y + part.h(), p.z());
            var old = terrain.level.getBlockState(pos);
            if (!old.isAir() && !RoadBlocks.canClear(old)) continue;
            terrain.level.setBlock(pos,
                    with(timber.wallSign(), BlockStateProperties.HORIZONTAL_FACING, frame.direction(part.facing())), 2);
            var tag = RoadMaterials.entityTag(pos, terrain.level.getBlockState(pos), terrain.level);
            // New notices are blank. Older boards still refer to the translation keys in the language files.
            RoadApi.writeSign(terrain.level, tag, List.of(), List.of());
            terrain.level.getChunk(pos).setBlockEntityNbt(tag);
            terrain.clearance.signSpace(terrain.level, pos);
        }
        SiteDump.note("sign board " + SiteDump.xz(frame.front()) + " y=" + y);
    }

    static String wood(RoadStyle style, RegionCharacter area) {
        return switch (style) {
            case SAVANNA -> "acacia";
            case JUNGLE -> "jungle";
            case CHERRY -> BlockIds.has("minecraft:cherry_planks") ? "cherry"
                    : area.timber().name().toLowerCase(java.util.Locale.ROOT);
            case SNOWY -> "spruce";
            case DEEP_FOREST -> area.timber() == RegionCharacter.Wood.SPRUCE ? "spruce" : "dark_oak";
            default -> area.timber().name().toLowerCase(java.util.Locale.ROOT);
        };
    }

    static String stone(RoadStyle style) {
        return style == RoadStyle.DESERT ? "sandstone" : style == RoadStyle.BADLANDS ? "red_sandstone" : "cobble";
    }

    /** Fall back to spruce for woods missing in older versions. */
    private record Timber(Block boards, Block stairs, Block halfSlab, Block fence, Block log, Block stripped,
            Block door, Block sign, Block trapdoor) {
        static Timber of(String wood, RoadMaterials palette) {
            // TerraFirmaCraft has spruce stairs, slabs, fences and stripped logs among its road materials.
            if (!palette.usesLanterns()) wood = "spruce";
            var made = lookup(wood);
            return made != null ? made : lookup("spruce");
        }

        private static Timber lookup(String w) {
            Block planks = BlockIds.block(w + "_planks"), stairs = BlockIds.block(w + "_stairs"),
                    slab = BlockIds.block(w + "_slab");
            Block fence = BlockIds.block(w + "_fence"), log = BlockIds.block(w + "_log"),
                    stripped = BlockIds.block("stripped_" + w + "_log");
            Block door = BlockIds.block(w + "_door"), sign = BlockIds.block(w + "_wall_sign"),
                    trapdoor = BlockIds.block(w + "_trapdoor");
            if (planks == null || stairs == null || slab == null || fence == null || log == null || stripped == null
                    || door == null || sign == null || trapdoor == null)
                return null;
            return new Timber(planks, stairs, slab, fence, log, stripped, door, sign, trapdoor);
        }

        BlockState planks() { return boards.defaultBlockState(); }

        BlockState slab() { return halfSlab.defaultBlockState(); }

        BlockState post() { return stripped.defaultBlockState(); }

        BlockState wallSign() { return sign.defaultBlockState(); }
    }

    /**
     * Older buildings use one wood throughout. Framed buildings contrast the posts with the walls, so dark oak
     * regions use spruce walls inside a dark oak frame.
     */
    private record Woods(Timber wall, Timber frame, Timber roof) {
        static Woods of(Site site, RoadMaterials palette) {
            var one = Timber.of(site.wood(), palette);
            if (!site.framed()) return new Woods(one, one, one);
            String w = site.wood();
            String wall = w.equals("dark_oak") ? "spruce" : w;
            String frame = switch (wall) {
                case "oak", "birch" -> "spruce";
                default -> "dark_oak";
            };
            String roof = switch (wall) {
                case "acacia", "jungle", "birch" -> "spruce";
                default -> "dark_oak";
            };
            if (wall.equals("birch")) roof = "dark_oak";
            return new Woods(Timber.of(wall, palette), Timber.of(frame, palette), Timber.of(roof, palette));
        }
    }

    private static final String[] POTTED = {"potted_poppy", "potted_dandelion", "potted_red_tulip",
            "potted_blue_orchid", "potted_fern", "potted_azure_bluet"};

    private static <T extends Comparable<T>, V extends T> BlockState with(BlockState state, Property<T> property,
            V value) {
        return state.hasProperty(property) ? state.setValue(property, value) : state;
    }

    public static void finish(ServerLevel level, ChunkAccess chunk, ListTag sites) {
        for (var tag : sites) {
            if (!(tag instanceof CompoundTag compound)) continue;
            var site = Site.load(compound);
            if (site == null) continue;
            if (RoadGame.boolOf(compound, "yard")) {
                yard(level, chunk, site);
                continue;
            }
            boolean built = build(level, chunk, site);
            SiteDump.note(
                    (built ? "built " : "skipped ") + site.kind() + " " + SiteDump.xz(site.front()) + " y=" + site.y());
        }
    }

    private static void yard(ServerLevel level, ChunkAccess chunk, Site site) {
        boolean tfc = RoadMaterials.isTfc(level);
        var palette = RoadMaterials.construction(tfc, site.quarry() == null ? "granite" : site.quarry());
        var parts = site.drawing();
        var drawing = SiteDrawing.byPosition(parts);
        var stone = new Stone(site.stone(), palette, level.getSeed());
        var timber = Timber.of(site.wood(), palette);
        for (var part : parts)
            if (part.yard()) yard(level, chunk, site, part, drawing, stone, timber, palette, tfc);
        RoadGame.markUnsaved(chunk);
    }

    private static void foundations(ChunkAccess chunk, Site site, Stone stone, RoadMaterials palette,
            Map<Long, Integer> tops, Map<Long, Integer> bottoms, Map<Long, Integer> grounds) {
        int y = site.y();
        var pos = new BlockPos.MutableBlockPos();
        // Use stone under floors and local ground under posts and barrels.
        for (long column : tops.keySet()) {
            Point p = site.point((int) (column >> 32), (int) column);
            int ground = grounds.get(column), top = Math.max(2, tops.get(column)), bottom = bottoms.get(column);
            boolean carried = bottom <= 1;
            for (int h = top; h >= 1; h--) {
                pos.set(p.x(), y + h, p.z());
                var old = chunk.getBlockState(pos);
                if (old.isAir() || !carried && !RoadBlocks.softCover(old) && !old.is(BlockTags.LEAVES)) continue;
                RoadGame.setBlock(chunk, pos, Blocks.AIR.defaultBlockState());
            }
            if (!carried) continue;
            if (bottom == 0) {
                // On a slope the downhill side can expose three courses. Tie the top
                // course to the sill and carry dressed corners down to the bank.
                boolean plinth = site.kind() == Kind.INN && site.framed();
                for (int h = ground + 1; h < y; h++) {
                    var base = plinth && (h == y - 1 || Math.abs((int) (column >> 32)) == 4)
                            ? stone.block(Piece.DRESSED, p, h)
                            : stone.footing(p, h);
                    put(chunk, pos.set(p.x(), h, p.z()), base, palette);
                }
                continue;
            }
            var earth = chunk.getBlockState(pos.set(p.x(), ground, p.z()));
            for (int h = ground + 1; h <= y; h++)
                RoadGame.setBlock(chunk, pos.set(p.x(), h, p.z()), earth);
        }
    }

    static boolean build(ServerLevel level, ChunkAccess chunk, Site site) {
        boolean tfc = RoadMaterials.isTfc(level);
        var palette = RoadMaterials.construction(tfc, site.quarry() == null ? "granite" : site.quarry());
        var parts = site.drawing();
        var drawing = SiteDrawing.byPosition(parts);
        // Track vertical bounds separately for each column. An overhanging eave doesn't need a foundation.
        var tops = new HashMap<Long, Integer>();
        var bottoms = new HashMap<Long, Integer>();
        for (var part : parts) {
            if (part.yard()) continue;
            long column = Column.key(part.u(), part.v());
            tops.merge(column, part.h(), Math::max);
            bottoms.merge(column, part.h(), Math::min);
        }
        int y = site.y();
        var grounds = new HashMap<Long, Integer>();
        for (long column : tops.keySet()) {
            Point p = site.point((int) (column >> 32), (int) column);
            int ground = ground(level, chunk, p, y, Math.max(2, tops.get(column)));
            // Ground a block above the site's level is dug away only where something stands at that level.
            if (ground == Integer.MIN_VALUE || ground > y && bottoms.get(column) > 1) return false;
            grounds.put(column, ground);
        }
        var stone = new Stone(site.stone(), palette, level.getSeed());
        var timber = Timber.of(site.wood(), palette);
        var woods = Woods.of(site, palette);
        var pos = new BlockPos.MutableBlockPos();
        foundations(chunk, site, stone, palette, tops, bottoms, grounds);
        for (var part : parts) {
            if (part.yard()) continue;
            Point p = site.point(part.u(), part.v());
            pos.set(p.x(), y + part.h(), p.z());
            var state = state(site, part, drawing, stone, woods, palette, tfc, p);
            if (state == null) continue;
            if (part.piece() == Piece.WATER) {
                // A well's water rests on stone, so it cannot run off through a cave below.
                var below = pos.below();
                if (!drawing.containsKey(SiteDrawing.key(part.u(), part.v(), part.h() - 1)))
                    put(chunk, below.mutable(), stone.footing(p, below.getY()), palette);
                RoadGame.setBlock(chunk, pos, Blocks.WATER.defaultBlockState());
                continue;
            }
            put(chunk, pos, state, palette);
            if (state.is(Blocks.BARREL) && chunk.getBlockState(pos).is(Blocks.BARREL))
                chunk.setBlockEntityNbt(RoadMaterials.barrelTag(pos, level.getSeed()));
            else if (RoadCompat.hasBlockEntity(state)) entity(chunk, pos);
        }
        for (var part : parts)
            if (part.yard()) yard(level, chunk, site, part, drawing, stone, timber, palette, tfc);
        if (site.framed()) {
            // A leaf removed to fit a roof can have supported the vine over the
            // next, lower eave. Test its actual attachment after all roof blocks exist.
            for (long column : tops.keySet()) {
                int height = tops.get(column);
                if (height < 3) continue;
                Point p = site.point((int) (column >> 32), (int) column);
                trimVine(level, chunk, new BlockPos(p.x(), y + height + 1, p.z()));
            }
        }
        RoadGame.markUnsaved(chunk);
        return true;
    }

    private static void trimVine(ServerLevel level, ChunkAccess chunk, BlockPos pos) {
        var vine = chunk.getBlockState(pos);
        if (!vine.is(Blocks.VINE)) return;
        var above = pos.above();
        var hanger = chunk.getBlockState(above);
        if (hanger.is(Blocks.VINE) || vine.getValue(BlockStateProperties.UP)
                && hanger.isFaceSturdy(level, above, Direction.DOWN))
            return;
        for (var d : Direction.Plane.HORIZONTAL) {
            if (!vine.getValue(connection(d))) continue;
            var at = pos.relative(d);
            // The next chunk might still be generating. Leave its boundary alone.
            if ((at.getX() >> 4) != (pos.getX() >> 4) || (at.getZ() >> 4) != (pos.getZ() >> 4)) return;
            var support = chunk.getBlockState(at);
            if (support.is(BlockTags.LEAVES) || support.isFaceSturdy(level, at, d.getOpposite())) return;
        }
        RoadGame.setBlock(chunk, pos, Blocks.AIR.defaultBlockState());
    }

    /**
     * Return MIN_VALUE for an unsafe column.
     * At this point real trees or structures may occupy a previously clear site.
     */
    private static int ground(ServerLevel level, ChunkAccess chunk, Point p, int y, int top) {
        if ((p.x() >> 4) != RoadGame.chunkX(chunk.getPos()) || (p.z() >> 4) != RoadGame.chunkZ(chunk.getPos()))
            return Integer.MIN_VALUE;
        var pos = new BlockPos.MutableBlockPos(p.x(), y + top + 1, p.z());
        for (int h = y + top + 1; h >= y - 3; h--) {
            var state = chunk.getBlockState(RoadCompat.atY(pos, h));
            if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty() || state.is(BlockTags.LOGS))
                return Integer.MIN_VALUE;
            if (RoadBlocks.softCover(state) || state.is(BlockTags.LEAVES)) continue;
            if (h > y + 1 || !state.is(RoadBlocks.GROUND) || state.is(RoadBlocks.ICE) || state.is(BlockTags.ICE))
                return Integer.MIN_VALUE;
            if (h == y + 1) continue;
            return state.isFaceSturdy(level, pos, Direction.UP) ? h : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    // Let the game create the block entity when this protochunk loads.
    private static void entity(ChunkAccess chunk, BlockPos pos) {
        var tag = new CompoundTag();
        tag.putInt("x", pos.getX());
        tag.putInt("y", pos.getY());
        tag.putInt("z", pos.getZ());
        tag.putString("id", "DUMMY");
        chunk.setBlockEntityNbt(tag);
    }

    private static void put(ChunkAccess chunk, BlockPos pos, BlockState state, RoadMaterials palette) {
        RoadGame.setBlock(chunk, pos.immutable(), palette.supports(state.getBlock()) ? palette.state(state) : state);
    }

    private static void yard(ServerLevel level, ChunkAccess chunk, Site site, Part part, Map<Long, Part> drawing,
            Stone stone, Timber timber,
            RoadMaterials palette, boolean tfc) {
        Point p = site.point(part.u(), part.v());
        if ((p.x() >> 4) != RoadGame.chunkX(chunk.getPos()) || (p.z() >> 4) != RoadGame.chunkZ(chunk.getPos())) return;
        int y = site.y();
        int ground = yardGround(level, chunk, p, y);
        if (ground == Integer.MIN_VALUE) return;
        var floor = new BlockPos(p.x(), ground, p.z());
        var surface = chunk.getBlockState(floor);
        switch (part.piece()) {
            case LEAD -> {
                if (!surface.is(Blocks.GRASS_BLOCK) && !surface.is(Blocks.PODZOL) || !clearAbove(chunk, floor, 2))
                    return;
                var path = palette.state(RoadCompat.DIRT_PATH.defaultBlockState());
                RoadGame.setBlock(chunk, floor, RoadMaterials.withSoil(path, RoadMaterials.soil(surface)));
            }
            case PATH -> {
                if (!RoadBlocks.softVerge(surface)) return;
                clearAbove(chunk, floor, 2);
                var path = palette.state(RoadCompat.DIRT_PATH.defaultBlockState());
                RoadGame.setBlock(chunk, floor, RoadMaterials.withSoil(path, RoadMaterials.soil(surface)));
            }
            case DOORSTEP -> {
                clearAbove(chunk, floor, 2);
                if (ground < y - 1) {
                    for (int h = ground + 1; h < y; h++)
                        put(chunk, new BlockPos(p.x(), h, p.z()), stone.footing(p, h), palette);
                    ground = y - 1;
                }
                if (ground == y - 1) {
                    var step = with(stone.block(site.framed() ? Piece.DRESSED_STAIRS : Piece.STONE_STAIRS, p, y),
                            BlockStateProperties.HORIZONTAL_FACING, site.direction(part.facing()));
                    put(chunk, new BlockPos(p.x(), y, p.z()), step, palette);
                } else if (RoadBlocks.softVerge(surface)) {
                    var path = palette.state(RoadCompat.DIRT_PATH.defaultBlockState());
                    RoadGame.setBlock(chunk, floor, RoadMaterials.withSoil(path, RoadMaterials.soil(surface)));
                }
            }
            case YARD_FENCE -> {
                var above = floor.above();
                if (!clearAbove(chunk, floor, 2)) return;
                var state = timber.fence.defaultBlockState();
                for (var d : Direction.Plane.HORIZONTAL) {
                    int[] step = site.step(d);
                    var next = drawing.get(SiteDrawing.key(part.u() + step[0], part.v() + step[1], part.h()));
                    if (next == null || next.piece() != Piece.YARD_FENCE) continue;
                    // Join rails at equal heights even if the other post was placed first.
                    var other = site.point(next.u(), next.v());
                    if ((other.x() >> 4) != (p.x() >> 4) || (other.z() >> 4) != (p.z() >> 4)) continue;
                    var otherFloor = new BlockPos(other.x(), ground, other.z());
                    boolean standing = chunk.getBlockState(otherFloor.above()).getBlock() == timber.fence;
                    if (!standing && (yardGround(level, chunk, other, y) != ground || !clearable(chunk, otherFloor, 2)))
                        continue;
                    state = with(state, connection(d), true);
                }
                put(chunk, above, state, palette);
            }
            case BUSH -> {
                if (tfc || !surface.is(RoadBlocks.SOIL) || !clearAbove(chunk, floor, 2)) return;
                String leaves = switch (site.wood()) {
                    case "spruce", "birch", "jungle", "acacia", "dark_oak" -> site.wood() + "_leaves";
                    default -> "oak_leaves";
                };
                var bush = BlockBits
                        .of(roll(level.getSeed() ^ 0xb054L, p.x(), p.z(), 3) == 0 ? "flowering_azalea_leaves|" + leaves
                                : leaves);
                if (bush != null) RoadGame.setBlock(chunk, floor.above(), BlockBits.with(bush, "persistent", "true"));
            }
            case FLOWER -> {
                if (tfc || !surface.is(RoadBlocks.SOIL)) return;
                var above = floor.above();
                var old = chunk.getBlockState(above);
                if (!old.isAir() && !RoadBlocks.softCover(old)) return;
                if (!clearAbove(chunk, floor, 2)) return;
                var flower = BlockIds.block(FLOWERS[roll(level.getSeed() ^ 0xf10e5L, p.x(), p.z(), FLOWERS.length)]);
                if (flower != null) RoadGame.setBlock(chunk, above, flower.defaultBlockState());
            }
            default -> {
            }
        }
    }

    // Remove both halves of tall plants. Stop if the clearance would require breaking a solid block.
    private static boolean clearAbove(ChunkAccess chunk, BlockPos floor, int height) {
        if (!clearable(chunk, floor, height)) return false;
        for (int h = 1; h <= height + 1; h++) {
            var at = floor.above(h);
            var state = chunk.getBlockState(at);
            if (!state.isAir() && (RoadBlocks.softCover(state) || state.is(BlockTags.LEAVES)))
                RoadGame.setBlock(chunk, at, Blocks.AIR.defaultBlockState());
        }
        return true;
    }

    private static boolean clearable(ChunkAccess chunk, BlockPos floor, int height) {
        for (int h = 1; h <= height; h++) {
            var state = chunk.getBlockState(floor.above(h));
            if (!state.isAir() && !RoadBlocks.softCover(state) && !state.is(BlockTags.LEAVES)) return false;
        }
        return true;
    }

    private static int yardGround(ServerLevel level, ChunkAccess chunk, Point p, int y) {
        var pos = new BlockPos.MutableBlockPos(p.x(), y + 3, p.z());
        for (int h = y + 3; h >= y - 4; h--) {
            var state = chunk.getBlockState(RoadCompat.atY(pos, h));
            if (RoadCompat.hasBlockEntity(state) || !state.getFluidState().isEmpty() || state.is(BlockTags.LOGS))
                return Integer.MIN_VALUE;
            if (RoadBlocks.softCover(state) || state.is(BlockTags.LEAVES)) continue;
            return state.is(RoadBlocks.GROUND) && state.isFaceSturdy(level, pos, Direction.UP) ? h : Integer.MIN_VALUE;
        }
        return Integer.MIN_VALUE;
    }

    private static Property<Boolean> connection(Direction d) {
        return switch (d) {
            case NORTH -> BlockStateProperties.NORTH;
            case SOUTH -> BlockStateProperties.SOUTH;
            case EAST -> BlockStateProperties.EAST;
            default -> BlockStateProperties.WEST;
        };
    }

    private static Property<WallSide> wallSide(Direction d) {
        return switch (d) {
            case NORTH -> BlockStateProperties.NORTH_WALL;
            case SOUTH -> BlockStateProperties.SOUTH_WALL;
            case EAST -> BlockStateProperties.EAST_WALL;
            default -> BlockStateProperties.WEST_WALL;
        };
    }

    private static BlockState state(Site site, Part part, Map<Long, Part> drawing, Stone stone, Woods woods,
            RoadMaterials palette, boolean tfc, Point p) {
        int y = site.y() + part.h();
        var facing = site.direction(part.facing());
        var timber = woods.wall();
        BlockState state = switch (part.piece()) {
            case STONE, DRESSED, STONE_WALL, STONE_SLAB, STONE_STAIRS, DRESSED_STAIRS, DRESSED_SLAB, CHIMNEY ->
                stone.block(part.piece(), p, y);
            case FLOOR, PLANKS -> timber.planks();
            case POST -> woods.frame().post();
            case BEAM -> with(woods.frame().post(), BlockStateProperties.AXIS, facing.getAxis());
            case FENCE -> timber.fence.defaultBlockState();
            case SEAT -> timber.stairs.defaultBlockState();
            case ROOF -> woods.roof().stairs.defaultBlockState();
            case ROOF_FIELD -> (woods.frame().stairs == woods.roof().stairs
                    ? Blocks.SPRUCE_STAIRS
                    : woods.frame().stairs).defaultBlockState();
            case ROOF_SLAB -> woods.roof().slab();
            case ROOF_UNDER -> with(woods.roof().stairs.defaultBlockState(), BlockStateProperties.HALF, Half.TOP);
            case ROOF_PLANKS -> woods.roof().planks();
            case SILL -> with(woods.frame().stairs.defaultBlockState(), BlockStateProperties.HALF, Half.TOP);
            // An open trapdoor lies against the side away from its facing: facing out, it lies flat on the wall.
            case SHUTTER -> with(with(woods.frame().trapdoor.defaultBlockState(), BlockStateProperties.OPEN, true),
                    BlockStateProperties.HALF, Half.TOP);
            case CHAIN -> {
                Block chain = BlockIds.first("minecraft:iron_chain", "minecraft:chain");
                yield chain == null ? null : chain.defaultBlockState();
            }
            case BUCKET -> tfc ? null : Blocks.CAULDRON.defaultBlockState();
            case TROUGH -> tfc ? null : BlockBits.of("water_cauldron[level=3]|cauldron[level=3]");
            case POT ->
                BlockIds.state(POTTED[roll(site.front().x() * 13L + site.front().z(), site.y(), 11, POTTED.length)]);
            case SIGN -> woods.frame().wallSign();
            case WINDOW -> Blocks.GLASS_PANE.defaultBlockState();
            case DOOR_LOW,
                    DOOR_HIGH ->
                with(with(timber.door.defaultBlockState(), BlockStateProperties.DOUBLE_BLOCK_HALF,
                        part.piece() == Piece.DOOR_LOW ? DoubleBlockHalf.LOWER : DoubleBlockHalf.UPPER),
                        BlockStateProperties.DOOR_HINGE, DoorHingeSide.LEFT);
            case BED_FOOT, BED_HEAD -> {
                var bed = BlockIds.block(
                        BEDS[roll(site.front().x() * 31L + site.front().z(), site.y(), 7, BEDS.length)] + "_bed");
                yield bed == null ? null
                        : with(bed.defaultBlockState(), BlockStateProperties.BED_PART,
                                part.piece() == Piece.BED_HEAD ? BedPart.HEAD : BedPart.FOOT);
            }
            case TABLE -> Blocks.CRAFTING_TABLE.defaultBlockState();
            case BARREL -> with(Blocks.BARREL.defaultBlockState(), BlockStateProperties.FACING, Direction.UP);
            case LANTERN,
                    HANGING_LANTERN ->
                tfc ? null
                        : with(Blocks.LANTERN.defaultBlockState(), BlockStateProperties.HANGING,
                                part.piece() == Piece.HANGING_LANTERN);
            case CAMPFIRE -> with(Blocks.CAMPFIRE.defaultBlockState(), BlockStateProperties.LIT, true);
            case HAY -> Blocks.HAY_BLOCK.defaultBlockState();
            // In a TFC shrine the niche holds an offering slab of the local rock.
            case CANDLE -> {
                if (tfc) yield site.framed() ? stone.block(Piece.DRESSED_SLAB, p, y) : null;
                yield RoadCompat.candles(1 + (site.variant() >> 2 & 1) + (roll(p.x(), p.z(), y, 2)));
            }
            case CLOTH -> BlockIds.state(site.canvas() + "_wool");
            case CLOTH_STRIPE -> {
                String cloth = site.canvas();
                yield BlockIds.state(
                        cloth.equals("white") || cloth.equals("light_gray") || cloth.equals("yellow") ? "red_wool"
                                : "white_wool");
            }
            case STABLE_FLOOR -> Blocks.COARSE_DIRT.defaultBlockState();
            case HEARTH ->
                roll(p.x() * 7L, p.z(), y, 3) == 0 ? stone.block(Piece.STONE, p, y) : Blocks.GRAVEL.defaultBlockState();
            case WATER -> Blocks.WATER.defaultBlockState();
            default -> null;
        };
        if (state == null) return null;
        if (part.facing() != SiteDrawing.Facing.NONE && part.piece() != Piece.BEAM)
            state = with(state, BlockStateProperties.HORIZONTAL_FACING, facing);
        if (part.piece() == Piece.ROOF || part.piece() == Piece.ROOF_FIELD || part.piece() == Piece.SEAT
                || part.piece() == Piece.STONE_STAIRS || part.piece() == Piece.DRESSED_STAIRS)
            state = with(state, BlockStateProperties.HALF, Half.BOTTOM);

        if (part.piece() == Piece.ROOF_SLAB || part.piece() == Piece.STONE_SLAB || part.piece() == Piece.DRESSED_SLAB)
            state = with(state, BlockStateProperties.SLAB_TYPE, SlabType.BOTTOM);
        if (part.piece() == Piece.FENCE || part.piece() == Piece.WINDOW || part.piece() == Piece.STONE_WALL) {
            boolean n = false, s = false, e = false, w = false;
            for (var d : Direction.Plane.HORIZONTAL) {
                int[] step = site.step(d);
                var next = drawing.get(SiteDrawing.key(part.u() + step[0], part.v() + step[1], part.h()));
                boolean joins = next != null && (next.piece() == part.piece()
                        || part.piece() != Piece.FENCE && SiteDrawing.full(next.piece()));
                if (part.piece() == Piece.STONE_WALL)
                    state = with(state, wallSide(d), joins ? WallSide.LOW : WallSide.NONE);
                else
                    state = with(state, connection(d), joins);
                if (d == Direction.NORTH)
                    n = joins;
                else if (d == Direction.SOUTH)
                    s = joins;
                else if (d == Direction.EAST)
                    e = joins;
                else
                    w = joins;
            }
            if (part.piece() == Piece.STONE_WALL) {
                boolean straight = n && s && !e && !w || e && w && !n && !s;
                var above = drawing.get(SiteDrawing.key(part.u(), part.v(), part.h() + 1));
                state = with(state, BlockStateProperties.UP, !straight || above != null);
            }
        }
        if (tfc && !palette.supports(state.getBlock()) && part.piece() != Piece.WATER) return null;
        return state;
    }

    private static final class Stone {
        private final String set;
        private final RoadMaterials palette;
        private final long seed;

        Stone(String set, RoadMaterials palette, long seed) {
            this.set = palette.usesLanterns() ? set : "cobble";
            this.palette = palette;
            this.seed = seed;
        }

        BlockState footing(Point p, int y) { return block(Piece.STONE, p, y); }

        BlockState block(Piece piece, Point p, int y) {
            int r = roll(seed ^ 0x5701e5L, p.x(), p.z() * 31 + y, 100);
            String sand = set.equals("red_sandstone") ? "red_sandstone" : "sandstone";
            if (!set.equals("cobble")) {
                Block b = switch (piece) {
                    case STONE, CHIMNEY -> BlockIds.block(sand);
                    case DRESSED -> BlockIds.block("cut_" + sand);
                    case STONE_WALL -> BlockIds.block(sand + "_wall");
                    case STONE_SLAB -> BlockIds.block(sand + "_slab");
                    case DRESSED_SLAB -> BlockIds.block("cut_" + sand + "_slab");
                    case STONE_STAIRS -> BlockIds.block(sand + "_stairs");
                    case DRESSED_STAIRS -> BlockIds.block("smooth_" + sand + "_stairs");
                    default -> null;
                };
                return (b == null ? Blocks.SANDSTONE : b).defaultBlockState();
            }
            boolean mossy = r < 30, tfc = !palette.usesLanterns();
            Block b = switch (piece) {
                case STONE, CHIMNEY -> mossy ? Blocks.MOSSY_COBBLESTONE : Blocks.COBBLESTONE;
                case DRESSED ->
                    r < 15 ? Blocks.MOSSY_STONE_BRICKS : r < 25 ? Blocks.CRACKED_STONE_BRICKS : Blocks.STONE_BRICKS;
                case STONE_WALL -> mossy ? Blocks.MOSSY_COBBLESTONE_WALL : Blocks.COBBLESTONE_WALL;
                case STONE_SLAB -> mossy ? Blocks.MOSSY_COBBLESTONE_SLAB : Blocks.COBBLESTONE_SLAB;
                case STONE_STAIRS -> mossy ? Blocks.MOSSY_COBBLESTONE_STAIRS : Blocks.COBBLESTONE_STAIRS;
                case DRESSED_STAIRS -> r < 15 && !tfc ? Blocks.MOSSY_STONE_BRICK_STAIRS : Blocks.STONE_BRICK_STAIRS;
                case DRESSED_SLAB -> r < 15 && !tfc ? Blocks.MOSSY_STONE_BRICK_SLAB : Blocks.STONE_BRICK_SLAB;
                default -> Blocks.COBBLESTONE;
            };
            return b.defaultBlockState();
        }
    }
}
