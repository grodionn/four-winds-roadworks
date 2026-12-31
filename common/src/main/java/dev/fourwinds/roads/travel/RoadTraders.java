package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.rammer.ToolApi;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/**
 * Count one minute per server check with at least one player near a road. Several players share a single daily
 * roll. Vanilla's trader spawner still runs independently.
 */
public final class RoadTraders {
    private static final int MINUTE = 1200, DAY_MINUTES = 20;
    // Estimated vanilla spawns per game day. The boost adds only the share above the vanilla rate.
    private static final double GAME_RATE = 0.44;
    private static final int NEAR_ROAD = 24, CLOSEST = 12, FURTHEST = 40, NO_OTHER = 128;
    private static int roadMinutes;

    private RoadTraders() {}

    public static void clear() { roadMinutes = 0; }

    public static void tick(MinecraftServer server) {
        if (!RoadConfig.ROAD_TRADERS.get()) return;
        ServerLevel level = server.overworld();
        if (level.getGameTime() % MINUTE != 0 || !ToolApi.traderSpawning(level)) return;
        var near = new ArrayList<ServerPlayer>();
        for (ServerPlayer player : level.players())
            if (!player.isSpectator() && !floors(level, player.blockPosition(), 0, NEAR_ROAD).isEmpty())
                near.add(player);
        if (near.isEmpty() || ++roadMinutes < DAY_MINUTES) return;
        roadMinutes = 0;
        var random = ThreadLocalRandom.current();
        if (random.nextDouble() >= Math.min(1, GAME_RATE * (RoadConfig.ROAD_TRADER_BOOST.get() - 1))) return;
        ServerPlayer player = near.get(random.nextInt(near.size()));
        var spots = floors(level, player.blockPosition(), CLOSEST, FURTHEST);
        spots.removeIf(p -> !level.getBlockState(p.above()).isAir() || !level.getBlockState(p.above(2)).isAir());
        if (spots.isEmpty()) return;
        BlockPos at = spots.get(random.nextInt(spots.size())).above();
        int x = at.getX(), y = at.getY(), z = at.getZ();
        var box = new AABB(x - NO_OTHER, y - NO_OTHER, z - NO_OTHER, x + NO_OTHER, y + NO_OTHER, z + NO_OTHER);
        if (!level.getEntities((Entity) null, box, e -> e.getType() == TraderTypes.WANDERING_TRADER).isEmpty()) return;
        ToolApi.spawnTrader(level, at, player.blockPosition());
    }

    // Search loaded road floors in a horizontal ring and within 16 blocks vertically.
    private static List<BlockPos> floors(ServerLevel level, BlockPos p, int min, int max) {
        var out = new ArrayList<BlockPos>();
        long min2 = (long) min * min, max2 = (long) max * max;
        for (int cx = (p.getX() - max) >> 4; cx <= (p.getX() + max) >> 4; cx++)
            for (int cz = (p.getZ() - max) >> 4; cz <= (p.getZ() + max) >> 4; cz++)
                for (long packed : RoadPace.floors(level, cx, cz)) {
                    var floor = BlockPos.of(packed);
                    long dx = floor.getX() - p.getX(), dz = floor.getZ() - p.getZ(), d2 = dx * dx + dz * dz;
                    if (d2 >= min2 && d2 <= max2 && Math.abs(floor.getY() - p.getY()) <= 16) out.add(floor);
                }
        return out;
    }
}
