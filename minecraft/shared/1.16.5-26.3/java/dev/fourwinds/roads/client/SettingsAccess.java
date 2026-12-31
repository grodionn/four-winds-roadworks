package dev.fourwinds.roads.client;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.FormattedText;

final class SettingsAccess {
    private SettingsAccess() {}

    static SettingsRemote.Query parse(ClientPacketListener connection, String input) {
        var commands = connection.getCommands();
        var result = commands.parse(input, connection.getSuggestionsProvider());
        return new SettingsRemote.Query(commands.getRoot(), () -> commands.getCompletionSuggestions(result));
    }

    static String plain(FormattedText text) { return text.getString(); }
}
