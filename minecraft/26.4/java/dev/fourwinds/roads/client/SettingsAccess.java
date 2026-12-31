package dev.fourwinds.roads.client;

import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.FormattedText;

final class SettingsAccess {
    private SettingsAccess() {}

    static SettingsRemote.Query parse(ClientPacketListener connection, String input) {
        var result = connection.commandSuggestions().parse(input, connection.getSuggestionsProvider());
        return new SettingsRemote.Query(result.parseResults().getContext().getRootNode(), result::computeSuggestions);
    }

    static String plain(FormattedText text) { return text.getString(Integer.MAX_VALUE); }
}
