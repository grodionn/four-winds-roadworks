package dev.fourwinds.roads.structure;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import dev.fourwinds.roads.BlockBits;
import dev.fourwinds.roads.Caches;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.bridge.BridgeLook;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.RoadsideDecor;
import dev.fourwinds.roads.roadside.RoadsideDressing;
import dev.fourwinds.roads.roadside.RoadsideFlora;
import dev.fourwinds.roads.roadside.Trees;
import dev.fourwinds.roads.route.RouteImportance;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import static dev.fourwinds.roads.RoadLayout.*;

/**
 * Each structure fits in one chunk. Only that chunk builds it, but every chunk draws its own section of the
 * footpath. The footpath never becomes a route on the map.
 */
public final class Waysides {
    /** At most one structure per CELL rows. */
    private static final int CELL = 58;
    private static final int FARTHEST = 12, STEP = 3;
    private static final int[] SHIFTS = {0, 7, -7, 13, -13};
    /** Trees are felled this far in front of a build, and {@link #ROUND} blocks out on its other sides. */
    private static final int GLADE = 6, ROUND = 3;

    /** The front corner is the local origin (u = 0, v = 0). */
    public record Plot(WaysideKind kind, RoadStyle style, Point front, int base, boolean eastWest, int side, int flip,
            long salt, List<WaysideSpots.Step> path) {
        Point at(int u, int v) {
            return eastWest ? new Point(front.x() + u * flip, front.z() + v * side)
                    : new Point(front.x() + v * side, front.z() + u * flip);
        }

        /** Inclusive bounds {minX, minZ, maxX, maxZ}, with a one-block border. */
        public int[] land() {
            Point a = front, b = at(kind.w - 1, kind.d - 1);
            return new int[]{Math.min(a.x(), b.x()) - 1, Math.min(a.z(), b.z()) - 1, Math.max(a.x(), b.x()) + 1,
                    Math.max(a.z(), b.z()) + 1};
        }

        Plot on(int base) { return new Plot(kind, style, front, base, eastWest, side, flip, salt, path); }

        Plot with(List<WaysideSpots.Step> path) {
            return new Plot(kind, style, front, base, eastWest, side, flip, salt, path);
        }

        boolean touches(int x, int z) {
            int[] a = land();
            if (a[0] <= x + 15 + GLADE && a[2] >= x - GLADE && a[1] <= z + 15 + GLADE && a[3] >= z - GLADE) return true;
            for (var step : path)
                if (step.p().x() >= x - 3 && step.p().x() <= x + 18 && step.p().z() >= z - 3 && step.p().z() <= z + 18)
                    return true;
            return false;
        }
    }

    private record Spot(Route route, int cell) {}

    private static final Map<RoadNetwork, Cache<Spot, Optional<Plot>>> WORLDS = new WeakHashMap<>();

    private Waysides() {}

    private static Cache<Spot, Optional<Plot>> plots(RoadNetwork network) {
        synchronized (WORLDS) {
            return WORLDS.computeIfAbsent(network, n -> CacheBuilder.newBuilder().maximumSize(4096).build());
        }
    }

    public static List<Plot> plan(RoadTerrain terrain) {
        if (!RoadConfig.WAYSIDE_BUILDS.get() || !RoadMix.on(terrain)) return List.of();
        return plan(terrain, terrain.network.near(RoadCompat.center(terrain.level), WaysideSpots.REACH));
    }

    private static List<Plot> plan(RoadTerrain terrain, List<Route> routes) {
        var chunk = RoadCompat.center(terrain.level);
        int x = chunk.getMinBlockX(), z = chunk.getMinBlockZ();
        var plots = plots(terrain.network);
        var out = new ArrayList<Plot>();
        for (Route route : routes) {
            int row = route.eastWest() ? x : z;
            for (int cell = Math.floorDiv(row, CELL); cell <= Math.floorDiv(row + 15, CELL); cell++) {
                if ((cell + 1) * CELL < route.start() || cell * CELL > route.end()) continue;
                int k = cell;
                var plot = Caches.once(plots, new Spot(route, cell), () -> {
                    SiteDump.reset();
                    var found = find(terrain, route, k);
                    if (found == null)
                        SiteDump.why("WAYSIDE", route.point(clamp(k * CELL + CELL / 2, route.start(), route.end()), 0));
                    return Optional.ofNullable(found);
                }).orElse(null);
                if (plot != null && plot.touches(x, z)) out.add(plot);
            }
        }
        return out;
    }

    /** Include paths that reach this chunk even if the road itself is out of range. */
    public static boolean beyond(WorldGenRegion level, RoadNetwork network) {
        if (!RoadConfig.WAYSIDE_BUILDS.get() || !BridgeLook.on()) return false;
        var routes = network.near(RoadCompat.center(level), WaysideSpots.REACH);
        if (routes.isEmpty()) return false;
        var terrain = new RoadTerrain(level, network);
        if (!RoadMix.on(terrain)) return false;
        var plots = plan(terrain, routes);
        if (plots.isEmpty()) return false;
        build(terrain, routes, plots);
        terrain.canopy.finish(terrain);
        return true;
    }

    private static boolean clear(RoadTerrain terrain, List<Route> routes, Plot plot) {
        int[] land = plot.land();
        for (int[] site : RoadSites.grounds(terrain, routes))
            if (meets(land, site)) return false;
        for (int x = land[0] - 1; x <= land[2] + 1; x++)
            for (int z = land[1] - 1; z <= land[3] + 1; z++) {
                var p = new Point(x, z);
                for (Route route : routes)
                    if (route.mayReach(p, 6) && terrain.onRoad(route, p, 0)) return false;
            }
        return true;
    }

    private static boolean meets(int[] a, int[] b) {
        return a[0] <= b[2] && b[0] <= a[2] && a[1] <= b[3] && b[1] <= a[3];
    }

    private static Plot find(RoadTerrain terrain, Route route, int cell) {
        var look = terrain.character(route);
        long seed = terrain.network.seed,
                salt = seed ^ (route.route() * 0x9e3779b97f4a7c15L) ^ (route.eastWest() ? 0x77a1L : 0x77a2L);
        boolean ancient = look.importance() == RouteImportance.ANCIENT;
        int share = ancient ? 40 : look.importance() == RouteImportance.MINOR ? 62 : 76;
        if (roll(salt, cell, 0, 100) >= share) return SiteDump.no("chance");
        int middle = cell * CELL + 8 + roll(salt + 1, cell, 0, CELL - 16);
        if (!route.contains(middle)) return SiteDump.no("road ends");
        var style = look.style(middle);
        boolean settled = RoadsideDressing.toVillage(look, middle) <= 220;
        var kinds = WaysideKind.of(style);
        // Vary the starting index by cell so neighbouring sites don't always get the same first choice.
        int first = roll(salt + 2, Math.floorDiv(cell, kinds.length), 0, kinds.length) + cell * step(kinds.length);
        var some = new ArrayList<WaysideKind>();
        for (int i = 0; i < kinds.length && some.size() < 6; i++) {
            var kind = kinds[Math.floorMod(first + i * step(kinds.length), kinds.length)];
            if (kind.tall() && roll(salt + 5, cell, i, 100) >= 35) continue;
            if (!(ancient && kind.kept() || kind.farm() && !settled)) some.add(kind);
        }
        if (some.isEmpty()) return null;
        var own = salt + cell * 977L;
        // Only the first choice may sit directly on the verge. The rest need a footpath.
        if (some.get(0).taste() == WaysideSpots.Taste.ROADSIDE) {
            var kind = some.get(0);
            int side = roll(salt + 3, cell, 0, 2) == 0 ? -1 : 1;
            // Try both sides with space for grading before allowing a plot against the chunk edge.
            for (int room = 2; room >= 0; room -= 2)
                for (int s : new int[]{side, -side})
                    for (int shift : SHIFTS) {
                        var plot = place(terrain, route, kind, style, middle + shift - kind.w / 2, s,
                                roll(salt + 4, cell, 0, 2) == 0 ? -1 : 1, room, own);
                        if (plot != null) return plot;
                    }
        }
        some.removeIf(kind -> kind.taste() == WaysideSpots.Taste.ROADSIDE);
        if (route.fromStop(middle) <= 44) return SiteDump.no("near a stop");
        return new WaysideSpots(terrain, route, cell * CELL + 1, (cell + 1) * CELL - 2, middle, own).find(some, style);
    }

    // A stride coprime to n visits all n entries before repeating.
    private static int step(int n) {
        for (int s = Math.max(1, n * 3 / 8);; s++)
            if (gcd(s, n) == 1) return s;
    }

    private static int gcd(int a, int b) { return b == 0 ? a : gcd(b, a % b); }

    private static Plot place(RoadTerrain terrain, Route route, WaysideKind kind, RoadStyle style, int from, int side,
            int flip, int room, long salt) {
        int in = Math.floorMod(from, 16), beside = Math.min(room, WaysideSpots.margin(kind.w)),
                spare = Math.min(room, 1);
        int back = clamp(in, beside, 16 - beside - kind.w) - in, on = 16 + beside - in;
        from += Math.abs(back) <= on ? back : on;
        var lane = terrain.survey(route);
        int edge = side > 0 ? Integer.MIN_VALUE : Integer.MAX_VALUE, mid = from + kind.w / 2;
        for (int t = from - 2; t <= from + kind.w + 1; t += 2) {
            if (!route.contains(t) || route.fromStop(t) <= 18 || lane.raised(t)) return null;
            int across = lane.center(t) + edge(route.width(), side);
            edge = side > 0 ? Math.max(edge, across) : Math.min(edge, across);
        }
        for (int station : RoadsideStop.stations(terrain.network.seed, terrain.network.tfc, route, mid))
            if (Math.abs(mid - station) <= 12 + kind.w / 2) return null;
        int gap = kind.w * kind.d <= 30 ? 3 : 4;
        int front = edge + side * (gap + 1), deep = side > 0 ? Math.floorMod(front, 16) : 15 - Math.floorMod(front, 16);
        front += side * ((deep < spare ? spare : deep + kind.d > 16 - spare ? 16 + spare : deep) - deep);
        if (Math.abs(front - edge) > FARTHEST) return null;
        int row = flip > 0 ? from : from + kind.w - 1;
        var plot = new Plot(kind, style, route.eastWest() ? new Point(row, front) : new Point(front, row), 0,
                route.eastWest(), side, flip, salt, List.of());
        int grade = lane.grade(mid);
        // The middle first: most places fail there.
        int[] us = {kind.w / 2, 0, kind.w - 1, kind.w / 4, kind.w * 3 / 4}, vs = {kind.d / 2, 0, kind.d - 1};
        var tops = new int[us.length * vs.length];
        int n = 0, low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
        for (int v : vs)
            for (int u : us) {
                int ground = terrain.surveyed(plot.at(u, v)), top = Column.top(ground);
                if (Column.wet(ground)) return null;
                low = Math.min(low, top);
                high = Math.max(high, top);
                if (high - low > 3 || Math.abs(top - grade) > STEP + 2) return null;
                tops[n++] = top;
            }
        Arrays.sort(tops);
        int base = WaysideSpots.base(tops);
        if (Math.abs(base - grade) > STEP || high - base > 1 || base - low > 2) return null;
        if (terrain.falls(plot.at(0, 0), plot.at(kind.w - 1, kind.d - 1))) return SiteDump.no("waterfall");
        return WaysideSpots.bank(terrain, plot.on(base), false) < 0 ? null : plot.on(base);
    }

    public static void build(RoadTerrain terrain, List<Route> routes, List<Plot> plots) {
        for (var plot : plots) {
            if (plot.kind().fells()) glade(terrain, plot);
            if (terrain.owns(plot.front()) && clear(terrain, routes, plot)) {
                boolean built = sketch(terrain, plot, plot.kind(), plot.front());
                SiteDump.note((built ? "wayside " : "refused wayside ") + plot.kind() + " " + SiteDump.xz(plot.front())
                        + " y=" + plot.base() + " path=" + plot.path().size() + " land="
                        + Arrays.toString(plot.land()).replace(" ", "") + " out=" + (plot.eastWest() ? "z" : "x")
                        + -plot.side());
                if (SiteDump.wanted() && !plot.path().isEmpty()) {
                    var line = new StringBuilder("way " + plot.kind());
                    for (var step : plot.path())
                        line.append(' ').append(SiteDump.xz(step.p())).append(',').append(step.y());
                    SiteDump.note(line.toString());
                }
                // Other chunks may already have laid the path.
                // Give it a destination even if the structure didn't fit.
                if (!built && !plot.path().isEmpty()) sketch(terrain, plot, WaysideKind.LOG_LAMP,
                        plot.at((plot.kind().w - WaysideKind.LOG_LAMP.w) / 2, 0));
            }
            if (!plot.path().isEmpty())
                new Footpath(terrain, routes, plot).draw();
            else if (terrain.owns(plot.front()) && plot.kind().kept()) apron(terrain, routes, plot);
        }
    }

    private static void glade(RoadTerrain terrain, Plot plot) {
        int w = plot.kind().w, d = plot.kind().d;
        java.util.function.Predicate<BlockPos> inside = pos -> {
            int[] a = plot.land();
            return pos.getX() > a[0] && pos.getX() < a[2] && pos.getZ() > a[1] && pos.getZ() < a[3];
        };
        for (int v = -GLADE; v < d + ROUND; v++)
            for (int u = -ROUND; u < w + ROUND; u++) {
                if (u >= 0 && u < w && v >= 0 && v < d) continue;
                var p = plot.at(u, v);
                if (!terrain.owns(p)) continue;
                var ground = terrain.column(p);
                if (!ground.valid() || Math.abs(ground.y() - plot.base()) > 5) continue;
                for (int h = 1; h <= 3; h++) {
                    var pos = new BlockPos(p.x(), ground.y() + h, p.z());
                    var state = terrain.level.getBlockState(pos);
                    if (terrain.protectedAt(p, pos.getY(), pos.getY(), false)) break;
                    if (Trees.woody(state) && !Trees.dressed(state)) {
                        Trees.fell(terrain, pos, inside);
                        break;
                    }
                    if (v < 0 && state.is(BlockTags.LEAVES)) {
                        terrain.canopy.cut(pos);
                        terrain.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
    }

    private static boolean sketch(RoadTerrain terrain, Plot plot, WaysideKind kind, Point front) {
        var flora = RoadsideFlora.of(
                RegionBiomes.sample(terrain.level, plot.front().x(), plot.base(), plot.front().z()));
        var sketch = new BuildSketch(front, plot.base(), plot.eastWest(), plot.side(), plot.flip(),
                BuildSketch.palette(plot.style(), flora, roll(plot.salt(), 7, 7, 100)), plot.salt());
        kind.draw(sketch);
        return sketch.build(terrain, kind.fells());
    }

    private static void apron(RoadTerrain terrain, List<Route> routes, Plot plot) {
        var path = new Footpath(terrain, routes, plot);
        int u = plot.kind().w / 2;
        for (int v = -1; v >= -FARTHEST - 2; v--)
            if (!path.tread(plot.at(u, v), plot.base(), -v, 0)) return;
    }

    private static final class Footpath {
        private final RoadTerrain terrain;
        private final List<Route> routes;
        private final Plot plot;
        private final List<WaysideSpots.Step> steps;
        private final HashSet<Point> own = new HashSet<>();
        private final long salt;
        private final boolean kept;

        Footpath(RoadTerrain terrain, List<Route> routes, Plot plot) {
            this.terrain = terrain;
            this.routes = routes;
            this.plot = plot;
            steps = plot.path();
            salt = plot.salt() ^ 0x70617468L;
            kept = plot.kind().kept();
            for (var step : steps)
                own.add(step.p());
        }

        private int y(int i) { return steps.get(clamp(i, 0, steps.size() - 1)).y(); }

        private boolean rises(int i) { return i >= 0 && i + 1 < steps.size() && y(i) != y(i + 1); }

        void draw() {
            for (int i = 0; i < steps.size(); i++) {
                var step = steps.get(i);
                int bank = field(salt + 1, i, 0, 11, 1) < 50 ? -1 : 1;
                // Face stairs towards the higher neighbour, whichever way the path was traced.
                int dx = 0, dz = 0;
                if (y(i + 1) > step.y()) {
                    dx = step.dx();
                    dz = step.dz();
                } else if (y(i - 1) > step.y()) {
                    var before = steps.get(i - 1);
                    dx = -before.dx();
                    dz = -before.dz();
                }
                boolean stair = dx != 0 || dz != 0;
                if (terrain.owns(step.p())) {
                    room(step.p(), step.y());
                    tread(step.p(), step.y(), i, 0);
                    terrain.clearance.path(terrain.level, new BlockPos(step.p().x(), step.y(), step.p().z()));
                    if (stair) stair(step.p(), step.y(), dx, dz, i);
                }
                // Keep stairs two blocks wide even where the path narrows.
                var beside = beside(step, bank);
                boolean wide = !own.contains(beside) && (stair || roll(salt + 2, i / 3, 0, 100) < 80);
                if (wide && (level(beside, step.y()) || stair && bench(beside, step.y()))) {
                    if (terrain.owns(beside)) {
                        room(beside, step.y());
                        terrain.clearance.path(terrain.level, new BlockPos(beside.x(), step.y(), beside.z()));
                    }
                    tread(beside, step.y(), i, 1);
                    if (stair) stair(beside, step.y(), dx, dz, i + 100);
                }
                sides(i, step, wide ? bank : 0);
            }
            entrance();
        }

        private Point beside(WaysideSpots.Step step, int by) {
            return new Point(step.p().x() - step.dz() * by, step.p().z() + step.dx() * by);
        }

        // Cut or fill a single block to keep the second stair level with the first.
        private boolean bench(Point p, int y) {
            int ground = terrain.surveyed(p);
            if (Column.wet(ground) || Math.abs(Column.top(ground) - y) > 1) return false;
            if (!terrain.owns(p)) return true;
            int at = open(p, y);
            if (at == Integer.MIN_VALUE || Math.abs(at - y) > 1) return false;
            for (int h = y + 3; h > y; h--) {
                var pos = new BlockPos(p.x(), h, p.z());
                var state = terrain.level.getBlockState(pos);
                if (h == at || RoadBlocks.softCover(state))
                    terrain.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
            set(p, y, Blocks.COARSE_DIRT.defaultBlockState());
            return true;
        }

        private boolean level(Point p, int y) {
            int ground = terrain.surveyed(p);
            return !Column.wet(ground) && Column.top(ground) == y;
        }

        private void sides(int i, WaysideSpots.Step step, int wide) {
            boolean flight = rises(i) && !rises(i - 1) && !rises(i - 2) && (rises(i + 1) || rises(i + 2));
            boolean lamp = kept && i > 3 && i < steps.size() - 5
                    && (flight || i % 11 == 5 && roll(salt + 3, i, 0, 100) < 72);
            int lit = roll(salt + 4, i, 0, 2) == 0 ? -1 : 1;
            for (int by = -1; by <= 1; by += 2) {
                var p = beside(step, by == wide ? 2 * by : by);
                if (own.contains(p) || !terrain.owns(p)) continue;
                airy(p, step.y());
                if (lamp && by == lit) {
                    post(p, step.y(), true);
                    continue;
                }
                if (flight || !kept && roll(salt + 5, i, by, 100) < 9) {
                    stone(p, step.y());
                    continue;
                }
                if (roll(salt + 6, i, by, 100) < (plot.style() == RoadStyle.JUNGLE ? 20 : 46)
                        && open(p, step.y()) != Integer.MIN_VALUE)
                    RoadsideDecor.sprout(terrain, p, plot.style(), step.y(), salt);
            }
        }

        // A log near the plot may belong to the structure itself.
        private void room(Point p, int y) {
            airy(p, y);
            int[] land = plot.land();
            if (p.x() >= land[0] - 3 && p.x() <= land[2] + 3 && p.z() >= land[1] - 3 && p.z() <= land[3] + 3) return;
            for (int h = 1; h <= 3; h++) {
                var pos = new BlockPos(p.x(), y + h, p.z());
                var state = terrain.level.getBlockState(pos);
                if (!Trees.woody(state) || Trees.dressed(state) || terrain.protectedAt(p, y + h, y + h, false))
                    continue;
                Trees.fell(terrain, pos);
                return;
            }
        }

        private void airy(Point p, int y) {
            for (int h = 1; h <= 3; h++) {
                var pos = new BlockPos(p.x(), y + h, p.z());
                if (!terrain.level.getBlockState(pos).is(BlockTags.LEAVES)
                        || terrain.protectedAt(p, y + h, y + h, false))
                    continue;
                terrain.canopy.cut(pos);
                terrain.level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
            }
        }

        private void entrance() {
            if (steps.size() < 8) return;
            var step = steps.get(steps.size() - 4);
            int lit = roll(salt + 7, 0, 0, 2) == 0 ? -1 : 1;
            for (int by = -1; by <= 1; by += 2) {
                var p = beside(step, 2 * by);
                if (own.contains(p) || !terrain.owns(p)) continue;
                if (kept && by == lit)
                    post(p, step.y(), true);
                else
                    stone(p, step.y());
            }
        }

        // The top block of bare natural ground within a step of y, or MIN_VALUE where anything else is there.
        private int open(Point p, int y) {
            if (!terrain.owns(p)) return Integer.MIN_VALUE;
            for (Route route : routes)
                if (route.mayReach(p, 2) && terrain.onRoad(route, p, 0)) return Integer.MIN_VALUE;
            var level = terrain.level;
            var pos = new BlockPos.MutableBlockPos();
            int at = y + 2;
            while (at >= y - 3 && RoadBlocks.softCover(level.getBlockState(pos.set(p.x(), at, p.z()))))
                at--;
            var state = level.getBlockState(pos.set(p.x(), at, p.z()));
            if (at == y + 2 || at < y - 2 || !RoadBlocks.naturalGround(state) || !state.getFluidState().isEmpty()
                    || terrain.protectedAt(p, at, at + 2, false))
                return Integer.MIN_VALUE;
            return at;
        }

        boolean tread(Point p, int y, int i, int offset) {
            int at = open(p, y);
            if (at == Integer.MIN_VALUE) return false;
            var level = terrain.level;
            var pos = new BlockPos(p.x(), at, p.z());
            // Leave occasional gaps in the paving. Keep consecutive tiles and stair landings walkable.
            boolean flight = false;
            for (int k = i - 2; k <= i + 1 && !steps.isEmpty(); k++)
                flight |= rises(k);
            if (!flight && offset == 0 && (i & 1) == 1 && roll(salt + 8, i, 0, 100) < 12) return true;
            var block = RoadMix.onGround(RoadMix.block(plot.style(), TRODDEN, salt, p.x(), p.z(), i, offset,
                    offset == 0 ? 1 : 0, 3, 0, offset == 0, false), level.getBlockState(pos));
            var own = terrain.swaps().swap(plot.style(), TRODDEN, block);
            if (own != null) block = own;
            if (block == null && !flight) return true;
            if (block == null) block = Blocks.COARSE_DIRT;
            for (int h = 3; h >= 1; h--) {
                var above = level.getBlockState(pos.above(h));
                if (above.isAir()) continue;
                if (above.is(BlockTags.LEAVES))
                    terrain.canopy.cut(pos.above(h));
                else if (!RoadBlocks.softCover(above)) continue;
                level.setBlock(pos.above(h), Blocks.AIR.defaultBlockState(), 2);
            }
            level.setBlock(pos, block.defaultBlockState(), 2);
            return true;
        }

        private void stair(Point p, int y, int dx, int dz, int i) {
            if (!terrain.owns(p) || !tile(p, y)) return;
            boolean moss = roll(salt + 9, i, 0, 100) < 45;
            var state = BlockBits.of(switch (plot.style()) {
                case DESERT -> "sandstone_stairs";
                case BADLANDS -> "red_sandstone_stairs";
                case SAVANNA -> moss ? "granite_stairs" : "mud_brick_stairs|cobblestone_stairs";
                case SNOWY -> moss ? "stone_stairs" : "cobblestone_stairs";
                case CHERRY -> moss ? "stone_stairs" : "andesite_stairs";
                default -> moss ? "mossy_cobblestone_stairs" : "cobblestone_stairs";
            });
            // Dirt paths are lower than a full block and leave a gap under stairs.
            terrain.level.setBlock(new BlockPos(p.x(), y, p.z()), Blocks.COARSE_DIRT.defaultBlockState(), 2);
            var facing = dx > 0 ? Direction.EAST : dx < 0 ? Direction.WEST : dz > 0 ? Direction.SOUTH : Direction.NORTH;
            if (state != null)
                terrain.level.setBlock(new BlockPos(p.x(), y + 1, p.z()), BlockBits.facing(state, facing), 2);
        }

        private boolean tile(Point p, int y) {
            for (Route route : routes)
                if (route.mayReach(p, 2) && terrain.onRoad(route, p, 0)) return false;
            var level = terrain.level;
            var pos = new BlockPos(p.x(), y, p.z());
            return level.isEmptyBlock(pos.above()) && !level.isEmptyBlock(pos) && level.getFluidState(pos).isEmpty()
                    && !Trees.woody(level.getBlockState(pos))
                    && !terrain.protectedAt(p, y, y + 2, false);
        }

        private void clear(Point p, int y) {
            for (int h = 2; h >= 1; h--)
                terrain.level.setBlock(new BlockPos(p.x(), y + h, p.z()), Blocks.AIR.defaultBlockState(), 2);
        }

        private void post(Point p, int y, boolean light) {
            int at = open(p, y);
            if (at == Integer.MIN_VALUE) return;
            clear(p, at);
            set(p, at + 1, BridgeLook.Timber.of(plot.style(), null, terrain.materials).fence().defaultBlockState());
            if (light && RoadConfig.ROAD_LIGHTS.near(p.x(), p.z(), 8))
                set(p, at + 2, Blocks.LANTERN.defaultBlockState());
        }

        private void stone(Point p, int y) {
            int at = open(p, y);
            if (at == Integer.MIN_VALUE) return;
            clear(p, at);
            var kind = plot.style();
            boolean sand = kind == RoadStyle.DESERT || kind == RoadStyle.BADLANDS;
            Block block = kind == RoadStyle.DESERT ? Blocks.SANDSTONE
                    : kind == RoadStyle.BADLANDS ? Blocks.RED_SANDSTONE
                            : kind == RoadStyle.SNOWY ? Blocks.COBBLESTONE : Blocks.MOSSY_COBBLESTONE;
            set(p, at + 1, block.defaultBlockState());
            var top = sand ? null
                    : BlockBits.of(roll(salt + 10, p.x(), p.z(), 2) == 0 ? "moss_carpet" : "stone_button[face=floor]");
            if (top != null && kind != RoadStyle.SNOWY) set(p, at + 2, top);
        }

        private void set(Point p, int y, BlockState state) {
            terrain.level.setBlock(new BlockPos(p.x(), y, p.z()), state, 2);
        }
    }
}
