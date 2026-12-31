package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.config.SettingsLink;
import dev.fourwinds.roads.preview.PreviewPath;
import dev.fourwinds.roads.preview.WorldPreview;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

/**
 * Shared map editor for {@link WorldPreview}.
 * Each version's PreviewScreen uploads the map texture, draws {@link #ops} and forwards input.
 * Minecraft doesn't tick screens during world loading, so the editor advances in {@link #frame}.
 * Set {@code -Dfourwinds.preview.autotest=create|back|walk-create|walk-back} to drive the editor.
 * The walk variants exercise edits before leaving.
 * Prefix with {@code player-} to include pointer movement and live drafts.
 */
public abstract class PreviewCore extends Screen {
    static final String T = "fourwindsroadworks.preview.";
    private static final String S = SettingsCore.T, C = SettingsCore.C;
    private static final int WHITE = 0xFFFFFFFF, GREY = 0xFFA0A0A0, RED = 0xFFFF5555, YELLOW = 0xFFFFFF55,
            GREEN = 0xFF55FF55, FAILED = 0xFFFFAA00, LINE = 14;
    private static final int GAP = 2, DIALOG_PAD = 8;
    private static final String AUTOTEST = System.getProperty("fourwinds.preview.autotest", "");

    protected final WorldPreview.Session session;
    private final PreviewGpu gpu;
    /** Draw these overlays in order after the widgets. */
    protected final List<Op> ops = new ArrayList<>();
    protected MapView map;

    protected enum Kind { FILL, TEXT, CENTERED, ICON, BUTTON }

    protected record Op(Kind kind, int x0, int y0, int x1, int y1, int color, Component text) {}

    protected record MapView(int x, int y, int width, int height, int cols, int rows) {}

    private enum Tool { NONE, ROAD, REMOVE, SPAWN }

    private static final Tool[] TOOLS = {Tool.NONE, Tool.ROAD, Tool.REMOVE, Tool.SPAWN};
    private static final String[] TOOL_KEYS = {"V", "R", "X, Delete", "P"};
    private Tool tool = Tool.NONE;
    private WorldPreview.Pick first;
    private CompletableFuture<Component> pending;
    private boolean exportQueued;
    private AbstractWidget exportButton;
    private WorldPreview.Pick pendingFrom, pendingTo;

    // Only the head of the queue may pin terrain, start a check or write an edit.
    // Tools and road type stay locked until that sequence has finished.
    private record Stroke(WorldPreview.Pick from, WorldPreview.Pick to, Guide guide) {}

    private Guide pendingGuide;
    private Stroke joining;
    private final Guide pointerGuide = new Guide();
    private Guide held;
    private boolean inputFrame;

    /** Keep the first frame after a gesture free of background GPU uploads. */
    protected final boolean showingInput() {
        return inputFrame || held != null && dragging;
    }

    private boolean moveStart;
    private WorldPreview.Pick movedEnd;
    private static final int MAX_STROKES = 8;
    private final java.util.ArrayDeque<Stroke> later = new java.util.ArrayDeque<>();
    private Component refused;
    private WorldPreview.Pick focusedFrom, focusedTo;
    private boolean resolving;
    private boolean retryFromStart;
    private Component message;
    private boolean messageGood;
    private boolean decided, back;
    private final PreviewClient.LoadProgress loadProgress;

    // Zoom 1 fits the initial area. The centre is in map pixels and can move beyond that area.
    private static final double[] ZOOMS = {0.25, 0.5, 1, 1.5, 2, 3, 4, 6, 8, 12, 16};
    private static final int START_ZOOM = 2, WHOLE = 2;
    private int zoomAt = START_ZOOM;
    private double zoom = ZOOMS[START_ZOOM];
    private static final String[] KINDS = {"track", "lane", "trunk"};
    private int kind = 1;
    private long messageAt;
    // Use -1 to follow new entries as they arrive.
    private int listFrom = -1;
    private int pressButton;
    private int cpuX, cpuY, cpuWidth;
    private boolean slidingCpu;
    private int shownCpuMode = -1;
    private Component cpuLabel;
    private List<Component> cpuTooltip;
    private static final String[] CPU_MODES = {"eco", "low", "balanced", "high", "turbo"};
    private double centerU = Double.NaN, centerV;
    private int mapX, mapY, side, panelX, panelW;
    private boolean pressed, dragging;
    private double pressX, pressY, pressU, pressV;

    private int[] pixels;
    private byte[] coverage;
    private int uploaded = -1, renderedSize, renderedRows;
    private long uploadTime;
    protected int slideX, slideY, padX, padY;
    private double renderedU = -1, renderedV, renderedSpan;
    // Visible square in map pixels, measured from the top left.
    private double viewU, viewV, viewSpan;
    private SettingsData data;
    private SettingsEdits edits;
    private List<Component> changes = List.of();
    // Each entry lines up with the edit at the same index. A null entry has no error to show.
    private List<Component> problems = List.of();
    private int changesAt = -1, listY, listRows;

    private int autoStep;
    private long autoAt;

    protected PreviewCore(WorldPreview.Session session) {
        super(RoadGame.translated(T + (session.savedWorld() ? "saved.title" : "title")));
        this.session = session;
        gpu = new PreviewGpu(session);
        // Capture the loading screen before PreviewClient replaces it.
        var loading = SettingsGui.current(net.minecraft.client.Minecraft.getInstance());
        loadProgress = loading instanceof PreviewClient.LoadProgress tracker ? tracker : null;
    }

    protected abstract AbstractWidget button(int x, int y, int w, int h, Component text, Runnable press);

    protected abstract void tooltip(AbstractWidget widget, Component text);

    protected abstract <W extends AbstractWidget> W add(W widget);

    protected abstract void clear();

    /** Upload {@code rows} rows of {@code size} ARGB pixels. */
    protected abstract void upload(int[] pixels, int size, int rows);

    protected abstract void releaseMap();

    private void release() {
        gpu.close();
        releaseMap();
    }

    protected abstract void leave();

    protected abstract void shot(String name);

    // Rendering rounds to GUI pixels. A pixel can cover several blocks at overview zoom.
    // Keep the precision of the event used by the Build tool, including on high-DPI screens.
    private double pointerX = Double.NaN, pointerY;

    @Override
    public void mouseMoved(double x, double y) {
        super.mouseMoved(x, y);
        pointerX = x;
        pointerY = y;
    }

    @Override
    protected void init() {
        pointerX = Double.NaN;
        if (!session.savedWorld()) loadSettings();
        rebuild();
        SettingsLink.log("Preview screen shown " + width + "x" + height);
    }

    @Override
    public boolean shouldCloseOnEsc() { return false; }

    private enum Sheet { MAP, PLAN, GENERATION, EXIT, RESET, SAVE }

    private Sheet sheet = Sheet.MAP;
    private WorldPreview.Session.Selection selected, renderedSelection;
    private boolean reshaping, compact, narrow, refresh = true;
    private int bandHeight, edge, bh, inset, trayX, trayWidth, trayY, toolsW, zoomW, zDigits = 4, layoutEdits = -1;
    private int dialogX, dialogY, dialogWidth, dialogHeight;
    private int handle = -1;
    private boolean insert;
    private WorldPreview.Pick moving;
    private AbstractWidget undoButton, redoButton, createButton, zoomIn, zoomOut;

    private record Control(AbstractWidget widget, int x, int y, int w, int h, Component label, Icon icon, boolean left,
            boolean selected) {}

    private final List<Control> controls = new ArrayList<>();

    protected enum Icon {
        MAP("gui/road_map"), FLAG("gui/spawn"), POST("gui/signpost"), BUILD("item/iron_rammer"),
        BED("item/roadbed"), SETTS("item/setts"), BRICKS("item/paving_bricks"),
        PICK("minecraft:item/iron_pickaxe"), SELECT("minecraft:item/feather"), HOME("minecraft:item/compass_16"),
        BOOK("minecraft:item/writable_book"), EXPORT("minecraft:item/paper"), DIRT("minecraft:block/dirt"),
        FOLDER(null), UNDO(null), REDO(null), PLUS(null), MINUS(null), CHECK(null);

        public final String namespace, path;

        Icon(String file) {
            boolean vanilla = file != null && file.startsWith("minecraft:");
            namespace = vanilla ? "minecraft" : "fourwindsroadworks";
            path = file == null ? null : "textures/" + (vanilla ? file.substring(10) : file) + ".png";
        }
    }

    private Component tr(String name, Object... args) { return RoadGame.translated(T + name, args); }

    protected static final Component EMPTY = RoadGame.literal("");

    private void refreshButtons() { refresh = true; }

    private void open(Sheet next) {
        if (next == Sheet.PLAN && sheet != next) message = null;
        finishCpuDrag();
        pressed = dragging = false;
        held = null;
        movedEnd = null;
        handle = -1;
        moving = null;
        sheet = next;
        refreshButtons();
    }

    private AbstractWidget control(int x, int y, int w, Component label, Icon icon, Component hint, boolean left,
            boolean active, Runnable action) {
        var b = add(button(x, y, w, bh, label == null ? hint : label, action));
        if (hint != null) tooltip(b, hint);
        controls.add(new Control(b, x, y, w, bh, label, icon, left, active));
        return b;
    }

    private AbstractWidget action(int x, int y, int w, Component label, Icon icon, Component hint, Runnable action) {
        return control(x, y, w, label, icon, hint, false, false, action);
    }

    private void rebuild() {
        clear();
        controls.clear();
        undoButton = redoButton = createButton = zoomIn = zoomOut = null;
        refresh = false;
        layoutEdits = session.edits();
        compact = width < 506 || height < 260;
        narrow = width < 410;
        edge = 5;
        bh = 20;
        inset = 4;
        bandHeight = bh + 6;
        side = Math.max(width, height - 2 * bandHeight);
        mapX = (width - side) / 2;
        mapY = (height - side) / 2;
        toolsW = bh + 2 * inset;
        zoomW = Math.max(bh + 2 * inset, font.width("-" + "0".repeat(zDigits)) + 13);
        if (!narrow) {
            int labelWidth = 0;
            for (Tool t : TOOLS) {
                var label = tr(t == Tool.ROAD ? "build" : "tool." + t.name().toLowerCase(Locale.ROOT));
                labelWidth = Math.max(labelWidth, font.width(label.getString()));
            }
            toolsW = 2 * inset + Math.min(88, Math.max(68, labelWidth + 32));
        }
        int top = bandHeight + edge + inset;
        int y = (bandHeight - bh) / 2;
        listRows = 0;
        trayWidth = 0;
        if (sheet != Sheet.MAP) {
            dialog();
            return;
        }
        int x = width - edge - bh;
        redoButton = action(x, y, bh, null, Icon.REDO, keyed(tr("redo"), "Ctrl+Y"), this::redo);
        x -= bh + GAP;
        undoButton = action(x, y, bh, null, Icon.UNDO, keyed(tr("button.undo"), "Ctrl+Z"), this::undo);
        x -= 6 + bh;
        action(x, y, bh, null, Icon.FOLDER, tr("export.folder"), this::openPlanFolder).active = session.exported();
        x -= GAP + (compact ? bh : 74);
        exportButton = action(x, y, compact ? bh : 74, compact ? null : tr("button.export"), Icon.EXPORT,
                keyed(tr("button.export.hint"), "Ctrl+S"), this::export);
        var plan = tr("plan", layoutEdits);
        int planWidth = Math.max(narrow ? 60 : 78, font.width(plan.getString()) + (narrow ? 10 : 30));
        if (planWidth > x - 110) {
            plan = RoadGame.literal(String.valueOf(layoutEdits));
            planWidth = Math.max(54, font.width(plan.getString()) + 30);
        }
        x -= GAP + planWidth;
        action(x, y, planWidth, plan, narrow ? null : Icon.BOOK, keyed(tr("edits.title", layoutEdits), "J"),
                () -> open(Sheet.PLAN));
        if (!session.savedWorld()) {
            x -= GAP + (narrow ? 36 : 70);
            action(x, y, narrow ? 36 : 70, tr(narrow ? "world" : "generation"), null,
                    keyed(tr("button.settings.hint"), "G"), () -> open(Sheet.GENERATION));
        }
        titleRoom = x - edge - 25;
        var icons = new Icon[]{Icon.SELECT, Icon.BUILD, Icon.PICK, Icon.FLAG};
        for (int i = 0; i < toolCount(); i++) {
            Tool t = TOOLS[i];
            String id = "tool." + t.name().toLowerCase(Locale.ROOT);
            control(edge + inset, top + i * (bh + GAP), toolsW - 2 * inset,
                    narrow ? null : tr(t == Tool.ROAD ? "build" : id), icons[i],
                    keyed(tr(id + ".hint"), TOOL_KEYS[i]), !narrow, tool == t, () -> choose(t));
        }
        x = width - edge - zoomW + inset;
        int buttonW = zoomW - 2 * inset;
        zoomIn = action(x, top, buttonW, null, Icon.PLUS, keyed(tr("zoom_in"), "+"), () -> key(KEY_EQUAL, 0));
        zoomOut = action(x, top + bh + GAP, buttonW, null, Icon.MINUS, keyed(tr("zoom_out"), "-"),
                () -> key(KEY_MINUS, 0));
        action(x, top + 2 * (bh + GAP), buttonW, null, Icon.HOME, keyed(tr("home"), "Home"), () -> key(KEY_HOME, 0));
        y = height - bandHeight + (bandHeight - bh) / 2;
        var exit = tr("exit");
        var create = tr(session.savedWorld() ? "saved.save" : "button.create");
        exitWidth = Math.max(narrow ? 44 : 54, font.width(exit.getString()) + 10);
        createWidth = Math.max(narrow ? 78 : 98, font.width(create.getString()) + (narrow ? 10 : 30));
        shownCpuMode = -1;
        cpuX = edge + exitWidth + 5;
        cpuY = y;
        int room = width - edge - createWidth - 5 - cpuX;
        cpuWidth = session.adjustableCpu() && room >= 36 ? Math.min(114, Math.max(36, room / 2)) : 0;
        action(edge, y, exitWidth, exit, null, tr(session.savedWorld() ? "saved.discard" : "button.back.hint"),
                this::exitEditor);
        createButton = action(width - edge - createWidth, y, createWidth, create, narrow ? null : Icon.CHECK,
                tr(session.savedWorld() ? "saved.hint" : "button.create.hint"), () -> {
                    if (session.savedWorld())
                        open(Sheet.SAVE);
                    else
                        decide(true);
                });
        boolean types = tool == Tool.ROAD || selected != null;
        if (!types && tool == Tool.NONE) return;
        int[] widths = {22, 22, 22};
        if (types && !narrow) {
            for (int i = 0; i < widths.length; i++)
                widths[i] = Math.min(100, Math.max(60, 32 + font.width(tr("tier." + KINDS[i]).getString())));
        }
        var finishLabel = RoadGame.translated(selected != null ? "gui.done" : "gui.cancel");
        int finish = Math.max(selected != null ? 64 : 56,
                font.width(finishLabel.getString()) + (selected != null ? 30 : 10));
        trayWidth = 2 * inset + finish + (types ? widths[0] + widths[1] + widths[2] + 3 * GAP + 2 : 0);
        trayX = (width - trayWidth) / 2;
        trayY = height - bandHeight - edge - bh - 2 * inset;
        x = trayX + inset;
        y = trayY + inset;
        if (types) {
            Icon[] materials = {Icon.BED, Icon.SETTS, Icon.BRICKS};
            for (int i = 0; i < 3; i++) {
                int n = i;
                Component label = tr("tier." + KINDS[i]);
                control(x, y, widths[i], narrow ? null : label, materials[i], keyed(label, String.valueOf(i + 1)),
                        false, i == kind, () -> setKind(n));
                x += widths[i] + GAP;
            }
            x += 2;
        }
        action(x, y, finish, finishLabel,
                selected != null ? Icon.CHECK : null, RoadGame.literal("Esc"), () -> choose(Tool.NONE));
    }

    private int toolCount() { return session.savedWorld() ? 3 : TOOLS.length; }

    private int toolHeight() { return 2 * inset + toolCount() * (bh + GAP) - GAP; }

    private void exitEditor() {
        if (session.savedWorld() && !session.changed())
            decide(false);
        else
            open(Sheet.EXIT);
    }

    private Component question() {
        if (sheet == Sheet.SAVE) return tr("saved.confirm");
        if (sheet == Sheet.EXIT) return tr(session.savedWorld() ? "saved.discard" : "confirm_exit");
        return tr("confirm_clear");
    }

    private int titleRoom, exitWidth, createWidth;

    // Formatting each row can trigger village lookups at both ends. Only update the counter on texture uploads.
    private void updateChanges(int version) {
        changes = session.editLines();
        problems = session.editProblems();
        changesAt = version;
    }

    private void dialog() {
        dialogWidth = Math.min(sheet == Sheet.PLAN ? 258 : 236, width - 16);
        if (sheet == Sheet.EXIT || sheet == Sheet.RESET || sheet == Sheet.SAVE) {
            int question = font.width(question().getString());
            dialogWidth = Math.min(width - 16, Math.max(dialogWidth, question + 2 * DIALOG_PAD));
        }
        int w = dialogWidth - 2 * DIALOG_PAD;
        int footer = 20;
        if (sheet == Sheet.PLAN) {
            int version = session.version.get();
            if (changesAt != version || changes.size() != layoutEdits) updateChanges(version);
            // Reserve a second line only for truncated entries and errors, keeping the list still on hover.
            for (int i = 0; i < changes.size(); i++)
                if ((i < problems.size() && problems.get(i) != null)
                        || font.width((i + 1) + ". " + changes.get(i).getString()) > w - 22) {
                    footer = 30;
                    break;
                }
            int fixed = 25 + footer + bh + DIALOG_PAD;
            listRows = Math.max(1, Math.min(Math.max(1, layoutEdits), Math.min(9, (height - 16 - fixed) / LINE)));
            dialogHeight = fixed + listRows * LINE;
        } else
            dialogHeight = sheet == Sheet.GENERATION ? 23 + 4 * bh + 3 * GAP + 3 + DIALOG_PAD : bh + 40;
        dialogX = (width - dialogWidth) / 2;
        dialogY = (height - dialogHeight) / 2;
        int x = dialogX + DIALOG_PAD, y = dialogY + 23, half = (w - GAP) / 2;
        int bottom = dialogY + dialogHeight - bh - DIALOG_PAD;
        Runnable close = () -> open(Sheet.MAP);
        if (sheet == Sheet.GENERATION) {
            var preset = action(x, y, w, presetText(), null, RoadGame.translated(S + "preset.hint"), this::nextPreset);
            preset.active = data != null && !data.presets.isEmpty();
            var density = action(x, y + bh + GAP, w, densityText(), null, RoadGame.translated(C + "density.hint"),
                    this::nextDensity);
            density.active = data != null && !data.explored && !data.density.isEmpty();
            action(x, y + 2 * (bh + GAP), w, tr("button.settings"), null, tr("button.settings.hint"),
                    () -> {
                        selected = null;
                        open(Sheet.MAP);
                        SettingsGui.show(minecraft, new SettingsScreen(this, SettingsCore.Mode.PREVIEW));
                    });
            action(x, bottom, w, RoadGame.translated("gui.done"), Icon.CHECK, null, close);
        } else if (sheet == Sheet.PLAN) {
            panelX = x;
            panelW = w;
            listY = y + 2;
            action(x, bottom, half, tr("button.clear"), null, null, () -> open(Sheet.RESET)).active = layoutEdits > 0;
            action(x + w - half, bottom, half, RoadGame.translated("gui.done"), Icon.CHECK, null, close);
        } else {
            boolean reset = sheet == Sheet.RESET, save = sheet == Sheet.SAVE;
            action(x, bottom, half, RoadGame.translated("gui.cancel"), null, null,
                    () -> open(reset ? Sheet.PLAN : Sheet.MAP));
            action(x + w - half, bottom, half, tr(reset ? "button.clear" : save ? "saved.save" : "exit"), null, null,
                    () -> {
                        if (reset) {
                            choose(Tool.NONE);
                            act(session.clearEdits());
                        } else
                            decide(save);
                    });
        }
    }

    private void export() {
        if (pending != null) {
            exportQueued = true;
            return;
        }
        act(session.export());
        messageGood = message != null && session.exported();
    }

    private void openPlanFolder() {
        var file = session.exportedFile();
        if (file == null) return;
        var folder = file.getParent();
        try {
            if (java.nio.file.Files.isDirectory(folder)) {
                SettingsGui.openFolder(folder);
                return;
            }
        } catch (RuntimeException e) {
            SettingsLink.log("Preview: could not open " + folder + ": " + e);
        }
        act(tr("export.unavailable"));
    }

    private static Component keyed(Component hint, String keys) {
        return hint.copy().append("\n").append(RoadGame.literal(keys).withStyle(ChatFormatting.GRAY));
    }

    // Editor bindings use GLFW numbering. The SDL client translates input at the screen boundary.
    static final int KEY_ESCAPE = 256, KEY_DELETE = 261, KEY_RIGHT = 262, KEY_LEFT = 263, KEY_DOWN = 264, KEY_UP = 265,
            KEY_HOME = 268,
            KEY_EQUAL = 61, KEY_MINUS = 45, KEY_KP_ADD = 334, KEY_KP_SUBTRACT = 333, MOD_SHIFT = 1, MOD_CONTROL = 2,
            MOD_SUPER = 8;

    /**
     * Return true for a consumed key.
     * While a connection is pending, handle cancellation before the normal undo shortcut.
     */
    protected final boolean key(int key, int modifiers) {
        if (decided) return true;
        boolean control = (modifiers & (MOD_CONTROL | MOD_SUPER)) != 0, shift = (modifiers & MOD_SHIFT) != 0;
        if (control && key == 'S' && (sheet == Sheet.MAP || sheet == Sheet.PLAN)) {
            export();
            return true;
        }
        if (pending != null && (key == KEY_ESCAPE || control && key == 'Z')) {
            cancelClicks();
            return true;
        }
        if (pending != null) return true;
        if (key == KEY_ESCAPE) {
            if (sheet != Sheet.MAP)
                open(Sheet.MAP);
            else if (first != null)
                undo();
            else if (session.savedWorld() && tool == Tool.NONE && selected == null)
                exitEditor();
            else
                choose(Tool.NONE);
            return true;
        }
        if (sheet == Sheet.PLAN && control && (key == 'Z' || key == 'Y')) {
            selected = null;
            first = null;
            act(key == 'Z' && !shift ? session.undo() : session.redo());
            listFrom = -1;
            return true;
        }
        if (sheet != Sheet.MAP) return false;
        if (control) {
            if (key == 'Z' && !shift) {
                undo();
                return true;
            }
            if (key == 'Y' || key == 'Z') {
                redo();
                return true;
            }
            return false;
        }
        double step = session.size / zoom / 4;
        switch (key) {
            case 'J' -> {
                open(Sheet.PLAN);
                return true;
            }
            case 'G' -> {
                if (!session.savedWorld()) open(Sheet.GENERATION);
                return true;
            }
            case 'V' -> {
                choose(Tool.NONE);
                return true;
            }
            case 'R' -> {
                if (tool != Tool.ROAD) choose(Tool.ROAD);
                return true;
            }
            case 'X', KEY_DELETE -> {
                choose(Tool.REMOVE);
                return true;
            }
            case 'P' -> {
                if (!session.savedWorld()) choose(Tool.SPAWN);
                return true;
            }
            case '1', '2', '3' -> {
                setKind(key - '1');
                return true;
            }
            case KEY_EQUAL, KEY_KP_ADD -> {
                zoomTo(zoomAt + 1, mapX + side / 2.0, mapY + side / 2.0);
                return true;
            }
            case KEY_MINUS, KEY_KP_SUBTRACT -> {
                zoomTo(zoomAt - 1, mapX + side / 2.0, mapY + side / 2.0);
                return true;
            }
            case KEY_LEFT, 'A' -> {
                centerU -= step;
                return true;
            }
            case KEY_RIGHT, 'D' -> {
                centerU += step;
                return true;
            }
            case KEY_UP, 'W' -> {
                centerV -= step;
                return true;
            }
            case KEY_DOWN, 'S' -> {
                centerV += step;
                return true;
            }
            case KEY_HOME, 'H' -> {
                centerU = (session.homeX() - session.minX) / (double) WorldPreview.PIXEL;
                centerV = (session.homeZ() - session.minZ) / (double) WorldPreview.PIXEL;
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    private void undo() {
        if (first != null) {
            first = null;
            message = null;
            refreshButtons();
            return;
        }
        if (pending == null && session.canUndo()) {
            choose(Tool.NONE);
            act(session.undo());
        }
    }

    private void redo() {
        if (first == null && pending == null && session.canRedo()) {
            choose(Tool.NONE);
            act(session.redo());
        }
    }

    private void setKind(int next) {
        if (pending != null) return;
        if (selected != null) {
            if (kind != next) reshape(next, -1, null, false);
        } else {
            kind = next;
            if (tool != Tool.ROAD) choose(Tool.ROAD);
            refreshButtons();
        }
    }

    private void reshape(int next, int index, WorldPreview.Pick target, boolean adding) {
        if (selected == null || pending != null) return;
        message = null;
        reshaping = true;
        retryFromStart = false;
        pending = session.reshape(selected, next, index, target, adding);
        refreshButtons();
    }

    private void choose(Tool t) {
        retryFromStart = false;
        selected = null;
        tool = t;
        first = null;
        message = null;
        open(Sheet.MAP);
    }

    private void loadSettings() {
        try {
            data = SettingsData.parse(SettingsLink.sheet(session.server));
            edits = new SettingsEdits(data);
        } catch (RuntimeException e) {
            data = null;
            edits = null;
            SettingsLink.log("Preview: the settings could not be read: " + e);
        }
    }

    private Component presetText() {
        var preset = edits == null ? null : edits.preset();
        Component name = preset == null ? RoadGame.translated(C + "custom") : presetName(preset);
        return RoadGame.translated("options.generic_value", RoadGame.translated(S + "preset"), name);
    }

    private static Component presetName(SettingsData.Preset preset) {
        String key = "fourwindsroadworks.preset." + preset.name().toLowerCase(Locale.ROOT);
        return preset.builtIn() && Language.getInstance().has(key) ? RoadGame.translated(key)
                : RoadGame.literal(preset.name());
    }

    private Component densityText() {
        int step = edits == null ? 0 : edits.density();
        return RoadGame.translated("options.generic_value", RoadGame.translated(S + "density"),
                RoadGame.translated(step == 0 ? C + "custom" : C + "density." + step));
    }

    private void nextPreset() {
        if (edits == null || data.presets.isEmpty()) return;
        var now = edits.preset();
        int i = now == null ? -1 : data.presets.indexOf(now);
        edits.apply(data.presets.get((i + 1) % data.presets.size()));
        applySettings();
    }

    private void nextDensity() {
        if (edits == null || data.density.isEmpty()) return;
        edits.density(edits.density() % data.density.size() + 1);
        applySettings();
    }

    private void applySettings() {
        if (edits.any()) {
            selected = null;
            first = null;
            retryFromStart = false;
            SettingsLink.run(session.server, null, edits.lines());
            session.settingsChanged();
        }
        loadSettings();
        refreshButtons();
    }

    /** Called once per rendered frame, including while the world is loading. */
    protected final void frame(int mouseX, int mouseY) {
        if (sweep > 0) {
            double angle = sweep * 0.05;
            mouseX = (int) (mapX + side / 2.0 + side * 0.2 * Math.cos(angle));
            mouseY = height / 2 + (int) (height * 0.2 * Math.sin(angle));
            sweep--;
        }
        // Do not compile terrain shaders before the player has seen a map.
        gpu.frame(uploaded > 0 && !showingInput());
        if (refresh || layoutEdits != session.edits()) rebuild();
        int v = session.version.get();
        fit();
        resolveClicks();
        double scale = Math.max(1, minecraft.getWindow().getGuiScale());
        int visible = height - 2 * bandHeight;
        int fullWidth = side + 2 * padX, fullHeight = visible + 2 * padY;
        double density = Math.min(1920.0 / side, scale);
        int size = Math.max(1, (int) Math.round(fullWidth * density));
        int rows = Math.max(1, (int) Math.round(size * fullHeight / (double) fullWidth));
        // Only slide inside a fully covered rectangle. The next texture is recentred
        // before a single pixel of the render target could be exposed.
        slideX = slideY = 0;
        boolean sameSize = rows == renderedRows && size == renderedSize && viewSpan == renderedSpan;
        boolean slide = dragging && handle < 0 && uploaded > 0 && sameSize &&
                selected == renderedSelection && (v == uploaded || System.nanoTime() - uploadTime < 66_000_000L);
        if (slide) {
            double dx = (renderedU - viewU) * side / viewSpan, dy = (renderedV - viewV) * side / viewSpan;
            slide = MapScale.covered(dx, dy, padX, padY);
            if (slide) {
                slideX = (int) Math.round(dx);
                slideY = (int) Math.round(dy);
            }
        }
        // Draw the new controls on the previous map for one frame. Never reuse it
        // after a pan, resize or zoom, or if the first picture has not arrived yet.
        boolean reuse = inputFrame && uploaded > 0 && sameSize && viewU == renderedU && viewV == renderedV
                && selected == renderedSelection;
        inputFrame = false;
        if (!reuse && !slide && v > 0 && (v != uploaded || !sameSize || viewU != renderedU || viewV != renderedV
                || selected != renderedSelection)) {
            double unit = viewSpan / side;
            double top = viewV + (bandHeight - mapY - padY) * unit;
            if (pixels == null || pixels.length != size * rows) {
                pixels = new int[size * rows];
                coverage = new byte[pixels.length];
            }
            session.render(viewU - padX * unit, top, viewSpan + 2 * padX * unit, size, size / (double) fullWidth,
                    selected, pixels, coverage, viewSpan);
            upload(pixels, size, rows);
            uploadTime = System.nanoTime();
            renderedRows = rows;
            uploaded = v;
            renderedSelection = selected;
            renderedU = viewU;
            renderedV = viewV;
            renderedSpan = viewSpan;
            renderedSize = size;
        }
        if (pending != null && pending.isDone() && held == null) {
            Component answer;
            try {
                answer = pending.join();
            } catch (RuntimeException e) {
                answer = tr("why.failed");
                SettingsLink.log("Preview: path search failed: " + e);
            }
            // An accepted village link can still be looking for its fork.
            // Its guide stays visible and is never a selectable road.
            if (!reshaping && answer == null && session.connecting(pendingFrom, pendingTo))
                joining = new Stroke(pendingFrom, pendingTo, pendingGuide);
            pending = null;
            if (reshaping && answer == null) {
                selected = session.revised();
                kind = selected.tier();
            }
            reshaping = false;
            if (answer != null && refused == null) refused = answer;
            if (!later.isEmpty() && !session.planFailed()) {
                var next = later.removeFirst();
                beginRoad(next.from(), next.to(), next.guide());
            } else {
                later.clear();
                if (answer != null && first == null && retryFromStart && tool == Tool.ROAD) first = pendingFrom;
                lastAnswer = refused;
                boolean save = exportQueued;
                exportQueued = false;
                if (save && refused == null)
                    export();
                else
                    act(refused);
                refused = null;
            }
        }
        if (!session.savedWorld() && !AUTOTEST.isEmpty() && !decided) autotest();
        if (sheet == Sheet.PLAN && (v != changesAt || changes.size() != session.edits())) updateChanges(v);
        if (refresh || layoutEdits != session.edits()) rebuild();
        ops.clear();
        map = uploaded < 0 ? null : new MapView(mapX, bandHeight, side, visible, renderedSize, renderedRows);
        if (map == null) fill(0, 0, width, height, 0xff262626);
        // Use the live view even before the first terrain upload. Hints never invalidate the texture.
        if (sheet == Sheet.MAP && !decided && !dragging && pending == null && visible > 0)
            session.drawDrafts(viewU, viewV + (bandHeight - mapY) * viewSpan / side, viewSpan, side, visible,
                    this::draftDot);
        // Never use a stale event for a different pixel (e.g. after a resize or a synthetic move).
        boolean precise = tool == Tool.ROAD && pointerX >= mouseX && pointerX < mouseX + 1.0 && pointerY >= mouseY
                && pointerY < mouseY + 1.0;
        double aimX = precise ? pointerX : mouseX, aimY = precise ? pointerY : mouseY;
        var hover = !dragging && !slidingCpu && (pending == null || canQueue()) && mouseOnMap(aimX, aimY)
                ? pickAt(aimX, aimY)
                : null;
        boolean pointing = hover != null;
        Component problem = pointing && tool == Tool.ROAD ? session.pathProblem(first, hover) : null;
        if (joining != null) {
            if (!session.connecting(joining.from(), joining.to()))
                joining = null;
            else
                joining.guide().draw(joining.from(), joining.to(), YELLOW);
        }
        if (pending != null && !reshaping) pendingGuide.show(pendingFrom, pendingTo, YELLOW);
        if (first != null && pointing) {
            if (problem == null)
                pointerGuide.draw(first, hover, YELLOW);
            else
                band(first, hover, RED);
        }
        boolean cutting = pointing && tool == Tool.REMOVE && session.traceCut(hover, this::highlight);
        if (cutting && hover.place()) mark(hover, RED);
        if (first != null) mark(first, YELLOW);
        for (var next : later)
            next.guide().show(next.from(), next.to(), WHITE);
        if (pointing && hover.place() && tool == Tool.ROAD) mark(hover, WHITE);
        if (map != null) {
            icon(Icon.FLAG, screenX(session.homeX()) - 4, screenY(session.homeZ()) - 14, 16);
            if (pointing && tool == Tool.SPAWN) {
                if (session.spawnBlocked(hover))
                    problem = tr("spawn.water");
                else
                    icon(Icon.FLAG, mouseX - 4, mouseY - 14, 16);
            }
            if (selected != null) {
                handles(hover, mouseX, mouseY);
                if (pointing && session.onRoad(selected, hover) && session.overWater(hover)) problem = tr("edit.water");
            }
        }
        if (message != null && System.currentTimeMillis() - messageAt > 6000) message = null;
        Component status = decided ? tr(back ? "going_back" : "creating")
                : pending != null ? tr("tool.road.planning")
                        : message != null ? message : session.busy() ? session.status() : null;
        if (!later.isEmpty() && !decided)
            status = RoadGame.literal((later.size() + 1) + "/" + MAX_STROKES + "  ").append(status);
        int ink = decided ? GREY : pending != null ? YELLOW : message != null ? (messageGood ? GREEN : RED) : GREY;
        if (sheet == Sheet.MAP && !decided && visible > 0) rulers();
        toolbar(mouseX, mouseY, status, ink);
        if (!decided && !slidingCpu && mouseOnMap(mouseX, mouseY)) {
            var lines = new ArrayList<Component>();
            // Report the raw block under the mouse, even if a nearby road wins the hit test.
            double scaleAtCursor = viewSpan * WorldPreview.PIXEL / side;
            int x = MapScale.block(session.minX + viewU * WorldPreview.PIXEL, scaleAtCursor, aimX - mapX);
            int z = MapScale.block(session.minZ + viewV * WorldPreview.PIXEL, scaleAtCursor, aimY - mapY);
            lines.add(RoadGame.literal("X").withStyle(ChatFormatting.GOLD)
                    .append(RoadGame.literal(" " + x + "   ").withStyle(ChatFormatting.WHITE))
                    .append("Z").append(RoadGame.literal(" " + z).withStyle(ChatFormatting.WHITE)));
            if (!pointing || moving != null) {
                box(lines, mouseX, mouseY);
                return;
            }
            if (problem != null)
                lines.add(problem.copy().withStyle(ChatFormatting.RED));
            else if (first != null) {
                long distance = Math.round(Math.hypot((double) hover.x() - first.x(), (double) hover.z() - first.z()));
                lines.add(tr("info.straight", String.valueOf(distance)));
            } else if (tool == Tool.REMOVE)
                lines.add(tr(cutting ? (hover.place() ? "edit.drop_node" : "edit.drop_road") : "edit.not_removable"));
            else if (tool == Tool.NONE && selected == null && !hover.place()) {
                if (mouseX != lastX || mouseY != lastY) {
                    lastX = mouseX;
                    lastY = mouseY;
                    hoverAt = System.currentTimeMillis();
                }
                if (System.currentTimeMillis() - hoverAt > 650) {
                    double u = viewU + (mouseX - mapX + 0.5) * viewSpan / side;
                    double vAt = viewV + (mouseY - mapY + 0.5) * viewSpan / side;
                    if (!hover.road() && session.villagePath(u, vAt, viewSpan))
                        lines.add(tr("info.village_path"));
                    else {
                        var info = session.info(hover);
                        int skip = hover.road() ? 0 : Math.min(1, info.size());
                        lines.addAll(info.subList(skip, Math.min(info.size(), hover.road() ? 2 : 3)));
                    }
                }
            }
            box(lines, mouseX, mouseY);
        }
    }

    private int lastX, lastY;
    private long hoverAt;

    private void border(int x, int y, int w, int h, int color) {
        fill(x, y, x + w, y + 1, color);
        fill(x, y + h - 1, x + w, y + h, color);
        fill(x, y + 1, x + 1, y + h - 1, color);
        fill(x + w - 1, y + 1, x + w, y + h - 1, color);
    }

    private void panel(int x, int y, int w, int h) {
        fill(x + 1, y, x + w - 1, y + h, 0xff101010);
        fill(x, y + 1, x + w, y + h - 1, 0xff101010);
        fill(x + 1, y + 1, x + w - 1, y + h - 1, 0xff353535);
        fill(x + 1, y + 1, x + w - 1, y + 2, 0xff606060);
        fill(x + 1, y + 2, x + 2, y + h - 2, 0xff505050);
        fill(x + 1, y + h - 2, x + w - 1, y + h - 1, 0xff1d1d1d);
        fill(x + w - 2, y + 2, x + w - 1, y + h - 2, 0xff222222);
    }

    private void icon(Icon i, int x, int y, int size) {
        ops.add(new Op(Kind.ICON, x, y, size, 0, i.ordinal(), null));
    }

    private void strip(int y) {
        for (int x = 0; x < width; x += bandHeight)
            icon(Icon.DIRT, x, y, bandHeight);
        fill(0, y, width, y + bandHeight, 0xb5050303);
        int line = y == 0 ? bandHeight - 2 : y;
        fill(0, line, width, line + 2, 0xff161310);
        fill(0, line + 1, width, line + 2, 0xff624d38);
    }

    private Component fitText(Component value, int w) {
        if (font.width(value.getString()) <= w) return value;
        return RoadGame.literal(font.plainSubstrByWidth(value.getString(), Math.max(1, w - 8)) + "…");
    }

    private boolean onCpu(double x, double y) {
        return !decided && sheet == Sheet.MAP && cpuWidth > 0 && x >= cpuX && x < cpuX + cpuWidth && y >= cpuY
                && y < cpuY + bh;
    }

    private void slideCpu(double x) {
        double fraction = Math.max(0, Math.min(1, (x - cpuX - 5) / (cpuWidth - 10)));
        session.cpuMode((int) Math.round(fraction * (CPU_MODES.length - 1)));
    }

    private void finishCpuDrag() {
        if (!slidingCpu) return;
        slidingCpu = false;
        session.saveCpuMode();
    }

    private void drawCpu(int mx, int my) {
        boolean active = slidingCpu || onCpu(mx, my);
        int mode = session.cpuMode();
        if (shownCpuMode != mode) {
            shownCpuMode = mode;
            Component name = tr("cpu." + CPU_MODES[mode]);
            cpuLabel = RoadGame.literal("CPU " + name.getString());
            if (font.width(cpuLabel.getString()) > cpuWidth - 4) cpuLabel = RoadGame.literal("CPU");
            cpuTooltip = List.of(name, tr("cpu.hint", String.valueOf(session.workers())));
        }
        panel(cpuX, cpuY, cpuWidth, bh);
        text(cpuLabel, cpuX + cpuWidth / 2, cpuY + 2, active ? YELLOW : WHITE, true);
        int y = cpuY + 14, x = cpuX + 5, span = cpuWidth - 10;
        int thumb = x + span * mode / (CPU_MODES.length - 1);
        fill(x, y - 1, x + span + 1, y + 2, 0xff101010);
        fill(x, y - 1, thumb + 1, y + 2, 0xff77ad54);
        for (int i = 0; i < CPU_MODES.length; i++) {
            int tick = x + span * i / (CPU_MODES.length - 1);
            fill(tick, y - 2, tick + 1, y + 3, 0xffb0b0b0);
        }
        fill(thumb - 3, y - 3, thumb + 4, y + 4, 0xff111111);
        fill(thumb - 2, y - 2, thumb + 3, y + 3, active ? YELLOW : WHITE);
        if (active) box(cpuTooltip, mx, my);
    }

    private void creationStatus(Component label, int left, int right) {
        int room = right - left;
        if (loadProgress == null) {
            text(fitText(label, room), (left + right) / 2, height - bandHeight / 2 - 4, WHITE, true);
            return;
        }
        int percent = Math.max(0, Math.min(100, loadProgress.fourwinds$creationPercent()));
        var number = RoadGame.literal(percent + "%");
        int numberWidth = font.width(number.getString());
        int labelWidth = font.width(label.getString());
        int y = height - bandHeight + 5;
        // Keep the number visible even when the translated label does not fit.
        if (labelWidth + 6 + numberWidth <= room) {
            int x = left + (room - labelWidth - 6 - numberWidth) / 2;
            text(label, x, y, WHITE, false);
            text(number, x + labelWidth + 6, y, GREEN, false);
        } else
            text(number, (left + right) / 2, y, GREEN, true);
        if (room < 6) return;
        fill(left, y + 11, right, y + 17, 0xff101010);
        fill(left + 1, y + 12, right - 1, y + 16, 0xff383838);
        int filled = (room - 2) * percent / 100;
        if (filled > 0) fill(left + 1, y + 12, left + 1 + filled, y + 16, 0xff80cf56);
    }

    private void toolbar(int mx, int my, Component status, int color) {
        if (sheet != Sheet.MAP) {
            fill(0, 0, width, height, 0xa8101010);
            panel(dialogX, dialogY, dialogWidth, dialogHeight);
            if (sheet == Sheet.PLAN) {
                icon(Icon.POST, panelX, dialogY + 5, 16);
                changesList(mx, my);
            } else {
                var label = sheet == Sheet.GENERATION ? tr("generation") : question();
                text(fitText(label, dialogWidth - 2 * DIALOG_PAD), width / 2,
                        dialogY + (sheet == Sheet.GENERATION ? 9 : 14), WHITE, true);
            }
        } else {
            strip(0);
            strip(height - bandHeight);
            icon(Icon.MAP, edge, (bandHeight - 16) / 2, 16);
            text(fitText(compact ? tr("short_title") : title, titleRoom), edge + 20, (bandHeight - 8) / 2, WHITE,
                    false);
            int y = bandHeight + edge;
            panel(edge, y, toolsW, toolHeight());
            panel(width - edge - zoomW, y, zoomW, zoomHeight());
            if (trayWidth > 0) panel(trayX, trayY, trayWidth, bh + 2 * inset);
            undoButton.active = first != null || session.canUndo();
            redoButton.active = first == null && session.canRedo();
            zoomIn.active = zoomAt < ZOOMS.length - 1;
            zoomOut.active = zoomAt > 0;
            createButton.active = first == null && (!session.savedWorld()
                    || session.canSave() && pending == null && later.isEmpty() && !decided);
            int left = cpuX, right = width - edge - createWidth - 5;
            if (decided && !back && !session.savedWorld()) {
                creationStatus(status, left, right);
            } else {
                if (cpuWidth > 0) {
                    drawCpu(mx, my);
                    left += cpuWidth + 5;
                }
                if (right - left >= 12)
                    text(fitText(status == null ? hint() : status, right - left), (left + right) / 2,
                            height - (bandHeight + 8) / 2, status == null ? WHITE : color, true);
            }
        }
        for (int i = 0; i < controls.size(); i++) {
            Control c = controls.get(i);
            if (decided || pending != null && (c.widget != exportButton || exportQueued)) c.widget.active = false;
            ops.add(new Op(Kind.BUTTON, i, 0, 0, 0, 0, null));
            if (c.selected) border(c.x, c.y, c.w, c.h, 0xffbc9955);
            int iconW = c.icon == null ? 0 : 16;
            int gap = c.icon == null || c.label == null ? 0 : 4;
            var label = c.label != null ? fitText(c.label, c.w - iconW - gap - 10) : EMPTY;
            int x = c.x + (c.left ? 6 : (c.w - iconW - gap - font.width(label.getString())) / 2);
            int y = c.y + c.h / 2;
            int ink = c.widget.active ? (c.selected ? YELLOW : WHITE) : GREY;
            if (c.icon != null) symbol(c.icon, x, y - 8, ink);
            if (c.label != null) text(label, x + iconW + gap, y - 4, ink, false);
        }
    }

    protected final AbstractWidget widget(Op op) { return controls.get(op.x0()).widget(); }

    protected static final Icon[] ICONS = Icon.values();

    private void symbol(Icon icon, int x, int y, int color) {
        if (icon.path != null) {
            icon(icon, x, y, 16);
            if (icon == Icon.EXPORT) {
                fill(x + 9, y + 7, x + 12, y + 12, GREEN);
                for (int j = 0; j < 4; j++)
                    fill(x + 6 + j, y + 11 + j, x + 15 - j, y + 12 + j, GREEN);
            }
        } else if (icon == Icon.FOLDER) {
            boolean enabled = color != GREY;
            int rim = enabled ? 0xff503417 : 0xff363636;
            fill(x + 1, y + 2, x + 7, y + 5, rim);
            fill(x + 1, y + 4, x + 15, y + 14, rim);
            fill(x + 2, y + 3, x + 6, y + 5, enabled ? 0xfff0c06a : 0xff888888);
            fill(x + 2, y + 5, x + 14, y + 13, enabled ? 0xffaf7332 : 0xff666666);
            fill(x + 2, y + 7, x + 14, y + 12, enabled ? 0xffe8b153 : 0xff929292);
            fill(x + 2, y + 7, x + 14, y + 8, enabled ? 0xffffdf8b : 0xffaaaaaa);
        } else if (icon == Icon.MINUS || icon == Icon.PLUS) {
            fill(x + 3, y + 7, x + 13, y + 9, color);
            if (icon == Icon.PLUS) fill(x + 7, y + 3, x + 9, y + 13, color);
        } else if (icon == Icon.CHECK) {
            for (int i = 0; i < 10; i++) {
                int row = y + 9 - Math.abs(i - 3);
                fill(x + 3 + i, row, x + 5 + i, row + 2, color == GREY ? GREY : 0xff99ff77);
            }
        } else {
            for (int i = 0; i < 5; i++) {
                int a = icon == Icon.UNDO ? 2 + i : 12 - i;
                fill(x + a, y + 6 - i, x + a + 2, y + 8 + i, color);
            }
            fill(x + 5, y + 6, x + 11, y + 8, color);
            int a = icon == Icon.UNDO ? 10 : 3;
            fill(x + a, y + 7, x + a + 3, y + 12, color);
            fill(x + a - (icon == Icon.UNDO ? 2 : 0), y + 11, x + a + (icon == Icon.UNDO ? 2 : 5), y + 13, color);
        }
    }

    private Component hint() {
        if (selected != null) return tr(compact ? "move_short" : "move");
        if (tool == Tool.ROAD) return tr(first == null ? "start" : "end");
        if (tool == Tool.SPAWN) return tr("put_spawn");
        if (tool == Tool.REMOVE) return tr("take_out");
        return tr(session.savedWorld() ? "saved.hint" : "select");
    }

    private int handleAt(double x, double y) {
        if (selected != null)
            for (int i = 0; i < selected.size(); i++) {
                var p = selected.point(i);
                if (Math.hypot(screenX(p.x()) - x, screenY(p.z()) - y) <= 6) return i;
            }
        return -1;
    }

    private void dot(int x, int y, boolean plus) {
        int r = plus ? 5 : 4;
        fill(x - r - 1, y - r - 1, x + r + 1, y + r + 1, 0xff102225);
        if (!plus) {
            border(x - r, y - r, 2 * r, 2 * r, 0xff78ffff);
            fill(x - 2, y - 2, x + 2, y + 2, WHITE);
        } else {
            fill(x - 3, y - 1, x + 3, y + 1, WHITE);
            fill(x - 1, y - 3, x + 1, y + 3, WHITE);
        }
    }

    private void handles(WorldPreview.Pick hover, int mx, int my) {
        for (int i = -1; i <= selected.size(); i++) {
            var p = selected.point(i);
            if (i < 0 || i == selected.size())
                mark(p, 0xff82ffff);
            else
                dot(screenX(p.x()), screenY(p.z()), false);
        }
        if (moving != null) {
            int color = session.overWater(moving) ? RED : YELLOW;
            band(selected.point(handle - 1), moving, color);
            band(moving, selected.point(insert ? handle : handle + 1), color);
            dot(screenX(moving.x()), screenY(moving.z()), false);
        } else if (handleAt(mx, my) < 0 && session.onRoad(selected, hover) && !session.overWater(hover)) {
            var p = hover.snapped();
            dot(screenX(p.x()), screenY(p.z()), true);
        }
    }

    private void changesList(int mouseX, int mouseY) {
        text(RoadGame.translated(T + "edits.title", String.valueOf(changes.size())), panelX + 20, dialogY + 9, WHITE,
                false);
        if (changes.isEmpty()) {
            text(RoadGame.translated(T + "edits.none"), panelX, listY, GREY, false);
            return;
        }
        int from = listStart(), hovered = changeAt(mouseX, mouseY);
        boolean remove = hovered >= 0 && mouseX >= panelX + panelW - 16;
        for (int i = from; i < Math.min(changes.size(), from + listRows); i++) {
            int y = listY + (i - from) * LINE;
            boolean over = i == hovered;
            if (over) fill(panelX - 2, y - 1, panelX + panelW, y + LINE - 1, 0x30FFFFFF);
            var line = RoadGame.literal((i + 1) + ". " + changes.get(i).getString());
            boolean failed = i < problems.size() && problems.get(i) != null;
            text(fitText(line, panelW - 22), panelX, y + 3, over ? WHITE : failed ? FAILED : GREY, false);
            text(RoadGame.literal("✕"), panelX + panelW - 11, y + 3, over && remove ? RED : 0xFFBA7973, false);
        }
        // Keep the hovered coordinates visible, even on small screens.
        int bottom = dialogY + dialogHeight - bh - DIALOG_PAD;
        int rule = listY + listRows * LINE + 1;
        fill(panelX, rule, panelX + panelW, rule + 1, 0xFF202020);
        if (message != null && System.currentTimeMillis() - messageAt < 2500) {
            text(fitText(message, panelW), width / 2, (rule + bottom - 8) / 2, messageGood ? GREEN : RED, true);
        } else if (hovered >= 0) {
            var problem = hovered < problems.size() ? problems.get(hovered) : null;
            var label = changes.get(hovered);
            String full = (hovered + 1) + ". " + label.getString();
            boolean clipped = font.width(full) > panelW - 22;
            if (problem != null)
                text(fitText(problem, panelW), width / 2, bottom - 24, FAILED, true);
            else if (clipped) {
                String rest = full.substring(font.plainSubstrByWidth(full, panelW - 30).length());
                text(fitText(RoadGame.literal("…" + rest), panelW), width / 2, bottom - 24, WHITE, true);
            }
            int hintY = problem != null || clipped ? bottom - 12 : (rule + bottom - 8) / 2;
            text(fitText(tr(remove ? "edits.remove" : "locate"), panelW), width / 2, hintY, remove ? RED : GREY, true);
        }
        if (changes.size() > listRows && listRows > 0) {
            int track = listRows * LINE, top = listY - 1, x = panelX + panelW + 2;
            int thumb = Math.max(6, track * listRows / changes.size());
            int at = top + (track - thumb) * from / Math.max(1, changes.size() - listRows);
            fill(x, top, x + 2, top + track, 0x40FFFFFF);
            fill(x, at, x + 2, at + thumb, 0xFFC0C0C0);
        }
    }

    private int listStart() {
        int last = Math.max(0, changes.size() - listRows);
        return listFrom < 0 ? last : Math.min(listFrom, last);
    }

    private int changeAt(double mouseX, double mouseY) {
        if (sheet != Sheet.PLAN || mouseX < panelX || mouseX >= panelX + panelW || mouseY < listY - 1
                || changes.isEmpty())
            return -1;
        int from = listStart();
        int row = (int) Math.floor((mouseY - listY + 1) / LINE);
        return row < 0 || row >= listRows || from + row >= changes.size() ? -1 : from + row;
    }

    private int zoomHeight() { return 2 * inset + 3 * bh + 2 * GAP; }

    private int scaleLeft() { return edge + toolsW + edge; }

    private int scaleRight() { return width - edge - zoomW - edge; }

    private int scaleTop() { return bandHeight + edge + zoomHeight() + edge; }

    private int scaleBottom() {
        return (trayWidth > 0 && trayX + trayWidth > scaleRight() ? trayY : height - bandHeight) - edge;
    }

    // The scale moves with the world. The gold pointers stay on the crosshair.
    private void rulers() {
        int cx = width / 2, cy = height / 2;
        int ink = 0xce11191f, white = 0xfff3f4e8, gold = 0xffffda89;
        // A small open centre keeps the selected block and its road visible underneath.
        for (int sign : new int[]{-1, 1}) {
            int a = sign < 0 ? -6 : 2, b = sign < 0 ? -1 : 7;
            fill(cx + a - 1, cy - 1, cx + b + 1, cy + 2, ink);
            fill(cx - 1, cy + a - 1, cx + 2, cy + b + 1, ink);
            fill(cx + a, cy, cx + b, cy + 1, white);
            fill(cx, cy + a, cx + 1, cy + b, white);
        }
        double scale = viewSpan * WorldPreview.PIXEL / side;
        double left = session.minX + viewU * WorldPreview.PIXEL - mapX * scale;
        double top = session.minZ + viewV * WorldPreview.PIXEL - mapY * scale;
        int x0 = scaleLeft(), x1 = scaleRight(), y0 = bandHeight + edge;
        int tick = 0xffaeaeae, shadow = 0xff171717;
        if (x1 - x0 >= 70) {
            panel(x0, y0, x1 - x0, bh);
            text(RoadGame.literal("X"), x0 + 9, y0 + 6, gold, true);
            fill(x0 + 16, y0 + 3, x0 + 17, y0 + bh - 3, shadow);
            fill(x0 + 17, y0 + 3, x0 + 18, y0 + bh - 3, 0xff505050);
            MapScale.ticks(left, scale, x0 + 21, x1 - 4, MapScale.interval(scale, 64), (px, block, major) -> {
                fill(px, y0 + bh - (major ? 7 : 5), px + 1, y0 + bh - 3, major ? white : tick);
                if (!major) return;
                var number = RoadGame.literal(Long.toString(block));
                int half = font.width(number.getString()) / 2;
                if (px - half >= x0 + 21 && px + half < x1 - 3) text(number, px, y0 + 4, white, true);
            });
            if (cx >= x0 + 24 && cx < x1 - 6)
                for (int i = 0; i < 3; i++)
                    fill(cx - 2 + i, y0 + bh - 3 + i, cx + 3 - i, y0 + bh - 2 + i, gold);
        }
        int start = scaleTop(), stop = scaleBottom(), x = width - edge - zoomW;
        if (stop - start < 46) return;
        panel(x, start, zoomW, stop - start);
        text(RoadGame.literal("Z"), x + zoomW / 2, start + 5, gold, true);
        fill(x + 3, start + 16, x + zoomW - 3, start + 17, shadow);
        fill(x + 3, start + 17, x + zoomW - 3, start + 18, 0xff505050);
        MapScale.ticks(top, scale, start + 21, stop - 4, MapScale.interval(scale, 26), (py, block, major) -> {
            fill(x + 3, py, x + (major ? 7 : 5), py + 1, major ? white : tick);
            if (!major) return;
            if (py < start + 25 || py > stop - 9) return;
            var number = RoadGame.literal(Long.toString(block));
            int px = x + zoomW - 4 - font.width(number.getString());
            if (px >= x + 9) text(number, px, py - 4, white, false);
        });
        if (cy >= start + 22 && cy < stop - 5)
            for (int i = 0; i < 3; i++)
                fill(x + i, cy - i, x + i + 1, cy + i + 1, gold);
    }

    private void box(List<Component> lines, int mouseX, int mouseY) {
        if (lines.isEmpty()) return;
        int h = (lines.size() - 1) * 12 + 9;
        int bottom = trayWidth > 0 ? trayY : height - bandHeight;
        int y = Math.max(bandHeight + edge + bh + 6, Math.min(mouseY - 12, bottom - h - 6));
        // Keep the text in the gap between the two tool palettes when the pointer is near the top.
        int top = bandHeight + edge + 2 * inset;
        int left = y < top + toolHeight() - 2 * inset + 6 ? edge + toolsW + 6 : 6;
        int right = width - edge - zoomW - 6;
        int w = 0;
        for (var l : lines)
            w = Math.min(right - left, Math.max(w, font.width(l.getString())));
        int x = mouseX + 12;
        if (x + w > right) x = Math.max(left, mouseX - w - 12);
        x = Math.max(left, Math.min(x, right - w));
        fill(x - 3, y - 4, x + w + 3, y + h + 3, 0xFF100010);
        fill(x - 3, y - 4, x + w + 3, y - 3, 0x505000FF);
        fill(x - 3, y + h + 2, x + w + 3, y + h + 3, 0x5028007F);
        for (int i = 0; i < lines.size(); i++)
            text(fitText(lines.get(i), w), x, y + i * 12, i == 0 ? WHITE : GREY, false);
    }

    private int screenX(int x) {
        return (int) Math.floor(mapX + ((x - session.minX) / (double) WorldPreview.PIXEL - viewU) * side / viewSpan);
    }

    private int screenY(int z) {
        return (int) Math.floor(mapY + ((z - session.minZ) / (double) WorldPreview.PIXEL - viewV) * side / viewSpan);
    }

    // The grid lives with the two clicked world positions. A readback after Undo or after
    // snapping can only update a discarded grid. Never wait for the device on the next frame.
    private final class Guide {
        PreviewPath path, waiting;
        private int version = -1;
        private long refreshAt;

        // Reuse the path shown on hover. If the user clicks first or the shader is still compiling, fall back
        // to a bounded CPU search.
        void place(WorldPreview.Pick a, WorldPreview.Pick b) {
            int x = a.x(), z = a.z(), u = b.x(), v = b.z();
            if (Math.hypot(u - x, v - z) > 3200) return;
            waiting = null;
            var hover = pointerGuide.path;
            version = session.version.get();
            if (hover != null && hover.connects(x, z, u, v) && pointerGuide.version == version)
                path = hover;
            else {
                path = new PreviewPath(x, z, u, v, session::draftColumn);
                path.solve();
            }
        }

        void show(WorldPreview.Pick a, WorldPreview.Pick b, int colour) {
            if (held == this && movedEnd != null) {
                if (moveStart)
                    a = movedEnd;
                else
                    b = movedEnd;
            }
            draw(a, b, colour);
            mark(a, colour);
            mark(b, colour);
        }

        void draw(WorldPreview.Pick a, WorldPreview.Pick b, int colour) {
            int x = a.x(), z = a.z(), u = b.x(), v = b.z();
            if (waiting != null) {
                if (!waiting.ready()) waiting.solve();
                path = waiting;
                waiting = null;
            }
            boolean moved = path == null || !path.connects(x, z, u, v);
            if (moved) path = null;
            int now = session.version.get();
            if ((moved || now != version) && (moved || System.nanoTime() >= refreshAt)
                    && Math.hypot(u - x, v - z) <= 3200) {
                version = now;
                refreshAt = System.nanoTime() + 100_000_000L;
                var next = new PreviewPath(x, z, u, v, session::draftColumn);
                if (path == null || !path.sameTerrain(next)) {
                    if (next.sampled() && held != this && gpu.start(next))
                        waiting = next;
                    else {
                        next.solve();
                        path = next;
                    }
                }
            }
            if (path == null || !path.sampled()) {
                band(a, b, colour);
                return;
            }
            double phase = 0;
            for (int i = 1; i <= path.steps; i++)
                phase = dots(screenX(path.x(i - 1)), screenY(path.z(i - 1)), screenX(path.x(i)), screenY(path.z(i)),
                        colour, phase);
        }
    }

    private void band(WorldPreview.Pick from, WorldPreview.Pick to, int color) {
        dots(screenX(from.x()), screenY(from.z()), screenX(to.x()), screenY(to.z()), color, 0);
    }

    private double dots(double x0, double y0, double x1, double y1, int color, double phase) {
        // The controls are live even before the first upload. Clip to the
        // viewport before stepping, especially when zooming past a waiting road.
        double dx = x1 - x0, dy = y1 - y0, length = Math.hypot(dx, dy);
        if (length == 0) return phase;
        double start = 0, end = 1;
        if (dx != 0) {
            start = Math.max(start, ((dx > 0 ? 0 : width) - x0) / dx);
            end = Math.min(end, ((dx > 0 ? width : 0) - x0) / dx);
        }
        if (dy != 0) {
            start = Math.max(start, ((dy > 0 ? 0 : height) - y0) / dy);
            end = Math.min(end, ((dy > 0 ? height : 0) - y0) / dy);
        }
        for (double d = phase + 4 * Math.ceil((start * length - phase) / 4); d < end * length; d += 4) {
            int x = (int) Math.round(x0 + dx * d / length), y = (int) Math.round(y0 + dy * d / length);
            if (mouseOnMap(x, y)) fill(x, y, Math.min(x + 2, width), Math.min(y + 2, height - bandHeight), color);
        }
        return phase - length + 4 * Math.ceil((length - phase) / 4);
    }

    // Take samples in screen space so a long road at low zoom costs no more than the visible part.
    private void highlight(boolean eastWest, int start, int end, java.util.function.IntUnaryOperator center) {
        double perPixel = viewSpan * WorldPreview.PIXEL / side;
        double base = (eastWest ? session.minX : session.minZ) + (eastWest ? viewU : viewV) * WorldPreview.PIXEL;
        int left = Math.max(0, (int) Math.floor((start - base) / perPixel));
        int right = Math.min(side - 1, (int) Math.floor((end - base) / perPixel));
        for (int i = left; i <= right; i += 2) {
            int at = Math.max(start, Math.min(end, (int) Math.floor(base + (i + .5) * perPixel)));
            int across = center.applyAsInt(at);
            int x = eastWest ? mapX + i : screenX(across), y = eastWest ? screenY(across) : mapY + i;
            if (mouseOnMap(x, y)) fill(Math.max(x - 1, mapX), Math.max(y - 1, mapY),
                    Math.min(x + 2, mapX + side), Math.min(y + 2, mapY + side), RED);
        }
    }

    private void mark(WorldPreview.Pick place, int color) {
        double scale = side / viewSpan;
        int sx = screenX(place.x()), sz = screenY(place.z());
        int r = (int) Math.max(6, Math.min(10, 4 * scale));
        if (sx < 0 || sz < bandHeight || sx >= width || sz >= height - bandHeight) return;
        border(sx - r - 1, sz - r - 1, r * 2 + 2, r * 2 + 2, 0xff172321);
        fill(sx - r, sz - r, sx + r, sz - r + 1, color);
        fill(sx - r, sz + r - 1, sx + r, sz + r, color);
        fill(sx - r, sz - r, sx - r + 1, sz + r, color);
        fill(sx + r - 1, sz - r, sx + r, sz + r, color);
    }

    private void fill(int x0, int y0, int x1, int y1, int color) {
        ops.add(new Op(Kind.FILL, x0, y0, x1, y1, color, null));
    }

    private void text(Component text, int x, int y, int color, boolean centered) {
        ops.add(new Op(centered ? Kind.CENTERED : Kind.TEXT, x, y, x, y, color, text));
    }

    private void fit() {
        int size = session.size;
        double span = size / zoom;
        if (Double.isNaN(centerU)) {
            centerU = size / 2.0;
            centerV = size / 2.0;
        }
        viewSpan = span;
        viewU = centerU - span / 2;
        viewV = centerV - span / 2;
        // Thin only the map lattice at overview zooms. Zooming back in reuses aligned samples.
        double perPixel = viewSpan * WorldPreview.PIXEL
                / Math.min(1920, side * Math.max(1, minecraft.getWindow().getGuiScale()));
        double top = viewV + (bandHeight - mapY) * viewSpan / side;
        int stride = zoom <= 0.25 ? 8 : zoom <= 0.5 ? 4 : perPixel < 4 ? 1 : 2;
        double blocksPerPixel = viewSpan * WorldPreview.PIXEL / side;
        // Grow only when crossing a decimal boundary. Keep the palette still during the return trip.
        double farZ = Math.abs(session.minZ + centerV * WorldPreview.PIXEL) + viewSpan * WorldPreview.PIXEL / 2;
        if (farZ >= 10_000) {
            int digits = Long.toString((long) farZ).length();
            if (digits > zDigits) {
                zDigits = digits;
                refresh = true;
            }
        }
        boolean padded = session.adjustableCpu();
        padX = padded ? MapScale.border(side, blocksPerPixel) : 0;
        padY = padded ? MapScale.border(height - 2 * bandHeight, blocksPerPixel) : 0;
        if (side > 0 && height > 2 * bandHeight)
            session.look(viewU, top, viewSpan, (height - 2 * bandHeight) * viewSpan / side, stride,
                    dragging && handle < 0,
                    (int) Math.ceil(padX * blocksPerPixel), (int) Math.ceil(padY * blocksPerPixel));
    }

    private void draftDot(int x, int y) {
        x += mapX;
        y += bandHeight;
        if (mouseOnMap(x, y)) fill(x, y, Math.min(x + 2, width), Math.min(y + 2, height - bandHeight), 0xB59EF6FF);
    }

    private boolean mouseOnMap(double x, double y) {
        if (sheet != Sheet.MAP || x < 0 || y < bandHeight || x >= width || y >= height - bandHeight) return false;
        double dy = y - bandHeight - edge;
        if (dy >= 0 && x >= edge && x < edge + toolsW && dy < toolHeight()) return false;
        if (dy >= 0 && dy < bh && x >= scaleLeft() && x < scaleRight() && scaleRight() - scaleLeft() >= 70)
            return false;
        if (x >= width - edge - zoomW && x < width - edge) {
            if (dy >= 0 && dy < zoomHeight()) return false;
            if (y >= scaleTop() && y < scaleBottom() && scaleBottom() - scaleTop() >= 46) return false;
        }
        return trayWidth == 0 || y < trayY || y >= trayY + bh + 2 * inset || x < trayX || x >= trayX + trayWidth;
    }

    private WorldPreview.Pick pickAt(double x, double y) {
        fit();
        double u = viewU + (x - mapX) * viewSpan / side, v = viewV + (y - mapY) * viewSpan / side;
        double scale = WorldPreview.PIXEL * viewSpan / side;
        if (tool == Tool.ROAD && pending != null) return session.aimAt(u, v, scale);
        var pick = tool == Tool.ROAD ? session.buildAt(u, v, scale) : session.pickAt(u, v, scale, selected);
        return pick != null && tool == Tool.ROAD ? pick.snapped() : pick;
    }

    protected final boolean scrolled(double x, double y, double amount) {
        if (amount == 0 || pressed || slidingCpu) return false;
        if (onCpu(x, y)) {
            session.cpuMode(session.cpuMode() + (int) Math.signum(amount));
            session.saveCpuMode();
            return true;
        }
        if (sheet == Sheet.PLAN && x >= panelX && x < panelX + panelW + 6 && y >= listY - 1
                && y < listY + listRows * LINE) {
            int last = Math.max(0, changes.size() - listRows);
            int next = Math.max(0, Math.min(last, listStart() - (int) Math.signum(amount)));
            listFrom = next >= last ? -1 : next;
            return true;
        }
        if (!mouseOnMap(x, y)) return false;
        zoomTo(zoomAt + (amount > 0 ? 1 : -1), x, y);
        return true;
    }

    // Keep the same world position under the cursor while zooming.
    private void zoomTo(int at, double x, double y) {
        at = Math.max(0, Math.min(ZOOMS.length - 1, at));
        if (at == zoomAt) return;
        fit();
        double span = session.size / zoom;
        double atU = centerU - span / 2 + (x - mapX) * span / side, atV = centerV - span / 2 + (y - mapY) * span / side;
        double nextSpan = session.size / ZOOMS[at];
        centerU = atU - (x - mapX) * nextSpan / side + nextSpan / 2;
        centerV = atV - (y - mapY) * nextSpan / side + nextSpan / 2;
        zoomAt = at;
        zoom = ZOOMS[at];
    }

    private boolean grab(Guide guide, WorldPreview.Pick a, WorldPreview.Pick b, double x, double y) {
        double left = Math.hypot(screenX(a.x()) - x, screenY(a.z()) - y);
        double right = Math.hypot(screenX(b.x()) - x, screenY(b.z()) - y);
        if (Math.min(left, right) > 5) return false;
        held = guide;
        moveStart = left < right;
        return true;
    }

    private void dropEnd(WorldPreview.Pick target) {
        inputFrame = true;
        if (held == pendingGuide && resolving) {
            if (moveStart)
                pendingFrom = target;
            else
                pendingTo = target;
            pendingGuide.place(pendingFrom, pendingTo);
        } else {
            // Keep queue order. A later stroke must still snap to all earlier edits.
            int count = later.size();
            for (int i = 0; i < count; i++) {
                var stroke = later.removeFirst();
                if (stroke.guide() == held) {
                    stroke = new Stroke(moveStart ? target : stroke.from(), moveStart ? stroke.to() : target, held);
                    held.place(stroke.from(), stroke.to());
                }
                later.addLast(stroke);
            }
        }
    }

    protected final boolean pressed(double x, double y, int button) {
        if (slidingCpu) return true;
        if (button == 0 && !pressed && onCpu(x, y)) {
            slidingCpu = true;
            slideCpu(x);
            return true;
        }
        if (pending != null && button == 1) {
            cancelClicks();
            return true;
        }
        if (decided || pending != null && (tool != Tool.ROAD || reshaping)) return true;
        int change = pending == null ? changeAt(x, y) : -1;
        if (button == 0 && change >= 0) {
            selected = null;
            if (x >= panelX + panelW - 16)
                act(session.removeEdit(change));
            else {
                var spot = session.editPosition(change);
                if (spot != null) {
                    centerU = (spot.x() - session.minX) / (double) WorldPreview.PIXEL;
                    centerV = (spot.z() - session.minZ) / (double) WorldPreview.PIXEL;
                }
                choose(Tool.NONE);
            }
            return true;
        }
        if (!mouseOnMap(x, y)) return false;
        int at = handleAt(x, y);
        if (button == 1) {
            if (at >= 0)
                reshape(kind, at, null, false);
            else if (first != null)
                undo();
            else
                choose(Tool.NONE);
            return true;
        }
        if (button != 0 && button != 2) return false;
        handle = -1;
        held = null;
        movedEnd = null;
        if (button == 0 && pending != null && !exportQueued) {
            for (var it = later.descendingIterator(); it.hasNext();) {
                var road = it.next();
                if (grab(road.guide(), road.from(), road.to(), x, y)) break;
            }
            if (held == null && resolving) grab(pendingGuide, pendingFrom, pendingTo, x, y);
        }
        if (button == 0 && selected != null && held == null) {
            var pick = pickAt(x, y);
            insert = at < 0;
            if (!insert || session.onRoad(selected, pick)) {
                handle = insert ? selected.segment(pick) : at;
                moving = insert ? pick.snapped() : selected.point(at);
            }
        }
        pressed = true;
        pressButton = button;
        dragging = button == 2;
        pressX = x;
        pressY = y;
        pressU = centerU;
        pressV = centerV;
        return true;
    }

    protected final boolean dragged(double x, double y, int button) {
        if (slidingCpu && button == 0) {
            slideCpu(x);
            return true;
        }
        if (!pressed || button != pressButton) return false;
        if (!dragging && Math.abs(x - pressX) + Math.abs(y - pressY) > 3) dragging = true;
        if (dragging && held != null) {
            movedEnd = mouseOnMap(x, y) ? pickAt(x, y) : null;
        } else if (dragging && handle >= 0) {
            moving = mouseOnMap(x, y)
                    ? session.dragAt(viewU + (x - mapX) * viewSpan / side, viewV + (y - mapY) * viewSpan / side)
                    : null;
        } else if (dragging) {
            double span = session.size / zoom;
            centerU = pressU - (x - pressX) * span / side;
            centerV = pressV - (y - pressY) * span / side;
        }
        return true;
    }

    protected final boolean released(double x, double y, int button) {
        if (slidingCpu && button == 0) {
            slideCpu(x);
            finishCpuDrag();
            return true;
        }
        if (!pressed || button != pressButton) return false;
        pressed = false;
        if (held != null && dragging) {
            if (mouseOnMap(x, y)) dropEnd(pickAt(x, y));
            held = null;
            movedEnd = null;
            dragging = false;
            resolveClicks();
            return true;
        }
        held = null;
        if (handle >= 0) {
            if ((dragging || insert) && mouseOnMap(x, y)) {
                var target = dragging ? pickAt(x, y) : moving;
                // A null target means delete in reshape. Dropping on an unplanned tile cancels instead.
                if (target != null) reshape(kind, handle, target, insert);
            }
            moving = null;
            handle = -1;
        } else if (!dragging && button == 0 && mouseOnMap(x, y)) use(pickAt(x, y));
        dragging = false;
        return true;
    }

    private boolean canQueue() {
        return tool == Tool.ROAD && !reshaping && !exportQueued && later.size() + 1 < MAX_STROKES;
    }

    private void cancelClicks() {
        inputFrame = true;
        if (held != null) {
            pressed = dragging = false;
            held = null;
            movedEnd = null;
            return;
        }
        if (first != null) {
            first = null;
            return;
        }
        if (!later.isEmpty()) {
            first = later.removeLast().from();
            return;
        }
        if (!resolving) return;
        if (refused != null) {
            act(refused);
            refused = null;
        }
        resolving = false;
        pending = null;
        exportQueued = retryFromStart = false;
        first = pendingFrom;
        pendingFrom = pendingTo = null;
        refreshButtons();
        resolveClicks();
    }

    // Show the guide immediately, but only submit resolved points.
    // The second click can still be undone while the map catches up.
    private void resolveClicks() {
        if (held != null && held == pendingGuide) return;
        if (resolving) {
            pendingFrom = session.resolveClick(pendingFrom);
            pendingTo = session.resolveClick(pendingTo);
            if (KINDS[kind].equals("lane") && (pendingFrom.provisional() || pendingTo.provisional())) {
                var a = session.settlement(pendingFrom);
                var b = session.settlement(pendingTo);
                if (a != null && b != null) {
                    pendingFrom = a;
                    pendingTo = b;
                }
            }
            if (session.planFailed() || !pendingFrom.provisional() && !pendingTo.provisional()) {
                resolving = false;
                retryFromStart = !session.planFailed() && !session.overWater(pendingFrom);
                pending = session.planFailed() ? CompletableFuture.completedFuture(tr("status.failed"))
                        : session.addPath(pendingFrom, pendingTo, KINDS[kind]);
            }
        } else if (pending == null && first != null && first.provisional()) {
            first = session.resolveClick(first);
            if (session.planFailed() || session.overWater(first)) {
                first = null;
                act(tr(session.planFailed() ? "status.failed" : "edit.water"));
            }
        }
        var a = resolving ? pendingFrom : pending == null ? first : null;
        var b = resolving ? pendingTo : null;
        if (a != focusedFrom || b != focusedTo) {
            session.focusClicks(a, b);
            focusedFrom = a;
            focusedTo = b;
        }
    }

    private void use(WorldPreview.Pick pick) {
        if (pick == null) return;
        switch (tool) {
            case NONE -> {
                selected = session.select(pick);
                if (selected != null) kind = selected.tier();
                message = null;
                refreshButtons();
            }
            case REMOVE -> act(session.remove(pick));
            case SPAWN -> {
                act(session.setSpawn(pick));
                if (message == null) choose(Tool.NONE);
            }
            case ROAD -> {
                inputFrame = true;
                if (pending != null) {
                    if (!canQueue()) return;
                    if (first == null)
                        first = pick;
                    else {
                        var guide = new Guide();
                        guide.place(first, pick);
                        later.addLast(new Stroke(first, pick, guide));
                        first = null;
                    }
                    return;
                }
                if (session.overWater(pick)) {
                    act(tr("edit.water"));
                    return;
                }
                if (first == null) {
                    first = pick;
                    message = null;
                    resolveClicks();
                    return;
                }
                // Snapping may change the distance. Apply the final limits only after both hits.
                var problem = first.provisional() || pick.provisional() ? null : session.pathProblem(first, pick);
                if (problem != null) {
                    act(problem);
                    return;
                }
                var start = first;
                first = null;
                beginRoad(start, pick, new Guide());
            }
        }
    }

    private void beginRoad(WorldPreview.Pick from, WorldPreview.Pick to, Guide guide) {
        pendingGuide = guide;
        if (guide.path == null) guide.place(from, to);
        retryFromStart = true;
        pendingFrom = from;
        pendingTo = to;
        message = null;
        resolving = from.provisional() || to.provisional();
        if (resolving) {
            pending = new CompletableFuture<>();
            resolveClicks();
        } else
            pending = session.addPath(from, to, KINDS[kind]);
    }

    private void act(Component problem) {
        message = problem;
        messageGood = false;
        messageAt = System.currentTimeMillis();
        changesAt = -1;
        refreshButtons();
    }

    private void decide(boolean create) {
        if (decided || pending != null) return;
        open(Sheet.MAP);
        if (session.savedWorld()) {
            if (create) {
                var error = session.savePlan();
                if (error != null) {
                    act(error);
                    return;
                }
            }
            // Never join the temporary world, even after saving.
            decided = back = true;
            session.decide(false);
            return;
        }
        decided = true;
        back = !create;
        SettingsLink.log("Preview screen: " + (create ? "create" : "back") + " with " + session.edits() + " changes");
        // Wait for the world-load loop to return before leaving.
        // The integrated server still has to finish starting.
        if (!create) {
            WorldPreview.afterLoad = () -> {
                release();
                leave();
                session.dropWorld();
            };
        }
        session.decide(create);
    }

    @Override
    public void removed() {
        finishCpuDrag();
        // Returning from generation settings reuses the map. A saved plan has no settings screen.
        if (session.savedWorld()) session.decide(false);
        if (session.savedWorld() || decided && !back) release();
        super.removed();
    }

    private void autotest() {
        long now = System.currentTimeMillis();
        if (autoAt == 0) autoAt = now;
        // Screenshots capture the preceding frame. Wait for the last edit to settle before taking one.
        if (sweep > 0 || session.busy() || pending != null || session.version.get() == 0) {
            idleSince = 0;
            return;
        }
        if (idleSince == 0) idleSince = now;
        if (now - autoAt < 1500 || now - idleSince < 1500) return;
        autoAt = now;
        boolean walk = AUTOTEST.contains("walk");
        switch (autoStep++) {
            case 0 -> {
                shot("preview-1-planned");
                SettingsLink.log("Preview autotest: planned: " + session.status().getString());
            }
            case 1 -> {
                if (!walk) {
                    autoStep = 20;
                    return;
                }
                if (edits != null && !data.explored && !data.density.isEmpty()) {
                    int before = edits.density();
                    nextDensity();
                    SettingsLink.log(
                            "Preview autotest: density " + before + " -> " + (edits == null ? "?" : edits.density()));
                }
            }
            case 2 -> {
                shot("preview-2-density");
                // Exercise the moving draft before committing either endpoint.
                if (AUTOTEST.startsWith("player"))
                    for (var road : session.roads(false)) {
                        if (landNear(road.x(), road.z(), 160) == null) continue;
                        zoomAt = WHOLE;
                        zoom = ZOOMS[WHOLE];
                        centerU = Double.NaN;
                        fit();
                        tool = Tool.ROAD;
                        click(road.x(), road.z());
                        sweep = 240;
                        break;
                    }
            }
            case 3 -> {
                if (first != null) key('Z', MOD_CONTROL);
                // Connect a generated road to open land.
                lastAnswer = RoadGame.literal("no road with open land beside it");
                for (var road : session.roads(false)) {
                    var at = session.pick(session.pixelX(road.x()), session.pixelZ(road.z()));
                    var land = landNear(road.x(), road.z(), 160);
                    if (at == null || !at.road() || land == null) continue;
                    draw(road.x(), road.z(), land.x(), land.z());
                    break;
                }
            }
            case 4 -> {
                SettingsLink.log("Preview autotest: road from a road: " + answer(lastAnswer));
                // Repeat with a village as the starting point.
                lastAnswer = RoadGame.literal("no village with open land beside it");
                for (var village : session.places("village")) {
                    var land = landNear(village.x(), village.z(), 200);
                    if (land == null) continue;
                    draw(village.x(), village.z(), land.x(), land.z());
                    break;
                }
            }
            case 5 -> SettingsLink.log("Preview autotest: road from a village: " + answer(lastAnswer));
            case 6 -> {
                shot("preview-3-edits");
                SettingsLink.log("Preview autotest: changes: " + lines());
            }
            case 7 -> {
                // Pick a road away from a place marker so the Remove tool hits the road.
                Component problem = RoadGame.literal("no road");
                choose(Tool.REMOVE);
                for (var road : session.roads(false)) {
                    var at = session.pick(session.pixelX(road.x()), session.pixelZ(road.z()));
                    if (at == null || !at.road()) continue;
                    int[] parts = {0};
                    boolean canCut = session.traceCut(at, (ew, start, end, center) -> parts[0]++);
                    if (!canCut) continue;
                    if (parts[0] == 0) throw new AssertionError("Cut had no visible road");
                    SettingsLink.log("Preview autotest: highlighted " + parts[0] + " road sections before removal");
                    click(road.x(), road.z());
                    problem = message;
                    if (problem == null) break;
                }
                choose(Tool.REMOVE);
                act(problem);
                SettingsLink.log("Preview autotest: cut: " + answer(problem));
            }
            case 8 -> {
                shot("preview-4-cut");
                SettingsLink.log("Preview autotest: changes: " + lines());
            }
            case 9 -> {
                act(session.undo());
                SettingsLink.log("Preview autotest: undo");
            }
            case 10 -> {
                shot("preview-5-undo");
                SettingsLink.log("Preview autotest: changes: " + lines());
            }
            case 11 -> {
                scrolled(mapX + side / 2.0, mapY + side / 2.0, 1);
                scrolled(mapX + side / 2.0, mapY + side / 2.0, 1);
                scrolled(panelX + 4, listY + 2, 1);
                SettingsLink.log("Preview autotest: list from " + listStart() + " of " + changes.size() + " in "
                        + listRows + " rows");
                scrolled(panelX + 4, listY + 2, -1);
                SettingsLink.log("Preview autotest: zoom " + zoom);
            }
            case 12 -> shot("preview-6-zoom");
            case 13 -> {
                // Zoom out beyond the initially surveyed area.
                while (zoomAt > 1)
                    zoomTo(zoomAt - 1, mapX + side / 2.0, mapY + side / 2.0);
                fit();
                SettingsLink.log("Preview autotest: zoom out to " + zoom);
            }
            case 14 -> {
                shot("preview-7-wide");
                SettingsLink.log("Preview autotest: wide: " + session.status().getString());
            }
            case 15 -> {
                // Drag west to request another screen of terrain to the east.
                zoomTo(WHOLE, mapX + side / 2.0, mapY + side / 2.0);
                pressed(mapX + side - 2, mapY + side / 2.0, 2);
                dragged(mapX + 2, mapY + side / 2.0, 2);
                released(mapX + 2, mapY + side / 2.0, 2);
                fit();
                SettingsLink.log("Preview autotest: dragged east to " + Math.round(viewU) + "," + Math.round(viewV));
            }
            case 16 -> {
                shot("preview-8-east");
                SettingsLink.log("Preview autotest: east: " + session.status().getString());
            }
            case 17 -> {
                centerU = -5;
                fit();
                if (centerU != -5) throw new AssertionError("West pan reset to spawn");
                SettingsLink.log("Preview autotest: west pan retained");
                centerU = Double.NaN;
                var land = landNear(session.spawnX(), session.spawnZ(), 300);
                if (land == null) {
                    SettingsLink.log("Preview autotest: no land for the spawn");
                    return;
                }
                choose(Tool.SPAWN);
                use(land);
                if (message == null) {
                    key(KEY_HOME, 0);
                    if (centerU != (land.x() - session.minX) / (double) WorldPreview.PIXEL
                            || centerV != (land.z() - session.minZ) / (double) WorldPreview.PIXEL)
                        throw new AssertionError("Home missed the selected spawn");
                    SettingsLink.log("Preview autotest: Home found the selected spawn");
                }
                SettingsLink.log("Preview autotest: spawn at " + land.x() + " " + land.z() + ": " + answer(message));
            }
            case 18 -> {
                export();
                SettingsLink.log("Preview autotest: export: ok=" + session.exported());
            }
            case 19 -> {
                shot("preview-9-spawn");
                SettingsLink.log("Preview autotest: changes: " + lines());
            }
            case 20 -> decide(!AUTOTEST.endsWith("back"));
            default -> {
            }
        }
    }

    private long idleSince;
    private int sweep;
    private Component lastAnswer;

    private void click(int x, int z) {
        fit();
        double sx = mapX + ((x - session.minX) / (double) WorldPreview.PIXEL - viewU) * side / viewSpan,
                sz = mapY + ((z - session.minZ) / (double) WorldPreview.PIXEL - viewV) * side / viewSpan;
        pressed(sx, sz, 0);
        released(sx, sz, 0);
    }

    private void draw(int x0, int z0, int x1, int z1) {
        // Fit the original survey so both clicks fall inside the map.
        zoomAt = WHOLE;
        zoom = ZOOMS[WHOLE];
        centerU = Double.NaN;
        fit();
        tool = Tool.ROAD;
        first = null;
        message = null;
        click(x0, z0);
        if (first != null) {
            int count = session.edits();
            var start = first;
            use(first);
            if (message == null || first != start || pending != null)
                throw new AssertionError("Start lost after a short route");
            use(new WorldPreview.Pick("water", x1, z1, null));
            if (message == null || first != start || pending != null) throw new AssertionError("Start lost at water");
            use(new WorldPreview.Pick("land", start.x() + 3201, start.z(), null));
            if (message == null || first != start || pending != null)
                throw new AssertionError("Start lost beyond limit");
            for (int distance : new int[]{24, 3200}) {
                var end = new WorldPreview.Pick("land", start.x() + distance, start.z(), null);
                if (session.pathProblem(start, end) != null) throw new AssertionError("Valid limit refused");
            }
            SettingsLink.log("Preview autotest: water and distance checks retained start, 24 and 3200 allowed");
            key('Z', MOD_CONTROL);
            if (first != null || count != session.edits()) throw new AssertionError("Undo removed a previous edit");
            click(x0, z0);
            SettingsLink.log("Preview autotest: unfinished point cancelled without changing roads");
        }
        click(x1, z1);
        lastAnswer = pending != null ? RoadGame.literal("no answer")
                : message != null ? message : RoadGame.literal("nothing was looked for");
        refreshButtons();
    }

    private WorldPreview.Pick landNear(int x, int z, int blocks) {
        for (int a = 0; a < 16; a++) {
            double angle = a * Math.PI / 8;
            int bx = x + (int) Math.round(blocks * Math.cos(angle)),
                    bz = z + (int) Math.round(blocks * Math.sin(angle));
            var p = session.pick(session.pixelX(bx), session.pixelZ(bz));
            if (p != null && p.kind().equals("land")) return p;
        }
        return null;
    }

    private static String answer(Component problem) {
        return problem == null ? "done" : "refused, " + problem.getString();
    }

    private String lines() {
        var out = new ArrayList<String>();
        var problems = session.editProblems();
        var lines = session.editLines();
        for (int i = 0; i < lines.size(); i++)
            out.add(lines.get(i).getString()
                    + (i < problems.size() && problems.get(i) != null ? " (" + problems.get(i).getString() + ")" : ""));
        return out.isEmpty() ? "none" : String.join("; ", out);
    }
}
