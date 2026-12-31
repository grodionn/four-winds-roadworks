package dev.fourwinds.roads.travel;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.rammer.RoadSounds;
import dev.fourwinds.roads.rammer.RoadTools;
import dev.fourwinds.roads.rammer.ToolApi;
import java.util.List;
import java.util.regex.Pattern;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StandingSignBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.Fluids;

/**
 * Player wayposts are standing oak signs. Keeping the vanilla block lets protection mods enforce sign
 * permissions. The first line marks the sign for our renderer and stores the place name.
 */
public final class PlayerSignposts {
    /** The key of the first line, whose one argument is the place name. */
    static final String MARK = "sign.fourwindsroadworks.player";
    private static final String MESSAGE = "message.fourwindsroadworks.signpost.";
    /** "Riverside 240": a number at the end of the name is the distance in blocks. */
    private static final Pattern DISTANCE = Pattern.compile("^(.*?)\\s*(\\d{1,6})$");

    private PlayerSignposts() {}

    public static boolean is(SignBlockEntity sign) {
        return sign.getBlockState().getBlock() instanceof StandingSignBlock && RoadGame.translationKey(SignLines.line(sign, 0)).equals(MARK);
    }

    private static int step(float yaw) { return Math.floorMod(Math.round(yaw / 22.5f), 16); }

    static InteractionResult useOn(UseOnContext context) {
        Level level = context.getLevel();
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        boolean server = level instanceof ServerLevel;
        if (!RoadConfig.PLAYER_SIGNPOSTS.get()) {
            if (player instanceof ServerPlayer p) ToolApi.overlay(p, RoadGame.translated(MESSAGE + "disabled"));
            return InteractionResult.FAIL;
        }
        if (player != null && player.isShiftKeyDown()) {
            // Sneak-use the same block again to clear the target stored on the stack.
            if (player instanceof ServerPlayer p) {
                BlockPos at = context.getClickedPos();
                boolean forget = at.equals(SignpostItem.target(stack));
                SignpostItem.aim(stack, forget ? null : at);
                ToolApi.overlay(p, forget ? RoadGame.translated(MESSAGE + "unaimed")
                        : RoadGame.translated(MESSAGE + "aimed", at.getX(), at.getZ()));
            }
            return InteractionResult.SUCCESS;
        }
        var place = new BlockPlaceContext(context);
        if (!place.canPlace()) return InteractionResult.FAIL;
        BlockPos pos = place.getClickedPos();
        if (player != null && !player.mayUseItemAt(pos, context.getClickedFace(), stack)) return InteractionResult.FAIL;

        String name = SignpostItem.name(stack);
        long distance = -1;
        int step = step(context.getRotation());
        BlockPos target = SignpostItem.target(stack);
        if (target != null) {
            int dx = target.getX() - pos.getX(), dz = target.getZ() - pos.getZ();
            if (dx != 0 || dz != 0) {
                step = step((float)Math.toDegrees(Math.atan2(-dx, dz)));
                distance = Math.round(Math.sqrt((double)dx * dx + (double)dz * dz));
            }
        }
        if (name != null) {
            var match = DISTANCE.matcher(name.trim());
            if (match.matches()) {
                name = match.group(1).trim();
                if (distance < 0) distance = Long.parseLong(match.group(2));
            }
        }
        BlockState state = Blocks.OAK_SIGN.defaultBlockState().setValue(StandingSignBlock.ROTATION, step)
                .setValue(BlockStateProperties.WATERLOGGED, level.getFluidState(pos).getType() == Fluids.WATER);
        if (!state.canSurvive(level, pos)) return InteractionResult.FAIL;
        if (!server) return InteractionResult.SUCCESS;
        if (!level.setBlock(pos, state, 11)) return InteractionResult.FAIL;
        if (level.getBlockEntity(pos) instanceof SignBlockEntity sign) {
            Component title = RoadGame.translated(MARK, RoadGame.literal(name == null ? "" : name));
            Component far = distance >= 0 ? RoadGame.translated("sign.fourwindsroadworks.distance", distance) : RoadGame.literal("");
            SignLines.write(sign, List.of(title, RoadGame.literal(""), far, RoadGame.literal("")));
            sign.setChanged();
            level.sendBlockUpdated(pos, state, state, 3);
        }
        RoadSounds.place(level, pos, state);
        if (player == null || !player.isCreative()) stack.shrink(1);
        return InteractionResult.SUCCESS;
    }

    /** Handle rotation before vanilla opens the sign editor. Sneaking reverses the direction. */
    public static boolean turn(Level level, BlockPos pos, Player player, ItemStack held) {
        if (!RoadConfig.PLAYER_SIGNPOSTS.get() || !(held.isEmpty() || held.getItem() instanceof SignpostItem)) return false;
        if (!(level.getBlockEntity(pos) instanceof SignBlockEntity sign) || !is(sign)) return false;
        if (level instanceof ServerLevel && player.mayBuild()) {
            BlockState state = level.getBlockState(pos);
            int step = (state.getValue(StandingSignBlock.ROTATION) + (player.isShiftKeyDown() ? 15 : 1)) & 15;
            level.setBlock(pos, state.setValue(StandingSignBlock.ROTATION, step), 3);
            RoadSounds.turn(level, pos, state);
        }
        return true;
    }

    /** Replace the normal sign drop only for player-made wayposts. */
    public static boolean drop(Level level, BlockPos pos, BlockEntity entity) {
        if (!(entity instanceof SignBlockEntity sign) || !is(sign) || RoadTools.signpost() == null) return false;
        Block.popResource(level, pos, new ItemStack(RoadTools.signpost()));
        return true;
    }
}
