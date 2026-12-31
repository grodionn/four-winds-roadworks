package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.VillageNames;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.gen.RoadMaterials;
import dev.fourwinds.roads.gen.RoadTerrain;
import dev.fourwinds.roads.network.RoadNetwork;
import dev.fourwinds.roads.network.Route;
import dev.fourwinds.roads.structure.RoadSites;
import dev.fourwinds.roads.terrain.Column;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import static dev.fourwinds.roads.RoadLayout.*;

public record Signpost(Point p, int y, Route route, Route.Terminal junction, List<ForkSigns.Exit> exits) {
    private static final Set<String> NAMED = Set.of("village", "pixies", "crossing", "pillager_outpost", "temple",
            "tavern",
            "desert_pyramid", "jungle_pyramid", "swamp_hut", "igloo", "mansion", "waterfall", "landmark");

    public static List<Signpost> near(RoadTerrain terrain, List<Route> routes, Point middle) {
        var found = new ArrayList<Signpost>();
        var seen = new HashSet<Point>();
        for (Route route : routes)
            for (var end : List.of(route.first(), route.last())) {
                if (end.kind() != Route.End.WAYPOINT && end.kind() != Route.End.TEE && end.kind() != Route.End.VILLAGE)
                    continue;
                if (route.chain().head().kind() == Route.End.RUIN || end.point().gridStepsTo(middle) > 40
                        || !seen.add(end.point()))
                    continue;
                var roads = terrain.network.approaches(end.point());
                var exits = terrain.network.exits(end, roads);
                var sign = choose(terrain, end, roads, exits);
                if (sign != null && RoadConfig.ROAD_SIGNPOSTS.near(sign.p().x(), sign.p().z(), 1)) found.add(sign);
            }
        for (var leg : routes) milestones(terrain, leg, middle, found);
        return found;
    }

    // Count the whole road, so a bend or a chunk boundary doesn't restart the spacing.
    private static final int INTERVAL = 320;

    private static void milestones(RoadTerrain terrain, Route leg, Point middle, List<Signpost> found) {
        var chain = leg.chain();
        if (chain.head().kind() != Route.End.VILLAGE && chain.tail().kind() != Route.End.VILLAGE) return;
        if (chain.head().kind() == Route.End.RUIN || chain.tail().kind() == Route.End.RUIN) return;
        int sections = (chain.length() + INTERVAL / 2) / INTERVAL;
        for (int index = 1; index < sections; index++) {
            int at = chain.length() * index / sections;
            int i = chain.legAt(at);
            if (chain.leg(i) != leg) continue;
            int t = chain.row(i, at);
            var spot = leg.point(t, 0);
            if (spot.gridStepsTo(middle) > 40) continue;
            var nearby = terrain.network.approaches(spot);
            if (nearby.stream().anyMatch(r -> r.chain().leg(0).route() != chain.leg(0).route())) continue;
            var marker = new Route.Terminal(Route.End.JUNCTION, spot, terrain.survey(leg).grade(t), spot, null);
            var exits = List.of(new ForkSigns.Exit(chain, at, 1), new ForkSigns.Exit(chain, at, -1));
            var post = choose(terrain, marker, nearby, exits);
            if (post != null && RoadConfig.ROAD_SIGNPOSTS.near(post.p().x(), post.p().z(), 1)) found.add(post);
        }
    }

    private static Signpost choose(RoadTerrain terrain, Route.Terminal end, List<Route> roads,
            List<ForkSigns.Exit> exits) {
        // Try the historical sites first. A short branch can use the verge of the through road instead.
        for (boolean old : new boolean[]{true, false})
            for (var exit : exits) {
                int i = exit.leg();
                Route r = exit.chain().leg(i);
                int t = exit.chain().row(i, exit.start()), step = exit.chain().reversed(i) ? -exit.step() : exit.step();
                var sign = site(terrain, r, t, step, end, roads, old, exits);
                if (sign != null) return sign;
            }
        return null;
    }

    /**
     * Keep the pre-0.7 placement test for wells and notice boards. A crossroads spanning old and new chunks
     * must reserve the same sign positions on both sides.
     */
    public static List<Signpost> asBefore(RoadTerrain terrain, List<Route> routes, Point middle) {
        var found = new ArrayList<Signpost>();
        for (Route route : routes)
            for (boolean first : new boolean[]{true, false}) {
                var kind = (first ? route.first() : route.last()).kind();
                if (kind == Route.End.LANDMARK || kind == Route.End.PIXIES || kind == Route.End.JUNCTION) continue;
                // Ruin tracks are intentionally unmarked.
                if (route.chain().head().kind() == Route.End.RUIN) continue;
                if (route.point(first ? route.start() : route.end(), 0).gridStepsTo(middle) > 48) continue;
                var sign = site(terrain, route, first ? route.start() : route.end(), first ? 1 : -1,
                        first ? route.first() : route.last(),
                        routes, true, List.of());
                if (sign != null) found.add(sign);
            }
        return found;
    }

    /** Leave a gap from other roads but allow a sign right beside the edge of its own road. */
    private static Signpost site(RoadTerrain terrain, Route route, int origin, int inward, Route.Terminal end,
            List<Route> routes, boolean asBefore, List<ForkSigns.Exit> exits) {
        var lane = terrain.survey(route);
        Signpost plinth = null;
        for (int reach : new int[]{9, 11, 13, 16, 20}) {
            int t = origin + reach * inward;
            if (!route.contains(t) || lane.raised(t)) continue;
            int grade = lane.grade(t);
            for (int side : new int[]{-1, 1}) {
                Point p = lane.point(t, terrain.finish.edge(route, t, side) + side);
                // 0.6.1 and older also held the post a block off its own road,
                // so it stood only where the edge was worn a block wider.
                if (routes.stream().anyMatch(
                        other -> terrain.onRoad(other, p, asBefore || !other.equals(route) ? 1 : 0)))
                    continue;
                if (!asBefore && end.kind() == Route.End.WAYPOINT
                        && RoadSites.nearCrossroadsSite(terrain, end.point(), p))
                    continue;
                int low = Integer.MAX_VALUE, high = Integer.MIN_VALUE;
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        int observed = terrain.surveyed(new Point(p.x() + dx, p.z() + dz));
                        if (Column.wet(observed)) {
                            low = Integer.MIN_VALUE;
                            continue;
                        }
                        low = Math.min(low, Column.top(observed));
                        high = Math.max(high, Column.top(observed));
                    }
                int base = Column.top(terrain.surveyed(p));
                if (low >= grade - 1 && high <= grade + 1 && high - low <= 1)
                    return new Signpost(p, base, route, end, exits);
                // A flat, dry shelf below the road can carry one extra course under the post.
                if (plinth == null && low == grade - 2 && high <= grade - 1 && base == low)
                    plinth = new Signpost(p, base + 1, route, end, exits);
            }
        }
        return plinth;
    }

    public void clearSpace(RoadTerrain terrain, List<Route> routes) {
        for (int x = p.x() - 1; x <= p.x() + 1; x++)
            for (int z = p.z() - 1; z <= p.z() + 1; z++) {
                Point at = new Point(x, z);
                if (!terrain.owns(at)) continue;
                terrain.clearance.signSpace(terrain.level, new BlockPos(x, y + 2, z));
                if (at.equals(p) || routes.stream().anyMatch(route -> terrain.onRoad(route, at, 0))) continue;
                var ground = terrain.column(at);
                if (ground.valid() && Math.abs(ground.y() - y) <= 1
                        && !terrain.protectedAt(at, ground.y(), ground.y() + 4, true)
                        && terrain.clear(at, ground.y(), ground.y(), 3))
                    terrain.clearance.record(terrain.level, new BlockPos(x, ground.y(), z), 3, false);
            }
    }

    public void build(RoadTerrain terrain) {
        var ground = terrain.column(p);
        if (!ground.valid() || ground.water() || ground.sea() || Math.abs(ground.y() - y) > 1
                || terrain.protectedAt(p, y - 1, y + 4, true))
            return;
        if (!terrain.clear(p, y, ground.y())) return;
        if (ground.y() < y) terrain.put(p, y - 1, Blocks.COBBLESTONE);
        terrain.put(p, y, Blocks.MOSSY_COBBLESTONE);
        terrain.put(p, y + 1, Blocks.MOSSY_COBBLESTONE_WALL);
        var pos = new BlockPos(p.x(), y + 2, p.z());
        Direction frontNormal = route.eastWest() ? Direction.NORTH : Direction.WEST;
        terrain.put(p, pos.getY(), Blocks.OAK_SIGN.defaultBlockState()
                .setValue(StandingSignBlock.ROTATION, frontNormal.get2DDataValue() * 4));
        var network = terrain.network;
        var post = ForkSigns.Post.beside(route, p, junction, exits);
        var arms = network.arms(junction.point(), exits, post);
        List<Component> front, back;
        if (arms.size() == 1) {
            var arm = arms.get(0);
            Direction to = Direction.fromYRot(arm.bearing() * 22.5);
            var name = destination(network, arm.end());
            var distance = distance(network, arm, false);
            front = turnSign(name, to, frontNormal.getOpposite(), distance);
            back = turnSign(name, to, frontNormal, distance);
        } else {
            // The directions are absolute. Both faces of the vanilla sign store the same arms.
            var lines = new ArrayList<Component>();
            for (var arm : arms) {
                var line = words("arm", destination(network, arm.end()), distance(network, arm, true),
                        Integer.toString(arm.bearing()));
                if (lines.size() < 4)
                    lines.add(line);
                else
                    lines.set(3, lines.get(3).copy().append(line));
            }
            front = back = lines;
        }
        // A protochunk's sign has no Level yet. Store its vanilla NBT for promotion to a live block entity.
        var tag = RoadMaterials.entityTag(pos, terrain.level.getBlockState(pos), terrain.level);
        RoadApi.writeSign(terrain.level, tag, front, back);
        terrain.level.getChunk(pos).setBlockEntityNbt(tag);
    }

    private static Component distance(RoadNetwork network, ForkSigns.Arm arm, boolean compact) {
        var biome = villageBiome(network, arm.end());
        if (biome != null) return RoadGame.literal("≈" + arm.blocks() + " · ").append(biome);
        return compact ? RoadGame.literal("≈" + arm.blocks()) : words("distance", arm.blocks());
    }

    public static Component villageBiome(RoadNetwork network, Route.Terminal end) {
        if (end.kind() != Route.End.VILLAGE || end.target() == null) return null;
        // Sample the destination, not the sign. The biome source doesn't load the village chunk.
        var centre = end.target();
        var biome = network.places.biome(centre.x(), end.height(), centre.z());
        var id = biome.unwrapKey().map(RoadGame::keyId).orElse(null);
        if (id == null) return null;
        return SignLines.structure("biome." + id.getNamespace() + "." + id.getPath().replace('/', '.'), words("village"));
    }

    private static List<Component> turnSign(Component name, Direction to, Direction viewer, Component distance) {
        String arrow = to == viewer ? "\u2191"
                : to == viewer.getOpposite() ? "\u2193" : to == viewer.getClockWise() ? "\u2192" : "\u2190";
        Component line = arrow.equals("\u2192") ? words(to.getName()).copy().append(" \u2192")
                : RoadGame.literal(arrow + " ").append(words(to.getName()));
        return List.of(name, line, distance);
    }

    public static Component village(RoadNetwork network, Point centre, String structureKey) {
        if (centre == null) return title("village", structureKey);
        var name = RoadGame.literal(VillageNames.at(network.seed, centre));
        return words("destination", structureKey == null ? name : SignLines.structure(structureKey, name));
    }

    public static Component destination(RoadNetwork network, Route.Terminal end) {
        return switch (end.kind()) {
            case TEE, WAYPOINT, JUNCTION -> words("crossing");
            case VILLAGE -> village(network, end.target(), end.structureKey());
            case PIXIES -> title("pixies", end.structureKey());
            case RUIN -> title("landmark", end.structureKey());
            case LANDMARK -> title(end.label(), end.structureKey());
        };
    }

    // Write both translations into the sign. Each client chooses the name in its own language.
    public static Component title(String label, String structureKey) {
        var type = words(label != null && NAMED.contains(label) ? label : "structure");
        if (structureKey == null) return type;
        return words("destination", SignLines.structure(structureKey, type));
    }

    private static Component words(String key, Object... args) {
        return RoadGame.translated("sign.fourwindsroadworks." + key, args);
    }
}
