package dev.fourwinds.roads.rammer;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.RoadPaceApi;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;

/** The mode belongs to the tool. An unconfirmed pair of endpoints belongs to its current user. */
enum RammerMode {
    FREE("free"), STRAIGHT("straight"), POINTS("points"), LEVEL("flat"), CURVE("curve"), REPAIR("repair");

    static final String LEGACY = "fourwindsroadworks:straight";
    static final String TAG = "fourwindsroadworks:rammer_mode";
    static final String MESSAGE = "message.fourwindsroadworks.rammer.";
    private static final String ITEM = "item.fourwindsroadworks.rammer.";
    private static final RammerMode[] ORDER = values();
    final String id;

    RammerMode(String id) { this.id = id; }

    static RammerMode read(String id, boolean legacy) {
        for (var mode : ORDER) if (mode.id.equals(id)) return mode;
        return legacy ? STRAIGHT : FREE;
    }

    private RammerMode offset(int steps) {
        return ORDER[Math.floorMod(ordinal() + steps, ORDER.length)];
    }

    private MutableComponent title() { return RoadGame.translated(ITEM + id); }

    private Component selection() {
        return offset(-1).title().withStyle(ChatFormatting.GRAY)
                .append(RoadGame.literal("  [").append(title()).append("]  ").withStyle(ChatFormatting.GOLD))
                .append(offset(1).title().withStyle(ChatFormatting.GRAY));
    }

    static boolean use(ServerPlayer player, ItemStack stack) {
        if (!RoadLaying.enabled()) {
            ToolApi.overlay(player, RoadGame.translated(MESSAGE + "disabled"));
            return false;
        }
        var mode = RammerItem.mode(stack);
        if (RammerItem.working(stack)) {
            RammerItem.setWorking(stack, false);
            if (mode != FREE) RoadLaying.stopGuided(player, stack);
            ToolApi.overlay(player, RoadGame.translated(MESSAGE + "off"));
        } else if (player.isShiftKeyDown()) {
            mode = mode.offset(1);
            RoadLaying.cancelMarks(player);
            RammerItem.switchMode(player, stack, mode);
            ToolApi.overlay(player, mode.selection());
            RoadPaceApi.level(player).playSound(null, player.getX(), player.getY(), player.getZ(), SoundEvents.LEVER_CLICK,
                    SoundSource.PLAYERS, 0.25f, .55f + .1f * mode.ordinal());
            if (mode == STRAIGHT && !player.isSpectator()) RoadLaying.preview(player, ((RammerItem)stack.getItem()).grade);
        } else if (mode == POINTS) {
            RoadLaying.mark(player, stack);
        } else if (mode == REPAIR) {
            ToolApi.overlay(player, RoadGame.translated(MESSAGE + "repair"));
        } else {
            RammerItem.setWorking(stack, true);
            ToolApi.overlay(player, RoadGame.translated(MESSAGE + (mode == FREE ? "on" : mode.id)));
        }
        return true;
    }

    static InteractionResult useOn(UseOnContext context) {
        var player = context.getPlayer();
        var stack = context.getItemInHand();
        if (player == null || player.isShiftKeyDown() || RammerItem.working(stack)
                || RammerItem.mode(stack) != REPAIR) return InteractionResult.PASS;
        if (player instanceof ServerPlayer server) {
            var pos = context.getClickedPos();
            if (!RoadLaying.enabled()) ToolApi.overlay(server, RoadGame.translated(MESSAGE + "disabled"));
            else if (player.isSpectator() || !player.mayBuild() || !player.mayUseItemAt(pos, context.getClickedFace(), stack))
                ToolApi.overlay(server, RoadGame.translated(MESSAGE + "refused"));
            else RoadLaying.repair(server, stack, pos);
        }
        return InteractionResult.SUCCESS;
    }

    static Component label(ItemStack stack) {
        return RoadGame.translated(ITEM + "mode", RammerItem.mode(stack).title().withStyle(ChatFormatting.AQUA))
                .withStyle(ChatFormatting.GRAY);
    }

    static Component action(ItemStack stack) {
        var mode = RammerItem.mode(stack);
        String key = mode == POINTS || mode == REPAIR ? mode.id + ".action" : "action";
        return RoadGame.translated(ITEM + key, RoadGame.keybind("key.use")).withStyle(ChatFormatting.GRAY);
    }

    static Component hint() {
        return RoadGame.translated(ITEM + "switch", RoadGame.keybind("key.sneak"), RoadGame.keybind("key.use"))
                .withStyle(ChatFormatting.GRAY);
    }
}
