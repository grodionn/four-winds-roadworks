package dev.fourwinds.roads.client;

import dev.fourwinds.roads.preview.WorldPreview;
import net.minecraft.client.KeyMapping;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.client.ConfigScreenHandler;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.fml.config.ConfigTracker;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

public final class SettingsEvents {
    private SettingsEvents() {}

    public static void register(FMLJavaModLoadingContext context) {
        context.registerExtensionPoint(ConfigScreenHandler.ConfigScreenFactory.class,
                () -> new ConfigScreenHandler.ConfigScreenFactory((mc, parent) -> SettingsCore.open(parent)));
        var key = SettingsKeys.create(KeyMapping.Category.register(SettingsKeys.CATEGORY));
        RegisterKeyMappingsEvent.BUS.addListener(event -> event.register(key));
        TickEvent.ClientTickEvent.Post.BUS.addListener(event -> SettingsKeys.tick());
        ServerAboutToStartEvent.BUS.addListener(SettingsEvents::previewConfigs);
    }

    private static void previewConfigs(ServerAboutToStartEvent event) {
        // Forge saves the configs again on shutdown. Stop watching the copy now, or a delayed
        // reload can recreate serverconfig after the editor has deleted the temporary world.
        var server = event.getServer();
        if (!WorldPreview.loadingCopy(server)) return;
        var folder = server.getWorldPath(LevelResource.ROOT).resolve("serverconfig").toAbsolutePath().normalize();
        for (var config : ConfigTracker.configSets().get(ModConfig.Type.SERVER)) {
            if (folder.resolve(config.getFileName()).normalize().startsWith(folder))
                config.getHandler().unload(folder, config);
        }
    }
}
