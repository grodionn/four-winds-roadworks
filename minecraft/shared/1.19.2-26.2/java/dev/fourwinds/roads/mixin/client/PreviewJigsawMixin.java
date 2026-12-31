package dev.fourwinds.roads.mixin.client;

import dev.fourwinds.roads.PreviewSpace;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

// If another mod replaces a call, leave it alone. Subtraction requires a matching
// successful check by this same placer. A normal world never opens a PreviewSpace.
@Mixin(targets = "net.minecraft.world.level.levelgen.structure.pools.JigsawPlacement$Placer", priority = 900)
abstract class PreviewJigsawMixin {
    @Unique
    private final PreviewSpace fourwinds$space = PreviewSpace.begin();

    @Redirect(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", ordinal = 1, target = "Lnet/minecraft/world/level/levelgen/structure/pools/StructurePoolElement;getShuffledJigsawBlocks(Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Rotation;Lnet/minecraft/util/RandomSource;)Ljava/util/List;"))
    private List<?> fourwinds$trial(StructurePoolElement piece, StructureTemplateManager manager,
            BlockPos at, Rotation rotation, RandomSource random) {
        return fourwinds$space == null ? piece.getShuffledJigsawBlocks(manager, at, rotation, random)
                : fourwinds$space.trial(piece, at, rotation,
                        () -> piece.getShuffledJigsawBlocks(manager, at, rotation, random));
    }

    @Redirect(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/levelgen/structure/pools/StructurePoolElement;getBoundingBox(Lnet/minecraft/world/level/levelgen/structure/templatesystem/StructureTemplateManager;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Rotation;)Lnet/minecraft/world/level/levelgen/structure/BoundingBox;"))
    private BoundingBox fourwinds$bounds(StructurePoolElement piece, StructureTemplateManager manager, BlockPos at,
            Rotation rotation) {
        return fourwinds$space == null ? piece.getBoundingBox(manager, at, rotation)
                : fourwinds$space.bounds(piece, at, rotation, where -> piece.getBoundingBox(manager, where, rotation));
    }

    @Redirect(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", remap = false, target = "Ljava/util/stream/IntStream;max()Ljava/util/OptionalInt;"))
    private java.util.OptionalInt fourwinds$expansion(java.util.stream.IntStream sizes) {
        return fourwinds$space == null ? sizes.max() : fourwinds$space.expansion(sizes);
    }

    @Redirect(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;joinIsNotEmpty(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Z"))
    private boolean fourwinds$blocked(VoxelShape free, VoxelShape probe, BooleanOp op) {
        return fourwinds$space == null ? Shapes.joinIsNotEmpty(free, probe, op)
                : fourwinds$space.blocked(free, probe, op);
    }

    @Redirect(method = "tryPlacingChildren", require = 0, at = @At(value = "INVOKE", target = "Lnet/minecraft/world/phys/shapes/Shapes;joinUnoptimized(Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/VoxelShape;Lnet/minecraft/world/phys/shapes/BooleanOp;)Lnet/minecraft/world/phys/shapes/VoxelShape;"))
    private VoxelShape fourwinds$subtract(VoxelShape free, VoxelShape piece, BooleanOp op) {
        return fourwinds$space == null ? Shapes.joinUnoptimized(free, piece, op)
                : fourwinds$space.subtract(free, piece, op);
    }
}
