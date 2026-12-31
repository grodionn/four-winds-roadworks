package io.github.prospector.modmenu.api;

import net.minecraft.client.gui.screens.Screen;

/** Compile only. Mod Menu supplies this interface at runtime. */
@FunctionalInterface
public interface ConfigScreenFactory<S extends Screen> {
    S create(Screen parent);
}
