package dev.fourwinds.roads.config;

import com.mojang.brigadier.CommandDispatcher;
import dev.fourwinds.roads.rammer.RammerSwitch;
import java.nio.file.Files;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SuggestionBox;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;

public final class CommandAccessCheck {
    private CommandAccessCheck() {}

    public static void run() throws java.io.IOException {
        var folder = Files.createTempDirectory(java.nio.file.Path.of("."), "commands-");
        var config = folder.resolve("server.properties");
        System.setProperty("fourwinds.configFile", config.toString());
        try {
            var commands = new CommandDispatcher<CommandSourceStack>();
            RammerSwitch.register(commands);
            // A plain Brigadier predicate used to throw here, before the server finished starting.
            SuggestionBox.fromFullTree(commands);
            var root = commands.getRoot().getChild("fourwinds");
            PermissionSet operator = Permissions.COMMANDS_GAMEMASTER::equals;
            for (boolean allow : new boolean[]{false, true, false}) {
                if (!RoadConfig.setTemplate(RoadConfig.LOCATE_FOR_EVERYONE, Boolean.toString(allow)))
                    throw new AssertionError("Could not set locateForEveryone to " + allow);
                for (String verb : java.util.List.of("config", "rammers", "locate")) {
                    var rule = (PermissionProviderCheck<?>) root.getChild(verb).getRequirement();
                    assert rule.test().check(operator) : verb;
                    assert rule.test().check(PermissionSet.NO_PERMISSIONS) == (allow && verb.equals("locate")) : verb;
                }
            }
        } finally {
            System.clearProperty("fourwinds.configFile");
            Files.deleteIfExists(config);
            Files.deleteIfExists(folder);
        }
    }
}
