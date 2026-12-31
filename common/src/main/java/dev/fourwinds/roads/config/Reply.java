package dev.fourwinds.roads.config;

import dev.fourwinds.roads.rammer.ToolApi;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;

/**
 * Send the same settings result to chat or back to the settings screen. At the title screen there's no server
 * to query for structures.
 */
public interface Reply {
    /** Set {@code broadcast} to notify the other operators. */
    void ok(Component text, boolean broadcast);

    void fail(Component text);

    String name();

    /** The server of the open world, or null at the title screen. */
    MinecraftServer server();

    static Reply of(CommandSourceStack source) {
        return new Reply() {
            @Override
            public void ok(Component text, boolean broadcast) { ToolApi.reply(source, text, broadcast); }

            @Override
            public void fail(Component text) { ToolApi.fail(source, text); }

            @Override
            public String name() { return source.getTextName(); }

            @Override
            public MinecraftServer server() { return source.getServer(); }
        };
    }

    static Reply to(String name, MinecraftServer server, Consumer<Component> lines) {
        return new Reply() {
            @Override
            public void ok(Component text, boolean broadcast) { lines.accept(text); }

            @Override
            public void fail(Component text) { lines.accept(text); }

            @Override
            public String name() { return name; }

            @Override
            public MinecraftServer server() { return server; }
        };
    }
}
