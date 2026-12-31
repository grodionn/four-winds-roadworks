package dev.fourwinds.roads;

import dev.fourwinds.roads.network.VillageAccess;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.WorldGenRegion;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CauldronBlock;
import net.minecraft.world.level.block.EntityBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Property;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.feature.structures.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

public final class RoadCompat {
    private RoadCompat() {}

    // Substitutes for newer blocks. Use air where the decoration can be omitted.
    public static final Block DIRT_PATH = Blocks.GRASS_PATH, ROOTED_DIRT = Blocks.COARSE_DIRT,
            MOSS_BLOCK = Blocks.MOSSY_COBBLESTONE,
            MOSS_CARPET = Blocks.AIR, TUFF = Blocks.ANDESITE, COBBLED_DEEPSLATE = Blocks.COBBLESTONE,
            COBBLED_DEEPSLATE_SLAB = Blocks.COBBLESTONE_SLAB, COBBLED_DEEPSLATE_STAIRS = Blocks.COBBLESTONE_STAIRS,
            POLISHED_DEEPSLATE = Blocks.POLISHED_ANDESITE;

    public static BlockState fullCauldron() { return Blocks.CAULDRON.defaultBlockState().setValue(CauldronBlock.LEVEL, 3); }

    public static BlockState hangingLantern() {
        return Blocks.LANTERN.defaultBlockState().setValue(net.minecraft.world.level.block.Lantern.HANGING, true);
    }

    /** Use one torch regardless of cluster size. Candles arrived after 1.16.5. */
    public static BlockState candles(int count) {
        return Blocks.TORCH.defaultBlockState();
    }

    public static boolean hasBlockEntity(BlockState state) { return state.getBlock().isEntityBlock(); }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public static BlockState withPropertiesOf(Block block, BlockState template) {
        BlockState state = block.defaultBlockState();
        for (Property property : template.getProperties())
            if (state.hasProperty(property)) state = state.setValue(property, template.getValue(property));
        return state;
    }

    // The 1.16.5 factory takes no position. Assign it before the first save.
    public static BlockEntity newBlockEntity(BlockState state, BlockPos pos) {
        BlockEntity entity = ((EntityBlock) state.getBlock()).newBlockEntity(null);
        entity.setPosition(pos);
        return entity;
    }

    public static BlockPos.MutableBlockPos atY(BlockPos.MutableBlockPos pos, int y) {
        pos.setY(y);
        return pos;
    }

    public static BlockPos atY(BlockPos pos, int y) { return new BlockPos(pos.getX(), y, pos.getZ()); }

    public static ChunkPos center(WorldGenRegion region) { return new ChunkPos(region.getCenterX(), region.getCenterZ()); }

    public static int midX(ChunkPos pos) { return pos.getMinBlockX() + 8; }

    public static int midZ(ChunkPos pos) { return pos.getMinBlockZ() + 8; }

    public static int blockX(ChunkPos pos, int offset) { return pos.getMinBlockX() + offset; }

    public static int blockZ(ChunkPos pos, int offset) { return pos.getMinBlockZ() + offset; }

    public static int minX(BoundingBox box) { return box.x0; }

    public static int minY(BoundingBox box) { return box.y0; }

    public static int minZ(BoundingBox box) { return box.z0; }

    public static int maxX(BoundingBox box) { return box.x1; }

    public static int maxY(BoundingBox box) { return box.y1; }

    public static int maxZ(BoundingBox box) { return box.z1; }

    // The shared code sees a raw StructureStart here, so its piece type is erased.
    public static BoundingBox box(Object piece) { return ((StructurePiece) piece).getBoundingBox(); }

    public static BoundingBox bounds(StructureStart<?> start) {
        BoundingBox all = BoundingBox.getUnknownBox();
        for (StructurePiece piece : start.getPieces())
            all.expand(piece.getBoundingBox());
        return all;
    }

    /** Village streets use terrain-matching pool elements. */
    public static boolean street(Object piece) {
        return piece instanceof PoolElementStructurePiece pool
                && pool.getElement().getProjection() == StructureTemplatePool.Projection.TERRAIN_MATCHING;
    }

    /** Spacing in chunks. */
    public static int spacing(Object placement) {
        return ((VillageAccess.Spread) placement).config().spacing();
    }

    public static ChunkPos potential(Object placement, long seed, int x, int z) {
        var spread = (VillageAccess.Spread) placement;
        return spread.feature().getPotentialFeatureChunk(spread.config(), seed, new WorldgenRandom(), x, z);
    }

    public static boolean is(ItemStack stack, TagKey<Item> tag) { return tag.contains(stack.getItem()); }

    public static boolean removed(ServerPlayer player) { return player.removed; }

    public static float yaw(ServerPlayer player) { return player.yRot; }

    public static boolean flying(Player player) { return player.abilities.flying; }

    public static float walkingSpeed(Player player) { return player.abilities.getWalkingSpeed(); }

    public static boolean scoping(Player player) { return false; }

    public static boolean give(ServerPlayer player, ItemStack stack) { return player.inventory.add(stack); }
}
