package dev.fourwinds.roads;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.server.MinecraftServer;

/**
 * {@code /fourwinds rammers on|off}, for operators (permission level 2): stops every rammer on the server at once, for
 * as long as it takes, and is kept with the world ({@code data/fourwindsroadworks_rammers.dat}). {@code /fourwinds
 * rammers} tells which it is. The settings file's {@code roadTools=false} stops them for good.
 */
final class RammerSwitch {
    static final String NAME = FourWinds.ID + "_rammers";
    private static final String KEY = "commands.fourwindsroadworks.rammers.";
    private static volatile boolean off;

    private RammerSwitch() {}

    static boolean off() { return off; }

    static void load(MinecraftServer server) { off = ToolApi.loadSwitch(server); }
    static void unload() { off = false; }

    static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("fourwinds").then(Commands.literal("rammers")
                .requires(ToolApi::operator)
                .executes(context -> report(context.getSource()))
                .then(Commands.literal("on").executes(context -> set(context.getSource(), false)))
                .then(Commands.literal("off").executes(context -> set(context.getSource(), true)))));
    }

    private static int report(CommandSourceStack source) {
        String which = !RoadLaying.TOOLS.get() ? "settings" : off ? "off" : "on";
        ToolApi.reply(source, RoadGame.translated(KEY + which), false);
        return off ? 0 : 1;
    }

    private static int set(CommandSourceStack source, boolean turnOff) {
        ToolApi.saveSwitch(source.getServer(), turnOff);
        off = turnOff;
        RammerLog.line(source.getTextName() + " turned the rammers " + (turnOff ? "off" : "on"));
        ToolApi.reply(source, RoadGame.translated(KEY + (turnOff ? "off" : "on")), true);
        if (!RoadLaying.TOOLS.get()) ToolApi.reply(source, RoadGame.translated(KEY + "settings"), false);
        return 1;
    }
}
