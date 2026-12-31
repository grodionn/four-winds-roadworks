package dev.fourwinds.roads;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;

public final class RoadPaceApi {
    private static final ResourceLocation ID = RoadGame.id("fourwindsroadworks", "road_pace");

    private RoadPaceApi() {}

    public static ServerLevel level(ServerPlayer player) { return player.serverLevel(); }
    public static boolean onGround(Entity entity) { return entity.onGround(); }

    public static double bonus(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        var modifier = speed == null ? null : speed.getModifier(ID);
        return modifier == null ? 0 : modifier.amount();
    }

    /** Keep the modifier transient. The next tick will check the block under the player again. */
    public static void boost(LivingEntity entity, double bonus) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed == null) return;
        speed.removeModifier(ID);
        speed.addTransientModifier(new AttributeModifier(ID, bonus, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
    }

    public static void unboost(LivingEntity entity) {
        var speed = entity.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) speed.removeModifier(ID);
    }

    public static void award(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().get(RoadGame.id("fourwindsroadworks", path));
        if (advancement != null) player.getAdvancements().award(advancement, criterion);
    }

    /**
     * Count a missing advancement or criterion as complete
     * so a datapack can disable it without causing retries.
     */
    public static boolean awarded(ServerPlayer player, String path, String criterion) {
        var advancement = level(player).getServer().getAdvancements().get(RoadGame.id("fourwindsroadworks", path));
        if (advancement == null) return true;
        var progress = player.getAdvancements().getOrStartProgress(advancement).getCriterion(criterion);
        return progress == null || progress.isDone();
    }
}
