package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewPortal;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalPiece;
import net.minecraft.world.level.levelgen.structure.structures.RuinedPortalStructure;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;

// Vanilla has already picked its starting height and built its four corner positions.
// If a mod changes that part, leave the original full-column search in place.
@Mixin(value = RuinedPortalStructure.class, priority = 900)
abstract class PreviewPortalMixin {
    @Inject(method = "findSuitableY", require = 0, cancellable = true, locals = LocalCapture.CAPTURE_FAILSOFT, at = @At(value = "INVOKE", target = "Ljava/util/List;stream()Ljava/util/stream/Stream;", remap = false))
    private static void fourwinds$corners(RandomSource random, ChunkGenerator generator,
            RuinedPortalPiece.VerticalPlacement mode,
            boolean air, int ground, int height, BoundingBox box, LevelHeightAccessor level, RandomState state,
            CallbackInfoReturnable<Integer> callback, int start, int floor, List<BlockPos> corners) {
        Integer y = PreviewPortal.find(generator, mode, level, state, start, floor, corners);
        if (y != null) callback.setReturnValue(y);
    }
}
