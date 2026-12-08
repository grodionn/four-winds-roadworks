package dev.fourwinds.roads.mixin;

import dev.fourwinds.roads.FabricTools;
import java.util.Map;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.item.ItemStack;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The rammers' road blocks join Minecraft's own when it registers its blocks, before the block states are numbered;
 * a block's drops can be kept from the world ({@link FabricTools#capture}); and a block's silk touch is readable.
 */
@Mixin(Block.class)
abstract class RammerBlockMixin implements FabricTools.Silk {
    @Shadow private static void register(int id, String name, Block block) { throw new AssertionError(); }
    @Shadow protected abstract boolean requiresSilkTouch();
    @Shadow protected abstract ItemStack createStackFromBlock(BlockState state);

    @Inject(method = "setup", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/registry/BiDefaultedRegistry;validate()V"))
    private static void fourwinds$registerRoads(CallbackInfo ci) {
        int id = FabricTools.FIRST_BLOCK;
        for (Map.Entry<String,Block> e : FabricTools.blocks().entrySet()) register(id++, FabricTools.ID + ":" + e.getKey(), e.getValue());
    }

    @Inject(method = "onBlockBreak", at = @At("HEAD"), cancellable = true)
    private static void fourwinds$capture(World world, BlockPos pos, ItemStack stack, CallbackInfo ci) {
        if (FabricTools.captured(world, stack)) ci.cancel();
    }

    @Override public boolean fourwinds$silky() { return requiresSilkTouch(); }
    @Override public ItemStack fourwinds$silkDrop(BlockState state) { return createStackFromBlock(state); }
}
