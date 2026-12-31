package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.network.HeightMemo;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Cache repeated height queries during village prediction. A missed injection only costs another lookup.
@Mixin(NoiseBasedChunkGenerator.class)
abstract class BaseHeightMemoMixin {
    @Inject(method = "getBaseHeight", at = @At("HEAD"), cancellable = true, require = 0)
    private void fourwinds$known(int x, int z, Heightmap.Types type, LevelHeightAccessor height, RandomState random,
            CallbackInfoReturnable<Integer> callback) {
        Integer known = HeightMemo.known(x, z, type);
        if (known != null) callback.setReturnValue(known);
    }

    @Inject(method = "getBaseHeight", at = @At("RETURN"), require = 0)
    private void fourwinds$remember(int x, int z, Heightmap.Types type, LevelHeightAccessor height, RandomState random,
            CallbackInfoReturnable<Integer> callback) {
        HeightMemo.remember(x, z, type, callback.getReturnValue());
    }
}
