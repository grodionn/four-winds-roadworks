package dev.fourwinds.roads.client;

import dev.fourwinds.roads.RoadGame;
import dev.fourwinds.roads.gen.RoadPatterns;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.level.block.Block;

/**
 * Edit the blocks in a road pattern.
 * The sample road and the picker use the same replacement rules as the generator.
 */
final class PatternTab {
    static final String KEY = "roadPattern";
    private static final String P = SettingsCore.T + "pattern.", ALL = "all";
    private static final int SLOT = 20, GAP = 2, WHITE = 0xFFFFFFFF, GREY = 0xFFA0A0A0, YELLOW = 0xFFFFFF55;
    private static final int MARGIN = 2;

    private final SettingsCore screen;
    private int country, road, design;
    private boolean everywhere;
    private Block picking;
    private boolean steps;
    private EditBox search;
    private String words = "";
    private boolean typed;
    private int page, pages = 1;

    PatternTab(SettingsCore screen) { this.screen = screen; }

    private SettingsEdits edits() { return screen.edits(); }

    private static MutableComponent text(String key, Object... args) { return RoadGame.translated(P + key, args); }

    private Map<String, String> entries() { return RoadPatterns.entries(edits().value(KEY)); }

    private static String biome(String country) {
        String[] names = switch (country) {
            case "wetland" -> new String[]{"swamp"};
            case "snowy" -> new String[]{"snowy_plains", "snowy_tundra"};
            case "deep_forest" -> new String[]{"dark_forest"};
            case "cherry" -> new String[]{"cherry_grove"};
            case "temperate" -> new String[]{"plains"};
            default -> new String[]{country};
        };
        for (String name : names)
            if (Language.getInstance().has("biome.minecraft." + name)) return "biome.minecraft." + name;
        return null;
    }

    // Skip styles whose biome doesn't exist in this Minecraft version.
    private static List<String> countries() {
        var out = new ArrayList<String>();
        for (String c : RoadPatterns.countries())
            if (biome(c) != null) out.add(c);
        return out;
    }

    void reset() {
        picking = null;
        page = 0;
        words = "";
        search = null;
    }

    void tick() {
        if (typed) {
            typed = false;
            page = 0;
            screen.rebuild();
        }
    }

    boolean scrolled(int by) {
        int next = picking == null ? design + by : Math.max(0, Math.min(pages - 1, page + by));
        if (picking == null)
            design = next;
        else if (next == page)
            return false;
        else
            page = next;
        screen.rebuild();
        return true;
    }

    void layout(int top, int bottom) {
        if (picking != null)
            pick(top, bottom);
        else
            road(top, bottom);
    }

    private void road(int top, int bottom) {
        var countries = countries();
        String c = countries.get(Math.floorMod(country, countries.size())), r = RoadPatterns.ROADS.get(road);
        int cx = screen.width / 2, col = Math.min(260, (screen.width - 30) / 2), left = cx - col - 5, right = cx + 5;
        screen.add(screen.button(left, top, col, SLOT,
                RoadGame.translated("options.generic_value", text("biome"), RoadGame.translated(biome(c))),
                () -> {
                    country = (Math.floorMod(country, countries.size()) + 1) % countries.size();
                    design = 0;
                    screen.rebuild();
                }));
        screen.add(screen.button(right, top, col, SLOT,
                RoadGame.translated("options.generic_value", text("road"), text("road." + r)),
                () -> {
                    road = (road + 1) % RoadPatterns.ROADS.size();
                    design = 0;
                    screen.rebuild();
                }));
        int y = top + SLOT + 4;
        preview(c, r, left, y, col, bottom - SLOT - 2 - y);
        int designs = RoadPatterns.designs(c, r);
        if (designs > 1) {
            int middle = left + col / 2;
            screen.add(screen.button(middle - 70, bottom - SLOT, SLOT, SLOT, RoadGame.literal("<"), () -> {
                design--;
                screen.rebuild();
            }));
            screen.add(screen.button(middle + 50, bottom - SLOT, SLOT, SLOT, RoadGame.literal(">"), () -> {
                design++;
                screen.rebuild();
            }));
            screen.label(text("design", String.valueOf(Math.floorMod(design, designs) + 1), String.valueOf(designs)),
                    middle, bottom - 14, GREY, true);
        }
        screen.label(text("blocks"), right, y, WHITE, false);
        y = slots(c, r, RoadPatterns.blocks(c, r), false, right, y + 11, col) + 3;
        screen.label(text("steps"), right, y, WHITE, false);
        slots(c, r, RoadPatterns.stairs(c, r), true, right, y + 11, col);
        int half = (col - 4) / 2;
        var scope = screen.add(
                screen.button(right, bottom - SLOT, half, SLOT, text(everywhere ? "scope.all" : "scope.here"), () -> {
                    everywhere = !everywhere;
                    screen.rebuild();
                }));
        screen.tooltip(scope, text("scope.hint"));
        var reset = screen.add(screen.button(right + half + 4, bottom - SLOT, col - half - 4, SLOT,
                RoadGame.translated("controls.reset"), () -> {
                    var map = entries();
                    if (everywhere)
                        map.clear();
                    else
                        map.keySet().removeIf(k -> k.startsWith(c + "/" + r + "/"));
                    save(map);
                }));
        reset.active = everywhere ? !entries().isEmpty()
                : entries().keySet().stream().anyMatch(k -> k.startsWith(c + "/" + r + "/"));
        screen.tooltip(reset, text(everywhere ? "reset.all" : "reset.here"));
    }

    private void save(Map<String, String> map) {
        edits().set(KEY, RoadPatterns.text(map));
        screen.rebuild();
    }

    /**
     * Try the most specific replacement first.
     * For a tie, a biome override takes precedence over a road type override.
     */
    private static Block chosen(Map<String, String> map, String c, String r, Block block) {
        String id = RoadPatterns.id(block);
        for (String key : new String[]{c + "/" + r, c + "/" + ALL, ALL + "/" + r, ALL + "/" + ALL}) {
            String to = map.get(key + "/" + id);
            if (to != null && RoadPatterns.block(to) != null) return RoadPatterns.block(to);
        }
        return null;
    }

    private int slots(String c, String r, List<Block> blocks, boolean forSteps, int x0, int y, int w) {
        int per = Math.max(1, (w + GAP) / (SLOT + GAP)), i = 0;
        var map = entries();
        for (Block block : blocks) {
            var own = chosen(map, c, r, block);
            var now = own != null ? own : RoadPatterns.shown(block);
            int x = x0 + i % per * (SLOT + GAP), at = y + i / per * (SLOT + GAP);
            i++;
            var b = screen.add(screen.button(x, at, SLOT, SLOT, RoadGame.literal(""), () -> {
                picking = block;
                steps = forSteps;
                words = "";
                search = null;
                page = 0;
                screen.rebuild();
            }));
            MutableComponent tip = RoadGame.literal("").append(now.getName());
            if (own != null) tip.append("\n")
                    .append(text("was", RoadPatterns.shown(block).getName()).withStyle(ChatFormatting.YELLOW));
            screen.tooltip(b, tip.append("\n").append(text("click").withStyle(ChatFormatting.GRAY)));
            screen.icon(now, x + 2, at + 2, 0, 1);
            if (own != null) screen.mark(x, at, SLOT, YELLOW);
        }
        return y + (i + per - 1) / per * (SLOT + GAP);
    }

    // Offset each row by half an icon height to show the road in perspective.
    private void preview(String c, String r, int x, int y, int w, int h) {
        int wide = r.equals("track") ? 3 : 5, across = wide + 2 * MARGIN;
        int scale = w >= 14 * (across + 7) && h >= 7 * (across + 7) + 18 ? 2 : 1, step = 7 * scale;
        int length = Math.max(5, Math.min(20, Math.min(w / step - across, (h - 9 * scale) * 2 / step - across)));
        var tiles = RoadPatterns.sample(c, r, design, length, wide, MARGIN, edits().value(KEY));
        int wholeW = (across + length) * step, wholeH = (across + length) * step / 2 + 9 * scale;
        int ox = x + (w - wholeW) / 2 + (length - 1) * step, oy = y + Math.max(0, (h - wholeH) / 2);
        for (int d = 0; d < length + across - 1; d++)
            for (int i = Math.max(0, d - length + 1); i <= Math.min(across - 1, d); i++) {
                int t = d - i;
                // Bring each row forward so adjacent block icons overlap in the right order.
                screen.icon(tiles[t][i], ox + (i - t) * step, oy + d * step / 2, d * 6 * scale, scale);
            }
    }

    private void pick(int top, int bottom) {
        var countries = countries();
        String c = countries.get(Math.floorMod(country, countries.size())), r = RoadPatterns.ROADS.get(road);
        int cx = screen.width / 2, per = Math.min(18, (screen.width - 30) / SLOT), w = per * SLOT, left = cx - w / 2;
        screen.label(text("pick", RoadPatterns.shown(picking).getName()), cx, top, WHITE, true);
        int y = top + 12;
        if (search == null) {
            search = new EditBox(screen.font(), left + 1, y, w - 2 - 104, 18,
                    RoadGame.translated("gui.recipebook.search_hint"));
            search.setMaxLength(50);
            search.setValue(words);
            search.setResponder(now -> {
                if (!now.equals(words)) {
                    words = now;
                    typed = true;
                }
            });
        }
        screen.add(search);
        screen.setFocused(search);
        screen.focus(search);
        screen.add(screen.button(left + w - 100, y - 1, 100, SLOT, RoadGame.translated("gui.back"), () -> {
            reset();
            screen.rebuild();
        }));
        if (words.isEmpty())
            screen.label(RoadGame.translated("gui.recipebook.search_hint").withStyle(ChatFormatting.ITALIC), left + 6,
                    y + 5, GREY, false);
        y += SLOT + 3;
        var found = found();
        int rows = Math.max(1, (bottom - SLOT - 2 - y) / SLOT), size = per * rows - 1;
        pages = Math.max(1, (found.size() + size - 1) / size);
        page = Math.max(0, Math.min(pages - 1, page));
        // Keep the reset option available on every page.
        slot(null, c, r, left, y);
        for (int i = 0; i < size && page * size + i < found.size(); i++)
            slot(found.get(page * size + i), c, r, left + (i + 1) % per * SLOT, y + (i + 1) / per * SLOT);
        if (found.isEmpty()) screen.label(text("none"), cx, y + SLOT + 8, GREY, true);
        if (pages > 1) {
            screen.add(screen.button(cx - 70, bottom - SLOT, SLOT, SLOT, RoadGame.literal("<"), () -> {
                page--;
                screen.rebuild();
            })).active = page > 0;
            screen.add(screen.button(cx + 50, bottom - SLOT, SLOT, SLOT, RoadGame.literal(">"), () -> {
                page++;
                screen.rebuild();
            })).active = page < pages - 1;
            screen.label(RoadGame.translated(SettingsCore.T + "page", String.valueOf(page + 1), String.valueOf(pages)),
                    cx, bottom - 14, GREY, true);
        }
    }

    private List<Block> found() {
        var all = RoadPatterns.choices(steps);
        if (words.isBlank()) return all;
        var out = new ArrayList<Block>();
        var parts = words.trim().toLowerCase(Locale.ROOT).split("\\s+");
        for (Block block : all) {
            String name = block.getName().getString().toLowerCase(Locale.ROOT) + " " + RoadPatterns.id(block);
            boolean fits = true;
            for (String part : parts)
                fits &= name.contains(part);
            if (fits) out.add(block);
        }
        return out;
    }

    private void slot(Block block, String c, String r, int x, int y) {
        var from = picking;
        var b = screen.add(screen.button(x, y, SLOT, SLOT, RoadGame.literal(""), () -> {
            var map = entries();
            String id = RoadPatterns.id(from), key = (everywhere ? ALL + "/" + ALL : c + "/" + r) + "/" + id;
            // A global choice clears the existing per-road replacements for this block.
            if (everywhere) map.keySet().removeIf(
                    k -> k.endsWith("/" + id) && k.indexOf('/', k.indexOf('/') + 1) == k.length() - id.length() - 1);
            if (block == null) {
                map.remove(key);
                // Removing this entry would expose the global override. Store an explicit identity mapping to
                // keep the original block here.
                if (!everywhere && chosen(map, c, r, from) != null) map.put(key, id);
            } else
                map.put(key, RoadPatterns.id(block));
            reset();
            save(map);
        }));
        var shown = block == null ? RoadPatterns.shown(from) : block;
        Component name = shown.getName();
        screen.tooltip(b,
                block == null ? text("own", name)
                        : RoadGame.literal("").append(name).append("\n")
                                .append(RoadGame.literal(RoadPatterns.id(block)).withStyle(ChatFormatting.DARK_GRAY)));
        screen.icon(shown, x + 2, y + 2, 0, 1);
        if (block == null) screen.mark(x, y, SLOT, YELLOW);
    }

    void show(int country, int road, boolean pick, String words) {
        reset();
        this.country = country;
        this.road = road;
        design = 0;
        if (pick) {
            var countries = countries();
            picking = RoadPatterns
                    .blocks(countries.get(Math.floorMod(country, countries.size())), RoadPatterns.ROADS.get(road))
                    .get(0);
            this.words = words;
        }
        screen.rebuild();
    }

    void take(String id) {
        var countries = countries();
        String c = countries.get(Math.floorMod(country, countries.size())), r = RoadPatterns.ROADS.get(road);
        var map = entries();
        map.put(c + "/" + r + "/" + RoadPatterns.id(RoadPatterns.blocks(c, r).get(0)), id);
        reset();
        save(map);
    }
}
