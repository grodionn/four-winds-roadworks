package dev.fourwinds.roads;

import com.google.common.base.Suppliers;
import dev.fourwinds.roads.gen.RoadClearance;
import dev.fourwinds.roads.rammer.ToolLoader;
import java.util.List;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.ConfiguredFeature;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.BiomeLoadingEvent;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;

@Mod(FourWinds.ID)
public final class FourWinds {
    public static final String ID = "fourwindsroadworks";
    public static ResourceLocation id(String path) { return RoadGame.id(ID, path); }

    public FourWinds() {
        var context = FMLJavaModLoadingContext.get();
        var features = DeferredRegister.create(ForgeRegistries.FEATURES, ID);
        var roads = features.register("roads", RoadsFeature::new);
        var placed = Suppliers.memoize(() -> {
            var configured = new ConfiguredFeature<>(
                    roads.get(), NoneFeatureConfiguration.INSTANCE);
            return Holder.direct(new PlacedFeature(
                    Holder.direct(configured), List.of()));
        });
        features.register(context.getModEventBus());
        ToolLoader.register(context.getModEventBus());
        // Include modded biomes regardless of category.
        // The feature itself restricts generation to the Overworld.
        MinecraftForge.EVENT_BUS.addListener((BiomeLoadingEvent event) ->
                event.getGeneration().getFeatures(GenerationStep.Decoration.TOP_LAYER_MODIFICATION)
                        .add(placed.get()));
        MinecraftForge.EVENT_BUS.addListener((ChunkDataEvent.Load event) ->
                ChunkField.load(event.getChunk(), event.getData()));
        MinecraftForge.EVENT_BUS.addListener((ChunkDataEvent.Save event) ->
                ChunkField.save(event.getChunk(), event.getData()));
        MinecraftForge.EVENT_BUS.addListener((ChunkEvent.Load event) -> {
            if (event.getWorld() instanceof ServerLevel) RoadClearance.discardLegacy(event.getChunk());
        });
    }
}
