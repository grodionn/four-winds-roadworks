package dev.fourwinds.roads.mixin;

import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BlendedNoise.class)
public interface BlendedNoiseAccess {
    @Accessor("minLimitNoise") PerlinNoise fourwinds$low();
    @Accessor("maxLimitNoise") PerlinNoise fourwinds$high();
    @Accessor("mainNoise") PerlinNoise fourwinds$main();
    @Accessor("xzScale") double fourwinds$xz();
    @Accessor("yScale") double fourwinds$y();
    @Accessor("xzMainScale") double fourwinds$mainXz();
    @Accessor("yMainScale") double fourwinds$mainY();
    @Accessor("cellWidth") int fourwinds$width();
    @Accessor("cellHeight") int fourwinds$height();
}
