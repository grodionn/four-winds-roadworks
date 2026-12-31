package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

public final class SettingsEvents {
    private SettingsEvents() {}

    @Mod.EventBusSubscriber(modid = FourWinds.ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
    public static final class Setup {
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent event) { event.register(SettingsKeys.OPEN); }

        @SubscribeEvent public static void setup(FMLClientSetupEvent event) {
            ModLoadingContext.get().registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                    () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> SettingsCore.open(parent)));
        }
    }

    @Mod.EventBusSubscriber(modid = FourWinds.ID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
    public static final class Ticks {
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent event) { if (event.phase == TickEvent.Phase.END) SettingsKeys.tick(); }
    }
}
