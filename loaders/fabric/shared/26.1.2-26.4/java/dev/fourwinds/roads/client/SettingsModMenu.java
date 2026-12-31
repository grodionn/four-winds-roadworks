package dev.fourwinds.roads.client;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Fabric loads this entry point only when Mod Menu is installed. */
public final class SettingsModMenu implements ModMenuApi {
    @Override public ConfigScreenFactory<?> getModConfigScreenFactory() { return SettingsCore::open; }
}
