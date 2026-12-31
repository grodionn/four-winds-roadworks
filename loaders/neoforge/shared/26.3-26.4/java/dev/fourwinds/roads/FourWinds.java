package dev.fourwinds.roads;

import com.mojang.serialization.MapCodec;
import dev.fourwinds.roads.rammer.ToolLoader;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.common.world.ModifiableBiomeInfo;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

@Mod(FourWinds.ID)
public final class FourWinds {
    public static final String ID = "fourwindsroadworks";
    public static Identifier id(String path) { return Identifier.tryBuild(ID, path); }

    public FourWinds(IEventBus bus) {
        ChunkField.register(bus);
        ToolLoader.register(bus);
        DeferredRegister<MapCodec<? extends Feature>> features = DeferredRegister.create(Registries.FEATURE_TYPE, ID);
        features.register("roads", () -> RoadsFeature.CODEC);
        features.register(bus);
        DeferredRegister<MapCodec<? extends BiomeModifier>> modifiers =
                DeferredRegister.create(NeoForgeRegistries.Keys.BIOME_MODIFIER_SERIALIZERS, ID);
        modifiers.register("overworld_roads", () -> RoadsModifier.CODEC);
        modifiers.register(bus);
    }

    private record RoadsModifier(Holder<PlacedFeature> feature) implements BiomeModifier {
        static final MapCodec<RoadsModifier> CODEC = PlacedFeature.CODEC.fieldOf("feature")
                .xmap(RoadsModifier::new, RoadsModifier::feature);

        @Override public void modify(RegistryAccess registries, Holder<Biome> biome, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
            // Some generators omit their biomes from the Overworld tag. Register for every biome and check the
            // dimension inside the feature. TFC reads its own placed-feature tags.
            if (phase == Phase.ADD && !biome.unwrapKey().orElseThrow().identifier().getNamespace().equals("tfc")) {
                builder.getGenerationSettings().addFeature(GenerationStep.Decoration.TOP_LAYER_MODIFICATION, feature);
            }
        }
        @Override public MapCodec<? extends BiomeModifier> codec() { return CODEC; }
    }
}
