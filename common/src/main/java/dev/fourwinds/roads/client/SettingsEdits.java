package dev.fourwinds.roads.client;

import dev.fourwinds.roads.gen.RoadPatterns;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Keep edits local until Done. {@link #lines} converts them to ordered arguments for {@code /fourwinds config}.
 */
final class SettingsEdits {
    static final String WHITELIST = "placesWhitelist", ALLOWED = "placesAllowed";
    static final String PLACES_OFF = "placesOff", PLACES_EXTRA = "placesExtra", ROADS = "roads";
    static final String SHARE = "crossroadsShare", LINKS = "extraLinks";
    /** Leave room for the slash and command prefix within Minecraft's 256-character limit. */
    private static final int LINE = 220;

    final SettingsData data;
    final Map<String, String> values = new LinkedHashMap<>();
    final List<String> off, allowed, extra;
    boolean roadsConfirmed;
    String saveAs;

    SettingsEdits(SettingsData data) {
        this.data = data;
        for (var key : data.keys)
            values.put(key.name(), key.value());
        allowed = new ArrayList<>(entries(values.get(ALLOWED)));
        off = new ArrayList<>(entries(values.get(PLACES_OFF)));
        extra = new ArrayList<>(entries(values.get(PLACES_EXTRA)));
    }

    static List<String> entries(String text) {
        var out = new ArrayList<String>();
        if (text != null)
            for (String e : text.split(","))
                if (!e.isBlank()) out.add(e.trim());
        return out;
    }

    String value(String name) { return values.get(name); }

    boolean changed(String name) {
        var key = data.byName.get(name);
        return key != null && !Objects.equals(key.value(), values.get(name));
    }

    boolean fixed(SettingsData.Key key) {
        return key.world() && data.explored && !key.stoppable();
    }

    void set(String name, String text) { if (values.containsKey(name)) values.put(name, text); }

    /** Restore unsaved choices when the player reopens settings during world creation. */
    void restore(Map<String, String> chosen) {
        chosen.forEach(this::set);
        if (chosen.containsKey(ALLOWED)) {
            allowed.clear();
            allowed.addAll(entries(chosen.get(ALLOWED)));
        }
        if (chosen.containsKey(PLACES_OFF)) {
            off.clear();
            off.addAll(entries(chosen.get(PLACES_OFF)));
        }
        if (chosen.containsKey(PLACES_EXTRA)) {
            extra.clear();
            extra.addAll(entries(chosen.get(PLACES_EXTRA)));
        }
    }

    /** One-based density step, or zero for a custom combination of crossroads and extra links. */
    int density() {
        String share = values.get(SHARE), links = values.get(LINKS);
        for (int i = 0; i < data.density.size(); i++) {
            int[] d = data.density.get(i);
            if (String.valueOf(d[0]).equals(share) && String.valueOf(d[1]).equals(links)) return i + 1;
        }
        return 0;
    }

    void density(int step) {
        int[] d = data.density.get(Math.max(1, Math.min(data.density.size(), step)) - 1);
        set(SHARE, String.valueOf(d[0]));
        set(LINKS, String.valueOf(d[1]));
    }

    /**
     * Fill missing generation keys from their defaults.
     * Keep the current block pattern unless the preset supplies one.
     */
    Map<String, String> state(SettingsData.Preset preset) {
        var out = new LinkedHashMap<String, String>();
        for (var key : data.keys)
            if (!key.now() && (!key.name().equals(PatternTab.KEY) || preset.values().containsKey(PatternTab.KEY)))
                out.put(key.name(), preset.values().getOrDefault(key.name(), key.fallback()));
        return out;
    }

    SettingsData.Preset preset() {
        for (var p : data.presets) {
            boolean same = true;
            for (var e : state(p).entrySet()) {
                String now = e.getKey().equals(ALLOWED) ? String.join(",", allowed)
                        : e.getKey().equals(PLACES_OFF) ? String.join(",", off)
                                : e.getKey().equals(PLACES_EXTRA) ? String.join(",", extra)
                                        : values.get(e.getKey());
                if (!e.getValue().equals(now)) {
                    same = false;
                    break;
                }
            }
            if (same) return p;
        }
        return null;
    }

    /** Preserve the network of an explored world when applying a preset. */
    void apply(SettingsData.Preset preset) {
        for (var e : state(preset).entrySet()) {
            var key = data.byName.get(e.getKey());
            if (key == null || (key.world() && data.explored)) continue;
            if (key.name().equals(PLACES_OFF)) {
                off.clear();
                off.addAll(entries(e.getValue()));
            } else if (key.name().equals(ALLOWED)) {
                allowed.clear();
                allowed.addAll(entries(e.getValue()));
            } else if (key.name().equals(PLACES_EXTRA)) {
                extra.clear();
                extra.addAll(entries(e.getValue()));
            } else
                values.put(key.name(), e.getValue());
        }
    }

    boolean whitelist() { return Boolean.parseBoolean(value(WHITELIST)); }

    List<String> filter() { return whitelist() ? allowed : off; }

    /** A whole mod or tag takes precedence over an individual selection. */
    String listedBy(SettingsData.Structure s) {
        var list = filter();
        if (list.contains(s.mod())) return s.mod();
        for (String tag : s.tags())
            if (list.contains(tag)) return tag;
        return list.contains(s.id()) ? s.id() : null;
    }

    boolean connects(SettingsData.Structure s) { return (listedBy(s) != null) == whitelist(); }

    void toggle(String entry) {
        if (!filter().remove(entry)) filter().add(entry);
    }

    private List<String> original(String name) {
        var key = data.byName.get(name);
        return entries(key == null ? null : key.value());
    }

    private void changes(List<String> out, boolean include) {
        var before = original(include ? ALLOWED : PLACES_OFF);
        var after = include ? allowed : off;
        for (String e : before)
            if (!after.contains(e)) out.add((include ? "places off " : "places on ") + e);
        for (String e : after)
            if (!before.contains(e)) out.add((include ? "places on " : "places off ") + e);
    }

    private static boolean list(String name) {
        return name.equals(ALLOWED) || name.equals(PLACES_OFF) || name.equals(PLACES_EXTRA);
    }

    boolean any() {
        if (roadsConfirmed || saveAs != null) return true;
        for (var key : data.keys)
            if (!list(key.name()) && changed(key.name())) return true;
        return !off.equals(original(PLACES_OFF)) || !allowed.equals(original(ALLOWED))
                || !extra.equals(original(PLACES_EXTRA));
    }

    List<String> lines() {
        var out = new ArrayList<String>();
        // "places on/off" edits the currently active list. Flush the old list before switching modes.
        if (changed(WHITELIST)) changes(out, !whitelist());
        var line = new StringBuilder();
        String confirm = null;
        for (var key : data.keys) {
            String name = key.name();
            if (list(name) || name.equals(PatternTab.KEY) || !changed(name)) continue;
            if (name.equals(ROADS) && data.explored) {
                if (roadsConfirmed) confirm = "confirm " + ROADS + " " + values.get(ROADS);
                continue;
            }
            String pair = name + "=" + values.get(name);
            if (line.length() > 0 && line.length() + 1 + pair.length() > LINE) {
                out.add("apply " + line);
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(pair);
        }
        if (line.length() > 0) out.add("apply " + line);
        if (confirm != null) out.add(confirm);
        if (changed(PatternTab.KEY)) {
            // Send one block replacement per command to stay within the length limit.
            var before = RoadPatterns.entries(data.byName.get(PatternTab.KEY).value());
            var after = RoadPatterns.entries(values.get(PatternTab.KEY));
            for (String from : before.keySet())
                if (!after.containsKey(from)) out.add("pattern " + from + "=");
            after.forEach((from, to) -> { if (!to.equals(before.get(from))) out.add("pattern " + from + "=" + to); });
        }
        var oldExtra = original(PLACES_EXTRA);
        for (String e : oldExtra)
            if (!extra.contains(e)) out.add("places remove " + id(e));
        for (String e : extra)
            if (!oldExtra.contains(e))
                out.add("places add " + (e.startsWith("village=") ? "village " : "landmark ") + id(e));
        changes(out, whitelist());
        if (saveAs != null) out.add("preset save " + saveAs);
        return out;
    }

    Map<String, String> all() {
        var out = new LinkedHashMap<>(values);
        if (out.containsKey(ALLOWED)) out.put(ALLOWED, String.join(",", allowed));
        if (out.containsKey(PLACES_OFF)) out.put(PLACES_OFF, String.join(",", off));
        if (out.containsKey(PLACES_EXTRA)) out.put(PLACES_EXTRA, String.join(",", extra));
        return out;
    }

    /** Strip the village= or landmark= prefix before comparing structure ids and tags. */
    static String id(String entry) {
        int eq = entry.indexOf('=');
        return eq < 0 ? entry : entry.substring(eq + 1);
    }
}
