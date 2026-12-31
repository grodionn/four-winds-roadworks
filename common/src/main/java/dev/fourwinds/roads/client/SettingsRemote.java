package dev.fourwinds.roads.client;

import com.mojang.brigadier.suggestion.Suggestion;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.tree.CommandNode;
import dev.fourwinds.roads.config.SettingsLink;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;

/**
 * Request the settings through vanilla command suggestions for {@code /fourwinds config sheet ~}. This works
 * across loaders and uses the command's operator check.
 */
final class SettingsRemote {
    static final class Refused extends RuntimeException {
        private static final long serialVersionUID = 1L;

        final String reason;

        Refused(String reason) {
            super(reason, null, false, false);
            this.reason = reason;
        }
    }

    private SettingsRemote() {}

    record Query(CommandNode<?> root, Supplier<CompletableFuture<Suggestions>> suggestions) {}

    static CompletableFuture<String> ask(Minecraft mc) {
        var connection = mc.getConnection();
        if (connection == null) return refused("failed");
        var request = SettingsAccess.parse(connection, SettingsLink.COMMAND + "sheet " + SettingsLink.SHEET_ASK);
        var root = request.root().getChild("fourwinds");
        if (root == null) return refused("none");
        var config = root.getChild("config");
        if (config == null) return refused("operator");
        if (config.getChild("sheet") == null) return refused("old");
        return request.suggestions().get().thenApply(SettingsRemote::join);
    }

    // Suggestions can arrive out of order. Sort by the four-digit prefix before removing it.
    private static String join(Suggestions suggestions) {
        var parts = new ArrayList<String>();
        for (Suggestion s : suggestions.getList()) {
            String text = s.getText();
            if (text.length() > 5 && text.charAt(4) == ';') parts.add(text);
        }
        if (parts.isEmpty()) throw new Refused("failed");
        parts.sort(null);
        var out = new StringBuilder();
        for (String part : parts)
            out.append(part, 5, part.length());
        return out.toString();
    }

    private static CompletableFuture<String> refused(String reason) {
        var out = new CompletableFuture<String>();
        out.completeExceptionally(new Refused(reason));
        return out;
    }
}
