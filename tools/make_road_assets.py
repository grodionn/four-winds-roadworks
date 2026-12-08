"""Draws and writes everything the rammers need besides code: the icons of the rammers, the paving and the paving
pack, block states, models, tags, recipes and the advancements that unlock the recipes.

Run it after changing a colour, a look or a recipe, and commit what it writes:

    python tools/make_road_assets.py

The road blocks have no textures of their own: they look like the vanilla blocks the generated roads are laid with,
in the same pattern (RoadPaving). Each grade has a middle and an edge (its verge or kerb), and three looks for each,
chosen where the block is laid ("look" in the block state, RoadLaying.look): 0 the usual block, 1 and 2 the worn,
mossy or mended patches. The paving is only material, used up by the rammers: an item, never placed. The icons are
drawn from fixed seeds, so a run without changes writes the same files.
"""
import json
import math
import random
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parent.parent / "src/neoforge/resources"
ASSETS = ROOT / "assets/fourwindsroadworks"
DATA = ROOT / "data"
NS = "fourwindsroadworks"

GRADES = {  # surface: (material, tool, rammer, rock)
    "trodden_earth": ("roadbed", "shovel", "wooden_rammer", False),
    "packed_gravel": ("roadbed", "shovel", "stone_rammer", False),
    "sett_road": ("setts", "pickaxe", "iron_rammer", True),
    "brick_road": ("paving_bricks", "pickaxe", "diamond_rammer", True),
}
GRADE_KEYS = {"trodden_earth": "track", "packed_gravel": "lane", "sett_road": "road", "brick_road": "highway"}
MATERIALS = {"roadbed": "shovel", "setts": "pickaxe", "paving_bricks": "pickaxe"}
# The vanilla block each look shows: (middle looks 0, 1, 2), (edge looks 0, 1, 2). Keep in step with RoadLaying.look.
LOOKS = {
    "trodden_earth": (("dirt_path", "coarse_dirt", "gravel"), ("coarse_dirt", "dirt_path", "rooted_dirt")),
    "packed_gravel": (("gravel", "coarse_dirt", "dirt_path"), ("gravel", "coarse_dirt", "dirt_path")),
    "sett_road": (("cobblestone", "mossy_cobblestone", "andesite"), ("andesite", "mossy_cobblestone", "andesite")),
    "brick_road": (("stone_bricks", "mossy_stone_bricks", "cobblestone"), ("polished_andesite", "mossy_stone_bricks", "polished_andesite")),
}
# The textures of a vanilla block's top, side and bottom, where they differ.
VANILLA = {"dirt_path": ("dirt_path_top", "dirt_path_side", "dirt")}


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8", newline="\n")


# ---- icons -----------------------------------------------------------------------------------------------------
# Every item is drawn here, pixel by pixel, lit from the top left and rimmed with a darker shade, as vanilla items are.

def shade(c, d):
    return tuple(max(0, min(255, v + d)) for v in c)


def mix(a, b, t):
    return tuple(round(x + (y - x) * t) for x, y in zip(a, b))

class Sprite:
    def __init__(self):
        self.px = {}
    def put(self, x, y, c):
        if 0 <= x < 16 and 0 <= y < 16: self.px[(x, y)] = c
    def outline(self, colour_of, only=None):
        """Darker rim round the shape, 4-neighbourhood, like vanilla item sprites."""
        add = {}
        for (x, y), c in self.px.items():
            if only and (x, y) not in only: continue
            for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
                n = (x + dx, y + dy)
                if n not in self.px and 0 <= n[0] < 16 and 0 <= n[1] < 16:
                    add[n] = colour_of(x, y)
        self.px.update(add)
    def image(self):
        img = Image.new("RGBA", (16, 16), (0, 0, 0, 0))
        for (x, y), c in self.px.items(): img.putpixel((x, y), c + (255,))
        return img

# ---- rammers ---------------------------------------------------------------------------------------------------
WOOD = {"l": (0xa0, 0x7a, 0x48), "m": (0x7a, 0x5a, 0x33), "d": (0x55, 0x3d, 0x22), "o": (0x2e, 0x20, 0x12)}
HEADS = {  # light, mid, dark, outline, plus the face plate and band
    "wooden_rammer": dict(l=(0xc6, 0x9f, 0x66), m=(0x9e, 0x7b, 0x4a), d=(0x72, 0x55, 0x30), o=(0x3a, 0x29, 0x16),
                          grain=True, band=((0xb4, 0xb4, 0xb4), (0x7c, 0x7c, 0x7c))),
    "stone_rammer": dict(l=(0xa8, 0xa6, 0xa2), m=(0x82, 0x80, 0x7c), d=(0x5c, 0x5a, 0x57), o=(0x30, 0x2f, 0x2d),
                         speck=True, band=((0xa0, 0x7a, 0x48), (0x6a, 0x4d, 0x2b))),
    "iron_rammer": dict(l=(0xf2, 0xf2, 0xf2), m=(0xc8, 0xc8, 0xc8), d=(0x8e, 0x8e, 0x8e), o=(0x3c, 0x3c, 0x3c),
                        shine=True, band=((0x6e, 0x6e, 0x6e), (0x4a, 0x4a, 0x4a))),
    "diamond_rammer": dict(l=(0xb6, 0xfb, 0xf2), m=(0x4a, 0xd8, 0xcd), d=(0x22, 0x8f, 0x87), o=(0x0f, 0x3e, 0x3a),
                           shine=True, band=((0x6e, 0x6e, 0x6e), (0x4a, 0x4a, 0x4a))),
}

def draw_rammer(name):
    """A tamper: a T grip at the bottom left, a long handle, and a heavy foot across its top right end.

    Drawn on the diagonals: s = x + y runs across the handle, d = x - y along it, so every edge is a clean stair."""
    h = HEADS[name]
    rng = random.Random(name)
    s_ = Sprite()
    part = {}
    # The handle, two pixels wide, and the grip across its end.
    for x in range(16):
        for y in range(16):
            s, d = x + y, x - y
            if s in (15, 16) and -14 <= d <= 3:
                part[(x, y)] = "handle"
            if 3 <= d <= 8 and 8 <= s <= 22:
                part[(x, y)] = "head"
    def inside(x, y, kind): return part.get((x, y)) == kind
    for (x, y), kind in part.items():
        s, d = x + y, x - y
        lit = not inside(x, y - 1, kind) or not inside(x - 1, y, kind)
        dark = not inside(x, y + 1, kind) or not inside(x + 1, y, kind)
        if kind == "handle":
            c = WOOD["l"] if s == 15 else WOOD["m"]
            if d <= -12: c = WOOD["d"] if s == 16 else WOOD["m"]
            if -10 <= d <= -5 and d % 2 == 0: c = (0x7a, 0x46, 0x2c) if s == 15 else (0x55, 0x2e, 0x1c)
        elif kind == "grip":
            c = WOOD["l"] if lit else WOOD["d"] if dark else WOOD["m"]
        else:
            c = h["l"] if lit else h["d"] if dark else h["m"]
            if not lit and not dark:
                if h.get("grain") and s % 3 == 0: c = shade(h["m"], -16)
                if h.get("speck") and rng.random() < 0.35: c = rng.choice([shade(h["m"], 14), shade(h["m"], -14)])
                if h.get("shine") and s in (11, 12) and d < 8: c = mix(h["m"], h["l"], 0.75)
            if d in (3, 4):                      # the collar where the handle goes in
                c = h["band"][0] if lit else h["band"][1] if dark else mix(h["band"][0], h["band"][1], 0.5)
            if name == "wooden_rammer" and d == 8:   # an iron shoe on the face of the wooden one
                c = h["band"][0] if lit else h["band"][1]
        s_.put(x, y, c)
    s_.outline(lambda x, y: h["o"] if part.get((x, y)) == "head" else WOOD["o"])
    return s_.image()

# ---- paving ------------------------------------------------------------------------------------------------------
EARTH, SAND, PEBBLE, DARK = (0x8f, 0x6b, 0x47), (0xd6, 0xc4, 0x90), (0x8a, 0x86, 0x80), (0x5e, 0x44, 0x2c)

def draw_roadbed():
    """A heap of earth, sand and gravel mixed."""
    rng = random.Random(7)
    s = Sprite()
    tops = {}
    for x in range(1, 15):
        t = (x - 7.5) / 6.8
        tops[x] = round(14 - 9.5 * math.sqrt(max(0, 1 - t * t)) ** 0.9 + rng.choice([0, 0, 0.4, -0.4]))
    for x, top in tops.items():
        for y in range(top, 15):
            light = (x - 7.5) * 0.6 + (y - top) * 1.2   # lit from the top left
            r = rng.random()
            c = SAND if r < 0.22 else PEBBLE if r < 0.4 else DARK if r < 0.5 else EARTH
            c = shade(c, int(14 - light * 2.2) + rng.randint(-5, 5))
            if y == top: c = shade(c, 16)
            s.put(x, y, c)
    for x, y in ((5, 8), (9, 7), (10, 11), (4, 12), (7, 10)):   # pebbles
        s.put(x, y, (0x9d, 0x9a, 0x95)); s.put(x + 1, y, (0x6c, 0x69, 0x65))
    s.outline(lambda x, y: (0x3a, 0x2a, 0x1a))
    return s.image()

def box(s, x0, x1, y0, y1, d, top, front, side, joint=None):
    """A block seen from the front and a little above: front x0..x1 by y0..y1, top and right side d deep."""
    cells = set()
    for y in range(y0, y1 + 1):
        for x in range(x0, x1 + 1):
            s.put(x, y, shade(front, (x0 - x) // 3 - (y - y0) * 2)); cells.add((x, y))
    for k in range(1, d + 1):
        for x in range(x0 + k, x1 + k + 1):
            s.put(x, y0 - k, shade(top, -k * 3)); cells.add((x, y0 - k))
        for y in range(y0 - k + 1, y1 - k + 2):
            s.put(x1 + k, y, shade(side, -(y - y0) * 2)); cells.add((x1 + k, y))
    return cells

def rimmed(s, cells, colour):
    for x, y in list(cells):
        for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            n = (x + dx, y + dy)
            if n not in cells and 0 <= n[0] < 16 and 0 <= n[1] < 16:
                s.put(*n, colour)

def draw_setts():
    """Three cut stones, two below and one on top."""
    s = Sprite()
    STONE = [(0x92, 0x90, 0x8b), (0x86, 0x84, 0x80), (0x9a, 0x96, 0x8e)]
    for (x0, y0), c in (((4, 4), STONE[2]), ((1, 10), STONE[0]), ((8, 10), STONE[1])):
        cells = box(s, x0, x0 + 4, y0, y0 + 3, 2, shade(c, 22), c, shade(c, -24))
        rimmed(s, cells, (0x33, 0x31, 0x2e))
    return s.image()

def draw_paving_bricks():
    """Two dressed stone bricks, one on the other."""
    s = Sprite()
    for (x0, y0), c in (((1, 11), (0x86, 0x86, 0x86)), ((3, 6), (0x8e, 0x8d, 0x8b))):
        cells = box(s, x0, x0 + 9, y0, y0 + 2, 2, shade(c, 24), c, shade(c, -26))
        rimmed(s, cells, (0x30, 0x30, 0x30))
        rng = random.Random(x0)
        for x in range(x0, x0 + 10):          # dressed face: a little grain, a chisel line, a lighter arris
            s.put(x, y0 + 1, shade(c, rng.choice([-10, -6, -6, 0])))
            s.put(x, y0, shade(c, 10 + rng.randint(-3, 3)))
    return s.image()

LEATHER = {"l": (0xa8, 0x6a, 0x3c), "m": (0x86, 0x51, 0x2c), "d": (0x62, 0x3a, 0x1f), "o": (0x2c, 0x18, 0x0c)}

def draw_pack():
    """A leather pack with a strap, a buckled flap and setts showing at the top."""
    s = Sprite()
    body = {}
    for y in range(5, 15):
        for x in range(2, 14):
            if (x in (2, 13)) and y in (5, 14): continue
            body[(x, y)] = True
    for (x, y) in body:
        c = LEATHER["m"]
        if x == 2 or y == 5: c = LEATHER["l"]
        if x == 13 or y == 14: c = LEATHER["d"]
        if y in (11, 12) and x in (4, 11): c = LEATHER["d"]   # stitching of the pocket
        s.put(x, y, c)
    for x in range(3, 13):                                        # the flap
        for y in range(5, 9 + (1 if 5 <= x <= 10 else 0)):
            s.put(x, y, shade(LEATHER["l"], -8) if y < 9 else LEATHER["d"])
    for x, y in ((7, 9), (8, 9), (7, 10), (8, 10)):                   # the buckle
        s.put(x, y, (0xd8, 0xc0, 0x5a) if (x, y) != (8, 10) else (0x8a, 0x70, 0x2a))
    for x in range(5, 11): s.put(x, 1, LEATHER["m"])                 # the strap
    for y in (2, 3, 4): s.put(4, y, LEATHER["m"]); s.put(11, y, LEATHER["d"])
    for x, c in ((5, (0x9a, 0x97, 0x92)), (6, (0x7a, 0x78, 0x74)), (9, (0x92, 0x70, 0x48)), (10, (0x70, 0x52, 0x34))):
        s.put(x, 4, c)                                                 # paving peeping out under the flap
    s.outline(lambda x, y: LEATHER["o"])
    return s.image()

ICONS = {"wooden_rammer": None, "stone_rammer": None, "iron_rammer": None, "diamond_rammer": None,
         "roadbed": draw_roadbed, "setts": draw_setts, "paving_bricks": draw_paving_bricks, "paving_pack": draw_pack}


def draw_icons():
    out = ASSETS / "textures/item"
    out.mkdir(parents=True, exist_ok=True)
    for old in list(out.glob("*.png")) + list((ASSETS / "textures/block").glob("*.png")):
        if old.name != "waypost.png":
            old.unlink()
    for name, draw in ICONS.items():
        (draw() if draw else draw_rammer(name)).save(out / f"{name}.png")


# ---- block states, models, loot tables ----------------------------------------------------------------------------

def vanilla_textures(block):
    top, side, bottom = VANILLA.get(block, (block, block, block))
    return {"top": f"minecraft:block/{top}", "side": f"minecraft:block/{side}", "bottom": f"minecraft:block/{bottom}",
            "particle": f"minecraft:block/{top}"}


def write_models():
    models = ASSETS / "models/block"
    for old in list(models.glob("*.json")) + list((models / "road").glob("*.json")):
        old.unlink()
    # Full and half blocks whose sides start one row down for the dirt path, whose side texture has an empty top row
    # (its own block is a sixteenth lower), and at the top for everything else.
    for name, top_row, height in (("road_cube", 0, 16), ("road_slab", 0, 8), ("road_cube_path", 1, 16), ("road_slab_path", 1, 8)):
        side_uv = [0, top_row, 16, min(16, top_row + height)]
        write_json(models / f"{name}.json", {
            "parent": "minecraft:block/block",
            "elements": [{"from": [0, 0, 0], "to": [16, height, 16], "faces": {
                "down": {"uv": [0, 0, 16, 16], "texture": "#bottom", "cullface": "down"},
                "up": {"uv": [0, 0, 16, 16], "texture": "#top", **({"cullface": "up"} if height == 16 else {})},
                **{face: {"uv": side_uv, "texture": "#side", "cullface": face} for face in ("north", "south", "west", "east")}}}],
        })
    used = {block for looks in LOOKS.values() for side in looks for block in side}
    for block in sorted(used):
        textures = vanilla_textures(block)
        path = "_path" if block == "dirt_path" else ""
        write_json(models / f"road/{block}.json", {"parent": f"{NS}:block/road_cube{path}", "textures": textures})
        write_json(models / f"road/{block}_slab.json", {"parent": f"{NS}:block/road_slab{path}", "textures": textures})
    for surface, (middle, edge) in LOOKS.items():
        # Earth and gravel have no direction, so they are turned at random, as vanilla turns them.
        for slab in ("", "_slab"):
            variants = {}
            for is_edge, looks in ((False, middle), (True, edge)):
                for look, block in enumerate(looks):
                    model = f"{NS}:block/road/{block}{slab}"
                    turn = block in ("dirt_path", "coarse_dirt", "gravel", "rooted_dirt")
                    key = f"edge={'true' if is_edge else 'false'},look={look}"
                    variants[key] = [{"model": model, "y": r} if r else {"model": model} for r in (0, 90, 180, 270)] if turn else {"model": model}
            write_json(ASSETS / f"blockstates/{surface}{slab}.json", {"variants": variants})
    # The paving and the pack are items only: nothing of theirs is ever placed.
    for name in MATERIALS:
        for gone in (models / f"{name}.json", ASSETS / f"blockstates/{name}.json", DATA / f"{NS}/loot_table/blocks/{name}.json"):
            gone.unlink(missing_ok=True)
    for name in ICONS:
        parent = "minecraft:item/handheld" if name.endswith("_rammer") else "minecraft:item/generated"
        write_json(ASSETS / f"models/item/{name}.json", {"parent": parent, "textures": {"layer0": f"{NS}:item/{name}"}})


# ---- tags -----------------------------------------------------------------------------------------------------------

def optional(*ids):
    return [{"id": i, "required": False} for i in ids]


def write_tags():
    road_blocks = {tool: [] for tool in ("shovel", "pickaxe")}
    for surface, (material, tool, rammer, rock) in GRADES.items():
        road_blocks[tool] += [f"{NS}:{surface}", f"{NS}:{surface}_slab"]
    for tool, values in road_blocks.items():
        write_json(DATA / f"minecraft/tags/block/mineable/{tool}.json", {"replace": False, "values": values})
    # A road block keeps its ground with the chunk: a contraption that carries blocks off would part them.
    write_json(DATA / "create/tags/block/non_movable.json", {"replace": False, "values": [
        f"{NS}:{s}{slab}" for s in GRADES for slab in ("", "_slab")]})
    # What the rammers work. The common tags are where other mods put their own soil and stone.
    write_json(DATA / f"{NS}/tags/block/rammer/soft.json", {"replace": False, "values": [
        "#minecraft:dirt", "#minecraft:sand", "minecraft:gravel", "minecraft:clay",
        *optional("#c:sands", "#c:gravels", "#tfc:dirt", "#tfc:grass", "#tfc:coarse_dirt", "#tfc:mud", "#tfc:clays")]})
    write_json(DATA / f"{NS}/tags/block/rammer/rock.json", {"replace": False, "values": [
        "#minecraft:base_stone_overworld", "#minecraft:terracotta", "minecraft:terracotta", "minecraft:calcite",
        "minecraft:dripstone_block", "minecraft:sandstone", "minecraft:red_sandstone",
        *optional("#c:stones", "#c:stones/raw", "#c:stones/hardened")]})
    # Somebody's work, or no ground at all: never dug and never made road, even when a tag above holds it.
    write_json(DATA / f"{NS}/tags/block/rammer/never.json", {"replace": False, "values": [
        "minecraft:dirt_path", "minecraft:farmland", "minecraft:cobblestone", "minecraft:mossy_cobblestone",
        "minecraft:cobbled_deepslate", "minecraft:infested_stone", "minecraft:infested_deepslate", "minecraft:reinforced_deepslate",
        *optional("#c:cobblestones", "#c:cobblestones/normal", "#c:cobblestones/mossy", "#tfc:paths", "#tfc:farmlands")]})
    for surface, (material, *_rest) in GRADES.items():
        write_json(DATA / f"{NS}/tags/item/paving/{GRADE_KEYS[surface]}.json", {"replace": False, "values": [f"{NS}:{material}"]})
    # What a paving pack holds: only paving, so nothing else can be hidden or multiplied in one.
    write_json(DATA / f"{NS}/tags/item/paving_pack.json", {"replace": False, "values": [f"{NS}:{m}" for m in MATERIALS]})
    # What mends a rammer on an anvil: what its head was made of.
    for grade, values in REPAIRS.items():
        write_json(DATA / f"{NS}/tags/item/rammer_repair/{grade}.json", {"replace": False, "values": values})
    # Rammers take Unbreaking and Mending.
    write_json(DATA / "minecraft/tags/item/enchantable/durability.json", {"replace": False, "values": [
        f"{NS}:{r}" for r in ICONS if r.endswith("_rammer")]})


# ---- recipes and the advancements that unlock them -------------------------------------------------------------

REPAIRS = {
    "track": ["#minecraft:planks", *optional("#tfc:lumber")],
    "lane": ["#minecraft:stone_tool_materials", "#c:cobblestones/normal"],
    "road": ["#c:ingots/iron", *optional("#c:ingots/wrought_iron")],
    "highway": ["#c:gems/diamond", *optional("#c:ingots/steel")],
}

TFC = {"type": "neoforge:mod_loaded", "modid": "tfc"}
NOT_TFC = {"type": "neoforge:not", "value": TFC}


def shaped(pattern, key, result, count=1, category="misc", conditions=None):
    recipe = {"type": "minecraft:crafting_shaped", "category": category, "pattern": pattern,
              "key": key, "result": {"id": f"{NS}:{result}", "count": count}}
    if conditions:
        recipe["neoforge:conditions"] = conditions
    return recipe


def unlock(name, recipe, triggers, conditions=None):
    advancement = {
        "parent": "minecraft:recipes/root",
        "criteria": {"has_the_recipe": {"trigger": "minecraft:recipe_unlocked", "conditions": {"recipe": f"{NS}:{recipe}"}}},
        "requirements": [["has_the_recipe", *[f"has_{i}" for i in range(len(triggers))]]],
        "rewards": {"recipes": [f"{NS}:{recipe}"]},
    }
    for i, items in enumerate(triggers):
        advancement["criteria"][f"has_{i}"] = {"trigger": "minecraft:inventory_changed",
                                               "conditions": {"items": [{"items": items}]}}
    if conditions:
        advancement["neoforge:conditions"] = conditions
    write_json(DATA / f"{NS}/advancement/recipes/{name}/{recipe}.json", advancement)


def write_recipes():
    recipes = DATA / f"{NS}/recipe"
    for old in list(recipes.glob("*.json")) + list((DATA / f"{NS}/advancement/recipes").glob("*/*.json")):
        old.unlink()
    stick = {"tag": "c:rods/wooden"}
    # Roadbed: earth, sand and gravel, one of each, make four.
    write_json(recipes / "roadbed.json", {
        "type": "minecraft:crafting_shapeless", "category": "misc",
        "ingredients": [{"tag": "minecraft:dirt"}, {"tag": "c:sands"}, {"tag": "c:gravels"}],
        "result": {"id": f"{NS}:roadbed", "count": 4}})
    unlock("misc", "roadbed", ["#c:gravels", "#c:sands"])
    write_json(recipes / "setts.json", shaped(["CC", "RR"], {"C": {"tag": "c:cobblestones/normal"}, "R": {"item": f"{NS}:roadbed"}},
                                              "setts", 4))
    unlock("misc", "setts", [f"{NS}:roadbed"])
    write_json(recipes / "paving_bricks.json", shaped(["BB", "SS"], {"B": {"tag": "minecraft:stone_bricks"}, "S": {"item": f"{NS}:setts"}},
                                                      "paving_bricks", 4))
    unlock("misc", "paving_bricks", [f"{NS}:setts"])
    # The paving pack: leather sewn with string.
    write_json(recipes / "paving_pack.json", shaped(["SLS", "L L", "LLL"], {"S": {"tag": "c:strings"}, "L": {"tag": "c:leathers"}},
                                                    "paving_pack", 1, "equipment"))
    unlock("tools", "paving_pack", ["#c:leathers"])
    heads = {  # rammer: (without TerraFirmaCraft, with it)
        "wooden_rammer": ("#minecraft:logs", "#tfc:lumber"),
        "stone_rammer": ("#minecraft:stone_tool_materials", "#c:cobblestones/normal"),
        "iron_rammer": ("#c:ingots/iron", "#c:ingots/wrought_iron"),
        "diamond_rammer": ("#c:gems/diamond", "#c:ingots/steel"),
    }
    for rammer, (vanilla, tfc) in heads.items():
        for suffix, head, conditions in (("", vanilla, [NOT_TFC]), ("_tfc", tfc, [TFC])):
            key = {"X": {"tag": head[1:]}, "S": stick}
            write_json(recipes / f"{rammer}{suffix}.json", shaped([" X ", "XSX", " S "], key, rammer, 1, "equipment", conditions))
            unlock("tools", rammer + suffix, [head], conditions)


if __name__ == "__main__":
    draw_icons()
    write_models()
    write_tags()
    write_recipes()
    print("Wrote the road assets under", ROOT)
