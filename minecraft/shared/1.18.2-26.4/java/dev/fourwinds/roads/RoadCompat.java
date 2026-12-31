package dev.fourwinds.roads;

import dev.fourwinds.roads.network.VillageAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.LayeredCauldronBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;

/**
 * The shared generator calls these methods on all versions. Keep the matching 1.16.5 implementation in sync
 * when adding a block or changing a signature.
 */
public final class RoadCompat {
    private RoadCompat() {}

    public static final Block DIRT_PATH = Blocks.DIRT_PATH, ROOTED_DIRT = Blocks.ROOTED_DIRT, MOSS_BLOCK = Blocks.MOSS_BLOCK,
            MOSS_CARPET = Blocks.MOSS_CARPET, TUFF = Blocks.TUFF, COBBLED_DEEPSLATE = Blocks.COBBLED_DEEPSLATE,
            COBBLED_DEEPSLATE_SLAB = Blocks.COBBLED_DEEPSLATE_SLAB,
            COBBLED_DEEPSLATE_STAIRS = Blocks.COBBLED_DEEPSLATE_STAIRS,
            POLISHED_DEEPSLATE = Blocks.POLISHED_DEEPSLATE;

    public static BlockState fullCauldron() {
        return Blocks.WATER_CAULDRON.defaultBlockState().setValue(LayeredCauldronBlock.LEVEL, 3);
    }

    public static BlockState hangingLantern() {
        return Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.LanternBlock.HANGING, true);
    }

    public static BlockState candles(int count) {
        return Blocks.CANDLE.defaultBlockState().setValue(BlockStateProperties.CANDLES, count)
                .setValue(BlockStateProperties.LIT, true);
    }

    public static boolean hasBlockEntity(BlockState state) { return state.hasBlockEntity(); }

    public static BlockState withPropertiesOf(Block block, BlockState template) { return block.withPropertiesOf(template); }

    public static BlockEntity newBlockEntity(BlockState state, BlockPos pos) {
        return ((EntityBlock) state.getBlock()).newBlockEntity(pos, state);
    }

    public static BlockPos.MutableBlockPos atY(BlockPos.MutableBlockPos pos, int y) { return pos.setY(y); }

    public static BlockPos atY(BlockPos pos, int y) { return pos.atY(y); }

    public static ChunkPos center(WorldGenRegion region) { return region.getCenter(); }

    public static int midX(ChunkPos pos) { return pos.getMiddleBlockX(); }

    public static int midZ(ChunkPos pos) { return pos.getMiddleBlockZ(); }

    public static int blockX(ChunkPos pos, int offset) { return pos.getBlockX(offset); }

    public static int blockZ(ChunkPos pos, int offset) { return pos.getBlockZ(offset); }

    public static int minX(BoundingBox box) { return box.minX(); }

    public static int minY(BoundingBox box) { return box.minY(); }

    public static int minZ(BoundingBox box) { return box.minZ(); }

    public static int maxX(BoundingBox box) { return box.maxX(); }

    public static int maxY(BoundingBox box) { return box.maxY(); }

    public static int maxZ(BoundingBox box) { return box.maxZ(); }

    public static BoundingBox box(StructurePiece piece) { return piece.getBoundingBox(); }

    public static BoundingBox bounds(StructureStart start) {
        return BoundingBox.encapsulatingBoxes(start.getPieces().stream().map(p -> p.getBoundingBox()).toList())
                .orElseThrow();
    }

    /** Village streets use terrain-matching pool elements. */
    public static boolean street(StructurePiece piece) {
        return piece instanceof PoolElementStructurePiece pool
                && pool.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING;
    }

    /** Spacing in chunks, or zero for a placement without a random spread grid. */
    public static int spacing(Object placement) {
        return placement instanceof RandomSpreadStructurePlacement spread ? spread.spacing() : 0;
    }

    public static ChunkPos potential(Object placement, long seed, int x, int z) {
        return VillageAccess.potential((RandomSpreadStructurePlacement) placement, seed, x, z);
    }

    public static boolean is(ItemStack stack, TagKey<Item> tag) { return stack.is(tag); }

    public static boolean removed(ServerPlayer player) { return player.isRemoved(); }

    public static float yaw(ServerPlayer player) { return player.getYRot(); }

    public static boolean flying(Player player) { return player.getAbilities().flying; }

    public static float walkingSpeed(Player player) { return player.getAbilities().getWalkingSpeed(); }

    public static boolean scoping(Player player) { return player.isScoping(); }

    public static boolean give(ServerPlayer player, ItemStack stack) { return player.getInventory().add(stack); }
}
