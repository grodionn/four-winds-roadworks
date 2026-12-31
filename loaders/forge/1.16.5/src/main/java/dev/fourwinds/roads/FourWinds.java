package dev.fourwinds.roads;

import dev.fourwinds.roads.gen.RoadClearance;
import dev.fourwinds.roads.rammer.ToolLoader;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;

@Mod(FourWinds.ID)
public final class FourWinds {
    public static final String ID = "fourwindsroadworks";
    public static ResourceLocation id(String path) { return new ResourceLocation(ID, path); }

    // The 1.16.5 generator runs from chunk hooks, so there is no road feature to register.
    public FourWinds() {
        ToolLoader.register(FMLJavaModLoadingContext.get().getModEventBus());
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (event.getWorld() instanceof ServerLevel) RoadClearance.discardLegacy(event.getChunk());
        });
    }
}
