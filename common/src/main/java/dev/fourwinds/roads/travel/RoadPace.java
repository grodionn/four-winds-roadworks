package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadCompat;
import dev.fourwinds.roads.RoadData;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadLog;
import dev.fourwinds.roads.RoadPaceApi;
import dev.fourwinds.roads.config.RoadConfig;
import java.util.Arrays;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.chunk.ChunkAccess;
import static dev.fourwinds.roads.RoadLog.LOG;

/**
 * The server looks for saved road floors under the player or mount. Vanilla syncs the speed modifier to
 * clients. Each travel criterion records another 100 blocks, so a partial interval lasts only for this session.
 */
public final class RoadPace {
    // Set -Dfourwinds.logPace=true to log speed changes and distance once a second.
    private static final boolean LOGGING = Boolean.getBoolean("fourwinds.logPace");
    // Delay the bonus when someone crosses a road and give a short grace period for jumps. Each change sends
    // another speed update.
    private static final int ENTRY = 8, GRACE = 20;
    private static final String[] TRAVEL = {"road/wayfarer", "road/long_road", "road/four_winds"};
    private static final int STAGE = 100, STAGES = 100;
    private static volatile boolean broken;

    private int streak, grace;
    private LivingEntity quickened;
    private ServerLevel probedLevel;
    private long probed = Long.MIN_VALUE;
    private boolean probedTread, ownPace;
    private double loggedX, loggedZ;
    private int loggedTicks;
    private long loggedAt;
    private double travelled, lastX, lastZ;
    private boolean travelling;

    public void tick(ServerPlayer player) {
        if (broken) return;
        try {
            step(player);
        } catch (RuntimeException | LinkageError e) {
            // Stop tracking after a failure so the same exception can't interrupt every player tick.
            broken = true;
            RoadLog.failed("The road speed bonus and travel advancements", e);
        }
    }

    private void step(ServerPlayer player) {
        double bonus = RoadConfig.ROAD_SPEED.get();
        boolean stages = RoadConfig.ROAD_ADVANCEMENTS.get();
        // Keep earned distance, but never count a step across a pause in tracking.
        if (!stages) travelling = false;
        if (bonus <= 0 && !stages) {
            if (quickened != null) {
                RoadPaceApi.unboost(quickened);
                if (LOGGING) LOG.info("[road pace] {} back to normal (disabled)", player.getName().getString());
                quickened = null;
            }
            // No contact checks while disabled. Start fresh even on the same block after re-enabling.
            streak = grace = 0;
            probedLevel = null;
            ownPace = false;
            return;
        }
        Entity vehicle = player.getVehicle();
        Entity carrier = vehicle != null ? vehicle : player;
        // Apply the modifier to the animal the player controls. Boats and carts don't use walking speed.
        LivingEntity walker = vehicle == null ? player
                : vehicle instanceof LivingEntity animal && vehicle.getControllingPassenger() == player ? animal : null;
        boolean able = walker != null && player.isAlive() && !player.isSpectator();
        boolean contact = false;
        if (able) {
            contact = RoadPaceApi.onGround(carrier) && onTread(RoadPaceApi.level(player), carrier);
            if (contact) {
                grace = GRACE;
                if (streak < ENTRY) streak++;
            } else if (grace > 0 && --grace == 0) streak = 0;
        } else {
            grace = 0;
            streak = 0;
        }
        LivingEntity target = able && !ownPace && bonus > 0 && streak >= ENTRY && grace > 0 ? walker : null;
        // A command or another mod can remove the bonus while the player is still on the road.
        if (target != quickened || target != null && RoadPaceApi.bonus(target) != bonus) {
            if (quickened != null && quickened != target) RoadPaceApi.unboost(quickened);
            if (target != null) RoadPaceApi.boost(target, bonus);
            if (LOGGING) LOG.info("[road pace] {} {} {} at {} {} {}", player.getName().getString(),
                    target != null ? "quickened" : "back to normal",
                    target == player || quickened == player ? "on foot" : "on " + carrier.getType(),
                    Mth.floor(carrier.getX()), Mth.floor(carrier.getY()), Mth.floor(carrier.getZ()));
            quickened = target;
        }
        if (stages) travel(player, carrier, able && grace > 0);
        if (LOGGING) log(player, carrier, walker, contact);
    }

    private void travel(ServerPlayer player, Entity carrier, boolean onRoad) {
        double x = carrier.getX(), z = carrier.getZ();
        if (onRoad && travelling) {
            double dx = x - lastX, dz = z - lastZ, step = Math.sqrt(dx * dx + dz * dz);
            // More than a few blocks in a tick is a teleport, not travel.
            if (step < 4) travelled += step;
            if (travelled >= STAGE) {
                travelled -= STAGE;
                nextStage(player);
            }
        }
        travelling = onRoad;
        lastX = x;
        lastZ = z;
    }

    // Award the next missing 100-block criterion in each travel advancement.
    private static void nextStage(ServerPlayer player) {
        for (int stage = 1; stage <= STAGES; stage++) {
            String criterion = Integer.toString(stage * STAGE);
            boolean reached = true;
            for (String path : TRAVEL)
                reached &= RoadPaceApi.awarded(player, path, criterion);
            if (reached) continue;
            for (String path : TRAVEL)
                RoadPaceApi.award(player, path, criterion);
            if (LOGGING)
                LOG.info("[road pace] {} travelled {} blocks along the roads", player.getName().getString(), criterion);
            return;
        }
    }

    private void log(ServerPlayer player, Entity carrier, LivingEntity walker, boolean contact) {
        if (++loggedTicks < 20) return;
        long now = System.nanoTime();
        double dx = carrier.getX() - loggedX, dz = carrier.getZ() - loggedZ, moved = Math.sqrt(dx * dx + dz * dz);
        if (moved > 0.01 && moved < 200) {
            LOG.info(
                    "[road pace] {} moved {} blocks in 20 ticks ({} ms) at {} {} {}, on road {}, quickened {}, speed {}",
                    player.getName().getString(), String.format(java.util.Locale.ROOT, "%.3f", moved),
                    (now - loggedAt) / 1000000,
                    Mth.floor(carrier.getX()), Mth.floor(carrier.getY()), Mth.floor(carrier.getZ()), contact ? 1 : 0,
                    quickened != null ? 1 : 0,
                    walker == null ? "-"
                            : String.format(java.util.Locale.ROOT, "%.4f",
                                    walker.getAttributeValue(Attributes.MOVEMENT_SPEED)));
        }
        loggedTicks = 0;
        loggedAt = now;
        loggedX = carrier.getX();
        loggedZ = carrier.getZ();
    }

    private boolean onTread(ServerLevel level, Entity carrier) {
        // The floor is the block the feet rest on: a path, slab, stair or full block, with a snow layer or carpet.
        int x = Mth.floor(carrier.getX()), y = Mth.floor(carrier.getY() - 0.2), z = Mth.floor(carrier.getZ());
        long key = BlockPos.asLong(x, y, z);
        if (level == probedLevel && key == probed) return probedTread;
        probedLevel = level;
        probed = key;
        probedTread = tread(level, x, y, z);
        // RnR supplies its own speed effect. The tile still counts towards travel advancements.
        ownPace = probedTread
                && RoadApi.blockId(level.getBlockState(new BlockPos(x, y, z)).getBlock()).getNamespace().equals("rnr");
        return probedTread;
    }

    public static boolean tread(ServerLevel level, int x, int y, int z) {
        return treadBetween(level, x, y, y, z);
    }

    /** Inclusive range. Never load another chunk while a structure is being placed. */
    public static boolean treadBetween(ServerLevel level, int x, int low, int high, int z) {
        int bottom = RoadGame.minY(level);
        if (high < bottom) return false;
        ChunkAccess chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk == null || !RoadData.TREAD.has(chunk)) return false;
        int[] floors = RoadGame.intsOf(RoadData.TREAD.get(chunk), FLOORS);
        int column = ((z & 15) << 4) | (x & 15);
        for (int y = high; y >= Math.max(low, bottom); y--) {
            if (Arrays.binarySearch(floors, ((y - bottom) << 8) | column) >= 0) return true;
        }
        return false;
    }

    /**
     * Return absolute positions from a loaded chunk. A missing chunk gives an empty array without loading it.
     */
    static long[] floors(ServerLevel level, int chunkX, int chunkZ) {
        ChunkAccess chunk = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (chunk == null || !RoadData.TREAD.has(chunk)) return new long[0];
        int[] packed = RoadGame.intsOf(RoadData.TREAD.get(chunk), FLOORS);
        int bottom = RoadGame.minY(level);
        long[] out = new long[packed.length];
        for (int i = 0; i < packed.length; i++) {
            int p = packed[i];
            out[i] = BlockPos.asLong(chunkX * 16 + (p & 15), (p >> 8) + bottom, chunkZ * 16 + ((p >> 4) & 15));
        }
        return out;
    }

    private static final String FLOORS = "floors";

    /**
     * Save only walking surfaces. Sort and deduplicate the packed positions here because {@link #tread} uses
     * binary search on every new block.
     */
    public static void record(WorldGenRegion level, int[] treads) {
        if (treads.length == 0) return;
        var c = RoadCompat.center(level);
        ChunkAccess chunk = level.getChunk(RoadGame.chunkX(c), RoadGame.chunkZ(c));
        int[] floors = treads.clone();
        int n = floors.length;
        Arrays.sort(floors, 0, n);
        int kept = 1;
        for (int i = 1; i < n; i++)
            if (floors[i] != floors[kept - 1]) floors[kept++] = floors[i];
        var tag = new CompoundTag();
        tag.putIntArray(FLOORS, Arrays.copyOf(floors, kept));
        RoadData.TREAD.set(chunk, tag);
    }

    /**
     * Cancel the camera zoom caused by our speed bonus while preserving the effect of other speed modifiers.
     */
    public static float fieldOfViewFactor(Player player) {
        double bonus = RoadPaceApi.bonus(player);
        float walking = RoadCompat.walkingSpeed(player);
        if (bonus <= 0 || walking == 0 || RoadCompat.scoping(player)) return 1;
        // The game widens the view by (speed / walking speed + 1) / 2.
        double speed = player.getAttributeValue(Attributes.MOVEMENT_SPEED);
        double with = (speed / walking + 1) / 2, without = (speed / (1 + bonus) / walking + 1) / 2;
        double factor = without / with;
        return Double.isFinite(factor) && factor > 0 ? (float) factor : 1;
    }
}
