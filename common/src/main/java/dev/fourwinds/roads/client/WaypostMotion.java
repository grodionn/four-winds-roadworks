package dev.fourwinds.roads.client;

import dev.fourwinds.roads.rammer.RoadSounds;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.phys.AABB;

/**
 * Client-side collisions use the nearby entities visible to this client. Advance each visible sign once per
 * game tick on the render thread.
 */
final class WaypostMotion {
    /** Numbers kept for each arm in {@link #frame}: yaw, pitch, swing, rock and twist, in radians. */
    static final int YAW = 0, PITCH = 1, SWING = 2, ROCK = 3, TWIST = 4, SIZE = 5;

    private static final Map<SignBlockEntity, WaypostMotion> MOVING = new WeakHashMap<>();
    private static final double RANGE = 32;
    private static final int QUIET = 6;

    private final Direction[] bearings;
    private final float[] angles;
    private final double[] east, south;
    private final WaypostSway[] arms;
    private final float[] frame;
    private long time = Long.MIN_VALUE;
    private long lastKnock = Long.MIN_VALUE / 2;

    private WaypostMotion(Direction[] bearings, float[] heights, float[] angles) {
        this.bearings = bearings;
        this.angles = angles;
        east = new double[bearings.length];
        south = new double[bearings.length];
        for (int i = 0; i < bearings.length; i++) {
            east[i] = angles == null ? bearings[i].getStepX() : -Math.sin(Math.toRadians(angles[i]));
            south[i] = angles == null ? bearings[i].getStepZ() : Math.cos(Math.toRadians(angles[i]));
        }
        arms = new WaypostSway[bearings.length];
        for (int i = 0; i < arms.length; i++) arms[i] = heights == null ? WaypostSway.village() : WaypostSway.finger(heights[i]);
        frame = new float[arms.length * SIZE];
    }

    /** Supply the centre height of each arm, or null for the single arm with a hanging plaque. */
    static float[] frame(SignBlockEntity sign, Direction[] bearings, float[] heights, float partial) {
        return frame(sign, bearings, heights, null, partial);
    }

    static float[] frame(SignBlockEntity sign, Direction[] bearings, float[] heights, float[] angles, float partial) {
        WaypostMotion motion = MOVING.get(sign);
        if (motion == null || motion.angles != angles || motion.arms.length != bearings.length || motion.bearings[0] != bearings[0])
            MOVING.put(sign, motion = new WaypostMotion(bearings, heights, angles));
        motion.advance(sign);
        for (int i = 0; i < motion.arms.length; i++) {
            WaypostSway arm = motion.arms[i];
            int at = i * SIZE;
            motion.frame[at + YAW] = arm.yaw(partial);
            motion.frame[at + PITCH] = arm.pitch(partial);
            motion.frame[at + SWING] = arm.swing(partial);
            motion.frame[at + ROCK] = arm.rock(partial);
            motion.frame[at + TWIST] = arm.twist(partial);
        }
        return motion.frame;
    }

    private void advance(SignBlockEntity sign) {
        Level level = sign.getLevel();
        if (level == null) return;
        long now = level.getGameTime();
        if (now == time) return;
        // Catch up at most 100 ticks after a sign comes back into view.
        // Only the last tick uses current contacts.
        long passed = time == Long.MIN_VALUE || now < time ? 1 : Math.min(now - time, 100);
        time = now;
        BlockPos pos = sign.getBlockPos();
        LivingEntity viewer = Minecraft.getInstance().player;
        List<LivingEntity> near = new ArrayList<>();
        if (viewer != null && viewer.distanceToSqr(pos.getX() + 0.5, pos.getY() + 1, pos.getZ() + 0.5) < RANGE * RANGE) {
            AABB reach = new AABB(pos.getX() - 1, pos.getY(), pos.getZ() - 1, pos.getX() + 2, pos.getY() + 2, pos.getZ() + 2);
            for (LivingEntity entity : level.getEntitiesOfClass(LivingEntity.class, reach))
                if (!entity.isSpectator()) near.add(entity);
        }
        double knock = 0;
        for (int i = 0; i < arms.length; i++) {
            WaypostSway arm = arms[i];
            if (near.isEmpty() && arm.still()) continue;
            List<WaypostSway.Head> heads = new ArrayList<>(near.size());
            for (LivingEntity entity : near) heads.add(head(entity, pos, east[i], south[i]));
            for (long late = 1; late < passed; late++) arm.tick(List.of());
            knock = Math.max(knock, arm.tick(heads));
        }
        if (knock > 0.8 && now - lastKnock > QUIET) {
            lastKnock = now;
            float volume = (float)Math.min(0.9, 0.2 + knock * 0.1), pitch = 0.95f + (float)(Math.random() * 0.15);
            RoadSounds.swing(level, pos, volume, pitch);
        }
    }

    // Transform the top half-block of the entity into the arm's local frame.
    private static WaypostSway.Head head(LivingEntity entity, BlockPos pos, double ex, double ez) {
        double radius = Math.min(0.25, entity.getBbWidth() / 2), top = entity.getBbHeight() - radius;
        double x0 = entity.xo - pos.getX() - 0.5, z0 = entity.zo - pos.getZ() - 0.5;
        double x1 = entity.getX() - pos.getX() - 0.5, z1 = entity.getZ() - pos.getZ() - 0.5;
        return new WaypostSway.Head(x0 * ex + z0 * ez + 0.5, entity.yo + top - pos.getY(), z0 * ex - x0 * ez + 0.5,
                x1 * ex + z1 * ez + 0.5, entity.getY() + top - pos.getY(), z1 * ex - x1 * ez + 0.5, radius);
    }
}
