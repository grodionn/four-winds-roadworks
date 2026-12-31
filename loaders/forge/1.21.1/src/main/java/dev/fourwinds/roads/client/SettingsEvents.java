package dev.fourwinds.roads.client;

import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.fml.config.ModConfig;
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
        @SubscribeEvent public static void tick(TickEvent.ClientTickEvent.Post event) { SettingsKeys.tick(); }

        @SubscribeEvent
        public static void previewConfigs(ServerAboutToStartEvent event) {
            // Forge saves the configs again on shutdown. Stop watching the copy now, or a delayed
            // reload can recreate serverconfig after the editor has deleted the temporary world.
            var server = event.getServer();
            if (!WorldPreview.loadingCopy(server)) return;
            var folder = server.getWorldPath(LevelResource.ROOT).resolve("serverconfig").toAbsolutePath().normalize();
            for (var config : ConfigTracker.INSTANCE.configSets().get(ModConfig.Type.SERVER)) {
                if (folder.resolve(config.getFileName()).normalize().startsWith(folder))
                    config.getHandler().unload(folder, config);
            }
        }
    }
}
