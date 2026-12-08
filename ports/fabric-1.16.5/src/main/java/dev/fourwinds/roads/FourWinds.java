package dev.fourwinds.roads;

import net.fabricmc.api.ModInitializer;
import net.minecraft.resources.ResourceLocation;

public final class FourWinds implements ModInitializer {
    public static final String ID = "fourwindsroadworks";
    public static ResourceLocation id(String path) { return new ResourceLocation(ID, path); }

    @Override public void onInitialize() { ToolLoader.register(); }
}
