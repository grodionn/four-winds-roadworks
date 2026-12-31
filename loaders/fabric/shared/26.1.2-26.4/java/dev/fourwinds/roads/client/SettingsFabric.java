package dev.fourwinds.roads.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;

public final class SettingsFabric implements ClientModInitializer {
    @Override public void onInitializeClient() {
        KeyMappingHelper.registerKeyMapping(SettingsKeys.create(KeyMapping.Category.register(SettingsKeys.CATEGORY)));
        ClientTickEvents.END_CLIENT_TICK.register(client -> SettingsKeys.tick());
    }
}
