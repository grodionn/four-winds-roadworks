package dev.fourwinds.roads;

import dev.fourwinds.roads.gen.RoadGeneration;
import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

final class RoadsFeature extends Feature<NoneFeatureConfiguration> {
    RoadsFeature() { super(NoneFeatureConfiguration.CODEC); }

    @Override public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) { return RoadGeneration.place(context.level()); }
}
