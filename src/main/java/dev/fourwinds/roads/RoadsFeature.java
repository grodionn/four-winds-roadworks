package dev.fourwinds.roads;

import net.minecraft.world.level.levelgen.feature.Feature;
import net.minecraft.world.level.levelgen.feature.FeaturePlaceContext;
import net.minecraft.world.level.levelgen.feature.configurations.NoneFeatureConfiguration;

/** The roads as a world generation feature, the way 1.18.2 to 1.21.1 register one. */
final class RoadsFeature extends Feature<NoneFeatureConfiguration> {
    RoadsFeature() { super(NoneFeatureConfiguration.CODEC); }

    @Override public boolean place(FeaturePlaceContext<NoneFeatureConfiguration> context) { return RoadFeature.place(context.level()); }
}
