package dev.fourwinds.roads.client;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;

public final class SettingsFabric implements ClientModInitializer {
    @Override public void onInitializeClient() {
        KeyBindingHelper.registerKeyBinding(SettingsKeys.OPEN);
        ClientTickEvents.END_CLIENT_TICK.register(client -> SettingsKeys.tick());
    }
}
