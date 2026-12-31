package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.SettingsLink;
import dev.fourwinds.roads.preview.WorldPreview;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.DoubleConsumer;
import java.util.function.DoubleFunction;
import java.util.regex.Pattern;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/**
 * Edit settings locally until the player presses Done. SettingsScreen supplies the Minecraft widgets for each
 * version. The active mode determines where to read the settings and where to send the edits.
 */
public abstract class SettingsCore extends Screen {
    /**
     * NEW_WORLD uses the create-world screen's choices. PREVIEW already has a server waiting for a decision.
     */
    public enum Mode { TEMPLATE, WORLD, SERVER, NEW_WORLD, PREVIEW }

    private enum Tab { BASIC, ADVANCED, PATTERN, PLACES }

    static final String T = "fourwindsroadworks.settings.", C = "commands.fourwindsroadworks.config.";
    private static final List<String> SECTIONS = List.of("roads", "network", "roadside", "lights", "travel", "maps",
            "rammers", "preview", "other");
    private static final Set<String> PERCENT = Set.of("crossroadsShare", "extraLinks", "imperialShare");
    private static final Set<String> SHARE = Set.of("roadSpeedBonus", "forgottenRoads");
    private static final Set<String> TIMES = Set.of("roadLightDensity", "roadTraderBoost");
    private static final Pattern PRESET_NAME = Pattern.compile("[A-Za-z0-9_-]{1,32}");
    private static final Pattern ID = Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final int ROW = 24, LINE = 11, HIGH = 20, WHITE = 0xFFFFFFFF, GREY = 0xFFA0A0A0, RED = 0xFFFF5555;
    private static final long PATIENCE = 15000;

    protected final Screen parent;
    final Mode mode;
    private SettingsData data;
    private SettingsEdits edits;
    private Component problem;
    private boolean asking;
    private long askedAt;
    private Tab tab = Tab.BASIC;
    private int page;
    private String mod;
    private boolean naming;
    private String name = "", adding = "";
    private Component nameProblem, addProblem;
    private AbstractWidget presetButton;
    private int pages = 1;
    private static final String AUTOTEST = System.getProperty("fourwinds.settings.autotest", "");
    private int autoStep;
    private long autoAt;
    protected final List<Label> labels = new ArrayList<>();

    protected record Label(Component text, int x, int y, int color, boolean centered) {}

    /** Inventory icon. Higher z values put overlapping blocks in front. */
    protected record Icon(ItemStack stack, int x, int y, int z, int scale) {}

    protected record Mark(int x, int y, int size, int color) {}

    protected final List<Icon> icons = new ArrayList<>();
    protected final List<Mark> marks = new ArrayList<>();
    private final PatternTab pattern = new PatternTab(this);

    SettingsEdits edits() { return edits; }

    net.minecraft.client.gui.Font font() { return font; }

    void label(Component text, int x, int y, int color, boolean centered) {
        labels.add(new Label(text, x, y, color, centered));
    }

    void icon(Block block, int x, int y, int z, int scale) {
        var stack = new ItemStack(block);
        if (!stack.isEmpty()) icons.add(new Icon(stack, x, y, z, scale));
    }

    void mark(int x, int y, int size, int color) { marks.add(new Mark(x, y, size, color)); }

    protected abstract void focus(EditBox box);

    private interface Cell { AbstractWidget make(int x, int y, int w); }

    private record Row(Component heading, int color, Cell left, Cell right, Cell wide) {}

    protected SettingsCore(Screen parent, Mode mode) {
        super(RoadGame.translated(T + "title"));
        this.parent = parent;
        this.mode = mode;
    }

    public static Screen open(Screen parent) {
        return new SettingsScreen(parent, mode(net.minecraft.client.Minecraft.getInstance(), false));
    }

    public static Screen forNewWorld(Screen parent) { return new SettingsScreen(parent, Mode.NEW_WORLD); }

    static Mode mode(net.minecraft.client.Minecraft mc, boolean creating) {
        if (mc.level == null) return creating ? Mode.NEW_WORLD : Mode.TEMPLATE;
        return mc.getSingleplayerServer() != null ? Mode.WORLD : Mode.SERVER;
    }

    protected abstract AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press);

    protected abstract void tooltip(AbstractWidget widget, Component text);

    protected abstract <W extends AbstractWidget> W add(W widget);

    protected abstract void clear();

    /** Send the command without a leading slash. */
    protected abstract void command(String command);

    protected abstract void shot(String name);

    @Override
    protected void init() {
        if (data == null && problem == null && !asking) ask();
        rebuild();
    }

    private void ask() {
        asking = true;
        askedAt = System.currentTimeMillis();
        switch (mode) {
            case TEMPLATE, NEW_WORLD -> loaded(SettingsLink.sheet(null), null);
            case WORLD -> {
                MinecraftServer server = minecraft.getSingleplayerServer();
                server.submit(() -> SettingsLink.sheet(server))
                        .whenComplete((text, error) -> minecraft.execute(() -> loaded(text, error)));
            }
            case SERVER -> SettingsRemote.ask(minecraft)
                    .whenComplete((text, error) -> minecraft.execute(() -> loaded(text, error)));
            // The server thread is waiting for the preview decision.
            // Asking it to handle a command here would deadlock.
            case PREVIEW -> loaded(WorldPreview.shown == null ? null : SettingsLink.sheet(WorldPreview.shown.server),
                    WorldPreview.shown == null ? new IllegalStateException("no preview") : null);
        }
    }

    private void loaded(String text, Throwable error) {
        if (!asking) return;
        asking = false;
        if (error != null) {
            Throwable cause = error.getCause() != null ? error.getCause() : error;
            problem = RoadGame
                    .translated(T + "remote." + (cause instanceof SettingsRemote.Refused r ? r.reason : "failed"));
        } else
            try {
                data = SettingsData.parse(text);
                edits = new SettingsEdits(data);
                var chosen = mode == Mode.NEW_WORLD ? SettingsLink.chosenForNewWorld() : null;
                if (chosen != null) edits.restore(chosen);
            } catch (RuntimeException e) {
                problem = RoadGame.translated(T + "remote.unreadable");
            }
        rebuild();
    }

    @Override
    public void tick() {
        super.tick();
        if (mode != Mode.PREVIEW) beat();
    }

    /**
     * Minecraft doesn't tick screens during world creation. Use the render callback to drive the settings
     * screen while the preview is open.
     */
    protected final void frame() {
        if (mode == Mode.PREVIEW) beat();
    }

    private void beat() {
        if (asking && System.currentTimeMillis() - askedAt > PATIENCE) {
            asking = false;
            problem = RoadGame.translated(T + "remote.silent");
            rebuild();
        }
        if (presetButton != null) presetButton.setMessage(presetText());
        if (tab == Tab.PATTERN && data != null) pattern.tick();
        if (!AUTOTEST.isEmpty()) autotest();
    }

    // Use -Dfourwinds.settings.autotest=shots to capture each tab. The change variant also presses Done so the
    // test can inspect the saved settings.
    private void autotest() {
        if (autoStep < 0 || data == null && problem == null) return;
        long now = System.currentTimeMillis();
        if (autoAt == 0) autoAt = now;
        if (now - autoAt < 1500) return;
        autoAt = now;
        String m = mode.name().toLowerCase(Locale.ROOT);
        if (data == null) {
            // Capture the refusal before returning to the parent screen.
            if (autoStep++ == 0) {
                shot("settings-" + m + "-0-refused");
                return;
            }
            SettingsLink.log("Settings autotest lines: refused, " + problem.getString());
            onClose();
            autoStep = -1;
            return;
        }
        switch (autoStep++) {
            case 0 -> shot("settings-" + m + "-1-basic");
            case 1 -> {
                tab = Tab.ADVANCED;
                page = 0;
                rebuild();
            }
            case 2 -> shot("settings-" + m + "-2-advanced");
            case 3 -> {
                tab = Tab.PLACES;
                page = 0;
                rebuild();
            }
            case 4 -> shot("settings-" + m + "-3-places");
            case 5 -> {
                if (!data.byMod.isEmpty()) {
                    mod = data.byMod.keySet().iterator().next();
                    rebuild();
                }
            }
            case 6 -> {
                if (!data.byMod.isEmpty()) shot("settings-" + m + "-4-mod");
            }
            case 7 -> {
                tab = Tab.BASIC;
                page = 0;
                mod = null;
                if (AUTOTEST.endsWith("change")) {
                    edits.set("roadsideInns", "false");
                    edits.set("roadSpeedBonus", "0.25");
                    if (!data.explored)
                        edits.density(2);
                    else if (mode == Mode.WORLD || mode == Mode.SERVER) {
                        edits.set("roads", "false");
                        edits.roadsConfirmed = true;
                    }
                }
                rebuild();
            }
            case 8 -> shot("settings-" + m + "-5-changed");
            case 9 -> {
                if (data.byName.containsKey(PatternTab.KEY)) {
                    tab = Tab.PATTERN;
                    pattern.show(0, 2, false, "");
                }
            }
            case 10 -> shot("settings-" + m + "-6-pattern");
            case 11 -> pattern.show(3, 1, false, "");
            case 12 -> shot("settings-" + m + "-7-pattern-dry");
            case 13 -> pattern.show(0, 2, true, "");
            case 14 -> shot("settings-" + m + "-8-pick");
            case 15 -> pattern.show(0, 2, true, "brick");
            case 16 -> shot("settings-" + m + "-9-search");
            case 17 -> {
                if (AUTOTEST.endsWith("change"))
                    pattern.take("bricks");
                else
                    pattern.show(0, 0, false, "");
            }
            case 18 -> shot("settings-" + m + "-10-replaced");
            case 19 -> {
                SettingsLink.log("Settings autotest lines: " + (edits.any() ? edits.lines() : "none"));
                if (AUTOTEST.endsWith("change"))
                    done();
                else
                    onClose();
                autoStep = -1;
            }
            default -> autoStep = -1;
        }
    }

    protected void rebuild() {
        clear();
        labels.clear();
        icons.clear();
        marks.clear();
        presetButton = null;
        layout();
    }

    private void layout() {
        int cx = width / 2;
        labels.add(new Label(RoadGame.translated(T + "title." + mode.name().toLowerCase(Locale.ROOT)), cx, 8, WHITE,
                true));
        if (data == null) {
            labels.add(new Label(problem != null ? problem : RoadGame.translated(T + "asking"), cx, height / 2 - 10,
                    problem != null ? RED : GREY, true));
            add(button(cx - 75, height - 28, 150, HIGH, RoadGame.translated("gui.back"), this::onClose));
            return;
        }
        labels.add(
                new Label(tab == Tab.PATTERN ? RoadGame.translated(T + (patterned() ? "pattern.note" : "pattern.off"))
                        : stateLine(), cx, 20, tab == Tab.PATTERN && !patterned() ? RED : GREY, true));

        var tabs = data.byName.containsKey(PatternTab.KEY) ? List.of(Tab.BASIC, Tab.ADVANCED, Tab.PATTERN, Tab.PLACES)
                : List.of(Tab.BASIC, Tab.ADVANCED, Tab.PLACES);
        int tw = Math.min(100, (width - 20) / tabs.size() - 4), tx = cx - (tabs.size() * (tw + 4) - 4) / 2;
        for (Tab t : tabs) {
            var b = add(button(tx, 32, tw, HIGH, RoadGame.translated(T + "tab." + t.name().toLowerCase(Locale.ROOT)),
                    () -> {
                        tab = t;
                        page = 0;
                        mod = null;
                        naming = false;
                        pattern.reset();
                        rebuild();
                    }));
            b.active = tab != t;
            tx += tw + 4;
        }
        if (tab == Tab.PATTERN) {
            pages = 1;
            pattern.layout(56, height - 32);
            ends(cx);
            return;
        }

        int col = Math.min(200, (width - 40) / 2), left = cx - col - 5, right = cx + 5;
        int top = 60, bottom = height - 58;
        var rows = naming ? namingRows() : switch (tab) {
            case BASIC -> basicRows();
            case ADVANCED, PATTERN -> advancedRows();
            case PLACES -> placesRows();
        };
        var lines = new ArrayList<List<Component>>();
        var starts = new ArrayList<Integer>();
        int used = 0;
        pages = 1;
        for (Row row : rows) {
            var text = new ArrayList<Component>();
            if (row.heading() != null)
                for (var line : font.getSplitter().splitLines(row.heading(), col * 2 + 10, Style.EMPTY))
                    text.add(RoadGame.literal(SettingsAccess.plain(line)));
            int h = row.heading() != null ? text.size() * LINE + 4 : ROW;
            // Keep each section heading with its first row, even when a translation wraps.
            int need = row.heading() != null ? h + ROW : h;
            if (used > 0 && used + need > bottom - top) {
                pages++;
                used = 0;
            }
            starts.add(pages - 1);
            lines.add(text);
            used += h;
        }
        page = Math.max(0, Math.min(pages - 1, page));
        int y = top;
        for (int i = 0; i < rows.size(); i++) {
            if (starts.get(i) != page) continue;
            Row row = rows.get(i);
            if (row.heading() != null) {
                if (y > top) y += 4;
                for (var line : lines.get(i)) {
                    labels.add(new Label(line, cx, y + 2, row.color(), true));
                    y += LINE;
                }
                continue;
            }
            if (row.wide() != null) place(row.wide(), left, y, col * 2 + 10);
            if (row.left() != null) place(row.left(), left, y, col);
            if (row.right() != null) place(row.right(), right, y, col);
            y += ROW;
        }
        if (pages > 1) {
            add(button(cx - 100, height - 52, 20, HIGH, RoadGame.literal("<"), () -> {
                page--;
                rebuild();
            })).active = page > 0;
            add(button(cx + 80, height - 52, 20, HIGH, RoadGame.literal(">"), () -> {
                page++;
                rebuild();
            })).active = page < pages - 1;
            labels.add(new Label(RoadGame.translated(T + "page", String.valueOf(page + 1), String.valueOf(pages)), cx,
                    height - 46, GREY, true));
        }
        ends(cx);
    }

    private void ends(int cx) {
        add(button(cx - 154, height - 28, 150, HIGH, RoadGame.translated("gui.done"), this::done));
        add(button(cx + 4, height - 28, 150, HIGH, RoadGame.translated("gui.cancel"), this::onClose));
    }

    // Both options are required for the generator to use custom patterns.
    private boolean patterned() {
        return !"false".equals(edits.value("newLooks")) && !"false".equals(edits.value("styles"));
    }

    private void place(Cell cell, int x, int y, int w) {
        var widget = cell.make(x, y, w);
        if (widget != null) add(widget);
    }

    protected boolean scrolled(double amount) {
        if (data == null || amount == 0) return false;
        if (tab == Tab.PATTERN) return pattern.scrolled(amount < 0 ? 1 : -1);
        int next = Math.max(0, Math.min(pages - 1, page + (amount < 0 ? 1 : -1)));
        if (next == page) return false;
        page = next;
        rebuild();
        return true;
    }

    private Component stateLine() {
        return switch (mode) {
            case TEMPLATE -> RoadGame.translated(T + "state.template");
            case NEW_WORLD -> RoadGame.translated(T + "state.new_world");
            default -> RoadGame.translated(C + (data.explored ? "network_fixed" : "network_open"));
        };
    }

    private List<Row> basicRows() {
        var rows = new ArrayList<Row>();
        Cell save = mode == Mode.NEW_WORLD ? null : (x, y, w) -> {
            var b = button(x, y, w, HIGH, edits.saveAs == null ? RoadGame.translated(T + "preset.save")
                    : RoadGame.translated(T + "preset.saving", edits.saveAs).withStyle(ChatFormatting.YELLOW), () -> {
                        naming = true;
                        name = edits.saveAs == null ? "" : edits.saveAs;
                        nameProblem = null;
                        rebuild();
                    });
            tooltip(b, RoadGame.translated(T + "preset.save.hint"));
            return b;
        };
        rows.add(new Row(null, 0, (x, y, w) -> {
            presetButton = button(x, y, w, HIGH, presetText(), this::nextPreset);
            tooltip(presetButton, RoadGame.translated(T + "preset.hint"));
            return presetButton;
        }, save, null));
        Cell places = (x, y, w) -> button(x, y, w, HIGH, RoadGame.translated(T + "places.open"), () -> {
            tab = Tab.PLACES;
            page = 0;
            mod = null;
            rebuild();
        });
        rows.add(new Row(null, 0, this::densityCell, places, null));
        keyRows(rows, true);
        return rows;
    }

    private List<Row> advancedRows() {
        var rows = new ArrayList<Row>();
        rows.add(new Row(RoadGame.translated(C + "advanced_note"), GREY, null, null, null));
        keyRows(rows, false);
        return rows;
    }

    private void keyRows(List<Row> rows, boolean basic) {
        for (String section : SECTIONS) {
            var cells = new ArrayList<Cell>();
            for (var key : data.keys) {
                if (!key.section().equals(section) || key.basic() != basic) continue;
                var cell = keyCell(key);
                if (cell != null) cells.add(cell);
            }
            if (cells.isEmpty()) continue;
            rows.add(new Row(RoadGame.translated(T + "section." + section), WHITE, null, null, null));
            for (int i = 0; i < cells.size(); i += 2)
                rows.add(new Row(null, 0, cells.get(i), i + 1 < cells.size() ? cells.get(i + 1) : null, null));
        }
    }

    private Cell keyCell(SettingsData.Key key) {
        return switch (key.type()) {
            case "flag" -> (x, y, w) -> {
                var b = button(x, y, w, HIGH, label(key), () -> flip(key));
                return finish(b, key);
            };
            case "whole", "decimal" -> key.max() > key.min() ? (x, y, w) -> {
                var s = new Slider(x, y, w, HIGH, position(key, edits.value(key.name())),
                        t -> label(key, fromSlider(key, t)), t -> edits.set(key.name(), fromSlider(key, t)));
                return finish(s, key);
            } : null;
            default -> key.choices().isEmpty() ? null : (x, y, w) -> {
                var b = button(x, y, w, HIGH, label(key), () -> {
                    var choices = key.choices();
                    int i = choices.indexOf(edits.value(key.name()));
                    edits.set(key.name(), choices.get((i + 1) % choices.size()));
                    rebuild();
                });
                return finish(b, key);
            };
        };
    }

    private AbstractWidget finish(AbstractWidget widget, SettingsData.Key key) {
        widget.active = !edits.fixed(key);
        tooltip(widget, tip(key));
        return widget;
    }

    private void flip(SettingsData.Key key) {
        String next = String.valueOf(!Boolean.parseBoolean(edits.value(key.name())));
        if (key.stoppable() && data.explored && !next.equals(key.value())) {
            Component title = RoadGame.translated(T + "confirm.title");
            Component text = RoadGame.translated(C + (next.equals("true") ? "confirm_resume" : "confirm"), key.name(),
                    next);
            SettingsGui.show(minecraft, new ConfirmScreen(yes -> {
                if (yes) {
                    edits.set(key.name(), next);
                    edits.roadsConfirmed = true;
                }
                SettingsGui.show(minecraft, this);
            }, title, text));
            return;
        }
        edits.set(key.name(), next);
        if (key.stoppable()) edits.roadsConfirmed = false;
        rebuild();
    }

    private Component presetText() {
        var preset = edits.preset();
        return RoadGame.translated("options.generic_value", RoadGame.translated(T + "preset"),
                preset == null ? RoadGame.translated(C + "custom") : presetName(preset));
    }

    private static Component presetName(SettingsData.Preset preset) {
        String key = "fourwindsroadworks.preset." + preset.name().toLowerCase(Locale.ROOT);
        return preset.builtIn() && Language.getInstance().has(key) ? RoadGame.translated(key)
                : RoadGame.literal(preset.name());
    }

    private void nextPreset() {
        var now = edits.preset();
        int i = now == null ? -1 : data.presets.indexOf(now);
        edits.apply(data.presets.get((i + 1) % data.presets.size()));
        rebuild();
    }

    private AbstractWidget densityCell(int x, int y, int w) {
        int steps = data.density.size();
        int now = edits.density();
        double at = now == 0 ? -1 : (now - 1) / (double) (steps - 1);
        var slider = new Slider(x, y, w, HIGH, Math.max(0, at), t -> {
            // The slider updates both underlying values before asking for its label.
            // Read the step from those values.
            int step = edits.density();
            MutableComponent value = RoadGame.translated(step == 0 ? C + "custom" : C + "density." + step);
            if (step != densityAtOpen()) value = value.withStyle(ChatFormatting.YELLOW);
            return RoadGame.translated("options.generic_value", RoadGame.translated(T + "density"), value);
        }, t -> edits.density(1 + (int) Math.round(t * (steps - 1))));
        slider.active = !data.explored;
        tooltip(slider, RoadGame.translated(C + "density.hint").append("\n")
                .append(RoadGame.translated(C + "kind." + (data.explored ? "fixed" : "world") + ".hint")
                        .withStyle(ChatFormatting.GRAY)));
        return slider;
    }

    private int densityAtOpen() {
        String share = data.byName.containsKey(SettingsEdits.SHARE) ? data.byName.get(SettingsEdits.SHARE).value() : "";
        String links = data.byName.containsKey(SettingsEdits.LINKS) ? data.byName.get(SettingsEdits.LINKS).value() : "";
        for (int i = 0; i < data.density.size(); i++)
            if (String.valueOf(data.density.get(i)[0]).equals(share)
                    && String.valueOf(data.density.get(i)[1]).equals(links))
                return i + 1;
        return 0;
    }

    private List<Row> namingRows() {
        var rows = new ArrayList<Row>();
        rows.add(new Row(RoadGame.translated(T + "preset.name"), WHITE, null, null, null));
        rows.add(new Row(null, 0, null, null, (x, y, w) -> {
            var box = new EditBox(font, x, y, w, HIGH, RoadGame.translated(T + "preset.name"));
            box.setMaxLength(32);
            box.setValue(name);
            box.setResponder(text -> name = text);
            return box;
        }));
        rows.add(new Row(null, 0,
                (x, y, w) -> button(x, y, w, HIGH, RoadGame.translated(T + "preset.save.button"), () -> {
                    String n = name.trim();
                    boolean builtIn = data.presets.stream().anyMatch(p -> p.builtIn() && p.name().equalsIgnoreCase(n));
                    if (!PRESET_NAME.matcher(n).matches() || builtIn) {
                        nameProblem = RoadGame.translated(C + "preset.save_failed", n);
                    } else {
                        edits.saveAs = n;
                        naming = false;
                    }
                    rebuild();
                }), (x, y, w) -> button(x, y, w, HIGH, RoadGame.translated("gui.cancel"), () -> {
                    naming = false;
                    rebuild();
                }), null));
        if (nameProblem != null) rows.add(new Row(nameProblem, RED, null, null, null));
        rows.add(new Row(RoadGame.translated(T + "preset.save.hint"), GREY, null, null, null));
        return rows;
    }

    private List<Row> placesRows() {
        var rows = new ArrayList<Row>();
        boolean fixed = data.explored;
        if (fixed) rows.add(new Row(RoadGame.translated(C + "kind.fixed.hint"), GREY, null, null, null));
        if (mod != null) {
            rows.add(new Row(null, 0, null, null,
                    (x, y, w) -> button(x, y, w, HIGH, RoadGame.translated(T + "places.back", mod), () -> {
                        mod = null;
                        page = 0;
                        rebuild();
                    })));
            var cells = new ArrayList<Cell>();
            for (var s : data.byMod.getOrDefault(mod, List.of()))
                cells.add((x, y, w) -> {
                    String by = edits.listedBy(s);
                    String path = s.id().substring(s.id().indexOf(':') + 1);
                    var b = button(x, y, w, HIGH, RoadGame.translated("options.generic_value", RoadGame.literal(path),
                            onOff(edits.connects(s))), () -> {
                                edits.toggle(s.id());
                                rebuild();
                            });
                    b.active = !fixed && (by == null || by.equals(s.id()));
                    tooltip(b,
                            by != null && !by.equals(s.id())
                                    ? (edits.whitelist() ? RoadGame.literal(s.id() + " (" + by + ")")
                                            : RoadGame.translated(T + "places.off_by", s.id(), by))
                                    : RoadGame.literal(s.id()));
                    return b;
                });
            for (int i = 0; i < cells.size(); i += 2)
                rows.add(new Row(null, 0, cells.get(i), i + 1 < cells.size() ? cells.get(i + 1) : null, null));
            return rows;
        }
        var mode = data.byName.get(SettingsEdits.WHITELIST);
        if (mode != null) rows.add(new Row(null, 0, null, null, keyCell(mode)));
        if (data.byMod.isEmpty())
            rows.add(new Row(RoadGame.translated(T + "places.no_registry"), GREY, null, null, null));
        else
            rows.add(new Row(RoadGame.translated(C + "places.title"), WHITE, null, null, null));
        for (var e : data.byMod.entrySet()) {
            String m = e.getKey();
            int on = 0;
            for (var s : e.getValue())
                if (edits.connects(s)) on++;
            int count = on;
            rows.add(new Row(null, 0, (x, y, w) -> {
                var b = button(x, y, w, HIGH,
                        RoadGame.literal(m + ": ").append(RoadGame.translated(C + "places.count", String.valueOf(count),
                                String.valueOf(e.getValue().size()))),
                        () -> {
                            mod = m;
                            page = 0;
                            rebuild();
                        });
                tooltip(b, RoadGame.translated(C + "places.of", m));
                return b;
            }, (x, y, w) -> {
                boolean whole = edits.filter().contains(m) == edits.whitelist();
                var b = button(x, y, w, HIGH, RoadGame.translated("options.generic_value",
                        RoadGame.translated(T + "places.whole"), onOff(whole)), () -> {
                            edits.toggle(m);
                            rebuild();
                        });
                b.active = !fixed;
                tooltip(b, RoadGame.translated(T + "places.whole.hint", m));
                return b;
            }, null));
        }
        var tags = new ArrayList<String>();
        for (String entry : edits.filter())
            if (entry.startsWith("#") || data.byMod.isEmpty()) tags.add(entry);
        if (!tags.isEmpty()) {
            var title = edits.whitelist() ? "fourwindsroadworks.setting.placesAllowed" : T + "places.tags";
            rows.add(new Row(RoadGame.translated(title), WHITE, null, null, null));
            for (String tag : tags)
                rows.add(entryRow(tag, () -> edits.filter().remove(tag), fixed));
        }
        if (!edits.extra.isEmpty()) {
            rows.add(new Row(RoadGame.translated(C + "places.added"), WHITE, null, null, null));
            for (String entry : new ArrayList<>(edits.extra))
                rows.add(entryRow(entry, () -> {
                    edits.extra.remove(entry);
                    if (edits.whitelist()) edits.allowed.remove(SettingsEdits.id(entry));
                }, fixed));
        }
        if (!fixed) {
            rows.add(new Row(RoadGame.translated(T + "places.add"), WHITE, null, null, null));
            rows.add(new Row(null, 0, (x, y, w) -> {
                var box = new EditBox(font, x, y, w, HIGH, RoadGame.translated(T + "places.add"));
                box.setMaxLength(200);
                box.setValue(adding);
                box.setResponder(text -> adding = text);
                tooltip(box, RoadGame.translated(T + "places.add.hint"));
                return box;
            }, (x, y, w) -> {
                int half = (w - 4) / 2;
                var landmark = add(button(x + half + 4, y, w - half - 4, HIGH,
                        RoadGame.translated(T + "places.as_landmark"), () -> addPlace(true)));
                tooltip(landmark, RoadGame.translated(T + "places.as_landmark.hint"));
                var village = button(x, y, half, HIGH, RoadGame.translated(T + "places.as_village"),
                        () -> addPlace(false));
                tooltip(village, RoadGame.translated(T + "places.as_village.hint"));
                return village;
            }, null));
            if (addProblem != null) rows.add(new Row(addProblem, RED, null, null, null));
        }
        return rows;
    }

    private Row entryRow(String entry, Runnable remove, boolean fixed) {
        return new Row(null, 0, (x, y, w) -> {
            var b = button(x, y, w, HIGH, RoadGame.literal(entry), () -> {});
            b.active = false;
            return b;
        }, (x, y, w) -> {
            var b = button(x, y, w, HIGH, RoadGame.translated(T + "places.remove"), () -> {
                remove.run();
                rebuild();
            });
            b.active = !fixed;
            return b;
        }, null);
    }

    private void addPlace(boolean landmark) {
        String id = adding.trim();
        if (id.isEmpty()) return;
        boolean known = id.startsWith("#") ? ID.matcher(id.substring(1)).matches()
                : data.allIds.isEmpty() ? ID.matcher(id).matches() : data.allIds.contains(id);
        if (!known) {
            addProblem = RoadGame.translated(C + "places.unknown", id);
        } else {
            edits.extra.removeIf(e -> SettingsEdits.id(e).equals(id));
            edits.extra.add((landmark ? "landmark=" : "village=") + id);
            if (edits.whitelist() && !edits.allowed.contains(id)) edits.allowed.add(id);
            adding = "";
            addProblem = null;
        }
        rebuild();
    }

    private static Component onOff(boolean on) { return RoadGame.translated(on ? "options.on" : "options.off"); }

    static Component name(SettingsData.Key key) {
        String k = "fourwindsroadworks.setting." + key.name();
        return Language.getInstance().has(k) ? RoadGame.translated(k) : RoadGame.literal(key.name());
    }

    private Component label(SettingsData.Key key) { return label(key, edits.value(key.name())); }

    private Component label(SettingsData.Key key, String value) {
        MutableComponent shown = value(key, value);
        if (!value.equals(key.value())) shown = shown.withStyle(ChatFormatting.YELLOW);
        return RoadGame.translated("options.generic_value", name(key), shown);
    }

    private static MutableComponent value(SettingsData.Key key, String value) {
        switch (key.type()) {
            case "flag":
                return RoadGame.translated(value.equals("true") ? "options.on" : "options.off");
            case "whole":
                return RoadGame.literal(PERCENT.contains(key.name()) ? value + "%" : value);
            case "decimal":
                try {
                    double d = Double.parseDouble(value);
                    if (SHARE.contains(key.name())) return RoadGame.literal(Math.round(d * 100) + "%");
                    if (TIMES.contains(key.name())) return RoadGame.literal("×" + value);
                } catch (NumberFormatException ignored) {}
                return RoadGame.literal(value);
            default:
                if (key.name().equals("waterCrossings") || value.equals("auto"))
                    return RoadGame.translated("fourwindsroadworks.setting.value." + value);
                if (key.name().endsWith("Block")) {
                    String block = "block." + (value.contains(":") ? value.replace(':', '.') : "minecraft." + value);
                    if (Language.getInstance().has(block)) return RoadGame.translated(block);
                }
                return RoadGame.literal(value.isEmpty() ? "-" : value);
        }
    }

    private Component tip(SettingsData.Key key) {
        String hint = switch (key.name()) {
            case "trackBlock", "laneBlock", "trunkBlock" -> "surfaceHint";
            case "trackWidth", "laneWidth", "trunkWidth" -> "widthHint";
            default -> key.name() + ".desc";
        };
        String k = "fourwindsroadworks.setting." + hint;
        MutableComponent tip = Language.getInstance().has(k) ? RoadGame.translated(k) : RoadGame.literal(key.comment());
        String kind = key.now() ? "now"
                : !key.world() ? "places" : !data.explored ? "world" : key.stoppable() ? "stoppable" : "fixed";
        tip.append("\n").append(RoadGame.translated(C + "kind." + kind + ".hint").withStyle(ChatFormatting.GRAY));
        tip.append("\n")
                .append(RoadGame.translated(T + "default", value(key, key.fallback())).withStyle(ChatFormatting.GRAY));
        return tip;
    }

    private static double step(SettingsData.Key key) {
        double range = key.max() - key.min();
        if (key.type().equals("whole")) return range > 1000 ? 100 : range >= 100 ? 5 : 1;
        return range <= 1 ? 0.05 : 0.1;
    }

    private static double position(SettingsData.Key key, String text) {
        try {
            return Math.max(0, Math.min(1, (Double.parseDouble(text) - key.min()) / (key.max() - key.min())));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static String fromSlider(SettingsData.Key key, double t) {
        double step = step(key);
        double v = key.min() + Math.round(t * (key.max() - key.min()) / step) * step;
        v = Math.max(key.min(), Math.min(key.max(), v));
        if (key.type().equals("whole")) return String.valueOf((int) Math.round(v));
        return String.valueOf(Math.round(v * 100) / 100.0);
    }

    private final class Slider extends AbstractSliderButton {
        private final DoubleFunction<Component> text;
        private final DoubleConsumer change;

        Slider(int x, int y, int w, int h, double value, DoubleFunction<Component> text, DoubleConsumer change) {
            super(x, y, w, h, text.apply(value), value);
            this.text = text;
            this.change = change;
        }

        @Override
        protected void updateMessage() { setMessage(text.apply(value)); }

        @Override
        protected void applyValue() { change.accept(value); }
    }

    private void done() {
        if (edits != null && edits.any()) {
            var lines = edits.lines();
            switch (mode) {
                case NEW_WORLD -> SettingsLink.forNewWorld(edits.all());
                case TEMPLATE -> SettingsLink.run(null, null, lines);
                case WORLD -> {
                    MinecraftServer server = minecraft.getSingleplayerServer();
                    UUID player = minecraft.player.getUUID();
                    if (server != null) server.execute(() -> SettingsLink.run(server, player, lines));
                }
                case SERVER -> {
                    for (String line : lines)
                        command(SettingsLink.COMMAND + line);
                }
                case PREVIEW -> {
                    var session = WorldPreview.shown;
                    if (session != null) {
                        SettingsLink.run(session.server, null, lines);
                        session.settingsChanged();
                    }
                }
            }
        }
        onClose();
    }

    @Override
    public void onClose() { SettingsGui.show(minecraft, parent); }
}
