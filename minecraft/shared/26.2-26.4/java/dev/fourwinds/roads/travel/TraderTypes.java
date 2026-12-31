package dev.fourwinds.roads.travel;

import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EntityTypes;

public final class TraderTypes {
    public static final EntityType<net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader> WANDERING_TRADER = EntityTypes.WANDERING_TRADER;
    public static final EntityType<net.minecraft.world.entity.animal.equine.TraderLlama> TRADER_LLAMA = EntityTypes.TRADER_LLAMA;

    private TraderTypes() {}
}
