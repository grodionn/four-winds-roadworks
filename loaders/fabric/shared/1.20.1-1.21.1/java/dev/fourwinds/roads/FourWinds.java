package dev.fourwinds.roads;

import dev.fourwinds.roads.gen.RoadClearance;
import dev.fourwinds.roads.rammer.ToolLoader;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.levelgen.GenerationStep;

public final class FourWinds implements ModInitializer {
    public static final String ID = "fourwindsroadworks";
    public static ResourceLocation id(String path) { return ResourceLocation.tryBuild(ID, path); }

    @Override public void onInitialize() {
        RoadData.ALL.forEach(ChunkField::register);
        ToolLoader.register();
        Registry.register(RoadApi.FEATURES, id("roads"), new RoadsFeature());
        BiomeModifications.addFeature(BiomeSelectors.foundInOverworld()
                .and(ctx -> !ctx.getBiomeKey().location().getNamespace().equals("tfc")),
                GenerationStep.Decoration.TOP_LAYER_MODIFICATION, ResourceKey.create(RoadApi.PLACED_FEATURE, id("roads")));
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> RoadClearance.discardLegacy(chunk));
    }
}
