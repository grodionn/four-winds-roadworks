package dev.fourwinds.roads.config;

import dev.fourwinds.roads.gen.RoadSwaps;
import dev.fourwinds.roads.network.Places;
import dev.fourwinds.roads.network.PlanEdits;
import dev.fourwinds.roads.preview.PreviewRoads;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import static dev.fourwinds.roads.RoadLayout.taperedWidth;

/**
 * A site can straddle areas explored under different settings. Its entire footprint must retain one value,
 * including after a save and reload.
 */
public final class SettingsCheck {
    private SettingsCheck() {}

    public static void check() {
        checkPresets();
        checkTemplateUpgrade();
        checkDestinations();
        dev.fourwinds.roads.client.SettingsEditsCheck.check();
        checkValuesByLand();
        checkStoredHistory();
        checkRoadEdits();
        checkPatternText();
        checkRenames();
    }

    private static void checkPresets() {
        var old = SettingsPresets.density(2);
        assert old.equals(Map.of("crossroadsShare", "100", "extraLinks", "0")) : old;
        var standard = SettingsPresets.density(SettingsPresets.STANDARD_DENSITY);
        assert standard.equals(Map.of("crossroadsShare", "100", "extraLinks", "65")) : standard;

        var state = SettingsPresets.state(Map.of("extraLinks", "20", "roadSpeedBonus", "0.3"));
        assert state.get("extraLinks").equals("20") : "lost preset override";
        assert !state.containsKey("roadSpeedBonus") : "a generation preset changed player speed";
        assert !state.containsKey("roadPattern") : "an omitted pattern would clear the player's blocks";
        String pattern = "desert/road/sandstone=bricks";
        var withBlocks = SettingsPresets.state(Map.of("roadPattern", pattern));
        assert pattern.equals(withBlocks.get("roadPattern")) : "explicit pattern lost";
    }

    private static void checkTemplateUpgrade() {
        // Zero was once the generated default. It can also be a deliberate player choice.
        for (String newline : List.of("\n", "\r\n")) {
            var old = "# Default 0; range 0 to 100." + newline + "extraLinks=0" + newline;
            var values = new HashMap<>(Map.of("extraLinks", "0"));
            var updated = RoadConfig.newDefaults(old, values);
            assert updated.equals("# Default 65; range 0 to 100." + newline + "extraLinks=65" + newline)
                    : "generated template did not migrate cleanly";
            assert "65".equals(values.get("extraLinks")) : "file and in-memory setting disagree";
            assert RoadConfig.newDefaults(updated, values).equals(updated) : "migration ran twice";

            var custom = "# No extra links" + newline + "extraLinks=0" + newline;
            values.put("extraLinks", "0");
            assert RoadConfig.newDefaults(custom, values).equals(custom) : "overwrote a custom template";
            assert "0".equals(values.get("extraLinks")) : "custom setting changed in memory";
        }
    }

    private static void checkDestinations() {
        var ids = java.util.Set.of("minecraft:village_plains", "minecraft:igloo");
        var mods = java.util.Set.of("towns");
        for (boolean whitelist : new boolean[]{false, true}) {
            var filter = new Places.Choice(whitelist, ids, mods, List.of());
            assert filter.off("minecraft:village_plains") != whitelist;
            assert filter.off("towns:castle") != whitelist;
            assert filter.off("other:castle") == whitelist;
            assert filter.off("townships:castle") == whitelist;
            assert filter.off("minecraft:ruined_portal") == whitelist;
            assert filter.off(null) == whitelist;
            assert new Places.Choice(whitelist, java.util.Set.of(), java.util.Set.of(), List.of())
                    .off("minecraft:village_plains") == whitelist;
        }
    }

    // Reject incomplete substitutions. For repeated keys the last valid entry wins.
    private static void checkPatternText() {
        var read = RoadSwaps.entries(
                " desert/road/minecraft:sandstone=minecraft:bricks , all/all/gravel=tuff,nowhere/road/dirt=stone,"
                        + "desert/lane/dirt=stone,desert/road/dirt,desert/road/dirt=,all/all/gravel=tfc:rock/gravel/granite");
        assert read.equals(Map.of("desert/road/sandstone", "bricks", "all/all/gravel", "tfc:rock/gravel/granite"))
                : read;
        assert RoadSwaps.entries(RoadSwaps.text(read)).equals(read);
        assert RoadSwaps.entries("").isEmpty();
        for (String road : RoadSwaps.ROADS)
            assert RoadSwaps.road(RoadSwaps.level(road)).equals(road) : road;
    }

    private static void checkRoadEdits() {
        var path = PlanEdits.parse("path 1 2 to 90 110 via 30 35 via 45 78");
        assert path.samePath(PlanEdits.parse("path road 90 110 to road 1 2 via 45 78 via 30 35"));
        assert !path.samePath(PlanEdits.parse("path 90 110 to 1 2 via 30 35 via 45 78"));
        assert !path.samePath(PlanEdits.parse("path 1 2 to 90 110"));
        float[] bend = {0, 0, 0, 0, 6, 8, 10, 8};
        assert PreviewRoads.distanceSquared(bend, 3, 4) == 0;
        assert PreviewRoads.distanceSquared(bend, 8, 10) == 4;
        assert PreviewRoads.distanceSquared(bend, 13, 12) == 25;
        for (String s : List.of("path road 1 -3 to 42 80", "path 1 2 to road 500 -4 as lane",
                "path 0 0 to 512 64 via 96 16 via 180 -64 as trunk replaces link 0 0 512 64",
                "path 14 20 to 500 0 via 46 96 as track replaces onward 14 20")) {
            var edit = PlanEdits.parse(s);
            assert edit != null && edit.text().equals(s) : s;
            assert edit.equals(PlanEdits.parse(edit.text()));
        }
        for (String s : List.of("path 1 2 to 32 4 via", "path 1 2 to 32 4 via 125",
                "path 1 2 to 32 4 replaces link 1 2", "path 1 2 to 32 4 via 3 4 as road"))
            assert PlanEdits.parse(s) == null : s;
    }

    // In-memory copy of the two logs that WorldSettings appends to disk.
    private static final class Lines implements SettingsLedger.Store {
        final List<int[]> explored = new ArrayList<>();
        final List<String> changes = new ArrayList<>();

        @Override
        public synchronized void explored(int x, int z, int epoch) { explored.add(new int[]{x, z, epoch}); }

        @Override
        public synchronized void changed(int epoch, String key, String value) {
            changes.add(epoch + " " + key + "=" + value);
        }
    }

    private static void checkValuesByLand() {
        var lines = new Lines();
        var ledger = new SettingsLedger(lines);
        int cell = SettingsLedger.CELL;
        assert ledger.begin("inns", "true");
        assert !ledger.begin("inns", "false");
        assert ledger.valueAt("inns", 0, 0, 10, 10).equals("true");
        assert ledger.valueAt("other", 0, 0, 10, 10) == null;
        // Only the unexplored site should pick up the change.
        assert ledger.explore(5, 5);
        assert !ledger.explore(6, 7);
        assert ledger.change("inns", "false") == 1;
        assert ledger.change("inns", "false") == -1;
        assert ledger.valueAt("inns", 0, 0, 10, 10).equals("true");
        assert ledger.valueAt("inns", cell * 3, cell * 3, cell * 3 + 20, cell * 3 + 20).equals("false");
        // Crossing into the old area by one block mustn't cut the inn in half.
        assert ledger.valueAt("inns", cell - 20, 0, cell + 40, 40).equals("true");
        // A later change only affects areas beyond both explored squares.
        assert ledger.explore(cell * 3 + 1, cell * 3 + 1);
        assert ledger.change("inns", "true") == 2;
        assert ledger.valueAt("inns", cell * 3, cell * 3, cell * 3 + 20, cell * 3 + 20).equals("false");
        assert ledger.valueAt("inns", cell * 6, cell * 6, cell * 6 + 20, cell * 6 + 20).equals("true");
        assert ledger.valueAt("inns", cell * 3, cell * 3, cell * 6 + 20, cell * 6 + 20).equals("false");
        assert ledger.valueAt("inns", 0, 0, cell * 6 + 20, cell * 6 + 20).equals("true");
        // Negative coordinates fall in their own squares.
        assert ledger.explore(-1, -1);
        assert ledger.valueAt("inns", -30, -30, -2, -2).equals("true");
        assert ledger.latest("inns").equals("true") && ledger.epoch() == 2 && ledger.exploredCount() == 3;
        assert lines.changes.equals(List.of("0 inns=true", "1 inns=false", "2 inns=true"));
        assert lines.explored.size() == 3 && lines.explored.get(1)[2] == 1 && lines.explored.get(2)[2] == 2;
        // Fall back to the oldest value for an oversized query.
        assert ledger.valueAt("inns", cell * 6, cell * 6, cell * 40, cell * 40).equals("true");
    }

    private static void checkStoredHistory() {
        var lines = new Lines();
        var ledger = new SettingsLedger(lines);
        int cell = SettingsLedger.CELL;
        ledger.begin("lights", "1.0");
        ledger.explore(0, 0);
        ledger.change("lights", "0.5");
        ledger.explore(cell * 2, 0);
        ledger.change("lights", "2.0");
        // Replay the logs out of order and compare every bounding box.
        var read = new SettingsLedger(new Lines());
        for (int i = lines.explored.size() - 1; i >= 0; i--) {
            var e = lines.explored.get(i);
            read.loadExplored(e[0], e[1], e[2]);
        }
        for (int i = lines.changes.size() - 1; i >= 0; i--) {
            String line = lines.changes.get(i);
            int space = line.indexOf(' '), equals = line.indexOf('=');
            read.loadChange(Integer.parseInt(line.substring(0, space)), line.substring(space + 1, equals),
                    line.substring(equals + 1));
        }
        for (int x = -2; x < 5; x++)
            for (int z = -1; z < 2; z++) {
                int bx = x * cell + 3, bz = z * cell + 3;
                assert ledger.valueAt("lights", bx, bz, bx + 40, bz + 40)
                        .equals(read.valueAt("lights", bx, bz, bx + 40, bz + 40));
            }
        assert read.epoch() == 2 && read.latest("lights").equals("2.0") && read.history("lights").size() == 3;
        // Loading the same square twice keeps the earlier epoch.
        read.loadExplored(9, 9, 5);
        read.loadExplored(9, 9, 1);
        assert read.valueAt("lights", 9 * cell, 9 * cell, 9 * cell + 1, 9 * cell + 1).equals("0.5");
    }

    private static void checkRenames() {
        var aliases = new LinkedHashMap<String, String>();
        aliases.put("a", "b");
        aliases.put("b", "c");
        aliases.put("keep", "new2");
        checkRenameChain(aliases);

        // Try b -> c before a -> b. A single pass would lose the value for c.
        aliases.remove("a");
        aliases.put("a", "b");
        checkRenameChain(aliases);
    }

    private static void checkRenameChain(Map<String, String> aliases) {
        var read = new HashMap<>(Map.of("a", "1", "keep", "2", "new2", "x"));
        var filled = SettingsLedger.rename(read, aliases);
        assert read.equals(Map.of("a", "1", "b", "1", "c", "1", "keep", "2", "new2", "x")) : read;
        assert filled.equals(Set.of("b", "c")) : filled;
    }

    // Readers must agree on a site's value after both squares have been marked,
    // even if another thread changes the setting.
    public static void checkConcurrentChanges() {
        int cell = SettingsLedger.CELL;
        for (int round = 0; round < 20; round++) {
            var ledger = new SettingsLedger(new Lines());
            ledger.begin("wells", "true");
            var start = new CountDownLatch(1);
            var wrong = new AtomicBoolean();
            var workers = new ArrayList<Thread>();
            for (int w = 0; w < 4; w++) {
                int id = w;
                var t = new Thread(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        return;
                    }
                    for (int i = 0; i < 400; i++) {
                        int x = (id * 1000 + i) * cell;
                        ledger.explore(x, 0);
                        ledger.explore(x + cell, 0);
                        String first = ledger.valueAt("wells", x, 0, x + cell + 10, 10);
                        String again = ledger.valueAt("wells", x, 0, x + cell + 10, 10);
                        if (!first.equals(again)) wrong.set(true);
                    }
                });
                t.start();
                workers.add(t);
            }
            start.countDown();
            for (int c = 0; c < 50; c++)
                ledger.change("wells", c % 2 == 0 ? "false" : "true");
            for (var t : workers)
                try {
                    t.join();
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            assert !wrong.get();
        }
    }

    public static void checkRoadProfiles() {
        assert RoadConfig.TRACK_WIDTH.fallback == 3 && RoadConfig.LANE_WIDTH.fallback == 4
                && RoadConfig.TRUNK_WIDTH.fallback == 5;
        for (var width : List.of(RoadConfig.TRACK_WIDTH, RoadConfig.LANE_WIDTH, RoadConfig.TRUNK_WIDTH)) {
            assert width.parse("2") == null && width.parse("6") == null;
            for (int n = 3; n <= 5; n++) {
                assert width.parse("" + n) == n;
                assert taperedWidth(n, 0) == 5 && taperedWidth(n, 12) == n;
            }
        }
        for (var block : List.of(RoadConfig.TRACK_BLOCK, RoadConfig.LANE_BLOCK, RoadConfig.TRUNK_BLOCK)) {
            assert block.fallback.equals("auto") && block.choices().contains("stone_bricks");
            assert "example:basalt".equals(block.parse(" example:basalt "));
        }
        assert RoadConfig.WATER_CROSSINGS.fallback.equals("bridges");
        assert RoadConfig.WATER_CROSSINGS.choices().equals(List.of("bridges", "buoys", "none"));
        assert RoadConfig.WATER_CROSSINGS.parse("unsafe") == null;
    }

    public static void checkBridgeDefaults() {
        assert RoadConfig.BRIDGE_LANDMARKS.fallback && !RoadConfig.BRIDGE_LANDMARKS.legacy();
    }
}
