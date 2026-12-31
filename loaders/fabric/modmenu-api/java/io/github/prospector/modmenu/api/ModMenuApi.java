package io.github.prospector.modmenu.api;

/** Compile only. Mod Menu supplies this interface at runtime. */
public interface ModMenuApi {
    default ConfigScreenFactory<?> getModConfigScreenFactory() { return parent -> null; }
}
