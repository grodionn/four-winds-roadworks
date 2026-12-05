package dev.fourwinds.roads;

import java.util.UUID;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

/** The game calls the road speed bonus and the road advancements need; see {@link RoadPace}. Modifiers are named by UUID before 1.21. */
final class RoadPaceApi {
    // Fixed, so the modifier is always recognised and never stacks.
    private static final UUID ID = UUID.fromString("3f7c1d52-8a64-4b1e-9d0f-6a2b5c8e4f17");

    private RoadPaceApi() {}

    static ServerLevel level(ServerPlayer player) { return player.serverLevel(); }
    static boolean onGround(Entity entity) { return entity.onGround(); }

    /** The bonus this mod's modifier gives the entity now, or 0. */
    static double bonus(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        var modifier = speed == null ? null : speed.getModifier(ID);
        return modifier == null ? 0 : modifier.getAmount();
    }

    /** Sets the modifier: transient, so it is never saved with the entity. */
    static void boost(LivingEntity entity, double bonus) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(ID);
        speed.addTransientModifier(new AttributeModifier(ID, "Four Winds road", bonus, AttributeModifier.Operation.MULTIPLY_TOTAL));
    }

    static void unboost(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(ID);
    }

    /** Awards one criterion of one of this mod's advancements. Nothing happens when a datapack took it away. */
    static void award(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().getAdvancement(RoadGame.id("fourwindsroadworks", path));
        if (advancement != null) player.getAdvancements().award(advancement, criterion);
    }

    /** True when the player has met the criterion, or when there is no such advancement or criterion to meet. */
    static boolean awarded(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().getAdvancement(RoadGame.id("fourwindsroadworks", path));
        if (advancement == null) return true;
        var progress = player.getAdvancements().getOrStartProgress(advancement).getCriterion(criterion);
        return progress == null || progress.isDone();
    }
}
