"""Redraw the two waypost models and their texture with Python and Pillow.

Writes the game models, the 64 x 64 texture they share and the Blockbench projects in models/.
Lengths are in sixteenths of a block. A waypost faces east: its arm points along +x.
Each waypost is drawn in parts, so that the arm and the plaque can sway on their own. The whole models beside
them serve the 1.12.2 builds, where a waypost stands still.
"""
import base64
import io
import json
import math
import random
import uuid
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "src/main/resources/assets/fourwindsroadworks"
SIZE = 64
TEXTURE = "fourwindsroadworks:block/waypost"

# Each ramp runs from shadow to light.
OAK = [(92, 60, 32), (126, 86, 47), (151, 108, 62), (170, 125, 75), (187, 143, 88), (210, 169, 108)]
DARK = [(42, 28, 19), (58, 39, 25), (74, 51, 33), (90, 64, 41), (107, 78, 51), (126, 95, 64)]
WINE = [(44, 20, 31), (60, 28, 41), (76, 37, 51), (91, 46, 60), (108, 58, 71), (128, 74, 84)]
SHAKE = [(48, 27, 31), (66, 37, 40), (83, 47, 48), (99, 58, 56), (115, 70, 65), (133, 85, 76)]
IRON = [(28, 28, 32), (42, 42, 47), (55, 56, 62), (71, 72, 79), (92, 94, 101)]
BRASS = [(104, 66, 32), (148, 100, 47), (184, 133, 64), (214, 168, 88), (240, 205, 124), (255, 232, 170)]

image = Image.new("RGBA", (SIZE, SIZE), DARK[2] + (255,))
rng = random.Random(0x4F57)
regions = {}


def put(x, y, colour):
    image.putpixel((x, y), colour + (255,))


def tone(ramp, value):
    return ramp[max(0, min(len(ramp) - 1, round(value)))]


def region(name, x, y, w, h):
    regions[name] = (x, y, w, h)
    return ((x + i, y + j, i, j) for j in range(h) for i in range(w))


def draw_texture():
    # Post: four faces, each lit on its left corner and dark on its right one, grain running up.
    grain = [[rng.choice((-.6, 0, 0, .5)) for _ in range(4)] for _ in range(4)]
    for x, y, i, j in region("post", 0, 0, 16, 28):
        face, across = divmod(i, 4)
        if rng.random() < .16:
            grain[face][across] = rng.choice((-.9, -.4, 0, .3, .6))
        put(x, y, tone(DARK, (4.1, 3, 2.6, 1.5)[across] + grain[face][across]))
    # Dark timber for braces, the sole and the gables, grain running along the width.
    for x, y, i, j in region("beam", 16, 0, 16, 8):
        streak = (j * 5 % 3) * .5 - .5 + (rng.random() < .25) * .7 - (rng.random() < .18) * .8
        put(x, y, tone(DARK, 2.8 + streak))
    for x, y, i, j in region("beam_end", 32, 0, 8, 8):
        ring = max(abs(i % 4 - 1.5), abs(j % 4 - 1.5))
        put(x, y, tone(DARK, 4 if ring < 1 else 2))
    # Arms: a lit top edge, a dark lower one, long oak grain, and a seam where two planks meet.
    for name, oy, width, height in (("arm", 28, 28, 6), ("finger", 36, 20, 5)):
        rows = [5, 3.6, 4, 3.2, 3.7, 1] if height == 6 else [5, 3.7, 3.2, 3.6, 1]
        for x, y, i, j in region(name, 0, oy, width, height):
            edge = j in (0, height - 1)
            v = rows[j] + (rng.choice((0, 0, 0, -.6)) if edge else 0)
            put(x, y, tone(OAK, v))
        x0, y0, *_ = regions[name]
        # Long streaks of grain, dark and light, that never start in the same column twice running.
        for j in range(1, height - 1):
            i = rng.randrange(4)
            while i < width:
                run = rng.randrange(2, 6)
                shift = rng.choice((-1, -.9, .6, -.6))
                for k in range(i, min(i + run, width)):
                    put(x0 + k, y0 + j, tone(OAK, rows[j] + shift))
                i += run + rng.randrange(2, 5)
        for j in range(height):
            put(x0, y0 + j, tone(OAK, 2 if 0 < j < height - 1 else 1))
        # A knot near the point.
        put(x0 + width - 7, y0 + height - 3, tone(OAK, 1.6))
        # The point: one pixel narrower at each step, lit along its upper edge and dark along its lower one.
        body = 26 if height == 6 else 18
        for step in (1, 2):
            put(x0 + body + step - 1, y0 + step, tone(OAK, 5))
            put(x0 + body + step - 1, y0 + height - 1 - step, tone(OAK, 5 if height - 1 - step == step else 1))
            for j in range(step + 1, height - 1 - step):
                put(x0 + body + step - 1, y0 + j, tone(OAK, 3.5))
    for x, y, i, j in region("oak_edge", 40, 28, 24, 2):
        put(x, y, tone(OAK, 4.3 if j == 0 else 1.6))
    for x, y, i, j in region("oak_end", 40, 0, 8, 8):
        put(x, y, tone(OAK, 2.2 if (i + j) % 3 else 1.4))
    # Plaque: wine-coloured paint inside a brass rim.
    w, h = 15, 7
    for x, y, i, j in region("plaque", 0, 42, w, h):
        rim = i in (0, w - 1) or j in (0, h - 1)
        if rim:
            put(x, y, tone(BRASS, 4 if j == 0 else 1 if j == h - 1 else 3 if i == 0 else 2))
        else:
            v = 2 + rng.choice((0, 0, 0, .6, -.6)) - (j == 1) * 1.2
            put(x, y, tone(WINE, v))
    for x, y, i, j in region("plaque_edge", 16, 42, 16, 2):
        put(x, y, tone(BRASS, 2 if j == 0 else 1))
    # Split shakes: courses of four, each darkest under the butt of the one above.
    for x, y, i, j in region("shake", 16, 8, 16, 16):
        course, row = divmod(j, 4)
        tile = (i + (course % 2) * 2) // 4
        joint = (i + (course % 2) * 2) % 4 == 3
        v = (1.2, 2.8, 3.2, 3.9)[row] + ((tile * 7 + course * 5) % 3 - 1) * .55 + rng.choice((0, 0, .3, -.4))
        put(x, y, tone(SHAKE, v - joint * 1.3))
    for x, y, i, j in region("iron", 32, 8, 8, 16):
        put(x, y, tone(IRON, 2 + (j % 4 == 0) * 1.2 - (j % 4 == 3) * .8 + rng.choice((0, 0, .5, -.5))))
    for x, y, i, j in region("brass", 40, 8, 8, 8):
        put(x, y, tone(BRASS, 3 + (j < 2) * 1.2 - (j > 5) * 1.3 + rng.choice((0, 0, .4))))
    for x, y, i, j in region("bright", 48, 0, 8, 8):
        put(x, y, tone(BRASS, 5 - (i + j > 8)))
    for x, y, i, j in region("wine", 56, 0, 8, 8):
        put(x, y, tone(WINE, 3 + rng.choice((0, .5, -.5))))
    # The boss on the post: a round brass boss, as wide as the post.
    drawing = ["w43w",
               "4532",
               "3321",
               "w21w"]
    for x, y, i, j in region("boss", 48, 8, 4, 4):
        c = drawing[j][i]
        put(x, y, DARK[2] if c == "w" else BRASS[int(c)])
    for x, y, i, j in region("strap", 56, 8, 8, 8):
        put(x, y, tone(IRON, 4 if j in (1, 4) else 2 + (j == 0) - (j > 4)))
    for x, y, i, j in region("chain", 48, 16, 8, 4):
        put(x, y, tone(IRON, 3 if (i + j) % 2 == 0 else 1))


FACES = {
    # width, height of the face of a (dx, dy, dz) box, in the orientation the game maps UVs
    "north": lambda d: (d[0], d[1]), "south": lambda d: (d[0], d[1]),
    "east": lambda d: (d[2], d[1]), "west": lambda d: (d[2], d[1]),
    "up": lambda d: (d[0], d[2]), "down": lambda d: (d[0], d[2]),
}


class Model:
    def __init__(self):
        self.elements, self.groups = [], []

    def group(self, name):
        self.groups.append({"name": name, "origin": [8, 0, 8], "children": []})

    def box(self, name, a, b, skin, rotation=None, skip=()):
        """skin maps a face, "side", "end" or "*" to a region, or to (region, u, v) or (region, u, v, "turn" / "flip")."""
        size = [b[i] - a[i] for i in range(3)]
        faces = {}
        for face, extent in FACES.items():
            if face in skip:
                continue
            kind = "end" if face in ("up", "down") else "side"
            spec = skin.get(face) or skin.get(kind) or skin["*"]
            spec = (spec,) if isinstance(spec, str) else spec
            rx, ry, rw, rh = regions[spec[0]]
            u, v = (spec[1], spec[2]) if len(spec) > 2 else (0, 0)
            mode = spec[3] if len(spec) > 3 else None
            w, h = extent(size)
            if mode == "turn":
                w, h = h, w
            if mode == "fit":
                w, h = rw, rh
            w, h = min(w, rw - u), min(h, rh - v)
            x0, x1 = rx + u, rx + u + w
            if mode == "flip":
                x0, x1 = x1, x0
            uv = [round(n * 16 / SIZE, 4) for n in (x0, ry + v, x1, ry + v + h)]
            faces[face] = {"uv": uv, "texture": "#waypost"}
            if mode == "turn":
                faces[face]["rotation"] = 90
        element = {"name": name, "from": [round(n, 4) for n in a], "to": [round(n, 4) for n in b], "faces": faces}
        if rotation:
            angle, axis, origin = rotation
            element["rotation"] = {"angle": angle, "axis": axis, "origin": [round(n, 4) for n in origin]}
        self.groups[-1]["children"].append(len(self.elements))
        self.elements.append(element)

    def turned(self, quarter, build):
        """Runs build, then turns what it added by quarters about the post (east -> south -> west -> north)."""
        first = len(self.elements)
        build()
        for e in self.elements[first:]:
            for _ in range(quarter):
                turn_element(e)


def turn_element(e):
    (x0, y0, z0), (x1, y1, z1) = e["from"], e["to"]
    e["from"], e["to"] = [16 - z1, y0, x0], [16 - z0, y1, x1]
    # A quarter turn about y sends the east face south, and so on round; the caps turn in place.
    old = e["faces"]
    swap = {"east": "south", "south": "west", "west": "north", "north": "east"}
    e["faces"] = {swap.get(f, f): dict(s) for f, s in old.items()}
    for cap, by in (("up", 90), ("down", 270)):
        if cap in e["faces"]:
            e["faces"][cap]["rotation"] = (e["faces"][cap].get("rotation", 0) + by) % 360
            if not e["faces"][cap]["rotation"]:
                del e["faces"][cap]["rotation"]
    if "rotation" in e:
        r = dict(e["rotation"])
        ox, oy, oz = r["origin"]
        r["origin"] = [16 - oz, oy, ox]
        if r["axis"] == "x":
            r["axis"] = "z"
        elif r["axis"] == "z":
            r["axis"], r["angle"] = "x", -r["angle"]
        e["rotation"] = r


POST = {"north": ("post", 0, 2), "east": ("post", 4, 2), "south": ("post", 8, 2), "west": ("post", 12, 2), "end": "beam_end"}
BEAM = {"*": "beam", "east": "beam_end", "west": "beam_end"}
TOP = 24


def post(m):
    m.group("Post")
    m.box("Sole", (4, 0, 4), (12, 1, 12), {"side": ("beam", 4, 2), "end": ("beam", 0, 0)})
    m.box("Sole, step", (5, 1, 5), (11, 2, 11), {"side": ("beam", 3, 5), "end": ("beam", 8, 1)})
    m.box("Iron shoe", (5.5, 2, 5.5), (10.5, 4, 10.5), {"side": ("iron", 0, 4), "end": "iron"})
    m.box("Post", (6, 2, 6), (10, TOP, 10), POST, skip=("up", "down"))


def brace(m, reach, top):
    """A strut from the post up to the underside of an arm, along +x."""
    length = reach * math.sqrt(2) + 1.2
    m.box("Strut", (9.2, top - reach - .65, 7.35), (9.2 + length, top - reach + .65, 8.65),
          {"*": ("beam", 2, 3), "east": "beam_end", "west": "beam_end"}, (45, "z", (9.7, top - reach, 8)))


def boss(m, height, axis="z"):
    """A brass boss let into both faces of the post."""
    def build():
        for side, z0, z1 in (("south", 10, 10.5), ("north", 5.5, 6)):
            m.box("Brass boss", (6, height - 2, z0), (10, height + 2, z1),
                  {"*": ("brass", 0, 4), "up": ("brass", 0, 0), side: "boss"})
    m.turned(1 if axis == "x" else 0, build)


def roof(m):
    m.group("Roof")
    m.box("Iron collar", (5.5, 23, 5.5), (10.5, 24, 10.5), {"side": ("iron", 0, 8), "end": "iron"})
    m.box("Cap beam", (3.5, TOP, 5.5), (12.5, TOP + 1, 10.5), BEAM)
    m.box("Gable, lower", (3.75, TOP + 1, 6), (12.25, TOP + 2, 10), BEAM)
    m.box("Gable, middle", (3.75, TOP + 2, 7), (12.25, TOP + 3, 9), BEAM)
    m.box("Gable, upper", (3.75, TOP + 3, 7.5), (12.25, TOP + 4, 8.5), BEAM)
    for side in (-1, 1):
        # Built lying flat from the ridge outward, then tipped 45 degrees about the ridge.
        ridge = (8, TOP + 5.2, 8)
        for i, (near, far, lift, over) in enumerate(((.5, 2.5, .76, 0), (2.5, 4.5, .38, .25), (4.5, 7.5, 0, .5))):
            z0, z1 = sorted((8 + side * near, 8 + side * far))
            y = ridge[1] + lift - .95
            row = 4 * i
            m.box("Shakes", (2.75 - over * .5, y, z0), (13.25 + over * .5, y + .8, z1),
                  {"up": ("shake", 1 + i, row, None) if side > 0 else ("shake", 2 - i, row, "up"),
                   "down": ("beam", 0, 2), "side": ("shake", 1, row + 2)},
                  (45 * side, "x", ridge))
    m.box("Ridge", (2, TOP + 5, 7), (14, TOP + 6, 9), {"*": ("beam", 0, 3), "east": "beam_end", "west": "beam_end"})
    m.box("Ridge end, west", (1, TOP + 5, 7), (2, TOP + 6, 9), {"*": ("brass", 0, 2)})
    m.box("Ridge end, east", (14, TOP + 5, 7), (15, TOP + 6, 9), {"*": ("brass", 0, 2)})
    m.box("Finial, foot", (7, TOP + 6, 7), (9, TOP + 7, 9), {"*": ("brass", 0, 2)})
    m.box("Finial", (7.5, TOP + 7, 7.5), (8.5, TOP + 8, 8.5), {"*": ("brass", 0, 0)})


def point(m, name, skin, body, x, y, half):
    """The pointed end of a board, stepping in by a pixel at a time."""
    for step in (1, 2):
        u, v, h = body + step - 1, step, half - step
        m.box(name, (x + step - 1, y - h, 7), (x + step, y + h, 9),
              {"south": (skin, u, v), "north": (skin, u, v, "flip"), "up": ("oak_edge", 0, 0, "row"),
               "down": ("oak_edge", 0, 1, "row"), "east": "oak_end"}, skip=("west",))


def board(m, name, skin, x0, x1, y, half, length_u=0):
    z0, z1 = 7, 9
    top, bottom = y + half, y - half
    m.box(name, (x0, bottom, z0), (x1, top, z1),
          {"south": (skin, length_u, 0), "north": (skin, length_u, 0, "flip"), "up": ("oak_edge", 0, 0, "row"),
           "down": ("oak_edge", 0, 1, "row"), "east": "oak_end", "west": "oak_end"})


def village_post():
    m = Model()
    post(m)
    m.group("Brass bosses")
    boss(m, 19)
    roof(m)
    return m


def village_arm():
    m = Model()
    m.group("Village arm")
    board(m, "Arm", "arm", 2, 28, 19, 3)
    point(m, "Arm, point", "arm", 26, 28, 19, 3)
    m.box("Arm, strap", (11, 15.5, 6.5), (12, 22.5, 9.5), {"*": ("strap", 2, 0)})
    m.box("Tusk wedge", (4, 15, 7.5), (5, 23, 8.5), {"*": ("post", 1, 4)})
    brace(m, 3.4, 16)
    for x in (16, 25):
        m.box("Staple", (x - 1, 15, 7), (x + 1, 16, 9), {"*": ("iron", 1, 4)})
    return m


def village_plaque():
    m = Model()
    m.group("Hanging plaque")
    for x in (16, 25):
        m.box("Chain link", (x - .5, 14, 7.5), (x + .5, 15, 8.5), {"*": "chain"})
        m.box("Chain link", (x - 1, 13, 7.5), (x + 1, 14, 8.5), {"*": ("chain", 1, 1)})
    x0, x1, y0, y1 = 13, 28, 6, 13
    m.box("Plaque", (x0 + 1, y0, 7), (x1 - 1, y1, 9),
          {"south": ("plaque", 1, 0, "plaque"), "north": ("plaque", 1, 0, "plaque"), "*": "plaque_edge"})
    for a, b, name in ((x0, x0 + 1, "left"), (x1 - 1, x1, "right")):
        u = 0 if name == "left" else 14
        m.box(f"Plaque, {name} rim", (a, y0 + 1, 7), (b, y1 - 1, 9),
              {"south": ("plaque", u, 1), "north": ("plaque", u, 1), "*": "plaque_edge"})
    return m


def crossroads_post():
    m = Model()
    post(m)
    m.group("Brass bosses")
    boss(m, 19.5)
    boss(m, 12.5, "x")
    roof(m)
    return m


def crossroads_arm(y=12.5, quarter=0, name="East"):
    """One arm, at the lower height. The upper pair is the same part, seven pixels higher."""
    m = Model()
    m.group(name)

    def arm():
        board(m, f"{name} arm", "finger", 9, 27, y, 2.5)
        point(m, f"{name} arm, point", "finger", 18, 27, y, 2.5)
        m.box(f"{name} strap", (11, y - 3, 6.5), (12, y + 3, 9.5), {"*": ("strap", 2, 0)})
        brace(m, 2.6, y - 2.5)
    m.turned(quarter, arm)
    return m


def whole(*parts):
    m = Model()
    for part in parts:
        first = len(m.elements)
        m.elements += part.elements
        m.groups += [{**g, "children": [i + first for i in g["children"]]} for g in part.groups]
    return m


def fix_modes():
    """Adds the UV modes that depend on a region's own size."""
    plain = Model.box

    def box(self, name, a, b, skin, rotation=None, skip=()):
        out = {}
        late = {}
        for key, spec in skin.items():
            mode = spec[3] if not isinstance(spec, str) and len(spec) > 3 else None
            if mode in ("row", "up", "plaque"):
                late[key] = spec
                spec = spec[:3]
            out[key] = spec
        plain(self, name, a, b, out, rotation, skip)
        faces = self.elements[-1]["faces"]
        for key, (region_name, u, v, mode) in late.items():
            if key not in faces:
                continue
            rx, ry, rw, rh = regions[region_name]
            k = 16 / SIZE
            if mode == "row":
                w = min(b[0] - a[0], rw)
                faces[key]["uv"] = [rx * k, (ry + v) * k, (rx + w) * k, (ry + v + 1) * k]
            elif mode == "up":
                x0, y0, x1, y1 = faces[key]["uv"]
                faces[key]["uv"] = [x0, y1, x1, y0]
            elif mode == "plaque":
                faces[key]["uv"] = [(rx + 1) * k, ry * k, (rx + 14) * k, (ry + rh) * k]
            faces[key]["uv"] = [round(n, 4) for n in faces[key]["uv"]]
    Model.box = box


def game_model(m):
    return {"credit": "Four Winds Roadworks", "textures": {"particle": "minecraft:block/oak_planks", "waypost": TEXTURE},
            "elements": m.elements, "groups": m.groups}


def blockbench(m, title, png):
    ids = random.Random(title)

    def new_id():
        return str(uuid.UUID(int=ids.getrandbits(128), version=4))
    elements = []
    for e in m.elements:
        r = e.get("rotation")
        cube = {"uuid": new_id(), "name": e["name"], "color": 0, "type": "cube", "from": e["from"], "to": e["to"],
                "box_uv": False, "rescale": False, "locked": False, "origin": r["origin"] if r else [8, 0, 8]}
        if r:
            cube["rotation"] = [r["angle"] if r["axis"] == a else 0 for a in "xyz"]
        cube["faces"] = {f: {"uv": [n * SIZE / 16 for n in s["uv"]], "texture": 0,
                             **({"rotation": s["rotation"]} if "rotation" in s else {})} for f, s in e["faces"].items()}
        for f in FACES:
            cube["faces"].setdefault(f, {"uv": [0, 0, 0, 0], "texture": None})
        elements.append(cube)
    outliner = [{"uuid": new_id(), "name": g["name"], "origin": g["origin"], "isOpen": False,
                 "children": [elements[i]["uuid"] for i in g["children"]]} for g in m.groups]
    texture = {"uuid": new_id(), "name": "waypost.png", "folder": "block", "namespace": "fourwindsroadworks", "id": "waypost",
               "width": SIZE, "height": SIZE, "uv_width": SIZE, "uv_height": SIZE, "particle": False, "visible": True,
               "internal": True, "saved": True,
               "source": "data:image/png;base64," + base64.b64encode(png).decode()}
    return {"meta": {"format_version": "4.10", "model_format": "java_block", "box_uv": False}, "name": title,
            "resolution": {"width": SIZE, "height": SIZE}, "elements": elements, "outliner": outliner,
            "textures": [texture], "credit": "Four Winds Roadworks"}


def compact(model):
    lines = ",\n".join("    " + json.dumps(e, separators=(",", ":")) for e in model["elements"])
    rest = {k: v for k, v in model.items() if k != "elements"}
    head = json.dumps(rest, indent=2)
    return head[:-2] + ",\n  \"elements\": [\n" + lines + "\n  ]\n}\n"


def main():
    draw_texture()
    fix_modes()
    buffer = io.BytesIO()
    image.save(buffer, "PNG", optimize=True)
    texture = ASSETS / "textures/block/waypost.png"
    texture.parent.mkdir(parents=True, exist_ok=True)
    texture.write_bytes(buffer.getvalue())
    arms = [crossroads_arm(y, q, n) for q, n, y in ((0, "East", 19.5), (2, "West", 19.5), (1, "South", 12.5), (3, "North", 12.5))]
    models = {"village_waypost_post": village_post(), "village_waypost_arm": village_arm(),
              "village_waypost_plaque": village_plaque(), "crossroads_waypost_post": crossroads_post(),
              "crossroads_waypost_arm": crossroads_arm(),
              "village_waypost": whole(village_post(), village_arm(), village_plaque()),
              "crossroads_waypost": whole(crossroads_post(), *arms)}
    for name, m in models.items():
        for e in m.elements:
            assert all(-16 <= n <= 32 for n in e["from"] + e["to"]), e["name"]
        (ASSETS / f"models/block/{name}.json").write_text(compact(game_model(m)), encoding="utf-8", newline="\n")
        print(name, len(m.elements), "boxes")
    for name, title in (("village_waypost", "Four Winds | Village fingerpost"),
                        ("crossroads_waypost", "Four Winds | Crossroads fingerpost")):
        (ROOT / f"models/{name}.bbmodel").write_text(json.dumps(blockbench(models[name], title, buffer.getvalue())) + "\n",
                                                     encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
