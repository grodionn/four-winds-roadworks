package dev.fourwinds.roads.client;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Client view of the format written by {@code dev.fourwinds.roads.config.SettingsSheet}. */
final class SettingsData {
    record Key(String name, String kind, String tier, String type, String value, String fallback, double min,
            double max,
            List<String> choices, boolean stoppable, String section, String comment) {
        boolean world() { return kind.equals("WORLD"); }

        boolean now() { return kind.equals("NOW"); }

        boolean basic() { return tier.equals("BASIC"); }
    }

    record Preset(String name, boolean builtIn, Map<String, String> values) {}

    record Structure(String mod, String id, List<String> tags) {}

    final boolean world, explored;
    final String file;
    final List<Key> keys = new ArrayList<>();
    final Map<String, Key> byName = new LinkedHashMap<>();
    final List<int[]> density = new ArrayList<>();
    int standardDensity = 3;
    final List<Preset> presets = new ArrayList<>();
    /** At the title screen there's no world registry to populate the structure list. */
    final Map<String, List<Structure>> byMod = new TreeMap<>();
    final Set<String> allIds = new HashSet<>();

    private SettingsData(boolean world, boolean explored, String file) {
        this.world = world;
        this.explored = explored;
        this.file = file;
    }

    static SettingsData parse(String text) {
        SettingsData data = null;
        for (String line : text.split("\n")) {
            if (line.isEmpty()) continue;
            String[] f = line.split("\t", -1);
            for (int i = 0; i < f.length; i++)
                f[i] = unescape(f[i]);
            switch (f[0]) {
                case "V" -> {
                    if (!f[1].equals("1")) throw new IllegalArgumentException("sheet version " + f[1]);
                }
                case "H" -> data = new SettingsData(f[1].equals("world"), f[2].equals("1"), f[3]);
                case "K" -> {
                    need(data);
                    var key = new Key(f[1], f[2], f[3], f[4], f[5], f[6], number(f[7]), number(f[8]),
                            f[9].isEmpty() ? List.of() : Arrays.asList(f[9].split(",")), f[10].equals("1"), f[11],
                            f[12]);
                    data.keys.add(key);
                    data.byName.put(key.name(), key);
                }
                case "D" -> {
                    need(data);
                    for (String step : f[1].split(";")) {
                        String[] p = step.split(",");
                        data.density.add(new int[]{Integer.parseInt(p[0]), Integer.parseInt(p[1])});
                    }
                    data.standardDensity = Integer.parseInt(f[2]);
                }
                case "P" -> {
                    need(data);
                    var values = new LinkedHashMap<String, String>();
                    if (!f[3].isEmpty())
                        for (String pair : f[3].split(";")) {
                            int eq = pair.indexOf('=');
                            if (eq > 0) values.put(pair.substring(0, eq), pair.substring(eq + 1));
                        }
                    data.presets.add(new Preset(f[1], f[2].equals("1"), values));
                }
                case "S" -> {
                    need(data);
                    data.byMod.computeIfAbsent(f[1], k -> new ArrayList<>())
                            .add(new Structure(f[1], f[2],
                                    f[3].isEmpty() ? List.of() : Arrays.asList(f[3].split(","))));
                }
                case "A" -> {
                    need(data);
                    data.allIds.add(f[1]);
                }
                default -> {
                } // Ignore records added by newer servers.
            }
        }
        need(data);
        return data;
    }

    private static void need(SettingsData data) {
        if (data == null) throw new IllegalArgumentException("no header");
    }

    private static double number(String text) {
        if (text.isEmpty()) return 0;
        return Double.parseDouble(text);
    }

    private static String unescape(String text) {
        if (text.indexOf('\\') < 0) return text;
        var out = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\' && i + 1 < text.length()) {
                char n = text.charAt(++i);
                out.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else
                out.append(c);
        }
        return out.toString();
    }
}
