package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.rammer.RoadRemoval;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// Since 1.21.5 the block removal callback can be skipped when neighbour updates are suppressed. Track
// replacements in the chunk so stale ground data doesn't survive.
@Mixin(LevelChunk.class)
abstract class RoadGroundMixin {
    @Inject(method = "setBlockState", at = @At("RETURN"))
    private void fourwinds$replaced(BlockPos pos, BlockState state, int flags, CallbackInfoReturnable<BlockState> callback) {
        BlockState old = callback.getReturnValue();
        if (old != null) RoadRemoval.replaced(((LevelChunk)(Object)this).getLevel(), pos, old, state);
    }
}
