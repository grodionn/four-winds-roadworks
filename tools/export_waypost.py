"""Write the game models of the two wayposts from the Blockbench projects in models/.

The projects are edited by hand and are the source: this only converts them. It draws nothing and never touches
the texture or the projects themselves. Run it after saving a project in Blockbench and commit what it writes:

    python tools/export_waypost.py

Each project has one group for each part that moves on its own. Everything under "post" stands still, "arm" (or
"arm_east" and the other three at a crossroads) shivers and "plaque" swings. Groups inside those keep the model
tidy and may be named anything.

The game draws a crossroads from one arm turned four ways, so its arm part is "arm_east" lowered to the height of
the lower pair. The archived 1.12.2 builds draw the whole model, with all four arms as they are in the project.
"""
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
MODELS = ROOT / "src/main/resources/assets/fourwindsroadworks/models/block"
TEXTURE = "fourwindsroadworks:block/waypost"
FACES = ("north", "south", "east", "west", "up", "down")
# How far the upper pair of arms at a crossroads stands above the lower pair, in sixteenths of a block.
# WaypostRenderer lifts the arm part by the same amount.
UPPER_ARMS = 7
# name, quarter turns from east, and whether it is one of the upper pair
ARMS = (("arm_east", 0, True), ("arm_west", 2, True), ("arm_south", 1, False), ("arm_north", 3, False))
PARTS = {
    "village_waypost": ("post", "arm", "plaque"),
    "crossroads_waypost": ("post",) + tuple(name for name, _, _ in ARMS),
}


class Problem(Exception):
    pass


def number(n):
    n = round(float(n), 4)
    return int(n) if n == int(n) else n


def element(cube, size, project):
    """A Blockbench cube as an element of a game model."""
    where = f"{project}: \"{cube['name']}\""
    faces = {}
    for face in FACES:
        side = cube["faces"].get(face, {})
        if side.get("texture") is None:
            continue
        faces[face] = {"uv": [number(n * 16 / size) for n in side["uv"]], "texture": "#waypost"}
        if side.get("rotation"):
            faces[face]["rotation"] = side["rotation"]
    out = {"name": cube["name"], "from": [number(n) for n in cube["from"]], "to": [number(n) for n in cube["to"]],
           "faces": faces}
    if cube.get("inflate"):
        raise Problem(f"{where} is inflated, which a game model cannot hold. Resize the cube instead.")
    turned = [(axis, angle) for axis, angle in zip("xyz", cube.get("rotation", (0, 0, 0))) if angle]
    if len(turned) > 1:
        raise Problem(f"{where} is turned about more than one axis. A game model allows one.")
    if turned:
        axis, angle = turned[0]
        if angle % 22.5 or abs(angle) > 45:
            raise Problem(f"{where} is turned by {angle}. Minecraft before 1.21.6 allows only -45 to 45 in steps of 22.5.")
        out["rotation"] = {"angle": number(angle), "axis": axis, "origin": [number(n) for n in cube["origin"]]}
    if not all(-16 <= n <= 32 for n in out["from"] + out["to"]):
        raise Problem(f"{where} reaches outside -16 to 32, the room a game model has.")
    return out


class Part:
    """The boxes under one top group of a project, with the groups they sit in."""
    def __init__(self):
        self.elements, self.groups = [], []


def read(name):
    project = json.loads((ROOT / f"models/{name}.bbmodel").read_text(encoding="utf-8"))
    size = project["resolution"]["width"]
    cubes = {c["uuid"]: c for c in project["elements"]}
    parts = {}

    def walk(part, group, nodes):
        loose = None
        for node in nodes:
            if isinstance(node, dict):
                inner = {"name": node["name"], "origin": [8, 0, 8], "children": []}
                part.groups.append(inner)
                walk(part, inner, node.get("children", ()))
                continue
            if node not in cubes or cubes[node].get("type", "cube") != "cube":
                continue
            if group is None:
                if loose is None:
                    loose = {"name": part.name, "origin": [8, 0, 8], "children": []}
                    part.groups.append(loose)
                target = loose
            else:
                target = group
            target["children"].append(len(part.elements))
            part.elements.append(element(cubes[node], size, name))

    for node in project["outliner"]:
        if not isinstance(node, dict) or node["name"] not in PARTS[name]:
            label = node["name"] if isinstance(node, dict) else cubes.get(node, {}).get("name", node)
            raise Problem(f"{name}: \"{label}\" is not inside one of the groups {', '.join(PARTS[name])}. "
                          "Drag it into the part it should move with.")
        if node["name"] in parts:
            raise Problem(f"{name}: there are two groups called \"{node['name']}\".")
        part = parts[node["name"]] = Part()
        part.name = node["name"]
        walk(part, None, node.get("children", ()))
        part.groups = [g for g in part.groups if g["children"]]
    missing = [p for p in PARTS[name] if p not in parts]
    if missing:
        raise Problem(f"{name}: the group \"{missing[0]}\" is missing.")
    return parts


def lowered(part, by):
    out = Part()
    out.groups = part.groups
    for e in part.elements:
        e = json.loads(json.dumps(e))
        e["from"][1], e["to"][1] = number(e["from"][1] - by), number(e["to"][1] - by)
        if "rotation" in e:
            e["rotation"]["origin"][1] = number(e["rotation"]["origin"][1] - by)
        out.elements.append(e)
    return out


def turn(e):
    """A quarter turn about the post: east to south."""
    (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
    e["from"], e["to"] = [number(16 - z1), y0, x0], [number(16 - z0), y1, x1]
    swap = {"east": "south", "south": "west", "west": "north", "north": "east"}
    e["faces"] = {swap.get(f, f): dict(s) for f, s in e["faces"].items()}
    for cap, by in (("up", 90), ("down", 270)):
        if cap in e["faces"]:
            e["faces"][cap]["rotation"] = (e["faces"][cap].get("rotation", 0) + by) % 360
            if not e["faces"][cap]["rotation"]:
                del e["faces"][cap]["rotation"]
    if "rotation" in e:
        r = dict(e["rotation"])
        ox, oy, oz = r["origin"]
        r["origin"] = [number(16 - oz), oy, ox]
        if r["axis"] == "x":
            r["axis"] = "z"
        elif r["axis"] == "z":
            r["axis"], r["angle"] = "x", number(-r["angle"])
        e["rotation"] = r


def shape(e):
    return (e["from"], e["to"], {f: e["faces"][f] for f in sorted(e["faces"])}, e.get("rotation"))


def strays(parts):
    """The arms that are not the east arm turned: they would look one way on 1.12.2 and another everywhere else."""
    east = parts["arm_east"]
    out = []
    for name, quarters, upper in ARMS[1:]:
        copy = lowered(east, 0 if upper else UPPER_ARMS)
        for e in copy.elements:
            for _ in range(quarters):
                turn(e)
        if [shape(e) for e in copy.elements] != [shape(e) for e in parts[name].elements]:
            out.append(name)
    return out


def whole(*parts):
    out = Part()
    for part in parts:
        first = len(out.elements)
        out.elements += part.elements
        out.groups += [{**g, "children": [i + first for i in g["children"]]} for g in part.groups]
    return out


def write(name, part):
    model = {"credit": "Four Winds Roadworks", "textures": {"particle": "minecraft:block/oak_planks", "waypost": TEXTURE},
             "groups": part.groups}
    lines = ",\n".join("    " + json.dumps(e, separators=(",", ":")) for e in part.elements)
    text = json.dumps(model, indent=2)[:-2] + ",\n  \"elements\": [\n" + lines + "\n  ]\n}\n"
    (MODELS / f"{name}.json").write_text(text, encoding="utf-8", newline="\n")
    print(name, len(part.elements), "boxes")


def main():
    village, crossroads = read("village_waypost"), read("crossroads_waypost")
    write("village_waypost_post", village["post"])
    write("village_waypost_arm", village["arm"])
    write("village_waypost_plaque", village["plaque"])
    write("village_waypost", whole(village["post"], village["arm"], village["plaque"]))
    write("crossroads_waypost_post", crossroads["post"])
    write("crossroads_waypost_arm", lowered(crossroads["arm_east"], UPPER_ARMS))
    write("crossroads_waypost", whole(crossroads["post"], *(crossroads[name] for name, _, _ in ARMS)))
    for name in strays(crossroads):
        print(f"Note: {name} is not arm_east turned. Only the archived 1.12.2 builds show it as drawn here; the others turn "
              "arm_east. To keep them alike, delete it, duplicate arm_east, and turn the copy in Blockbench.")


if __name__ == "__main__":
    try:
        main()
    except Problem as problem:
        sys.exit(str(problem))
