package dev.fourwinds.roads.mixin;

import com.mojang.datafixers.util.Either;
import dev.fourwinds.roads.gen.RoadClearance;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Function;
import net.minecraft.server.level.ChunkHolder;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ChunkStatus.class)
abstract class ChunkStatusTasksMixin {
    @Inject(method = "generate", at = @At("HEAD"))
    private void fourwinds$finishRoad(Executor executor, ServerLevel level, ChunkGenerator generator, StructureTemplateManager templates,
            ThreadedLevelLightEngine light, Function<?, ?> full, List<ChunkAccess> region, boolean force,
            CallbackInfoReturnable<CompletableFuture<Either<ChunkAccess, ChunkHolder.ChunkLoadingFailure>>> ci) {
        // Neighbouring features have finished by LIGHT. Clear only the centre chunk of this generation region.
        if ((Object)this == ChunkStatus.LIGHT) RoadClearance.beforeLighting(level, region.get(region.size() / 2));
    }
}
