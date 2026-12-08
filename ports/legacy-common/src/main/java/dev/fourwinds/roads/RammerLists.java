package dev.fourwinds.roads;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Minecraft 1.12.2 has no block tags, so the newer versions' tags {@code fourwindsroadworks:rammer/soft},
 * {@code rammer/rock} and {@code rammer/never} are lists of block ids in the settings file
 * ({@code roadToolSoft}, {@code roadToolRock}, {@code roadToolNever}). An entry is {@code mod:block}, any of its
 * kinds, or {@code mod:block:meta}, one kind; a {@code *} at the end of the id matches any id that starts so, as
 * {@code tfc:raw/*}. Other mods' soils are found without a list too: by the block's material (ground, grass, sand,
 * clay) and, on Forge, by the ore dictionary; the never list always wins.
 */
final class RammerLists {
    static final RoadConfig.Text SOFT = RoadConfig.text("roadToolSoft",
            "minecraft:dirt, minecraft:grass, minecraft:mycelium, minecraft:sand, minecraft:gravel, minecraft:clay", null,
            "Minecraft 1.12.2: blocks a rammer turns into road of any grade, as the tag fourwindsroadworks:rammer/soft on "
          + "the newer versions, separated by commas: mod:block, or mod:block:meta for one kind, with * at the end of "
          + "the id for any id that starts so (tfc:dirt/*). Blocks of ground, grass, sand or clay, and on Forge those the "
          + "ore dictionary names dirt, grass, sand or gravel, count too.");
    static final RoadConfig.Text ROCK = RoadConfig.text("roadToolRock",
            "minecraft:stone:0, minecraft:stone:1, minecraft:stone:3, minecraft:stone:5, minecraft:hardened_clay, "
          + "minecraft:stained_hardened_clay, minecraft:sandstone:0, minecraft:red_sandstone:0, tfc:raw/*", null,
            "Minecraft 1.12.2: rock that the iron and diamond rammers pave as well, as the tag "
          + "fourwindsroadworks:rammer/rock on the newer versions; the same form as roadToolSoft. On Forge, blocks the "
          + "ore dictionary names stone, stoneGranite, stoneDiorite or stoneAndesite count too.");
    static final RoadConfig.Text NEVER = RoadConfig.text("roadToolNever",
            "minecraft:grass_path, minecraft:farmland, minecraft:soul_sand, minecraft:concrete_powder, minecraft:hay_block, "
          + "minecraft:slime, minecraft:cobblestone, minecraft:mossy_cobblestone, minecraft:monster_egg, tfc:path/*, "
          + "tfc:farmland/*", null,
            "Minecraft 1.12.2: blocks a rammer never turns into road, even when they are soft or rock, as the tag "
          + "fourwindsroadworks:rammer/never on the newer versions; the same form as roadToolSoft. Hay and slime are here as "
          + "they are made of grass and clay.");

    private RammerLists() {}

    private static final class Entry {
        final String id;
        final boolean prefix;
        final int meta;

        Entry(String id, boolean prefix, int meta) {
            this.id = id;
            this.prefix = prefix;
            this.meta = meta;
        }

        boolean matches(String block, int kind) {
            return (prefix ? block.startsWith(id) : block.equals(id)) && (meta < 0 || meta == kind);
        }
    }

    private static volatile String parsedFrom;
    private static volatile List<List<Entry>> parsed = Collections.emptyList();

    /** Whether the block {@code id} of kind {@code meta} is in the list ({@link #SOFT}, {@link #ROCK} or {@link #NEVER}). */
    static boolean contains(RoadConfig.Text list, String id, int meta) {
        List<Entry> entries = entries().get(list == SOFT ? 0 : list == ROCK ? 1 : 2);
        for (Entry e : entries) if (e.matches(id, meta)) return true;
        return false;
    }

    // The three lists, parsed again when the settings file changed.
    private static List<List<Entry>> entries() {
        String key = SOFT.get() + '\n' + ROCK.get() + '\n' + NEVER.get();
        if (!key.equals(parsedFrom)) {
            List<List<Entry>> out = new ArrayList<>();
            for (RoadConfig.Text list : new RoadConfig.Text[]{SOFT, ROCK, NEVER}) out.add(parse(list.get()));
            parsed = out;
            parsedFrom = key;
        }
        return parsed;
    }

    static List<Entry> parse(String text) {
        List<Entry> out = new ArrayList<>();
        for (String raw : text.split(",")) {
            String s = raw.trim().toLowerCase(java.util.Locale.ROOT);
            if (s.isEmpty()) continue;
            int meta = -1;
            int last = s.lastIndexOf(':');
            if (last > 0 && s.indexOf(':') != last) {
                try {
                    meta = Integer.parseInt(s.substring(last + 1));
                    s = s.substring(0, last);
                } catch (NumberFormatException e) {
                    continue;   // not an id the list can read
                }
            }
            if (s.indexOf(':') < 0) s = "minecraft:" + s;
            boolean prefix = s.endsWith("*");
            out.add(new Entry(prefix ? s.substring(0, s.length() - 1) : s, prefix, meta));
        }
        return out;
    }
}
