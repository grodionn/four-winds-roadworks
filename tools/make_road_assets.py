"""Regenerate the road models, block states and item models after changing a surface.

Run python tools/make_road_assets.py and commit the generated JSON. The item icons are drawn separately.
Keep the two triples in LOOKS in sync with RoadLaying.look. Each lists the base texture and two worn
variants, first for the centre of the road, then for its edge.
"""
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent / "common/src/main/resources"
ASSETS = ROOT / "assets/fourwindsroadworks"
NS = "fourwindsroadworks"

LOOKS = {
    "trodden_earth": (("dirt_path", "coarse_dirt", "gravel"), ("coarse_dirt", "dirt_path", "rooted_dirt")),
    "packed_gravel": (("gravel", "coarse_dirt", "dirt_path"), ("gravel", "coarse_dirt", "dirt_path")),
    "sett_road": (("cobblestone", "mossy_cobblestone", "andesite"), ("andesite", "mossy_cobblestone", "andesite")),
    "brick_road": (("stone_bricks", "mossy_stone_bricks", "cobblestone"), ("polished_andesite", "mossy_stone_bricks", "polished_andesite")),
}
# Top, side and bottom textures for blocks that use more than one texture.
VANILLA = {"dirt_path": ("dirt_path_top", "dirt_path_side", "dirt")}
ITEMS = ("wooden_rammer", "stone_rammer", "iron_rammer", "diamond_rammer", "roadbed", "setts", "paving_bricks", "paving_pack")


def write_json(path, value):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=2) + "\n", encoding="utf-8", newline="\n")


def vanilla_textures(block):
    top, side, bottom = VANILLA.get(block, (block, block, block))
    return {"top": f"minecraft:block/{top}", "side": f"minecraft:block/{side}", "bottom": f"minecraft:block/{bottom}",
            "particle": f"minecraft:block/{top}"}


def write_models():
    models = ASSETS / "models/block"
    for old in list(models.glob("road_*.json")) + list((models / "road").glob("*.json")):
        old.unlink()
    # Vanilla paths are one pixel lower. Skip the empty top row of the side texture.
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
        # Vanilla rotates dirt and gravel because neither texture has a grain.
        for slab in ("", "_slab"):
            variants = {}
            for is_edge, looks in ((False, middle), (True, edge)):
                for look, block in enumerate(looks):
                    model = f"{NS}:block/road/{block}{slab}"
                    turn = block in ("dirt_path", "coarse_dirt", "gravel", "rooted_dirt")
                    key = f"edge={'true' if is_edge else 'false'},look={look}"
                    variants[key] = [{"model": model, "y": r} if r else {"model": model} for r in (0, 90, 180, 270)] if turn else {"model": model}
            write_json(ASSETS / f"blockstates/{surface}{slab}.json", {"variants": variants})
    for name in ITEMS:
        parent = "minecraft:item/handheld" if name.endswith("_rammer") else "minecraft:item/generated"
        write_json(ASSETS / f"models/item/{name}.json", {"parent": parent, "textures": {"layer0": f"{NS}:item/{name}"}})


if __name__ == "__main__":
    write_models()
    print("Wrote the road models and block states under", ROOT)
