package dev.fourwinds.roads.config;

import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.network.Places;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Tab-separated records shared by the local screen and remote command suggestions. Keep field order in sync
 * with the client reader in SettingsData.
 * V and H identify the format and world. K describes a key, D the density steps and P a preset. S lists road
 * destinations with their filter tags. A lists all known structures so the screen can validate additions.
 */
final class SettingsSheet {
    static final int VERSION = 1;

    private SettingsSheet() {}

    @SuppressWarnings({"unchecked", "rawtypes"})
    static String write(Reply out) {
        var lines = new StringBuilder();
        line(lines, "V", String.valueOf(VERSION));
        var world = WorldSettings.current();
        line(lines, "H", world != null ? "world" : "template", world != null && world.explored() ? "1" : "0",
                (world != null ? world.file() : RoadConfig.file()).toAbsolutePath().normalize().toString());
        for (RoadConfig.Key key : RoadConfig.all()) {
            String type, min = "", max = "";
            if (key instanceof RoadConfig.Flag)
                type = "flag";
            else if (key instanceof RoadConfig.Whole whole) {
                type = "whole";
                min = String.valueOf(whole.min);
                max = String.valueOf(whole.max);
            } else if (key instanceof RoadConfig.Decimal decimal) {
                type = "decimal";
                min = String.valueOf(decimal.min);
                max = String.valueOf(decimal.max);
            } else
                type = "text";
            line(lines, "K", key.name, key.kind.name(), key.tier.name(), type, key.format(key.get()),
                    key.format(key.fallback), min, max,
                    String.join(",", (List<String>) key.choices()), key.stoppable() ? "1" : "0",
                    RoadConfigCommand.section(key.name), key.comment);
        }
        var steps = new ArrayList<String>();
        for (int i = 1; i <= SettingsPresets.steps(); i++) {
            var d = SettingsPresets.density(i);
            steps.add(d.get(RoadConfig.CROSSROADS_SHARE.name) + "," + d.get(RoadConfig.EXTRA_LINKS.name));
        }
        line(lines, "D", String.join(";", steps), String.valueOf(SettingsPresets.STANDARD_DENSITY));
        for (var e : SettingsPresets.all().entrySet()) {
            var pairs = new ArrayList<String>();
            for (var v : new TreeMap<>(e.getValue()).entrySet())
                pairs.add(v.getKey() + "=" + v.getValue());
            line(lines, "P", e.getKey(), SettingsPresets.builtIn(e.getKey()) ? "1" : "0", String.join(";", pairs));
        }
        if (out.server() != null) places(lines, out);
        return lines.toString();
    }

    // Include tags from both destination filters so switching modes doesn't lose the other selection.
    private static void places(StringBuilder lines, Reply out) {
        var registry = RoadApi.registry(out.server().registryAccess(), RoadApi.STRUCTURE);
        var tagsOf = new LinkedHashMap<String, List<String>>();
        for (String entry : Places.entries(RoadConfig.PLACES_OFF.get() + "," + RoadConfig.PLACES_ALLOWED.get())) {
            if (!entry.startsWith("#")) continue;
            for (var h : Places.named(registry, entry))
                h.unwrapKey().map(RoadGame::keyId)
                        .ifPresent(id -> tagsOf.computeIfAbsent(id.toString(), k -> new ArrayList<>()).add(entry));
        }
        for (Map.Entry<String, List<String>> mod : RoadConfigCommand.placesByMod(out).entrySet())
            for (String id : mod.getValue())
                line(lines, "S", mod.getKey(), id, String.join(",", tagsOf.getOrDefault(id, List.of())));
        var all = new ArrayList<String>();
        for (Object id : registry.keySet())
            all.add(id.toString());
        all.sort(null);
        for (String id : all)
            line(lines, "A", id);
    }

    private static void line(StringBuilder lines, String... fields) {
        for (int i = 0; i < fields.length; i++) {
            if (i > 0) lines.append('\t');
            lines.append(escape(fields[i]));
        }
        lines.append('\n');
    }

    static String escape(String text) {
        if (text == null) return "";
        return text.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "");
    }
}
