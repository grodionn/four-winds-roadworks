package dev.fourwinds.roads.mixin;

import java.util.function.Supplier;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(NoiseBasedChunkGenerator.class)
public interface NoiseCornerAccess {
    @Accessor("minLimitPerlinNoise") PerlinNoise fourwinds$low();
    @Accessor("maxLimitPerlinNoise") PerlinNoise fourwinds$high();
    @Accessor("mainPerlinNoise") PerlinNoise fourwinds$main();
    @Accessor("chunkWidth") int fourwinds$width();
    @Accessor("chunkCountY") int fourwinds$cells();
    @Accessor("settings") Supplier<NoiseGeneratorSettings> fourwinds$settings();
    @Invoker("sampleAndClampNoise")
    double fourwinds$corner(int x, int y, int z, double xz, double height, double mainXz, double mainHeight);
}
