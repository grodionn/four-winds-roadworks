package dev.fourwinds.roads;

import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

public final class RoadPaceApi {
    // Use the same modifier id on every tick so the bonus can't stack.
    private static final UUID ID = UUID.fromString("3f7c1d52-8a64-4b1e-9d0f-6a2b5c8e4f17");

    private RoadPaceApi() {}

    public static ServerLevel level(ServerPlayer player) { return player.serverLevel(); }
    public static boolean onGround(Entity entity) { return entity.onGround(); }

    public static double bonus(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        var modifier = speed == null ? null : speed.getModifier(ID);
        return modifier == null ? 0 : modifier.getAmount();
    }

    /** Keep the modifier transient. The next tick will check the block under the player again. */
    public static void boost(LivingEntity entity, double bonus) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(ID);
        speed.addTransientModifier(new AttributeModifier(ID, "Four Winds road", bonus, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    public static void unboost(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(ID);
    }

    public static void award(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().getAdvancement(RoadGame.id("fourwindsroadworks", path));
        if (advancement != null) player.getAdvancements().award(advancement, criterion);
    }

    /**
     * Count a missing advancement or criterion as complete
     * so a datapack can disable it without causing retries.
     */
    public static boolean awarded(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().getAdvancement(RoadGame.id("fourwindsroadworks", path));
        if (advancement == null) return true;
        var progress = player.getAdvancements().getOrStartProgress(advancement).getCriterion(criterion);
        return progress == null || progress.isDone();
    }
}
