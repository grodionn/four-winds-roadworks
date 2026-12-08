package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.block.Block;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.block.LeavesBlock;
import net.minecraft.block.LogBlock;
import net.minecraft.block.PlantBlock;
import net.minecraft.block.material.Material;
import net.minecraft.client.particle.ParticleType;
import net.minecraft.client.sound.SoundCategory;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.ServerPlayerEntity;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.BlockSoundGroup;
import net.minecraft.text.TranslatableText;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;

/**
 * The rammers' calls into Minecraft 1.12.2 on Legacy Fabric (yarn names); Forge has the same class in MCP names.
 * The rammer code itself is {@link RoadLaying} and {@link Paving}, shared with 1.16.5.
 *
 * <p>Legacy Fabric has no events for breaking and placing blocks, so no claim mod can refuse a rammer here; the
 * rammers keep to spawn protection, the world border and adventure mode, and ask each {@link Guard} in
 * {@link #GUARDS}, which a mod can add to.
 */
public final class FabricToolApi extends RammerPlatform<ServerWorld, ServerPlayerEntity, BlockState, BlockState, ItemStack, Item> {
    static final FabricToolApi MC = new FabricToolApi();
    static final RoadLaying<ServerWorld, ServerPlayerEntity, BlockState, BlockState, ItemStack, Item> LAYING = new RoadLaying<>(MC);
    static final String PACK_CONTENTS = FabricTools.ID + ":paving_pack";
    private static final Direction[] BESIDE = {Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST, Direction.UP};

    /** Asked before a rammer breaks or places a block for a player: false refuses it, as a claim would. */
    public interface Guard {
        boolean mayBreak(ServerWorld world, ServerPlayerEntity player, BlockPos pos, BlockState state);
        boolean mayPlace(ServerWorld world, ServerPlayerEntity player, BlockPos pos, BlockState state);
    }

    public static final List<Guard> GUARDS = new CopyOnWriteArrayList<>();

    private FabricToolApi() {}

    // ---- the server and its players ----------------------------------------------------------------------

    @Override List<ServerPlayerEntity> players(Object server) { return ((MinecraftServer)server).getPlayerManager().getPlayers(); }
    @Override double tickMillis(Object server) { return MathHelper.average(((MinecraftServer)server).lastTickLengths) * 1.0E-6; }
    @Override UUID uuid(ServerPlayerEntity player) { return player.getUuid(); }
    @Override ServerWorld level(ServerPlayerEntity player) { return player.getServerWorld(); }
    @Override boolean removed(ServerPlayerEntity player) { return player.removed; }

    @Override ItemStack workingRammer(ServerPlayerEntity player) {
        if (FabricRammer.working(player.getMainHandStack())) return player.getMainHandStack();
        if (FabricRammer.working(player.getOffHandStack())) return player.getOffHandStack();
        return null;
    }

    @Override RoadGrade rammerGrade(ItemStack rammer) { return ((FabricRammer)rammer.getItem()).grade; }

    private static Entity mover(ServerPlayerEntity player) {
        Entity vehicle = player.getVehicle();
        return vehicle == null ? player : vehicle;
    }

    @Override boolean onFoot(ServerPlayerEntity player) {
        Entity vehicle = player.getVehicle();
        Entity mover = mover(player);
        return !(vehicle != null && !(vehicle instanceof LivingEntity) || player.isSpectator() || !player.abilities.allowModifyWorld
                || player.method_13055() || inFlight(player, mover) || mover.isTouchingWater() || mover.isTouchingLava());
    }

    // Flying above the ground; flying at ground level, as after leaving spectator mode for creative, lays road.
    private static boolean inFlight(ServerPlayerEntity player, Entity mover) {
        return player.abilities.flying && !mover.onGround
                && mover.world.doesBoxCollide(mover, mover.getBoundingBox().offset(0, -1.0 / 16, 0)).isEmpty();
    }

    @Override double x(ServerPlayerEntity player) { return mover(player).x; }
    @Override double y(ServerPlayerEntity player) { return mover(player).y; }
    @Override double z(ServerPlayerEntity player) { return mover(player).z; }
    @Override float yaw(ServerPlayerEntity player) { return player.yaw; }

    /** Spawn protection and the world border. */
    @Override boolean mayInteract(ServerWorld level, ServerPlayerEntity player, int x, int y, int z) {
        return level.canPlayerModifyAt(player, new BlockPos(x, y, z));
    }

    @Override void tell(ServerPlayerEntity player, String key) { player.sendMessage(new TranslatableText(key), true); }
    @Override boolean infinite(ServerPlayerEntity player) { return player.abilities.creativeMode; }
    @Override String name(ServerPlayerEntity player) { return player.getGameProfile().getName(); }
    @Override void exhaust(ServerPlayerEntity player, float amount) { player.addExhaustion(amount); }

    @Override void give(ServerPlayerEntity player, ItemStack stack) {
        if (!player.inventory.insertStack(stack) && !stack.isEmpty()) player.dropItem(stack, false);
    }

    @Override List<ItemStack> mainItems(ServerPlayerEntity player) { return player.inventory.field_15082; }
    @Override List<ItemStack> offhand(ServerPlayerEntity player) { return player.inventory.field_15084; }

    // ---- the world ----------------------------------------------------------------------------------------

    @Override boolean loaded(ServerWorld level, int x, int z) { return level.blockExists(new BlockPos(x, 0, z)); }
    @Override BlockState state(ServerWorld level, int x, int y, int z) { return level.getBlockState(new BlockPos(x, y, z)); }
    @Override boolean air(BlockState state) { return state.getMaterial() == Material.AIR; }
    @Override boolean fluid(BlockState state) { return state.getMaterial().isFluid(); }

    @Override boolean clearable(BlockState state) {
        return !state.getMaterial().isFluid() && (state.getMaterial().isReplaceable() || state.getBlock() instanceof PlantBlock);
    }

    @Override boolean logs(BlockState state) { return state.getBlock() instanceof LogBlock; }
    @Override boolean leaves(BlockState state) { return state.getBlock() instanceof LeavesBlock || state.getMaterial() == Material.FOLIAGE; }

    @Override boolean collides(ServerWorld level, int x, int y, int z, BlockState state) {
        return state.method_11726(level, new BlockPos(x, y, z)) != null;
    }

    @Override double collisionTop(ServerWorld level, int x, int y, int z, BlockState state) {
        Box box = state.method_11726(level, new BlockPos(x, y, z));
        return box == null ? 0 : box.maxY;
    }

    @Override double shapeTop(ServerWorld level, int x, int y, int z, BlockState state) {
        return state.getCollisionBox(level, new BlockPos(x, y, z)).maxY;
    }

    @Override boolean workable(BlockState state, RoadGrade grade) { return FabricTools.workable(state, grade); }

    @Override boolean generatedRoad(ServerWorld level, int x, int y, int z) { return FabricChunks.isFloor(level, x, y, z); }

    @Override RoadGrade roadGrade(BlockState state) {
        return state.getBlock() instanceof FabricRoadBlock ? ((FabricRoadBlock)state.getBlock()).grade : null;
    }

    @Override boolean roadHalf(BlockState state) {
        return state.getBlock() instanceof FabricRoadBlock && ((FabricRoadBlock)state.getBlock()).half;
    }

    @Override BlockState groundOf(BlockState state) { return state; }
    @Override BlockState keptGround(ServerWorld level, int x, int y, int z) { return FabricChunks.ground(level, new BlockPos(x, y, z)); }
    @Override void keepGround(ServerWorld level, int x, int y, int z, BlockState ground) { FabricChunks.put(level, x, y, z, ground); }
    @Override boolean noGround(BlockState ground) { return ground == null || ground.getMaterial() == Material.AIR; }

    @Override BlockState roadState(RoadGrade grade, boolean half, boolean edge, int look) {
        FabricRoadBlock block = half ? FabricTools.slab(grade) : FabricTools.surface(grade);
        return block.getDefaultState().with(FabricRoadBlock.EDGE, edge).with(FabricRoadBlock.LOOK, look);
    }

    @Override BlockState groundState(BlockState ground) { return ground; }
    @Override BlockState dirt() { return Blocks.DIRT.getDefaultState(); }

    // Block flags: 3 tells the neighbours and the clients; 2 | 16, for a full block that stays one, only the clients.
    /** Sets a block as the player placing it would; a {@link Guard} that refuses puts the old block back. */
    @Override int place(ServerWorld level, ServerPlayerEntity player, int x, int y, int z, BlockState state, boolean sameShape) {
        BlockPos pos = new BlockPos(x, y, z);
        int flags = sameShape ? 2 | 16 : 3;
        BlockState before = level.getBlockState(pos);
        if (!level.setBlockState(pos, state, flags)) return NOT_SET;
        for (Guard guard : GUARDS) {
            if (!guard.mayPlace(level, player, pos, state)) {
                level.setBlockState(pos, before, flags);
                return REFUSED;
            }
        }
        return PLACED;
    }

    /** The player may break this block by hand here: no {@link Guard} refuses it. */
    @Override boolean mayBreak(ServerWorld level, ServerPlayerEntity player, int x, int y, int z, BlockState state) {
        BlockPos pos = new BlockPos(x, y, z);
        for (Guard guard : GUARDS) if (!guard.mayBreak(level, player, pos, state)) return false;
        return true;
    }

    @Override void destroy(ServerWorld level, ServerPlayerEntity player, int x, int y, int z) { level.removeBlock(new BlockPos(x, y, z), true); }

    @Override List<ItemStack> dig(ServerWorld level, ServerPlayerEntity player, int x, int y, int z, BlockState state, ItemStack tool) {
        BlockPos pos = new BlockPos(x, y, z);
        List<ItemStack> drops = FabricTools.drops(level, pos, state, tool);
        level.setBlockState(pos, Blocks.AIR.getDefaultState(), 3);
        level.syncWorldEvent(null, 2001, pos, Block.getByBlockState(state));
        return drops;
    }

    @Override boolean wetBeside(ServerWorld level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        for (Direction d : BESIDE) if (level.getBlockState(pos.offset(d)).getMaterial().isFluid()) return true;
        return false;
    }

    @Override boolean creatureIn(ServerWorld level, int x, int y0, int z, int y1) {
        return !level.getEntitiesInBox(LivingEntity.class, new Box(x, y0, z, x + 1, y1, z + 1)).isEmpty();
    }

    @Override void show(ServerWorld level, int x, int y, int z, BlockState state, boolean sound) {
        BlockPos pos = new BlockPos(x, y, z);
        double top = y + state.getCollisionBox(level, pos).maxY;
        level.addParticle(ParticleType.BLOCK_DUST, x + 0.5, top + 0.05, z + 0.5, 6, 0.3, 0.02, 0.3, 0.05, Block.getByBlockState(state));
        if (sound) {
            BlockSoundGroup type = state.getBlock().getSoundGroup();
            level.method_11486(null, pos, type.method_4194(), SoundCategory.BLOCKS, 0.5f * type.getVolume(), 0.8f * type.getPitch());
        }
    }

    @Override long time(ServerWorld level) { return level.getLastUpdateTime(); }
    @Override long seed(ServerWorld level) { return level.getSeed(); }
    @Override String dimension(ServerWorld level) { return FabricChunks.dimension(level); }

    // ---- items ----------------------------------------------------------------------------------------------

    @Override boolean empty(ItemStack stack) { return stack.isEmpty(); }
    @Override int count(ItemStack stack) { return stack.getCount(); }
    @Override void shrink(ItemStack stack, int amount) { stack.decrement(amount); }

    @Override BlockState earth(ItemStack stack, RoadGrade grade) {
        if (!(stack.getItem() instanceof BlockItem)) return null;
        Block block = ((BlockItem)stack.getItem()).getBlock();
        BlockState state = block.stateFromData(stack.getItem().getMeta(stack.getData()));
        return workable(state, grade) ? state : null;
    }

    @Override void wear(ItemStack rammer, int amount, ServerWorld level, ServerPlayerEntity player, Runnable broken) {
        rammer.damage(amount, player);
        if (rammer.isEmpty()) broken.run();
    }

    // ---- paving and the pack ----------------------------------------------------------------------------

    @Override boolean isPaving(ItemStack stack, RoadGrade grade) { return FabricTools.isPaving(stack.getItem(), grade); }
    @Override boolean kindIsPaving(Item kind, RoadGrade grade) { return FabricTools.isPaving(kind, grade); }
    @Override boolean isPack(ItemStack stack) { return stack.getItem() instanceof FabricPack; }
    @Override boolean packable(ItemStack stack) { return FabricTools.packable(stack.getItem()); }
    @Override boolean plain(ItemStack stack) { return !stack.hasNbt() && stack.getData() == 0; }
    @Override Item kind(ItemStack stack) { return stack.getItem(); }
    @Override ItemStack stack(Item kind, int count) { return new ItemStack(kind, count); }
    @Override int maxStack(Item kind) { return kind.getMaxCount(); }

    @Override Paving.Contents<Item> contents(ItemStack pack) {
        NbtCompound tag = pack.getNbt();
        if (tag == null || !tag.contains(PACK_CONTENTS, 9)) return Paving.Contents.empty();
        NbtList list = tag.getList(PACK_CONTENTS, 10);
        List<Paving.Stored<Item>> stored = new ArrayList<>();
        for (int i = 0; i < list.size(); i++) {
            NbtCompound entry = list.getCompound(i);
            // Item.getFromId: the registry's own get has no shared name on the dedicated server.
            Item item = Item.getFromId(entry.getString("id"));
            int count = entry.getInt("count");
            // An item whose mod was removed, or a count below one, is not read.
            if (item != null && item != Items.AIR && count > 0) stored.add(new Paving.Stored<>(item, count));
        }
        return new Paving.Contents<>(stored);
    }

    @Override void setContents(ItemStack pack, Paving.Contents<Item> contents) {
        NbtCompound tag = pack.getNbt();
        if (contents.stored.isEmpty()) {
            if (tag == null) return;
            tag.remove(PACK_CONTENTS);
            if (tag.isEmpty()) pack.setNbt(null);
            return;
        }
        NbtList list = new NbtList();
        for (Paving.Stored<Item> s : contents.stored) {
            NbtCompound entry = new NbtCompound();
            entry.putString("id", String.valueOf(Item.REGISTRY.getIdentifier(s.item)));
            entry.putInt("count", s.count);
            list.add(entry);
        }
        if (tag == null) pack.setNbt(tag = new NbtCompound());
        tag.put(PACK_CONTENTS, list);
    }
}
