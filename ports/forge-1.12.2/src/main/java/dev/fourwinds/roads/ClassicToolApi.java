package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.block.Block;
import net.minecraft.block.BlockBush;
import net.minecraft.block.BlockLeaves;
import net.minecraft.block.BlockLog;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.common.util.Constants;
import net.minecraftforge.event.ForgeEventFactory;
import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraft.util.EnumHand;

/**
 * The rammers' calls into Minecraft 1.12.2 on Forge (MCP names); Legacy Fabric has the same class in its own names.
 * The rammer code itself is {@link RoadLaying} and {@link Paving}, shared with 1.16.5.
 *
 * <p>The ground is a block state, as 1.12.2 tells its kinds apart by metadata (coarse dirt is dirt:1). The block
 * lists are {@link RammerLists} and the block's material and ore dictionary names; the item lists are
 * {@link ClassicTools#isPaving} and friends.
 */
final class ClassicToolApi extends RammerPlatform<WorldServer, EntityPlayerMP, IBlockState, IBlockState, ItemStack, Item> {
    static final ClassicToolApi MC = new ClassicToolApi();
    static final RoadLaying<WorldServer, EntityPlayerMP, IBlockState, IBlockState, ItemStack, Item> LAYING = new RoadLaying<>(MC);
    static final String PACK_CONTENTS = ClassicRoadMod.ID + ":paving_pack";
    private static final EnumFacing[] BESIDE = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST, EnumFacing.UP};

    private ClassicToolApi() {}

    // ---- the server and its players ----------------------------------------------------------------------

    @Override List<EntityPlayerMP> players(Object server) { return ((MinecraftServer)server).getPlayerList().getPlayers(); }
    @Override double tickMillis(Object server) { return MathHelper.average(((MinecraftServer)server).tickTimeArray) * 1.0E-6; }
    @Override UUID uuid(EntityPlayerMP player) { return player.getUniqueID(); }
    @Override WorldServer level(EntityPlayerMP player) { return player.getServerWorld(); }
    @Override boolean removed(EntityPlayerMP player) { return player.isDead; }

    @Override ItemStack workingRammer(EntityPlayerMP player) {
        if (ClassicRammer.working(player.getHeldItemMainhand())) return player.getHeldItemMainhand();
        if (ClassicRammer.working(player.getHeldItemOffhand())) return player.getHeldItemOffhand();
        return null;
    }

    @Override RoadGrade rammerGrade(ItemStack rammer) { return ((ClassicRammer)rammer.getItem()).grade; }

    private static Entity mover(EntityPlayerMP player) {
        Entity vehicle = player.getRidingEntity();
        return vehicle == null ? player : vehicle;
    }

    @Override boolean onFoot(EntityPlayerMP player) {
        Entity vehicle = player.getRidingEntity();
        Entity mover = mover(player);
        return !(vehicle != null && !(vehicle instanceof EntityLivingBase) || player.isSpectator() || !player.capabilities.allowEdit
                || player.isElytraFlying() || inFlight(player, mover) || mover.isInWater() || mover.isInLava());
    }

    // Flying above the ground; flying at ground level, as after leaving spectator mode for creative, lays road.
    private static boolean inFlight(EntityPlayerMP player, Entity mover) {
        return player.capabilities.isFlying && !mover.onGround
                && mover.world.getCollisionBoxes(mover, mover.getEntityBoundingBox().offset(0, -1.0 / 16, 0)).isEmpty();
    }

    @Override double x(EntityPlayerMP player) { return mover(player).posX; }
    @Override double y(EntityPlayerMP player) { return mover(player).posY; }
    @Override double z(EntityPlayerMP player) { return mover(player).posZ; }
    @Override float yaw(EntityPlayerMP player) { return player.rotationYaw; }

    /** Spawn protection and the world border. */
    @Override boolean mayInteract(WorldServer level, EntityPlayerMP player, int x, int y, int z) {
        return level.isBlockModifiable(player, new BlockPos(x, y, z));
    }

    @Override void tell(EntityPlayerMP player, String key) { player.sendStatusMessage(new TextComponentTranslation(key), true); }
    @Override boolean infinite(EntityPlayerMP player) { return player.capabilities.isCreativeMode; }
    @Override String name(EntityPlayerMP player) { return player.getGameProfile().getName(); }
    @Override void exhaust(EntityPlayerMP player, float amount) { player.addExhaustion(amount); }

    @Override void give(EntityPlayerMP player, ItemStack stack) {
        if (!player.inventory.addItemStackToInventory(stack) && !stack.isEmpty()) player.dropItem(stack, false);
    }

    @Override List<ItemStack> mainItems(EntityPlayerMP player) { return player.inventory.mainInventory; }
    @Override List<ItemStack> offhand(EntityPlayerMP player) { return player.inventory.offHandInventory; }

    // ---- the world ----------------------------------------------------------------------------------------

    @Override boolean loaded(WorldServer level, int x, int z) { return level.isBlockLoaded(new BlockPos(x, 0, z)); }
    @Override IBlockState state(WorldServer level, int x, int y, int z) { return level.getBlockState(new BlockPos(x, y, z)); }
    @Override boolean air(IBlockState state) { return state.getMaterial() == Material.AIR; }
    @Override boolean fluid(IBlockState state) { return state.getMaterial().isLiquid(); }

    @Override boolean clearable(IBlockState state) {
        return !state.getMaterial().isLiquid() && (state.getMaterial().isReplaceable() || state.getBlock() instanceof BlockBush);
    }

    @Override boolean logs(IBlockState state) { return state.getBlock() instanceof BlockLog || ClassicTools.ore(state, "logWood"); }
    @Override boolean leaves(IBlockState state) { return state.getBlock() instanceof BlockLeaves || state.getMaterial() == Material.LEAVES; }

    @Override boolean collides(WorldServer level, int x, int y, int z, IBlockState state) {
        return state.getCollisionBoundingBox(level, new BlockPos(x, y, z)) != null;
    }

    @Override double collisionTop(WorldServer level, int x, int y, int z, IBlockState state) {
        AxisAlignedBB box = state.getCollisionBoundingBox(level, new BlockPos(x, y, z));
        return box == null ? 0 : box.maxY;
    }

    @Override double shapeTop(WorldServer level, int x, int y, int z, IBlockState state) {
        return state.getBoundingBox(level, new BlockPos(x, y, z)).maxY;
    }

    @Override boolean workable(IBlockState state, RoadGrade grade) { return ClassicTools.workable(state, grade); }

    @Override boolean generatedRoad(WorldServer level, int x, int y, int z) { return ClassicChunks.isFloor(level, x, y, z); }

    @Override RoadGrade roadGrade(IBlockState state) {
        return state.getBlock() instanceof ClassicRoadBlock ? ((ClassicRoadBlock)state.getBlock()).grade : null;
    }

    @Override boolean roadHalf(IBlockState state) {
        return state.getBlock() instanceof ClassicRoadBlock && ((ClassicRoadBlock)state.getBlock()).half;
    }

    @Override IBlockState groundOf(IBlockState state) { return state; }
    @Override IBlockState keptGround(WorldServer level, int x, int y, int z) { return ClassicChunks.ground(level, new BlockPos(x, y, z)); }
    @Override void keepGround(WorldServer level, int x, int y, int z, IBlockState ground) { ClassicChunks.put(level, x, y, z, ground); }
    @Override boolean noGround(IBlockState ground) { return ground == null || ground.getMaterial() == Material.AIR; }

    @Override IBlockState roadState(RoadGrade grade, boolean half, boolean edge, int look) {
        ClassicRoadBlock block = half ? ClassicTools.slab(grade) : ClassicTools.surface(grade);
        return block.getDefaultState().withProperty(ClassicRoadBlock.EDGE, edge).withProperty(ClassicRoadBlock.LOOK, look);
    }

    @Override IBlockState groundState(IBlockState ground) { return ground; }
    @Override IBlockState dirt() { return Blocks.DIRT.getDefaultState(); }

    // Block flags: 3 tells the neighbours and the clients; 2 | 16, for a full block that stays one, only the clients.
    /** Sets a block as the player placing it would: a {@code PlaceEvent}; a cancelled one puts the old block back. */
    @Override int place(WorldServer level, EntityPlayerMP player, int x, int y, int z, IBlockState state, boolean sameShape) {
        BlockPos pos = new BlockPos(x, y, z);
        int flags = sameShape ? 2 | 16 : 3;
        // What is there is asked as a break first, as on Fabric: a claim mod may guard only placings into air (Open Parties
        // and Claims does), and the road replaces the ground.
        IBlockState was = level.getBlockState(pos);
        if (was.getMaterial() != Material.AIR && !mayBreak(level, player, x, y, z, was)) return REFUSED;
        BlockSnapshot before = BlockSnapshot.getBlockSnapshot(level, pos, flags);
        if (!level.setBlockState(pos, state, flags)) return NOT_SET;
        if (ForgeEventFactory.onPlayerBlockPlace(player, before, EnumFacing.UP, EnumHand.MAIN_HAND).isCanceled()) {
            before.restore(true, false);
            return REFUSED;
        }
        return PLACED;
    }

    /** The player may break this block by hand here: Forge's {@code BreakEvent}, which claim mods cancel. */
    @Override boolean mayBreak(WorldServer level, EntityPlayerMP player, int x, int y, int z, IBlockState state) {
        return !MinecraftForge.EVENT_BUS.post(new BlockEvent.BreakEvent(level, new BlockPos(x, y, z), state, player));
    }

    @Override void destroy(WorldServer level, EntityPlayerMP player, int x, int y, int z) { level.destroyBlock(new BlockPos(x, y, z), true); }

    @Override List<ItemStack> dig(WorldServer level, EntityPlayerMP player, int x, int y, int z, IBlockState state, ItemStack tool) {
        BlockPos pos = new BlockPos(x, y, z);
        List<ItemStack> drops = ClassicTools.drops(level, pos, state, player, tool);
        level.setBlockState(pos, Blocks.AIR.getDefaultState(), 3);
        level.playEvent(2001, pos, Block.getStateId(state));
        return drops;
    }

    @Override boolean wetBeside(WorldServer level, int x, int y, int z) {
        BlockPos pos = new BlockPos(x, y, z);
        for (EnumFacing d : BESIDE) if (level.getBlockState(pos.offset(d)).getMaterial().isLiquid()) return true;
        return false;
    }

    @Override boolean creatureIn(WorldServer level, int x, int y0, int z, int y1) {
        return !level.getEntitiesWithinAABB(EntityLivingBase.class, new AxisAlignedBB(x, y0, z, x + 1, y1, z + 1)).isEmpty();
    }

    @Override void show(WorldServer level, int x, int y, int z, IBlockState state, boolean sound) {
        BlockPos pos = new BlockPos(x, y, z);
        double top = y + state.getBoundingBox(level, pos).maxY;
        level.spawnParticle(EnumParticleTypes.BLOCK_DUST, x + 0.5, top + 0.05, z + 0.5, 6, 0.3, 0.02, 0.3, 0.05, Block.getStateId(state));
        if (sound) {
            SoundType type = state.getBlock().getSoundType(state, level, pos, null);
            level.playSound(null, pos, type.getPlaceSound(), SoundCategory.BLOCKS, 0.5f * type.getVolume(), 0.8f * type.getPitch());
        }
    }

    @Override long time(WorldServer level) { return level.getTotalWorldTime(); }
    @Override long seed(WorldServer level) { return level.getSeed(); }
    @Override String dimension(WorldServer level) { return String.valueOf(level.provider.getDimension()); }

    // ---- items ----------------------------------------------------------------------------------------------

    @Override boolean empty(ItemStack stack) { return stack.isEmpty(); }
    @Override int count(ItemStack stack) { return stack.getCount(); }
    @Override void shrink(ItemStack stack, int amount) { stack.shrink(amount); }

    @Override IBlockState earth(ItemStack stack, RoadGrade grade) {
        if (!(stack.getItem() instanceof ItemBlock)) return null;
        Block block = ((ItemBlock)stack.getItem()).getBlock();
        @SuppressWarnings("deprecation")
        IBlockState state = block.getStateFromMeta(stack.getItem().getMetadata(stack.getMetadata()));
        return workable(state, grade) ? state : null;
    }

    @Override void wear(ItemStack rammer, int amount, WorldServer level, EntityPlayerMP player, Runnable broken) {
        rammer.damageItem(amount, player);
        if (rammer.isEmpty()) broken.run();
    }

    // ---- paving and the pack ----------------------------------------------------------------------------

    @Override boolean isPaving(ItemStack stack, RoadGrade grade) { return ClassicTools.isPaving(stack, grade); }
    @Override boolean kindIsPaving(Item kind, RoadGrade grade) { return ClassicTools.isPaving(new ItemStack(kind), grade); }
    @Override boolean isPack(ItemStack stack) { return stack.getItem() instanceof ClassicPack; }
    @Override boolean packable(ItemStack stack) { return ClassicTools.packable(stack); }
    @Override boolean plain(ItemStack stack) { return !stack.hasTagCompound() && stack.getMetadata() == 0; }
    @Override Item kind(ItemStack stack) { return stack.getItem(); }
    @Override ItemStack stack(Item kind, int count) { return new ItemStack(kind, count); }
    @SuppressWarnings("deprecation")
    @Override int maxStack(Item kind) { return kind.getItemStackLimit(); }

    @Override Paving.Contents<Item> contents(ItemStack pack) {
        NBTTagCompound tag = pack.getTagCompound();
        if (tag == null || !tag.hasKey(PACK_CONTENTS, Constants.NBT.TAG_LIST)) return Paving.Contents.empty();
        NBTTagList list = tag.getTagList(PACK_CONTENTS, Constants.NBT.TAG_COMPOUND);
        List<Paving.Stored<Item>> stored = new ArrayList<>();
        for (int i = 0; i < list.tagCount(); i++) {
            NBTTagCompound entry = list.getCompoundTagAt(i);
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(entry.getString("id")));
            int count = entry.getInteger("count");
            // An item whose mod was removed, or a count below one, is not read.
            if (item != null && item != Items.AIR && count > 0) stored.add(new Paving.Stored<>(item, count));
        }
        return new Paving.Contents<>(stored);
    }

    @Override void setContents(ItemStack pack, Paving.Contents<Item> contents) {
        NBTTagCompound tag = pack.getTagCompound();
        if (contents.stored.isEmpty()) {
            if (tag == null) return;
            tag.removeTag(PACK_CONTENTS);
            if (tag.isEmpty()) pack.setTagCompound(null);
            return;
        }
        NBTTagList list = new NBTTagList();
        for (Paving.Stored<Item> s : contents.stored) {
            NBTTagCompound entry = new NBTTagCompound();
            entry.setString("id", s.item.getRegistryName().toString());
            entry.setInteger("count", s.count);
            list.appendTag(entry);
        }
        if (tag == null) pack.setTagCompound(tag = new NBTTagCompound());
        tag.setTag(PACK_CONTENTS, list);
    }
}
