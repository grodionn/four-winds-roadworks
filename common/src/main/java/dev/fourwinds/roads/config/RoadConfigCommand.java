package dev.fourwinds.roads.config;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import dev.fourwinds.roads.PlainServer;
import dev.fourwinds.roads.RoadApi;
import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.gen.RoadSwaps;
import dev.fourwinds.roads.network.Places;
import dev.fourwinds.roads.network.VillageAccess;
import dev.fourwinds.roads.rammer.ToolApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

/**
 * The settings screen and {@code /fourwinds config} use the same commands.
 * Local changes go through {@link Reply}. A remote client reads the server's
 * settings through command suggestions and submits changes with {@code apply}.
 */
public final class RoadConfigCommand {
    private static final String KEY = "commands.fourwindsroadworks.config.";
    // Only send the sheet for this exact argument so normal tab completion stays usable.
    static final String SHEET_ASK = "~";
    // Minecraft limits a suggestion to 32,767 characters.
    private static final int SHEET_PART = 30000;
    // The Basic density control updates two advanced settings together.
    static final String DENSITY = "networkDensity";
    // Keys without a section appear under "other".
    private static final Map<String, List<String>> SECTIONS = new LinkedHashMap<>();
    static {
        SECTIONS.put("roads",
                List.of("roads", "styles", "newLooks", "roadPattern", "roadsAndRoofs", "waysideBuilds", "wildScenes",
                        "switchbacks", "onwardRoads", "forgottenRoads", "modPlaces", "mergeRoads", "tidyJunctions",
                        "naturalRoutes", "scenicRoutes", "gentleClimbs", "landformDetours", "bridgeLandmarks",
                        "trackWidth", "trackBlock", "laneWidth", "laneBlock", "trunkWidth", "trunkBlock",
                        "waterCrossings", "bridgeClearance"));
        SECTIONS.put("network", List.of("crossroadsShare", "extraLinks", "imperialShare", "placesWhitelist",
                "placesAllowed", "placesOff", "placesExtra"));
        SECTIONS.put("roadside",
                List.of("villageGates", "roadSignposts", "avenues", "vergePlants", "roadsideInns", "crossroadsWells",
                        "noticeBoards", "waysideShrines",
                        "passCairns", "caravanCamps", "outpostWarnings"));
        SECTIONS.put("lights",
                List.of("roadLights", "roadLightDensity", "roadLightsOnTracks", "roadLightsOnLanes",
                        "roadLightsOnHighways",
                        "roadLightsAtBridges", "roadLightsAtCrossroads"));
        SECTIONS.put("travel",
                List.of("roadSpeedBonus", "roadAdvancements", "roadTraders", "roadTraderBoost", "locateForEveryone",
                        "playerSignposts"));
        SECTIONS.put("maps",
                List.of("roadMaps", "roadMapScale", "roadMapPrice", "roadMapFromTrader",
                        "roadMapFromCartographer", "roadMapCartographerLevel"));
        SECTIONS.put("rammers", List.of("roadTools", "roadToolLog", "roadToolBudget", "roadToolSlowdown",
                "roadToolEarthworks", "roadToolStraightEarthworks", "roadToolPaving"));
        SECTIONS.put("preview", List.of("previewNewWorlds", "previewOnServer"));
    }

    private RoadConfigCommand() {}

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        var config = Commands.literal("config").requires(CommandAccess.OPERATOR)
                .executes(context -> overview(Reply.of(context.getSource())));
        config.then(Commands.literal("basic")
                .executes(context -> list(Reply.of(context.getSource()), RoadConfig.Tier.BASIC)));
        config.then(Commands.literal("advanced")
                .executes(context -> list(Reply.of(context.getSource()), RoadConfig.Tier.ADVANCED)));
        for (String section : sectionNames())
            config.then(Commands.literal(section).executes(context -> show(Reply.of(context.getSource()), section)));
        config.then(Commands.literal("set").then(Commands.argument("key", CommandAccess.word())
                .then(Commands.argument("value", CommandAccess.text())
                        .executes(context -> set(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "key"),
                                StringArgumentType.getString(context, "value"), false)))));
        config.then(Commands.literal("confirm").then(Commands.argument("key", CommandAccess.word())
                .then(Commands.argument("value", CommandAccess.word())
                        .executes(context -> set(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "key"),
                                StringArgumentType.getString(context, "value"), true)))));
        config.then(Commands.literal("apply").then(Commands.argument("values", CommandAccess.text())
                .executes(context -> applyValues(Reply.of(context.getSource()),
                        StringArgumentType.getString(context, "values")))));
        config.then(Commands.literal("pattern").then(Commands.argument("entry", CommandAccess.text())
                .executes(context -> pattern(Reply.of(context.getSource()),
                        StringArgumentType.getString(context, "entry")))));
        config.then(Commands.literal("sheet").executes(context -> sheetNote(Reply.of(context.getSource())))
                .then(Commands.argument("part", CommandAccess.word())
                        .suggests(CommandAccess.settings())
                        .executes(context -> sheetNote(Reply.of(context.getSource())))));
        config.then(Commands.literal("preset").executes(context -> presets(Reply.of(context.getSource())))
                .then(Commands.literal("apply").then(Commands.argument("name", CommandAccess.word())
                        .executes(context -> apply(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "name"), false))))
                .then(Commands.literal("default").then(Commands.argument("name", CommandAccess.word())
                        .executes(context -> apply(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "name"), true))))
                .then(Commands.literal("save").then(Commands.argument("name", CommandAccess.word())
                        .executes(context -> save(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "name"))))));
        config.then(Commands.literal("places").executes(context -> places(Reply.of(context.getSource())))
                .then(Commands.literal("mod").then(Commands.argument("mod", CommandAccess.word())
                        .executes(context -> placesOf(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "mod")))))
                .then(Commands.literal("off").then(Commands.argument("entry", CommandAccess.text())
                        .executes(context -> off(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "entry"), true))))
                .then(Commands.literal("on").then(Commands.argument("entry", CommandAccess.text())
                        .executes(context -> off(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "entry"), false))))
                .then(Commands.literal("add")
                        .then(Commands.literal("village")
                                .then(Commands.argument("entry", CommandAccess.text())
                                        .executes(context -> add(Reply.of(context.getSource()),
                                                StringArgumentType.getString(context, "entry"), false))))
                        .then(Commands.literal("landmark")
                                .then(Commands.argument("entry", CommandAccess.text())
                                        .executes(context -> add(Reply.of(context.getSource()),
                                                StringArgumentType.getString(context, "entry"), true)))))
                .then(Commands.literal("remove").then(Commands.argument("entry", CommandAccess.text())
                        .executes(context -> remove(Reply.of(context.getSource()),
                                StringArgumentType.getString(context, "entry"))))));
        dispatcher.register(Commands.literal("fourwinds").then(config));
    }

    private static List<String> sectionNames() {
        var names = new ArrayList<>(SECTIONS.keySet());
        names.add("other");
        return names;
    }

    static String section(String name) {
        for (var e : SECTIONS.entrySet())
            if (e.getValue().contains(name)) return e.getKey();
        return "other";
    }

    private static List<RoadConfig.Key<?>> keys(String section) {
        var out = new ArrayList<RoadConfig.Key<?>>();
        if (section.equals("other")) {
            for (var key : RoadConfig.all())
                if (SECTIONS.values().stream().noneMatch(list -> list.contains(key.name))) out.add(key);
        } else {
            for (String name : SECTIONS.get(section)) {
                var key = RoadConfig.named(name);
                if (key != null) out.add(key);
            }
        }
        return out;
    }

    private static boolean explored() {
        var world = WorldSettings.current();
        return world != null && world.explored();
    }

    private static MutableComponent grey(MutableComponent text) { return text.withStyle(ChatFormatting.GRAY); }

    private static int overview(Reply out) {
        String preset = SettingsPresets.current();
        Component presetName = preset == null ? RoadGame.translated(KEY + "custom") : presetName(preset);
        boolean world = WorldSettings.current() != null;
        out.ok(RoadGame.translated(KEY + (world ? "overview" : "overview_template"), presetName,
                densityName(SettingsPresets.density())), false);
        if (world) out.ok(grey(RoadGame.translated(KEY + (explored() ? "network_fixed" : "network_open"))), false);
        MutableComponent line = RoadGame.literal("");
        for (String part : List.of("basic", "advanced", "preset", "places"))
            line.append(ToolApi.click(RoadGame.translated(KEY + "part." + part), "/fourwinds config " + part, true,
                    RoadGame.literal("/fourwinds config " + part))).append(" ");
        out.ok(line, false);
        return 1;
    }

    private static int list(Reply out, RoadConfig.Tier tier) {
        out.ok(RoadGame.translated(KEY + (tier == RoadConfig.Tier.BASIC ? "basic_title" : "advanced_title")), false);
        if (tier == RoadConfig.Tier.BASIC) {
            out.ok(densityLine(), false);
            MutableComponent line = RoadGame.literal(" ");
            line.append(ToolApi.click(RoadGame.translated(KEY + "part.preset"), "/fourwinds config preset", true,
                    RoadGame.literal("/fourwinds config preset")));
            line.append(" ").append(ToolApi.click(RoadGame.translated(KEY + "part.places"), "/fourwinds config places",
                    true, RoadGame.literal("/fourwinds config places")));
            out.ok(line, false);
        } else
            out.ok(grey(RoadGame.translated(KEY + "advanced_note")), false);
        for (String section : sectionNames())
            for (var key : keys(section))
                if (key.tier == tier) out.ok(line(key), false);
        file(out);
        return 1;
    }

    private static int show(Reply out, String section) {
        out.ok(RoadGame.translated(KEY + "title", section), false);
        if (section.equals("network")) out.ok(densityLine(), false);
        for (var key : keys(section))
            out.ok(line(key), false);
        file(out);
        return 1;
    }

    private static void file(Reply out) {
        var world = WorldSettings.current();
        out.ok(grey(RoadGame.translated(KEY + "file",
                (world != null ? world.file() : RoadConfig.file()).toAbsolutePath().normalize().toString())), false);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static Component line(RoadConfig.Key key) {
        Object value = key.get();
        MutableComponent line = RoadGame.literal(" ");
        line.append(ToolApi.hover(RoadGame.literal(key.name), RoadGame.literal(key.comment)));
        String shown = key.format(value);
        line.append(RoadGame.literal(" = " + (shown.isEmpty() ? "-" : shown) + " "));
        boolean fixed = key.kind == RoadConfig.Kind.WORLD && explored() && !key.stoppable();
        if (!fixed) {
            if (key instanceof RoadConfig.Text text && text.choices().isEmpty()) {
                String command = key == RoadConfig.PLACES_OFF || key == RoadConfig.PLACES_EXTRA
                        || key == RoadConfig.PLACES_ALLOWED ? "/fourwinds config places"
                                : "/fourwinds config set " + key.name + " " + shown;
                line.append(ToolApi.click(RoadGame.translated(KEY + "edit"), command,
                        key == RoadConfig.PLACES_OFF || key == RoadConfig.PLACES_EXTRA,
                        RoadGame.literal(command))).append(" ");
            } else
                for (String option : options(key, value))
                    line.append(ToolApi.click(RoadGame.literal(label(key, option)),
                            "/fourwinds config set " + key.name + " " + option, true,
                            RoadGame.translated(KEY + "to", key.name, option))).append(" ");
        }
        line.append(kind(key));
        return line;
    }

    private static Component kind(RoadConfig.Key<?> key) {
        String name = switch (key.kind) {
            case NOW -> "now";
            case PLACES -> "places";
            case WORLD -> !explored() ? "world" : key.stoppable() ? "stoppable" : "fixed";
        };
        return ToolApi.hover(grey(RoadGame.translated(KEY + "kind." + name)),
                RoadGame.translated(KEY + "kind." + name + ".hint"));
    }

    private static Component densityLine() {
        int step = SettingsPresets.density();
        MutableComponent line = RoadGame.literal(" ");
        line.append(ToolApi.hover(RoadGame.literal(DENSITY), RoadGame.translated(KEY + "density.hint")));
        line.append(RoadGame.literal(" = ")).append(densityName(step)).append(RoadGame.literal(" "));
        if (!explored()) {
            int base = step == 0 ? SettingsPresets.STANDARD_DENSITY : step;
            if (step == 0 || base > 1) line
                    .append(ToolApi.click(RoadGame.literal("-"),
                            "/fourwinds config set " + DENSITY + " " + (step == 0 ? base : base - 1), true,
                            RoadGame.translated(KEY + "to", DENSITY, densityName(step == 0 ? base : base - 1))))
                    .append(" ");
            if (step != 0 && base < SettingsPresets.steps()) line.append(
                    ToolApi.click(RoadGame.literal("+"), "/fourwinds config set " + DENSITY + " " + (base + 1), true,
                            RoadGame.translated(KEY + "to", DENSITY, densityName(base + 1))))
                    .append(" ");
        }
        line.append(ToolApi.hover(grey(RoadGame.translated(KEY + "kind." + (explored() ? "fixed" : "world"))),
                RoadGame.translated(KEY + "kind." + (explored() ? "fixed" : "world") + ".hint")));
        return line;
    }

    private static Component densityName(int step) {
        return RoadGame.translated(KEY + (step == 0 ? "custom" : "density." + step));
    }

    private static Component presetName(String name) {
        return SettingsPresets.builtIn(name) ? RoadGame.translated(SettingsPresets.label(name))
                : RoadGame.literal(name);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static List<String> options(RoadConfig.Key key, Object value) {
        var out = new ArrayList<String>();
        if (key instanceof RoadConfig.Flag)
            out.add(String.valueOf(!(Boolean) value));
        else if (key instanceof RoadConfig.Whole whole) {
            int step = Math.max(1, Math.round((whole.max - whole.min) / (whole.max - whole.min >= 50 ? 10f : 40f)));
            int v = (Integer) value;
            if (v > whole.min) out.add(String.valueOf(Math.max(whole.min, v - step)));
            if (v < whole.max) out.add(String.valueOf(Math.min(whole.max, v + step)));
        } else if (key instanceof RoadConfig.Decimal decimal) {
            double step = (decimal.max - decimal.min) / 20;
            double v = (Double) value;
            if (v > decimal.min) out.add(number(Math.max(decimal.min, v - step)));
            if (v < decimal.max) out.add(number(Math.min(decimal.max, v + step)));
        } else
            for (String choice : (List<String>) key.choices())
                if (!choice.equals(key.format(value))) out.add(choice);
        return out;
    }

    private static String number(double v) {
        return String.format(Locale.ROOT, "%.2f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
    }

    private static String label(RoadConfig.Key<?> key, String option) {
        if (key instanceof RoadConfig.Flag) return option.equals("true") ? "on" : "off";
        return option;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int set(Reply out, String name, String text, boolean confirmed) {
        if (name.equals(DENSITY)) return density(out, text);
        RoadConfig.Key key = RoadConfig.named(name);
        if (key == null) {
            out.fail(RoadGame.translated(KEY + "unknown", name));
            return 0;
        }
        var outcome = RoadConfig.set(key, text, confirmed);
        String shown = key.canonical(text) == null ? text : key.canonical(text);
        if (outcome.done())
            RoadConfig.info("Settings: " + out.name() + " set " + key.name + "=" + shown + " (" + outcome + ")");
        return report(out, key, shown, outcome);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int report(Reply out, RoadConfig.Key key, String text, RoadConfig.Outcome outcome) {
        switch (outcome) {
            case NOW -> {
                out.ok(RoadGame.translated(KEY + "set_now", key.name, text), true);
                if (PlainServer.restartFor(key))
                    out.ok(RoadGame.translated("commands.fourwindsroadworks.rammers.restart"), false);
            }
            case NEW_PLACES -> out.ok(RoadGame.translated(KEY + "set_places", key.name, text), true);
            case PLANNED_AGAIN -> out.ok(RoadGame.translated(KEY + "set_planned", key.name, text), true);
            case STOPPED ->
                out.ok(RoadGame.translated(KEY + (resumes(key, text) ? "set_resumed" : "set_stopped"), key.name, text),
                        true);
            case TEMPLATE -> out.ok(RoadGame.translated(KEY + "set_template", key.name, text), true);
            case UNCHANGED -> out.ok(RoadGame.translated(KEY + "unchanged", key.name, text), false);
            case FIXED -> {
                String now = key.format(key.get());
                out.fail(RoadGame.translated(KEY + "fixed", key.name, now.isEmpty() ? "-" : now));
            }
            case CONFIRM -> {
                out.ok(RoadGame.translated(KEY + (resumes(key, text) ? "confirm_resume" : "confirm"), key.name, text),
                        false);
                out.ok(ToolApi.click(RoadGame.translated(KEY + "confirm.button"),
                        "/fourwinds config confirm " + key.name + " " + text, true,
                        RoadGame.translated(KEY + "to", key.name, text)), false);
            }
            case INVALID -> out.fail(RoadGame.translated(KEY + "invalid", key.name, text, key.hint()));
            case FAILED -> out.fail(RoadGame.translated(KEY + "failed", key.name));
        }
        return outcome.done() || outcome == RoadConfig.Outcome.UNCHANGED ? 1 : 0;
    }

    // Handle land explored while road generation was disabled.
    private static boolean resumes(RoadConfig.Key<?> key, String text) {
        return key.stoppable() && key instanceof RoadConfig.Flag && text.equals("true");
    }

    private static int density(Reply out, String text) {
        int step;
        try {
            step = Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            step = 0;
        }
        if (step < 1 || step > SettingsPresets.steps()) {
            out.fail(RoadGame.translated(KEY + "invalid", DENSITY, text,
                    "a whole number from 1 to " + SettingsPresets.steps()));
            return 0;
        }
        var applied = SettingsPresets.apply(SettingsPresets.density(step), false);
        if (!applied.fixed().isEmpty()) {
            out.fail(RoadGame.translated(KEY + "fixed", DENSITY, densityName(SettingsPresets.density())));
            return 0;
        }
        RoadConfig.info("Settings: " + out.name() + " set " + DENSITY + "=" + step);
        out.ok(RoadGame.translated(KEY + (WorldSettings.current() == null ? "set_template" : "set_planned"), DENSITY,
                densityName(step)), true);
        return 1;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static int applyValues(Reply out, String text) {
        var groups = new LinkedHashMap<RoadConfig.Outcome, List<String>>();
        int done = 0;
        for (String pair : text.trim().split("\\s+")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            RoadConfig.Key key = eq < 1 ? null : RoadConfig.named(pair.substring(0, eq));
            if (key == null) {
                out.fail(RoadGame.translated(KEY + "unknown", eq < 1 ? pair : pair.substring(0, eq)));
                continue;
            }
            String value = pair.substring(eq + 1);
            var outcome = RoadConfig.set(key, value, false);
            String shown = key.canonical(value) == null ? value : key.canonical(value);
            if (outcome.done()) {
                done++;
                RoadConfig.info("Settings: " + out.name() + " set " + key.name + "=" + shown + " (" + outcome + ")");
            }
            if (outcome == RoadConfig.Outcome.INVALID)
                out.fail(RoadGame.translated(KEY + "invalid", key.name, value, key.hint()));
            else
                groups.computeIfAbsent(outcome, k -> new ArrayList<>())
                        .add(key.name + "=" + (shown.isEmpty() ? "-" : shown));
        }
        for (var e : groups.entrySet()) {
            String list = String.join(", ", e.getValue());
            switch (e.getKey()) {
                case NOW -> out.ok(RoadGame.translated(KEY + "apply.now", list), true);
                case NEW_PLACES -> out.ok(RoadGame.translated(KEY + "apply.places", list), true);
                case PLANNED_AGAIN -> out.ok(RoadGame.translated(KEY + "apply.planned", list), true);
                case TEMPLATE -> out.ok(RoadGame.translated(KEY + "apply.template", list), true);
                case STOPPED -> out.ok(RoadGame.translated(KEY + "apply.planned", list), true);
                case FIXED -> out.fail(RoadGame.translated(KEY + "apply.fixed", list));
                case CONFIRM -> out.fail(RoadGame.translated(KEY + "apply.confirm", list));
                case FAILED -> out.fail(RoadGame.translated(KEY + "failed", list));
                case UNCHANGED, INVALID -> {
                }
            }
        }
        if (groups.isEmpty() && done == 0) out.ok(RoadGame.translated(KEY + "apply.none"), false);
        return done > 0 ? 1 : 0;
    }

    private static int pattern(Reply out, String entry) {
        var now = RoadSwaps.entries(RoadConfig.ROAD_PATTERN.get());
        String text = entry.trim();
        if (text.endsWith("="))
            now.remove(text.substring(0, text.length() - 1).replace("/minecraft:", "/"));
        else {
            var added = RoadSwaps.entries(text);
            if (added.isEmpty() || RoadSwaps.of(text) == RoadSwaps.NONE) {
                out.fail(RoadGame.translated(KEY + "invalid", RoadConfig.ROAD_PATTERN.name, text,
                        "country/road/block=block"));
                return 0;
            }
            now.putAll(added);
        }
        return set(out, RoadConfig.ROAD_PATTERN.name, RoadSwaps.text(now), false);
    }

    private static int sheetNote(Reply out) {
        out.ok(RoadGame.translated(KEY + "sheet"), false);
        return 1;
    }

    // Prefix each piece so the game sorts the suggestions back into transfer order.
    static CompletableFuture<Suggestions> sheet(Reply out, SuggestionsBuilder builder) {
        if (!builder.getRemaining().equals(SHEET_ASK)) return builder.buildFuture();
        String text = SettingsSheet.write(out);
        int part = 0;
        for (int i = 0; i < text.length(); i += SHEET_PART)
            builder.suggest(String.format(Locale.ROOT, "%04d;", part++)
                    + text.substring(i, Math.min(text.length(), i + SHEET_PART)));
        return builder.buildFuture();
    }

    /** A local screen sends only the arguments after {@code /fourwinds config}. */
    public static int line(Reply out, String line) {
        String[] w = line.trim().split("\\s+", 4);
        String rest = w.length > 2 ? line.trim().split("\\s+", 3)[2] : "";
        switch (w[0]) {
            case "apply":
                return applyValues(out, line.trim().substring(5));
            case "confirm":
                return w.length == 3 ? set(out, w[1], w[2], true) : 0;
            case "preset":
                if (w.length == 3 && w[1].equals("save")) return save(out, w[2]);
                return w.length == 3 && w[1].equals("apply") ? apply(out, w[2], false) : 0;
            case "pattern":
                return w.length == 2 ? pattern(out, w[1]) : 0;
            case "density":
                return w.length == 2 ? density(out, w[1]) : 0;
            case "places":
                if (w.length < 3) return 0;
                switch (w[1]) {
                    case "off":
                        return off(out, rest, true);
                    case "on":
                        return off(out, rest, false);
                    case "remove":
                        return remove(out, rest);
                    case "add":
                        return w.length == 4 ? add(out, w[3], w[2].equals("landmark")) : 0;
                    default:
                        return 0;
                }
            default:
                return 0;
        }
    }

    private static int presets(Reply out) {
        out.ok(RoadGame.translated(KEY + "preset.title"), false);
        String current = SettingsPresets.current();
        boolean world = WorldSettings.current() != null;
        for (String name : SettingsPresets.all().keySet()) {
            MutableComponent line = RoadGame.literal(name.equals(current) ? " > " : "   ");
            line.append(presetName(name)).append(RoadGame.literal(" "));
            if (world) line.append(ToolApi.click(RoadGame.translated(KEY + "preset.apply"),
                    "/fourwinds config preset apply " + name, true,
                    RoadGame.literal("/fourwinds config preset apply " + name))).append(" ");
            line.append(ToolApi.click(RoadGame.translated(KEY + "preset.default"),
                    "/fourwinds config preset default " + name, true,
                    RoadGame.literal("/fourwinds config preset default " + name)));
            out.ok(line, false);
        }
        out.ok(grey(RoadGame.translated(KEY + "preset.save.hint")), false);
        return 1;
    }

    private static int apply(Reply out, String name, boolean template) {
        var preset = SettingsPresets.all().get(name);
        if (preset == null) {
            out.fail(RoadGame.translated(KEY + "preset.unknown", name));
            return 0;
        }
        var applied = SettingsPresets.apply(SettingsPresets.state(preset), template);
        RoadConfig.info("Settings: " + out.name() + " applied the preset " + name + (template ? " to new worlds" : "")
                + ": " + applied.taken());
        out.ok(RoadGame.translated(
                KEY + (template || WorldSettings.current() == null ? "preset.applied_template" : "preset.applied"),
                presetName(name), String.valueOf(applied.taken().size())), true);
        if (!applied.fixed().isEmpty())
            out.ok(RoadGame.translated(KEY + "preset.kept", String.join(", ", applied.fixed())), false);
        if (!applied.failed().isEmpty())
            out.fail(RoadGame.translated(KEY + "failed", String.join(", ", applied.failed())));
        return 1;
    }

    private static int save(Reply out, String name) {
        var file = SettingsPresets.save(name);
        if (file == null) {
            out.fail(RoadGame.translated(KEY + "preset.save_failed", name));
            return 0;
        }
        out.ok(RoadGame.translated(KEY + "preset.saved", name, file.toAbsolutePath().normalize().toString()), false);
        return 1;
    }

    static Map<String, List<String>> placesByMod(Reply out) {
        var registry = RoadApi.registry(out.server().registryAccess(), RoadApi.STRUCTURE);
        var byMod = new TreeMap<String, List<String>>();
        var groups = new ArrayList<>(List.of(Places.members(registry, VillageAccess.DESTINATIONS),
                Places.members(registry, VillageAccess.LANDMARKS),
                Places.members(registry, VillageAccess.RUINS)));
        if (RoadConfig.MOD_PLACES.get()) {
            groups.add(Places.members(registry, VillageAccess.MOD_DESTINATIONS));
            groups.add(Places.members(registry, VillageAccess.MOD_LANDMARKS));
            groups.add(Places.members(registry, VillageAccess.MOD_RUINS));
        }
        for (String e : Places.entries(RoadConfig.PLACES_EXTRA.get()))
            groups.add(Places.named(registry, Places.extra(e).entry()));
        for (var group : groups)
            for (var holder : group)
                holder.unwrapKey().map(RoadGame::keyId).ifPresent(id -> {
                    var list = byMod.computeIfAbsent(id.getNamespace(), k -> new ArrayList<>());
                    if (!list.contains(id.toString())) list.add(id.toString());
                });
        for (var list : byMod.values())
            list.sort(null);
        return byMod;
    }

    private static Places.Choice offNow(Reply out) {
        return Places.readChoice(RoadApi.registry(out.server().registryAccess(), RoadApi.STRUCTURE));
    }

    private static int places(Reply out) {
        var byMod = placesByMod(out);
        var off = offNow(out);
        boolean fixed = explored();
        out.ok(RoadGame.translated(KEY + "places.title"), false);
        if (byMod.isEmpty()) out.ok(grey(RoadGame.translated(KEY + "places.none")), false);
        for (var e : byMod.entrySet()) {
            String mod = e.getKey();
            int on = 0;
            for (String id : e.getValue())
                if (!off.off(id)) on++;
            MutableComponent line = RoadGame.literal(" ");
            line.append(ToolApi.click(RoadGame.literal(mod), "/fourwinds config places mod " + mod, true,
                    RoadGame.translated(KEY + "places.of", mod)));
            line.append(RoadGame.literal(" ")).append(
                    RoadGame.translated(KEY + "places.count", String.valueOf(on), String.valueOf(e.getValue().size())));
            if (!fixed) {
                boolean whole = off.mods().contains(mod) != off.whitelist();
                line.append(RoadGame.literal(" "))
                        .append(ToolApi.click(RoadGame.translated(KEY + (whole ? "places.on" : "places.off")),
                                "/fourwinds config places " + (whole ? "on " : "off ") + mod, true,
                                RoadGame.literal("/fourwinds config places " + (whole ? "on " : "off ") + mod)));
            }
            out.ok(line, false);
        }
        var extra = Places.entries(RoadConfig.PLACES_EXTRA.get());
        if (!extra.isEmpty()) {
            out.ok(RoadGame.translated(KEY + "places.added"), false);
            for (String entry : extra) {
                MutableComponent line = RoadGame.literal("  " + entry + " ");
                if (!fixed) line.append(ToolApi.click(RoadGame.translated(KEY + "places.remove"),
                        "/fourwinds config places remove " + Places.extra(entry).entry(), true,
                        RoadGame.literal("/fourwinds config places remove " + Places.extra(entry).entry())));
                out.ok(line, false);
            }
        }
        if (fixed)
            out.ok(grey(RoadGame.translated(KEY + "kind.fixed.hint")), false);
        else
            out.ok(grey(RoadGame.translated(KEY + "places.add.hint")), false);
        return 1;
    }

    private static int placesOf(Reply out, String mod) {
        var list = placesByMod(out).get(mod);
        if (list == null) {
            out.fail(RoadGame.translated(KEY + "places.unknown", mod));
            return 0;
        }
        var off = offNow(out);
        boolean fixed = explored();
        out.ok(RoadGame.translated(KEY + "places.of", mod), false);
        for (String id : list) {
            boolean isOff = off.off(id);
            MutableComponent line = RoadGame.literal(" " + id + " = ")
                    .append(RoadGame.translated(KEY + (isOff ? "places.is_off" : "places.is_on")))
                    .append(RoadGame.literal(" "));
            if (!fixed) {
                if (off.mods().contains(mod))
                    line.append(grey(RoadGame.translated("fourwindsroadworks.settings.places.whole")));
                else
                    line.append(ToolApi.click(RoadGame.translated(KEY + (isOff ? "places.on" : "places.off")),
                            "/fourwinds config places " + (isOff ? "on " : "off ") + id, true,
                            RoadGame.literal("/fourwinds config places " + (isOff ? "on " : "off ") + id)));
            }
            out.ok(line, false);
        }
        return 1;
    }

    // "on" always means connect. In whitelist mode this adds to the list, otherwise it removes an exclusion.
    private static int off(Reply out, String entry, boolean leaveOut) {
        String e = entry.trim();
        boolean whitelist = RoadConfig.PLACES_WHITELIST.get();
        var filter = whitelist ? RoadConfig.PLACES_ALLOWED : RoadConfig.PLACES_OFF;
        var entries = new ArrayList<>(Places.entries(filter.get()));
        if (leaveOut != whitelist) {
            if (out.server() != null && !knownPlace(out, e)) {
                out.fail(RoadGame.translated(KEY + "places.unknown", e));
                return 0;
            }
            if (!entries.contains(e)) entries.add(e);
        } else if (!entries.remove(e)) {
            out.fail(RoadGame.translated(KEY + "places.not_listed", e));
            return 0;
        }
        return setList(out, filter, entries);
    }

    private static boolean knownPlace(Reply out, String e) {
        if (!e.startsWith("#") && !e.contains(":")) return placesByMod(out).containsKey(e);
        return !Places.named(RoadApi.registry(out.server().registryAccess(), RoadApi.STRUCTURE), e).isEmpty();
    }

    private static int add(Reply out, String entry, boolean landmark) {
        String e = entry.trim();
        if (out.server() != null
                && Places.named(RoadApi.registry(out.server().registryAccess(), RoadApi.STRUCTURE), e).isEmpty()) {
            out.fail(RoadGame.translated(KEY + "places.unknown", e));
            return 0;
        }
        var entries = new ArrayList<String>();
        for (String old : Places.entries(RoadConfig.PLACES_EXTRA.get()))
            if (!Places.extra(old).entry().equals(e)) entries.add(old);
        entries.add((landmark ? "landmark=" : "village=") + e);
        return setList(out, RoadConfig.PLACES_EXTRA, entries);
    }

    private static int remove(Reply out, String entry) {
        String e = entry.trim();
        var entries = new ArrayList<String>();
        boolean found = false;
        for (String old : Places.entries(RoadConfig.PLACES_EXTRA.get())) {
            if (Places.extra(old).entry().equals(e))
                found = true;
            else
                entries.add(old);
        }
        if (!found) {
            out.fail(RoadGame.translated(KEY + "places.not_listed", e));
            return 0;
        }
        return setList(out, RoadConfig.PLACES_EXTRA, entries);
    }

    private static int setList(Reply out, RoadConfig.Text key, List<String> entries) {
        String text = String.join(",", entries);
        var outcome = RoadConfig.set(key, text, false);
        if (outcome.done())
            RoadConfig.info("Settings: " + out.name() + " set " + key.name + "=" + text + " (" + outcome + ")");
        return report(out, key, text.isEmpty() ? "-" : text, outcome);
    }
}
