package dev.fourwinds.roads;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

/**
 * {@code /fourwinds rammers on|off}, for operators (permission level 2): stops every rammer on the server at once, for
 * as long as it takes, and is kept with the world. {@code /fourwinds rammers} tells which it is. The settings file's
 * {@code roadTools=false} stops them for good.
 */
final class RammerSwitch extends SavedData {
    private static final String NAME = FourWinds.ID + "_rammers";
    private static final String KEY = "commands.fourwindsroadworks.rammers.";
    private static volatile boolean off;
    private boolean savedOff;

    static boolean off() { return off; }

    static void load(MinecraftServer server) { off = of(server).savedOff; }
    static void unload() { off = false; }

    private static RammerSwitch of(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(RammerSwitch::new, RammerSwitch::read, null), NAME);
    }

    private static RammerSwitch read(CompoundTag tag, HolderLookup.Provider registries) {
        var data = new RammerSwitch();
        data.savedOff = tag.getBoolean("off");
        return data;
    }

    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putBoolean("off", savedOff);
        return tag;
    }

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("fourwinds").then(Commands.literal("rammers")
                .requires(source -> source.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .executes(context -> report(context.getSource()))
                .then(Commands.literal("on").executes(context -> set(context.getSource(), false)))
                .then(Commands.literal("off").executes(context -> set(context.getSource(), true)))));
    }

    private static int report(CommandSourceStack source) {
        String which = !RoadLaying.TOOLS.get() ? "settings" : off ? "off" : "on";
        source.sendSuccess(() -> Component.translatable(KEY + which), false);
        return off ? 0 : 1;
    }

    private static int set(CommandSourceStack source, boolean turnOff) {
        var data = of(source.getServer());
        data.savedOff = turnOff;
        data.setDirty();
        off = turnOff;
        RammerLog.line(source.getTextName() + " turned the rammers " + (turnOff ? "off" : "on"));
        source.sendSuccess(() -> Component.translatable(KEY + (turnOff ? "off" : "on")), true);
        if (!RoadLaying.TOOLS.get()) source.sendSuccess(() -> Component.translatable(KEY + "settings"), false);
        return 1;
    }
}
