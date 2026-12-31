package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import dev.fourwinds.roads.client.SettingsEvents;
import dev.fourwinds.roads.client.WaypostModels;
import dev.fourwinds.roads.gen.RoadClearance;
import dev.fourwinds.roads.rammer.ToolLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraftforge.common.world.BiomeModifier;
import net.minecraftforge.common.world.ModifiableBiomeInfo;
import net.minecraftforge.event.level.ChunkEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;

@Mod(FourWinds.ID)
public final class FourWinds {
    public static final String ID = "fourwindsroadworks";
    public static Identifier id(String path) { return Identifier.tryBuild(ID, path); }

    public FourWinds(FMLJavaModLoadingContext context) {
        ToolLoader.register(context);
        DeferredRegister<MapCodec<? extends Feature>> features = DeferredRegister.create(Registries.FEATURE_TYPE, ID);
        features.register("roads", () -> RoadsFeature.CODEC);
        features.register(context.getModBusGroup());
        DeferredRegister<MapCodec<? extends BiomeModifier>> modifiers =
                DeferredRegister.create(ForgeRegistries.Keys.BIOME_MODIFIER_SERIALIZERS, ID);
        modifiers.register("overworld_roads", () -> RoadsModifier.CODEC);
        modifiers.register(context.getModBusGroup());
        if (FMLEnvironment.dist.isClient()) {
            WaypostModels.register();
            SettingsEvents.register(context);
        }
        ChunkEvent.Load.BUS.addListener(event -> {
            if (event.getLevel() instanceof ServerLevel) RoadClearance.discardLegacy(event.getChunk());
        });
    }

    // Forge 26.x can't resolve the all-biomes set while loading modifiers. Add the feature here and let it
    // check the dimension. TFC reads its own placed-feature tags.
    private record RoadsModifier(Holder<PlacedFeature> feature) implements BiomeModifier {
        static final MapCodec<RoadsModifier> CODEC = PlacedFeature.CODEC.fieldOf("feature")
                .xmap(RoadsModifier::new, RoadsModifier::feature);

        @Override public void modify(Holder<Biome> biome, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
            if (phase == Phase.ADD && !biome.unwrapKey().orElseThrow().identifier().getNamespace().equals("tfc"))
                builder.generationSettings().addFeature(GenerationStep.Decoration.TOP_LAYER_MODIFICATION, feature);
        }
        @Override public MapCodec<? extends BiomeModifier> codec() { return CODEC; }
    }
}
