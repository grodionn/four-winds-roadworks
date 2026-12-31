package dev.fourwinds.roads;

import dev.fourwinds.roads.gen.RoadClearance;
import dev.fourwinds.roads.rammer.ToolLoader;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.resources.ResourceLocation;

public final class FourWinds implements ModInitializer {
    public static final String ID = "fourwindsroadworks";
    public static ResourceLocation id(String path) { return new ResourceLocation(ID, path); }

    // The 1.16.5 generator runs from chunk hooks, so there is no road feature to register.
    @Override public void onInitialize() {
        ToolLoader.register();
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> RoadClearance.discardLegacy(chunk));
    }
}
