package dev.fourwinds.roads.config;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import com.mojang.serialization.MapCodec;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.suggestions.ServerOnlyCustomSuggestion;
import net.minecraft.server.permissions.PermissionCheck;
import net.minecraft.server.permissions.PermissionProviderCheck;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.server.permissions.Permissions;

public final class CommandAccess {
    public static final PermissionProviderCheck<CommandSourceStack> OPERATOR =
            Commands.hasPermission(new PermissionCheck.Require(Permissions.COMMANDS_GAMEMASTER));
    public static final PermissionProviderCheck<CommandSourceStack> LOCATE = Commands.hasPermission(new Locate());

    private CommandAccess() {}

    static ArgumentType<String> word() { return StringArgument.word(); }

    static ArgumentType<String> text() { return StringArgument.greedyString(); }

    static SuggestionProvider<CommandSourceStack> settings() {
        ServerOnlyCustomSuggestion request = (server, context, builder) -> {
            if (!OPERATOR.test().check(context.getSource().permissions())) return builder.buildFuture();
            return RoadConfigCommand.sheet(Reply.to("server settings", server, ignored -> {}), builder);
        };
        return request.toBrigadier();
    }

    // Minecraft converts the command tree to suggestions before world settings load. A plain predicate
    // cannot be converted, and freezing the value here would ignore later changes to locateForEveryone.
    private static final class Locate implements PermissionCheck {
        @Override
        public boolean check(PermissionSet source) {
            return OPERATOR.test().check(source) || RoadConfig.LOCATE_FOR_EVERYONE.get();
        }

        @Override
        public MapCodec<Locate> codec() { return MapCodec.unit(this); }
    }
}
