"""Check paving, headroom and sign data in a saved 1.16.5 world."""
import argparse
import io
import json
import re
import struct
import zlib
from pathlib import Path

import nbtlib

from saved_world import road_attachments

PREFIX = "sign.fourwindsroadworks."
DESTINATIONS = {"crossing", "village", "pixies", "landmark", "structure", "pillager_outpost", "temple",
                "tavern", "desert_pyramid", "jungle_pyramid", "swamp_hut", "igloo", "mansion", "waterfall"}
DIRECTIONS = {"north", "east", "south", "west"}
BEARINGS = {str(step) for step in range(16)}
BLANK = ("", {"text": ""})
PAVING = {"minecraft:stone_bricks", "minecraft:cracked_stone_bricks"}


def chunks(folder):
    for filename in sorted((folder / "region").glob("*.mca")):
        with filename.open("rb") as stream:
            table = stream.read(4096)
            for start in range(0, 4096, 4):
                sector = int.from_bytes(table[start:start + 3], "big")
                if not sector:
                    continue
                stream.seek(sector * 4096)
                size, compression = struct.unpack(">IB", stream.read(5))
                if compression != 2:
                    raise ValueError(f"Unsupported chunk compression {compression} in {filename}")
                root = nbtlib.File.parse(io.BytesIO(zlib.decompress(stream.read(size - 1))))
                level = root["Level"]
                if str(level["Status"]) in ("full", "minecraft:full"):
                    if "fourwindsroadworks:survey" in root:
                        raise ValueError(f"Finished chunk in {filename} retained a generation survey")
                    yield root


def block(sections, x, y, z):
    section = sections.get(y >> 4)
    if section is None or "Palette" not in section:
        return "minecraft:air"
    palette = section["Palette"]
    if len(palette) == 1:
        return str(palette[0]["Name"])
    bits = max(4, (len(palette) - 1).bit_length())
    index, slot = divmod(((y & 15) << 8) | ((z & 15) << 4) | (x & 15), 64 // bits)
    value = (int(section["BlockStates"][index]) >> (slot * bits)) & ((1 << bits) - 1)
    return str(palette[value]["Name"])


def key(component):
    name = component.get("translate") if isinstance(component, dict) else None
    return name.removeprefix(PREFIX) if isinstance(name, str) and name.startswith(PREFIX) else ""


def destination(line):
    if key(line) == "destination":
        args = line.get("with")
        if not isinstance(args, list) or len(args) != 1:
            return False
        item = args[0]
        if isinstance(item, dict):
            if item.get("translate"):
                return True
            item = item.get("text")
        return isinstance(item, str) and re.fullmatch(r"[A-Z][a-z]{2,15}", item) is not None
    return key(line) in DESTINATIONS


def route_distance(value):
    # A multi-line village board stores the biome as a translated component after the number.
    if isinstance(value, dict):
        if "extra" in value:
            parts = value["extra"]
            if not isinstance(parts, list) or len(parts) != 1 or not isinstance(parts[0], dict):
                return False
            label = parts[0].get("translate")
            if not isinstance(label, str) or not (label.startswith("biome.") or label == PREFIX + "village"):
                return False
            return re.fullmatch(r"≈[0-9]+ · ", str(value.get("text"))) is not None
        value = value.get("text")
    return re.fullmatch(r"≈[0-9]+", str(value)) is not None


def arm(line):
    if key(line) != "arm":
        return False
    args = line.get("with")
    if not isinstance(args, list) or len(args) != 3:
        return False
    name, distance, direction = args
    return destination(name) and route_distance(distance) and str(direction) in BEARINGS


def valid_boards(lines):
    # Signpost.build puts any exits beyond the fourth in Text4.extra.
    count = 0
    for i, line in enumerate(lines):
        if line in BLANK:
            return count >= 2 and all(rest in BLANK for rest in lines[i:])
        if not arm(line):
            return False
        extra = line.get("extra", [])
        if not isinstance(extra, list) or (extra and i != 3) or not all(arm(item) for item in extra):
            return False
        count += 1
    return count >= 2


def valid_lines(lines):
    if len(lines) != 4:
        return False
    first, second, third, last = lines
    if key(first) == "arm":
        return valid_boards(lines)

    # Roads116 writes four separate lines. A turn sign can put an arrow before the direction.
    if [key(line) for line in lines] == ["crossing", "north", "west_east", "south"]:
        return True
    if not destination(first) or not isinstance(second, dict) or not isinstance(third, dict):
        return False
    direction = second
    if second.get("text") in ("↑ ", "↓ ", "← "):
        extra = second.get("extra")
        if not isinstance(extra, list) or len(extra) != 1:
            return False
        direction = extra[0]
    if key(direction) not in DIRECTIONS or last not in BLANK:
        return False
    if key(third) != "distance":
        return "extra" in third and route_distance(third)
    args = third.get("with")
    return (isinstance(args, list) and len(args) == 1 and re.fullmatch(r"[0-9]+", str(args[0])) is not None)


def clear_patch(sections, floors):
    # Check the saved tread positions so that a stone brick floor in a village cannot pass as a road.
    for offset in sorted(floors):
        x, y, z = offset & 15, offset >> 8, (offset >> 4) & 15
        if x > 14 or z > 13:
            continue
        if all(offset + i + 16 * j in floors
               and block(sections, x + i, y, z + j) in PAVING
               and block(sections, x + i, y + 1, z + j) == "minecraft:air"
               and block(sections, x + i, y + 2, z + j) == "minecraft:air"
               for i in range(2) for j in range(3)):
            return x, y, z
    return None


def check_roadside(folder):
    """Check unopened barrels and both ends of the bridge on the standard server walk."""
    posts = {(x, 66, z) for x in (327, 342) for z in (161, 165)}
    barrels = {(354, 66, 42), (357, 70, 42), (94, 67, 417), (94, 68, 417), (95, 67, 417), (95, 67, 418)}
    missing = posts | barrels
    seeds = set()
    for root in chunks(folder):
        chunk = root["Level"]
        here = int(chunk["xPos"]), int(chunk["zPos"])
        positions = [pos for pos in missing if (pos[0] >> 4, pos[2] >> 4) == here]
        if not positions:
            continue
        sections = {int(s["Y"]): s for s in chunk["Sections"]}
        for pos in positions:
            x, y, z = pos
            if pos in posts:
                if (block(sections, x, y, z) == "minecraft:lantern"
                        and block(sections, x, y - 1, z) == "minecraft:polished_andesite"):
                    missing.remove(pos)
            elif block(sections, x, y, z) == "minecraft:barrel":
                for entity in chunk["TileEntities"]:
                    if str(entity["id"]) != "minecraft:barrel" or tuple(int(entity[k]) for k in "xyz") != pos:
                        continue
                    if str(entity.get("LootTable")) == "fourwindsroadworks:chests/roadside":
                        seeds.add(int(entity["LootTableSeed"]))
                        missing.remove(pos)
                    break
        if not missing:
            break
    if missing or len(seeds) != len(barrels) or 0 in seeds:
        raise ValueError(f"Missing supports or lanterns {sorted(missing & posts)}, "
                         f"missing supplies {sorted(missing & barrels)}, {len(seeds)} distinct loot seeds")
    print(f"{len(posts)} supported bridge lanterns, {len(seeds)} unopened roadside barrels")


def check(folder):
    info = nbtlib.load(folder / "level.dat")["Data"]
    if str(info["Version"]["Name"]) != "1.16.5" or int(info["WorldGenSettings"]["seed"]) != 38473917:
        raise ValueError("Expected a 1.16.5 world with seed 38473917")
    signs, clear_road, count = [], [], 0
    for root in chunks(folder):
        count += 1
        chunk = root["Level"]
        sections = {int(s["Y"]): s for s in chunk["Sections"]}
        for post in chunk["TileEntities"]:
            if str(post["id"]) != "minecraft:sign":
                continue
            text = [str(post.get(f"Text{i}", "")) for i in range(1, 5)]
            if not any(PREFIX in entry for entry in text):
                continue
            pos = tuple(int(post[k]) for k in "xyz")
            x, y, z = pos
            try:
                lines = [json.loads(s) for s in text]
            except ValueError as error:
                raise ValueError(f"Invalid sign JSON at {pos}") from error
            if not valid_lines(lines):
                raise ValueError(f"Invalid waypost at {pos}: {text}")
            if (block(sections, x, y, z) != "minecraft:oak_sign"
                    or block(sections, x, y - 1, z) != "minecraft:mossy_cobblestone_wall"):
                raise ValueError(f"Missing oak sign or mossy wall at {pos}")
            signs.append(pos)
        if len(clear_road) < 3:
            floors = {int(n) for kind, tag in road_attachments(root) if kind == "floor" for n in tag["floors"]}
            patch = clear_patch(sections, floors)
            if patch is not None:
                x, y, z = patch
                clear_road.append((int(chunk["xPos"]) * 16 + x, y, int(chunk["zPos"]) * 16 + z))
    if not signs or len(clear_road) < 3:
        raise ValueError(f"Expected wayposts and three clear 2×3 patches, found {len(signs)} signs and {clear_road}")
    print(f"{count} full chunks, {len(signs)} Four Winds wayposts, clear paving at {clear_road}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("world", type=Path)
    parser.add_argument("--roadside", action="store_true", help="Also check the unmodified server walk on seed 38473917")
    args = parser.parse_args()
    try:
        check(args.world)
        if args.roadside:
            check_roadside(args.world)
    except (OSError, ValueError) as error:
        parser.error(str(error))
