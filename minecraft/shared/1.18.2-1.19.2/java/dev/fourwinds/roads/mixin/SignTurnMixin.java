package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.travel.PlayerSignposts;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.SignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SignBlock.class)
public abstract class SignTurnMixin {
    @Inject(method = "use", at = @At("HEAD"), cancellable = true)
    private void fourwinds$turn(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand, BlockHitResult hit,
            CallbackInfoReturnable<InteractionResult> cir) {
        if (PlayerSignposts.turn(level, pos, player, player.getItemInHand(hand))) cir.setReturnValue(InteractionResult.SUCCESS);
    }
}
