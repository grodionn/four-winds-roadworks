package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.network.chat.TranslatableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.SerializationTags;
import net.minecraft.tags.Tag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.BushBlock;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/**
 * The rammers' calls into Minecraft 1.16.5, the same for Forge and Fabric; what differs between the two is
 * {@link ToolLoader}. The rammer code itself is {@link RoadLaying} and {@link Paving}, shared with 1.12.2.
 *
 * <p>The block and item lists are tags, as on the newer versions: {@code fourwindsroadworks:rammer/soft},
 * {@code rammer/rock} and {@code rammer/never} for blocks, {@code paving/<grade>}, {@code paving_pack} and
 * {@code rammer_repair/<grade>} for items, in the 1.16.5 folders ({@code tags/blocks}, {@code tags/items}).
 */
final class ToolApi extends RammerPlatform<ServerLevel, ServerPlayer, BlockState, Block, ItemStack, Item> {
    static final ToolApi MC = new ToolApi();
    static final RoadLaying<ServerLevel, ServerPlayer, BlockState, Block, ItemStack, Item> LAYING = new RoadLaying<>(MC);
    /** What a pack holds, in the stack's tag: a list of {@code {id: "<item>", count: <n>}}, the kind put in last at the end. */
    static final String PACK_CONTENTS = FourWinds.ID + ":paving_pack";
    private static final Direction[] BESIDE = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    private ToolApi() {}

    static Tag<Block> blockTag(String path) { return SerializationTags.getInstance().getBlocks().getTagOrEmpty(FourWinds.id(path)); }
    static Tag<Item> itemTag(String path) { return SerializationTags.getInstance().getItems().getTagOrEmpty(FourWinds.id(path)); }

    // ---- the server and its players ----------------------------------------------------------------------

    @Override List<ServerPlayer> players(Object server) { return ((MinecraftServer)server).getPlayerList().getPlayers(); }
    @Override double tickMillis(Object server) { return ((MinecraftServer)server).getAverageTickTime(); }
    @Override UUID uuid(ServerPlayer player) { return player.getUUID(); }
    @Override ServerLevel level(ServerPlayer player) { return player.getLevel(); }
    @Override boolean removed(ServerPlayer player) { return player.removed; }

    @Override ItemStack workingRammer(ServerPlayer player) {
        if (RammerItem.working(player.getMainHandItem())) return player.getMainHandItem();
        if (RammerItem.working(player.getOffhandItem())) return player.getOffhandItem();
        return null;
    }

    @Override RoadGrade rammerGrade(ItemStack rammer) { return ((RammerItem)rammer.getItem()).grade; }

    private static Entity mover(ServerPlayer player) {
        Entity vehicle = player.getVehicle();
        return vehicle == null ? player : vehicle;
    }

    @Override boolean onFoot(ServerPlayer player) {
        Entity vehicle = player.getVehicle();
        Entity mover = mover(player);
        return !(vehicle != null && !(vehicle instanceof LivingEntity) || player.isSpectator() || !player.mayBuild()
                || player.isFallFlying() || inFlight(player, mover) || mover.isInWater() || mover.isInLava());
    }

    // Flying above the ground. A player can be left flying at ground level, as after leaving spectator mode for
    // creative, and walks there as on foot; that lays road.
    private static boolean inFlight(ServerPlayer player, Entity mover) {
        return player.abilities.flying && !mover.isOnGround()
                && mover.level.noCollision(mover, mover.getBoundingBox().move(0, -1.0 / 16, 0));
    }

    @Override double x(ServerPlayer player) { return mover(player).getX(); }
    @Override double y(ServerPlayer player) { return mover(player).getY(); }
    @Override double z(ServerPlayer player) { return mover(player).getZ(); }
    @Override float yaw(ServerPlayer player) { return player.yRot; }

    @Override boolean mayInteract(ServerLevel level, ServerPlayer player, int x, int y, int z) {
        return level.mayInteract(player, new BlockPos(x, y, z));
    }

    @Override void tell(ServerPlayer player, String key) { player.displayClientMessage(new TranslatableComponent(key), true); }
    @Override boolean infinite(ServerPlayer player) { return player.abilities.instabuild; }
    @Override String name(ServerPlayer player) { return player.getGameProfile().getName(); }
    @Override void exhaust(ServerPlayer player, float amount) { player.causeFoodExhaustion(amount); }

    @Override void give(ServerPlayer player, ItemStack stack) {
        if (!player.inventory.add(stack)) player.drop(stack, false);
    }

    @Override List<ItemStack> mainItems(ServerPlayer player) { return player.inventory.items; }
    @Override List<ItemStack> offhand(ServerPlayer player) { return player.inventory.offhand; }

    // ---- the world ----------------------------------------------------------------------------------------

    @Override boolean loaded(ServerLevel level, int x, int z) { return level.hasChunkAt(new BlockPos(x, 0, z)); }
    @Override BlockState state(ServerLevel level, int x, int y, int z) { return level.getBlockState(new BlockPos(x, y, z)); }
    @Override boolean air(BlockState state) { return state.isAir(); }
    @Override boolean fluid(BlockState state) { return !state.getFluidState().isEmpty(); }

    @Override boolean clearable(BlockState state) {
        return state.getFluidState().isEmpty() && (state.getMaterial().isReplaceable() || state.getBlock() instanceof BushBlock);
    }

    @Override boolean logs(BlockState state) { return state.is(BlockTags.LOGS); }
    @Override boolean leaves(BlockState state) { return state.is(BlockTags.LEAVES); }

    @Override boolean collides(ServerLevel level, int x, int y, int z, BlockState state) {
        return !state.getCollisionShape(level, new BlockPos(x, y, z)).isEmpty();
    }

    @Override double collisionTop(ServerLevel level, int x, int y, int z, BlockState state) {
        return state.getCollisionShape(level, new BlockPos(x, y, z)).max(Direction.Axis.Y);
    }

    @Override double shapeTop(ServerLevel level, int x, int y, int z, BlockState state) {
        return state.getShape(level, new BlockPos(x, y, z)).max(Direction.Axis.Y);
    }

    /** {@code rammer/soft} for every grade, {@code rammer/rock} for those that pave; never {@code rammer/never}. */
    @Override boolean workable(BlockState state, RoadGrade grade) {
        if (ToolLoader.hasBlockEntity(state) || blockTag("rammer/never").contains(state.getBlock())) return false;
        return blockTag("rammer/soft").contains(state.getBlock()) || grade.rock && blockTag("rammer/rock").contains(state.getBlock());
    }

    @Override boolean generatedRoad(ServerLevel level, int x, int y, int z) { return RoadChunks.isFloor(level, x, y, z); }

    @Override RoadGrade roadGrade(BlockState state) {
        return state.getBlock() instanceof LaidRoadBlock ? ((LaidRoadBlock)state.getBlock()).grade : null;
    }

    @Override boolean roadHalf(BlockState state) { return state.getBlock() instanceof LaidRoadSlab; }
    @Override Block groundOf(BlockState state) { return state.getBlock(); }
    @Override Block keptGround(ServerLevel level, int x, int y, int z) { return RoadChunks.ground(level, x, y, z); }
    @Override void keepGround(ServerLevel level, int x, int y, int z, Block ground) { RoadChunks.put(level, x, y, z, ground); }
    @Override boolean noGround(Block ground) { return ground == null || ground == Blocks.AIR; }

    @Override BlockState roadState(RoadGrade grade, boolean half, boolean edge, int look) {
        LaidRoadBlock block = half ? RoadTools.slab(grade) : RoadTools.surface(grade);
        return block.defaultBlockState().setValue(LaidRoadBlock.EDGE, edge).setValue(LaidRoadBlock.LOOK, look);
    }

    @Override BlockState groundState(Block ground) { return ground.defaultBlockState(); }
    @Override Block dirt() { return Blocks.DIRT; }

    // Block flags: 3 tells the neighbours and the clients; 2 | 16, for a full block that stays one, only the clients.
    @Override int place(ServerLevel level, ServerPlayer player, int x, int y, int z, BlockState state, boolean sameShape) {
        return ToolLoader.place(level, player, new BlockPos(x, y, z), state, sameShape ? 2 | 16 : 3);
    }

    @Override boolean mayBreak(ServerLevel level, ServerPlayer player, int x, int y, int z, BlockState state) {
        return ToolLoader.mayBreak(level, player, new BlockPos(x, y, z), state);
    }

    @Override void destroy(ServerLevel level, ServerPlayer player, int x, int y, int z) {
        level.destroyBlock(new BlockPos(x, y, z), true, player);
    }

    @Override List<ItemStack> dig(ServerLevel level, ServerPlayer player, int x, int y, int z, BlockState state, ItemStack tool) {
        BlockPos pos = new BlockPos(x, y, z);
        List<ItemStack> drops = Block.getDrops(state, level, pos, null, player, tool);
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 3);
        level.levelEvent(2001, pos, Block.getId(state));
        return drops;
    }

    @Override boolean wetBeside(ServerLevel level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        for (Direction d : BESIDE) if (!level.getFluidState(pos.relative(d)).isEmpty()) return true;
        return false;
    }

    @Override boolean creatureIn(ServerLevel level, int x, int y0, int z, int y1) {
        return !level.getEntitiesOfClass(LivingEntity.class, new AABB(x, y0, z, x + 1, y1, z + 1)).isEmpty();
    }

    @Override void show(ServerLevel level, int x, int y, int z, BlockState state, boolean sound) {
        BlockPos pos = new BlockPos(x, y, z);
        double top = y + state.getShape(level, pos).max(Direction.Axis.Y);
        level.sendParticles(new BlockParticleOption(ParticleTypes.BLOCK, state), x + 0.5, top + 0.05, z + 0.5, 6, 0.3, 0.02, 0.3, 0.05);
        if (sound) {
            SoundType type = state.getSoundType();
            level.playSound(null, pos, type.getPlaceSound(), SoundSource.BLOCKS, 0.5f * type.getVolume(), 0.8f * type.getPitch());
        }
    }

    @Override long time(ServerLevel level) { return level.getGameTime(); }
    @Override long seed(ServerLevel level) { return level.getSeed(); }
    @Override String dimension(ServerLevel level) { return level.dimension().location().toString(); }

    // ---- items ----------------------------------------------------------------------------------------------

    @Override boolean empty(ItemStack stack) { return stack.isEmpty(); }
    @Override int count(ItemStack stack) { return stack.getCount(); }
    @Override void shrink(ItemStack stack, int amount) { stack.shrink(amount); }

    @Override Block earth(ItemStack stack, RoadGrade grade) {
        if (!(stack.getItem() instanceof BlockItem)) return null;
        Block block = ((BlockItem)stack.getItem()).getBlock();
        return workable(block.defaultBlockState(), grade) ? block : null;
    }

    @Override void wear(ItemStack rammer, int amount, ServerLevel level, ServerPlayer player, Runnable broken) {
        rammer.hurtAndBreak(amount, player, p -> broken.run());
    }

    // ---- paving and the pack ----------------------------------------------------------------------------

    @Override boolean isPaving(ItemStack stack, RoadGrade grade) { return kindIsPaving(stack.getItem(), grade); }
    @Override boolean kindIsPaving(Item kind, RoadGrade grade) { return itemTag("paving/" + grade.key()).contains(kind); }
    @Override boolean isPack(ItemStack stack) { return stack.getItem() instanceof PavingPack; }
    @Override boolean packable(ItemStack stack) { return itemTag("paving_pack").contains(stack.getItem()); }
    @Override boolean plain(ItemStack stack) { return !stack.hasTag(); }
    @Override Item kind(ItemStack stack) { return stack.getItem(); }
    @Override ItemStack stack(Item kind, int count) { return new ItemStack(kind, count); }
    @Override int maxStack(Item kind) { return kind.getMaxStackSize(); }

    @Override Paving.Contents<Item> contents(ItemStack pack) {
        CompoundTag tag = pack.getTag();
        if (tag == null || !tag.contains(PACK_CONTENTS, 9)) return Paving.Contents.empty();
        ListTag list = tag.getList(PACK_CONTENTS, 10);
        List<Paving.Stored<Item>> stored = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            CompoundTag entry = list.getCompound(i);
            ResourceLocation id = ResourceLocation.tryParse(entry.getString("id"));
            Item item = id == null ? Items.AIR : Registry.ITEM.get(id);
            int count = entry.getInt("count");
            // An item whose mod was removed, or a count below one, is not read.
            if (item != Items.AIR && count > 0) stored.add(new Paving.Stored<>(item, count));
        }
        return new Paving.Contents<>(stored);
    }

    @Override void setContents(ItemStack pack, Paving.Contents<Item> contents) {
        if (contents.stored.isEmpty()) {
            pack.removeTagKey(PACK_CONTENTS);
            if (pack.getTag() != null && pack.getTag().isEmpty()) pack.setTag(null);
            return;
        }
        ListTag list = new ListTag();
        for (Paving.Stored<Item> s : contents.stored) {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", Registry.ITEM.getKey(s.item).toString());
            entry.putInt("count", s.count);
            list.add(entry);
        }
        pack.getOrCreateTag().put(PACK_CONTENTS, list);
    }
}
