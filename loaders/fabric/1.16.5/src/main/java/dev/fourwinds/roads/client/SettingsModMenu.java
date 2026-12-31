package dev.fourwinds.roads.client;

import io.github.prospector.modmenu.api.ConfigScreenFactory;
import io.github.prospector.modmenu.api.ModMenuApi;

/** Fabric loads this entry point only when Mod Menu is installed. */
public final class SettingsModMenu implements ModMenuApi {
    @Override public ConfigScreenFactory<?> getModConfigScreenFactory() { return SettingsCore::open; }
}
