package dev.fourwinds.roads.structure;

import dev.fourwinds.roads.BlockIds;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadBlocks;
import dev.fourwinds.roads.gen.RoadMix;
import dev.fourwinds.roads.gen.RoadStyle;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.RegionBiomes;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.roadside.RoadsideFlora;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.DoubleTag;
import net.minecraft.nbt.FloatTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ProtoChunk;
import static dev.fourwinds.roads.RoadLayout.*;

/** Keep the entire jetty and its approach in the current chunk. Neighbours may still be generating. */
public final class Riverside {
    private static final int REACH = 16, DEEPEST = 10, OPEN = 4, BRIDGE = 10, WALK = 14;
    private final RoadTerrain terrain;
    private final int x0, z0;
    private final long salt;
    private final boolean[] near = new boolean[256];
    private RoadStyle style;

    private Riverside(RoadTerrain terrain) {
        this.terrain = terrain;
        var chunk = RoadCompat.center(terrain.level);
        x0 = chunk.getMinBlockX();
        z0 = chunk.getMinBlockZ();
        salt = terrain.level.getSeed() ^ 0x72697665L;
    }

    public static void dress(RoadTerrain terrain, List<Route> routes) {
        if (RoadMix.on(terrain)) new Riverside(terrain).dress(routes);
    }

    private void dress(List<Route> routes) {
        int wet = 0;
        for (int i = 0; i < 256; i++)
            if (terrain.column(at(i)).valid() && terrain.column(at(i)).water()) wet++;
        if (wet < 8) return;
        boolean any = false;
        for (Route route : routes)
            for (int i = 0; i < 256; i++) {
                Point p = at(i);
                int t = route.along(p);
                if (near[i] || !route.contains(t) || !route.mayReach(p, REACH + 2)) continue;
                var survey = terrain.survey(route);
                int away = -terrain.finish.depth(route, t, survey.offset(p));
                // Keep bridge approaches clear of riverside decorations.
                if (away < 2 || away > REACH || survey.raised(t) || survey.raised(t - 5) || survey.raised(t + 5))
                    continue;
                near[i] = any = true;
                if (style == null) style = terrain.character(route).style(t);
            }
        if (!any || style == RoadStyle.SNOWY) return;
        if (RoadConfig.WAYSIDE_BUILDS.get() && roll(salt, x0 >> 4, z0 >> 4, 100) < 45) stage(routes);
        plants();
    }

    private Point at(int i) { return new Point(x0 + (i & 15), z0 + (i >> 4)); }

    private BlockState get(Point p, int y) { return terrain.level.getBlockState(new BlockPos(p.x(), y, p.z())); }

    private void set(Point p, int y, BlockState state) {
        if (state != null) terrain.level.setBlock(new BlockPos(p.x(), y, p.z()), state, 2);
    }

    private static Point step(Point p, Direction d, int n) {
        return new Point(p.x() + d.getStepX() * n, p.z() + d.getStepZ() * n);
    }

    private int slot(Point p) { return terrain.owns(p) ? (p.z() - z0) * 16 + p.x() - x0 : -1; }

    private boolean open(Point p, int level) {
        if (slot(p) < 0) return false;
        var c = terrain.column(p);
        return c.valid() && c.water() && c.y() == level && RoadBlocks.water(get(p, level)) && get(p, level + 1).isAir();
    }

    private void plants() {
        boolean dry = style == RoadStyle.DESERT || style == RoadStyle.BADLANDS || style == RoadStyle.SAVANNA;
        for (int i = 0; i < 256; i++) {
            if (!near[i]) continue;
            Point p = at(i);
            var c = terrain.column(p);
            if (!c.valid() || c.sea()) continue;
            int patch = blotch(salt + 3, p.x(), p.z()), pick = roll(salt + 5, p.x(), p.z(), 100);
            var pos = new BlockPos(p.x(), c.y() + 1, p.z());
            if (c.water()) {
                if (dry || patch < 66 || pick >= 34 || !open(p, c.y()) || !beside(p, c.y(), false)) continue;
                set(p, c.y() + 1, Blocks.LILY_PAD.defaultBlockState());
            } else if (patch < 52 && pick < 62 && terrain.level.isEmptyBlock(pos) && beside(p, c.y(), true)
                    && !terrain.protectedAt(p, c.y(), c.y() + 2, false)) {
                var reed = Blocks.SUGAR_CANE.defaultBlockState();
                if (!reed.canSurvive(terrain.level, pos)) continue;
                for (int h = 0; h <= pick % 3 && terrain.level.isEmptyBlock(pos.above(h)); h++)
                    set(p, pos.getY() + h, reed);
            }
        }
    }

    private boolean beside(Point p, int y, boolean water) {
        for (var d : Direction.Plane.HORIZONTAL)
            for (int n = 1; n <= (water ? 1 : 2); n++) {
                Point q = step(p, d, n);
                if (slot(q) < 0) continue;
                var c = terrain.column(q);
                if (c.valid() && c.water() == water && (!water || c.y() == y)) return true;
            }
        return false;
    }

    /** A bank block with open water ahead of it, {@code drop} blocks lower. */
    private record Shore(Point p, Direction out, int bank, int drop) {
        int water() { return bank - drop; }
    }

    // Try each layout along the whole shore before falling back to a smaller jetty.
    private void stage(List<Route> routes) {
        int first = roll(salt + 11, x0, z0, 256), turn = roll(salt + 13, x0, z0, 2) == 0 ? -1 : 1;
        SiteDump.reset();
        var shores = new ArrayList<Shore>();
        for (int k = 0; k < 256; k++) {
            int i = (first + k * 89) & 255;
            if (!near[i]) continue;
            Point p = at(i);
            var bank = terrain.column(p);
            if (!bank.valid() || bank.water() || !RoadBlocks.softCover(get(p, bank.y() + 1))
                    || terrain.protectedAt(p, bank.y() - 1, bank.y() + 4, false))
                continue;
            for (var out : Direction.Plane.HORIZONTAL)
                for (int drop = 0; drop <= 1; drop++)
                    if (open(step(p, out, 1), bank.y() - drop)) shores.add(new Shore(p, out, bank.y(), drop));
        }
        int from = roll(salt + 15, x0, z0, 100) < 60 ? 0 : 1;
        for (int f = 0; f < Jetties.FORMS.length; f++) {
            var form = Jetties.FORMS[(f + from) % Jetties.FORMS.length];
            for (var shore : shores)
                for (int flip : new int[]{turn, -turn})
                    if (stage(routes, form, shore, flip)) return;
        }
        SiteDump.why("STAGE", new Point(x0, z0));
    }

    private boolean stage(List<Route> routes, Jetties.Form form, Shore shore, int flip) {
        Point p = shore.p();
        var out = shore.out();
        var sketch = sketch(p, out, flip, shore.water());
        if (!fits(sketch, form, shore.water())) return SiteDump.fails("shore");
        if (!roomy(sketch, form)) return SiteDump.fails("narrow");
        if (terrain.falls(p, sketch.at(0, form.size()))) return SiteDump.fails("waterfall");
        if (bridged(routes, p, out, form.size())) return SiteDump.fails("bridge");
        var path = path(routes, p, out);
        if (path == null) return SiteDump.fails("no way");
        Jetties.draw(sketch, form, shore.drop());
        if (!sketch.moors(terrain)) return SiteDump.fails("blocked");
        for (int n = 0; n < path.size(); n++)
            tread(path.get(n), n);
        sketch.moor(terrain, shore.drop());
        boat(sketch, form, shore.water());
        SiteDump.note("stage " + SiteDump.xz(p) + " y=" + shore.water() + " " + form.name() + " size=" + form.size()
                + " out=" + out.getName());
        return true;
    }

    // Only the first block of the walkway has to meet the bank. The shore can curve away on either side.
    private boolean fits(BuildSketch frame, Jetties.Form form, int water) {
        for (int v = 1; v <= form.size(); v++)
            for (int u = form.from(v); u <= form.to(v); u++) {
                Point q = frame.at(u, v);
                if (!open(q, water) || !get(q, water + 2).isAir() || !get(q, water + 3).isAir()) return false;
                // The outer end stands over water deep enough for a boat, not over bare gravel.
                if (v >= form.size() - 1 && !RoadBlocks.water(get(q, water - 1))) return false;
            }
        return depth(frame.at(0, form.size()), water) < DEEPEST;
    }

    private int depth(Point p, int water) {
        int n = 0;
        while (n < DEEPEST && RoadBlocks.water(get(p, water - n)))
            n++;
        return n;
    }

    // Leave enough room to moor a boat at the end.
    // Along the walkway a single block of open water on each side is enough.
    private boolean roomy(BuildSketch frame, Jetties.Form form) {
        for (int v = 3; v <= form.size() + OPEN; v++) {
            int more = v < form.size() - 1 ? 1 : v <= form.size() ? 2 : 1, row = Math.min(v, form.size());
            for (int u = form.from(row) - more; u <= form.to(row) + more; u++)
                if (!form.deck(u, v) && !Column.wet(terrain.surveyed(frame.at(u, v)))) return false;
        }
        return true;
    }

    private BuildSketch sketch(Point p, Direction out, int flip, int water) {
        var flora = RoadsideFlora.of(RegionBiomes.sample(terrain.level, p.x(), water, p.z()));
        return new BuildSketch(p, water, out.getAxis() == Direction.Axis.Z, out.getStepX() + out.getStepZ(), flip,
                BuildSketch.palette(style, flora, roll(salt + 17, p.x(), p.z(), 100)), salt);
    }

    private void boat(BuildSketch sketch, Jetties.Form form, int water) {
        Point p = sketch.at(form.boatU(), form.boatV());
        for (int du = 0; du <= 1; du++)
            for (int dv = -1; dv <= 1; dv++)
                if (!open(sketch.at(form.boatU() + du, form.boatV() + dv), water)) return;
        if (!(terrain.level.getChunk(p.x() >> 4, p.z() >> 4) instanceof ProtoChunk chunk)) return;
        var tag = new CompoundTag();
        // Use pale oak as a version check. Older saves use one boat entity with a Type tag, newer ones use a
        // separate ID for each wood.
        tag.putString("id", BlockIds.block("minecraft:pale_oak_planks") != null ? "minecraft:" + sketch.wood() + "_boat"
                : "minecraft:boat");
        tag.putString("Type", sketch.wood());
        var at = new ListTag();
        at.add(DoubleTag.valueOf(p.x() + .5));
        at.add(DoubleTag.valueOf(water + .55));
        at.add(DoubleTag.valueOf(p.z() + .5));
        tag.put("Pos", at);
        var turned = new ListTag();
        turned.add(FloatTag.valueOf((sketch.direction('k').toYRot() + roll(salt + 19, p.x(), p.z(), 30) - 15) % 360));
        turned.add(FloatTag.valueOf(0));
        tag.put("Rotation", turned);
        chunk.addEntity(tag);
        SiteDump.note("boat " + SiteDump.xz(p));
    }

    private boolean bridged(List<Route> routes, Point p, Direction out, int size) {
        Point head = step(p, out, size);
        for (Route route : routes)
            for (Point q : new Point[]{p, head}) {
                if (!route.mayReach(q, BRIDGE)) continue;
                int t = route.along(q);
                var survey = terrain.survey(route);
                for (int d = -BRIDGE; d <= BRIDGE; d += 2)
                    if (route.contains(t + d) && (survey.raised(t + d) || survey.surveyedWet(t + d))
                            && survey.point(t + d, 0).gridStepsTo(q) <= BRIDGE + route.width() / 2)
                        return true;
            }
        return false;
    }

    // Find a dry path to the road without leaving the chunk. Prefer fewer turns.
    private List<Point> path(List<Route> routes, Point p, Direction out) {
        var from = new HashMap<Point, Point>();
        var open = new ArrayDeque<Point>();
        var ways = new Direction[]{out.getOpposite(), out.getClockWise(), out.getCounterClockWise()};
        from.put(p, p);
        open.add(p);
        while (!open.isEmpty()) {
            Point q = open.poll();
            for (Route route : routes)
                if (route.mayReach(q, 2) && terrain.onRoad(route, q, 0)) {
                    var tiles = new ArrayList<Point>();
                    for (Point at = q; !at.equals(p);)
                        tiles.add(0, at = from.get(at));
                    return tiles.size() > WALK ? null : tiles;
                }
            var c = terrain.column(q);
            if (!c.valid() || c.water() || terrain.protectedAt(q, c.y() - 1, c.y() + 3, false)) continue;
            var above = get(q, c.y() + 1);
            if (!above.isAir() && !RoadBlocks.softCover(above)) continue;
            for (var way : ways) {
                Point next = step(q, way, 1);
                if (slot(next) < 0 || from.containsKey(next)) continue;
                var there = terrain.column(next);
                if (!there.valid() || Math.abs(there.y() - c.y()) > 1) continue;
                from.put(next, q);
                open.add(next);
            }
        }
        return null;
    }

    private void tread(Point q, int n) {
        int y = terrain.column(q).y();
        for (int h = 2; h >= 1; h--)
            if (!get(q, y + h).isAir() && RoadBlocks.softCover(get(q, y + h)))
                set(q, y + h, Blocks.AIR.defaultBlockState());
        var block = RoadMix.onGround(RoadMix.block(style, TRODDEN, salt, q.x(), q.z(), n, 0, 0, 3, 0, true, false),
                get(q, y));
        set(q, y, (block == null ? Blocks.COARSE_DIRT : block).defaultBlockState());
    }
}
