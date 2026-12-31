package dev.fourwinds.roads.config;

import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import dev.fourwinds.roads.rammer.ToolApi;
import java.util.function.Predicate;
import net.minecraft.commands.CommandSourceStack;

public final class CommandAccess {
    public static final Predicate<CommandSourceStack> OPERATOR = ToolApi::operator;
    public static final Predicate<CommandSourceStack> LOCATE =
            source -> RoadConfig.LOCATE_FOR_EVERYONE.get() || ToolApi.operator(source);

    private CommandAccess() {}

    static ArgumentType<String> word() { return StringArgumentType.word(); }

    static ArgumentType<String> text() { return StringArgumentType.greedyString(); }

    static SuggestionProvider<CommandSourceStack> settings() {
        return (context, builder) -> RoadConfigCommand.sheet(Reply.of(context.getSource()), builder);
    }
}
