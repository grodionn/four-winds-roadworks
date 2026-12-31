package dev.fourwinds.roads;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.fourwinds.roads.config.RoadConfig;
import dev.fourwinds.roads.config.WorldSettings;
import dev.fourwinds.roads.preview.WorldPreview;
import dev.fourwinds.roads.rammer.RoadLaying;
import dev.fourwinds.roads.rammer.ToolApi;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.level.block.Blocks;
import org.slf4j.*; // 1.16.5 resolves Logger in this package. Keep the wildcard.

/**
 * With {@code roadTools=false}, a dedicated server skips registration of the custom blocks and items so vanilla
 * clients can join. This choice is fixed at startup.
 * Convert saved road blocks and items before registry lookup, or a missing block can load as air. Conversion
 * happens as data is read. Unloaded chunks keep their original contents.
 */
public final class PlainServer {
    private static final Logger LOG = LoggerFactory.getLogger("Four Winds Roadworks");
    private static final String OURS = FourWinds.ID + ":", TEXTS = "fourwindsroadworks.";
    static final boolean DEDICATED = dedicated();
    public static final boolean ON = DEDICATED && !rammersWanted();

    // The first three entries are centre variants. Edge variants use the same look index plus three.
    private static final Map<String, String[]> BLOCKS = Map.of(
            "trodden_earth",
            new String[]{"dirt_path", "coarse_dirt", "gravel", "coarse_dirt", "dirt_path", "rooted_dirt"},
            "packed_gravel", new String[]{"gravel", "coarse_dirt", "dirt_path", "gravel", "coarse_dirt", "dirt_path"},
            "sett_road",
            new String[]{"cobblestone", "mossy_cobblestone", "andesite", "andesite", "mossy_cobblestone", "andesite"},
            "brick_road", new String[]{"stone_bricks", "mossy_stone_bricks", "cobblestone", "polished_andesite",
                    "mossy_stone_bricks", "polished_andesite"});
    // Replace each rammer with a pickaxe of the same material.
    private static final Map<String, String> ITEMS = Map.of("roadbed", "gravel", "setts", "cobblestone",
            "paving_bricks", "stone_bricks",
            "signpost", "oak_sign", "wooden_rammer", "wooden_pickaxe", "stone_rammer", "stone_pickaxe",
            "iron_rammer", "iron_pickaxe", "diamond_rammer", "diamond_pickaxe");
    private static final String PACK = "paving_pack";
    private static final int PACK_LEATHER = 5;

    private PlainServer() {}

    private static boolean dedicated() {
        var loader = PlainServer.class.getClassLoader();
        try {
            Class<?> fabric = Class.forName("net.fabricmc.loader.api.FabricLoader", false, loader);
            Object side = fabric.getMethod("getEnvironmentType").invoke(fabric.getMethod("getInstance").invoke(null));
            return "SERVER".equals(((Enum<?>) side).name());
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        for (String name : new String[]{"net.neoforged.fml.loading.FMLEnvironment",
                "net.minecraftforge.fml.loading.FMLEnvironment"}) {
            try {
                Class<?> environment = Class.forName(name, true, loader);
                Object side;
                try {
                    side = environment.getMethod("getDist").invoke(null);
                } catch (NoSuchMethodException older) {
                    side = environment.getField("dist").get(null);
                }
                return "DEDICATED_SERVER".equals(((Enum<?>) side).name());
            } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {}
        }
        return false;
    }

    // Before registration, prefer the saved world setting. A new world falls back to the server template.
    private static boolean rammersWanted() {
        String name = RoadLaying.TOOLS.name;
        try {
            Path game = RoadConfig.gameFolder(), listed = game.resolve("server.properties");
            var server = new Properties();
            if (Files.isRegularFile(listed))
                server.load(new StringReader(Files.readString(listed, StandardCharsets.UTF_8)));
            Path world = game.resolve(server.getProperty("level-name", "world")).resolve("data")
                    .resolve(WorldSettings.FOLDER).resolve(WorldSettings.FILE);
            for (Path file : new Path[]{world, RoadConfig.path()}) {
                if (!Files.isRegularFile(file)) continue;
                String text = RoadConfig.properties(Files.readString(file, StandardCharsets.UTF_8)).get(name);
                if (text != null) return !"false".equalsIgnoreCase(text.trim());
            }
        } catch (IOException | RuntimeException e) {
            LOG.warn("Could not read {} before the game started; the rammers are registered", name, e);
        }
        return true;
    }

    public static void report() {
        if (!DEDICATED) return;
        boolean wanted = RoadLaying.TOOLS.get();
        if (ON) LOG.info(
                "The rammers are off (roadTools=false): players can join without this mod. Roads laid with rammers "
                        + "become ordinary blocks as their chunks load.");
        if (wanted == ON) LOG.warn(wanted
                ? "roadTools=true in this world, but the server started without the rammers. Restart it to have them back."
                : "roadTools=false in this world, but the server started with the rammers. Restart it to let players join without this mod.");
    }

    public static boolean restartFor(RoadConfig.Key<?> key) {
        return DEDICATED && key == RoadLaying.TOOLS && RoadLaying.TOOLS.get() == ON;
    }

    public static <V> Map<?, V> known(Map<?, V> files) {
        if (!ON) return files;
        var out = new java.util.LinkedHashMap<Object, V>(files);
        out.keySet().removeIf(id -> id.toString().startsWith(OURS) && !id.toString().startsWith(OURS + "road/"));
        for (var file : out.entrySet())
            if (file.getKey().toString().startsWith(OURS) && file.getValue() instanceof JsonElement json) words(json);
        return out;
    }

    static boolean foreign(String key) { return key.contains(TEXTS) && !WorldPreview.english(key).equals(key); }

    /** Convert a chunk, entity or player tag in place. */
    public static CompoundTag plain(CompoundTag tag) {
        if (ON && tag != null) turn(tag);
        return tag;
    }

    private static void turn(CompoundTag tag) {
        String block = ours(tag, "Name");
        if (block != null) turnBlock(tag, block, "Name", "Properties");
        String item = ours(tag, "id");
        if (item != null && BLOCKS.containsKey(grade(item)))
            turnBlock(tag, item, "id", "properties"); // 26.3 also stores block IDs here.
        else if (item != null) turnItem(tag, item);
        String key = RoadGame.stringOf(tag, "translate");
        if (ToolApi.FALLBACK && !key.isEmpty() && foreign(key)) tag.putString("fallback", WorldPreview.raw(key));
        for (String name : List.copyOf(ToolApi.keys(tag))) {
            Tag value = tag.get(name);
            if (value instanceof CompoundTag inner)
                turn(inner);
            else if (value instanceof ListTag list)
                turn(list, name.equals("recipes") || name.equals("toBeDisplayed"));
            else if (value instanceof StringTag) {
                String text = RoadGame.stringOf(tag, name), plain = line(text);
                // line() returns the same String for unchanged text.
                // An identity check saves a second comparison on long NBT strings.
                if (plain != text) tag.putString(name, plain);
            }
        }
    }

    private static void turn(ListTag list, boolean recipes) {
        for (int i = list.size() - 1; i >= 0; i--) {
            Tag value = list.get(i);
            if (value instanceof CompoundTag inner)
                turn(inner);
            else if (value instanceof ListTag inner)
                turn(inner, false);
            else if (value instanceof StringTag) {
                String text = ToolApi.string(list, i), plain = line(text);
                if (recipes && text.startsWith(OURS))
                    list.remove(i);
                else if (plain != text) list.set(i, StringTag.valueOf(plain));
            } else
                return; // Numeric lists contain no IDs or text.
        }
    }

    private static String ours(CompoundTag tag, String key) {
        String name = RoadGame.stringOf(tag, key);
        return name.startsWith(OURS) ? name.substring(OURS.length()) : null;
    }

    private static String grade(String name) {
        return name.endsWith("_slab") ? name.substring(0, name.length() - 5) : name;
    }

    // Since 26.3 a block in its first state is saved as its name alone.
    private static String line(String text) {
        if (!text.startsWith(OURS)) return words(text);
        String name = text.substring(OURS.length());
        var looks = BLOCKS.get(grade(name));
        return looks == null ? text : name.endsWith("_slab") ? halfBlock(looks[0]) : block(looks[0]);
    }

    private static void turnBlock(CompoundTag tag, String name, String id, String properties) {
        boolean half = name.endsWith("_slab");
        var looks = BLOCKS.get(grade(name));
        if (looks == null) return;
        var state = RoadGame.compoundOf(tag, properties);
        int look = switch (RoadGame.stringOf(state, "look")) {
            case "1" -> 1;
            case "2" -> 2;
            default -> 0;
        };
        String plain = looks[look + (RoadGame.stringOf(state, "edge").equals("true") ? 3 : 0)];
        tag.remove(properties);
        tag.putString(id, half ? halfBlock(plain) : block(plain));
    }

    // Fall back to the generated road's slab for materials such as gravel that have no vanilla slab.
    private static String halfBlock(String name) {
        String slab = "minecraft:" + (name.endsWith("bricks") ? name.substring(0, name.length() - 1) : name) + "_slab";
        return ToolApi.blockById(slab) != Blocks.AIR ? slab : RoadApi.blockId(RoadGame.EARTH_SLAB).toString();
    }

    private static String block(String name) {
        String id = "minecraft:" + name;
        if (ToolApi.blockById(id) != Blocks.AIR) return id;
        return name.equals("dirt_path") ? "minecraft:grass_path" : "minecraft:coarse_dirt"; // 1.16.5
    }

    private static void turnItem(CompoundTag tag, String name) {
        // Before 1.20.5, stacks used tag and Count. Newer versions use components and count.
        boolean old = tag.contains("Count");
        String data = old ? "tag" : "components";
        if (name.equals(PACK)) {
            var stored = RoadGame.compoundsOf(RoadGame.compoundOf(tag, data), OURS + PACK);
            tag.remove(data);
            unpack(tag, stored, old, data);
            return;
        }
        String plain = ITEMS.get(name);
        if (plain == null) return;
        tag.putString("id", "minecraft:" + plain);
        var kept = RoadGame.compoundOf(tag, data);
        // The replacement tool can have a different durability limit.
        for (String key : List.copyOf(ToolApi.keys(kept)))
            if (key.equals("Damage") || key.equals("minecraft:damage") || key.contains(FourWinds.ID)) kept.remove(key);
        if (ToolApi.keys(kept).isEmpty()) tag.remove(data);
    }

    // An empty pack turns into leather. A filled pack needs a barrel
    // so the player gets both the leather and the stored paving back.
    private static void unpack(CompoundTag tag, ListTag stored, boolean old, String data) {
        var stacks = new ArrayList<CompoundTag>();
        for (int i = 0; i < stored.size(); i++)
            if (stored.get(i) instanceof CompoundTag kind) {
                String id = RoadGame.stringOf(kind, "id");
                if (id.startsWith(OURS)) id = "minecraft:" + ITEMS.getOrDefault(id.substring(OURS.length()), "gravel");
                for (int left = RoadGame.intOf(kind, "count"); left > 0 && stacks.size() < 26; left -= 64)
                    stacks.add(stack(id, Math.min(64, left), old));
            }
        var leather = stack("minecraft:leather", PACK_LEATHER, old);
        if (stacks.isEmpty()) {
            tag.putString("id", "minecraft:leather");
            tag.put(old ? "Count" : "count", leather.get(old ? "Count" : "count"));
            return;
        }
        stacks.add(leather);
        var items = new ListTag();
        for (int i = 0; i < stacks.size(); i++) {
            var in = stacks.get(i);
            if (old)
                in.putByte("Slot", (byte) i);
            else {
                var slot = new CompoundTag();
                slot.putInt("slot", i);
                slot.put("item", in);
                in = slot;
            }
            items.add(in);
        }
        var holds = new CompoundTag();
        if (old) {
            var barrel = new CompoundTag();
            barrel.put("Items", items);
            holds.put("BlockEntityTag", barrel);
        } else
            holds.put("minecraft:container", items);
        tag.putString("id", "minecraft:barrel");
        tag.put(data, holds);
    }

    private static CompoundTag stack(String id, int count, boolean old) {
        var tag = new CompoundTag();
        tag.putString("id", id);
        if (old)
            tag.putByte("Count", (byte) count);
        else
            tag.putInt("count", count);
        return tag;
    }

    // Preserve the input reference on the fast path. The NBT walkers use it to skip unchanged strings.
    private static String words(String text) {
        if (!text.contains(TEXTS) || !text.contains("\"translate\"")) return text;
        try {
            JsonElement json = new JsonParser().parse(text);
            json = words(json);
            return json.toString();
        } catch (RuntimeException e) {
            return text;
        }
    }

    private static JsonElement words(JsonElement json) {
        if (json instanceof JsonArray list) {
            for (int i = 0; i < list.size(); i++)
                list.set(i, words(list.get(i)));
        } else if (json instanceof JsonObject text) {
            var parts = new ArrayList<String>();
            for (var entry : text.entrySet())
                if (!entry.getValue().isJsonPrimitive()) parts.add(entry.getKey());
            for (String part : parts)
                text.add(part, words(text.get(part)));
            if (text.has("translate") && foreign(text.get("translate").getAsString())) {
                String key = text.get("translate").getAsString();
                if (ToolApi.FALLBACK)
                    text.addProperty("fallback", WorldPreview.raw(key));
                else {
                    var args = new ArrayList<Object>();
                    if (text.get("with") instanceof JsonArray with)
                        for (var arg : with)
                            args.add(read(arg));
                    text.remove("translate");
                    text.remove("with");
                    text.addProperty("text", WorldPreview.english(key, args.toArray()));
                }
            }
        }
        return json;
    }

    private static String read(JsonElement json) {
        if (json instanceof JsonObject text) return text.has("text") ? text.get("text").getAsString()
                : text.has("translate") ? text.get("translate").getAsString() : "";
        return json.isJsonPrimitive() ? json.getAsString() : "";
    }
}
