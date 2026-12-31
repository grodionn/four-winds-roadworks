package dev.fourwinds.roads.rammer;

import com.mojang.brigadier.CommandDispatcher;
import dev.fourwinds.roads.FourWinds;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.CommandAccess;
import dev.fourwinds.roads.config.RoadConfigCommand;
import dev.fourwinds.roads.travel.RoadLocate;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;

/**
 * The operator switch is saved per world. Turning it on can't restore tools that {@link PlainServer} skipped
 * registering at startup.
 */
public final class RammerSwitch {
    static final String NAME = FourWinds.ID + "_rammers";
    private static final String KEY = "commands.fourwindsroadworks.rammers.";
    private static volatile boolean off;

    private RammerSwitch() {}

    static boolean off() { return off; }

    static void load(MinecraftServer server) { off = ToolApi.loadSwitch(server); }
    static void unload() { off = false; }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("fourwinds").then(Commands.literal("rammers")
                .requires(CommandAccess.OPERATOR)
                .executes(context -> report(context.getSource()))
                .then(Commands.literal("on").executes(context -> set(context.getSource(), false)))
                .then(Commands.literal("off").executes(context -> set(context.getSource(), true)))));
        RoadLocate.register(dispatcher);
        RoadConfigCommand.register(dispatcher);
    }

    private static int report(CommandSourceStack source) {
        String which = !RoadLaying.TOOLS.get() ? "settings" : PlainServer.ON ? "restart" : off ? "off" : "on";
        ToolApi.reply(source, RoadGame.translated(KEY + which), false);
        return off ? 0 : 1;
    }

    private static int set(CommandSourceStack source, boolean turnOff) {
        ToolApi.saveSwitch(source.getServer(), turnOff);
        off = turnOff;
        RammerLog.line(source.getTextName() + " turned the rammers " + (turnOff ? "off" : "on"));
        ToolApi.reply(source, RoadGame.translated(KEY + (turnOff ? "off" : "on")), true);
        if (!RoadLaying.TOOLS.get()) ToolApi.reply(source, RoadGame.translated(KEY + "settings"), false);
        else if (PlainServer.ON) ToolApi.reply(source, RoadGame.translated(KEY + "restart"), false);
        return 1;
    }
}
