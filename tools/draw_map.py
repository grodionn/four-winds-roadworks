"""Draw a top-down map of a saved Minecraft 1.18.2+ world, the way a world map mod shows it.

Each column shows its top block in the average colour of the block's top texture, read through its block state and
model from the game's client jar and any mod jars given. Grass, leaves and water take the colour of their biome, water
darkens with depth and the slope is shaded as if lit from the north-west. Requires nbtlib, numpy and Pillow.

    python tools/draw_map.py WORLD OUT.png X1 Z1 X2 Z2 --jar client.jar [--jar mod.jar ...] [--scale 2 | --width 1600]
        [--network NETWORK.txt]

--network draws the planned roads from a network dump (-Dfourwinds.dumpNetwork, see CONTRIBUTING.md) over the map, with
a mark for each village, landmark and crossroads. It is easier to read on a map shrunk with --width.

The client jar of the matching version holds the vanilla textures and biomes, for example
~/.gradle/caches/neoformruntime/artifacts/minecraft_1.21.1_client.jar after a NeoForge build. Chunks that were never
generated stay transparent.
"""
import argparse
import io
import json
import struct
import zipfile
import zlib
from concurrent.futures import ProcessPoolExecutor
from pathlib import Path

import nbtlib
import numpy as np
from PIL import Image, ImageDraw, ImageFont

TEXTURE_KEYS = ('top', 'up', 'end', 'all', 'particle', 'texture', 'cross', 'plant', 'layer0', 'side')
# Blocks whose texture is grey and takes the biome colour in game.
GRASS = {'grass_block', 'short_grass', 'grass', 'tall_grass', 'fern', 'large_fern', 'sugar_cane', 'vine'}
FIXED = {'spruce_leaves': (0x61, 0x99, 0x61), 'birch_leaves': (0x80, 0xa7, 0x55), 'lily_pad': (0x20, 0x80, 0x30),
         'mangrove_leaves': (0x8d, 0xb1, 0x27)}
SEE_THROUGH = {'air', 'cave_air', 'void_air', 'light', 'barrier', 'structure_void'}
# Road classes from narrowest to widest, with the colour and width in pixels they are drawn in over a map.
ROADS = (('TRACK', (0xe8, 0x9a, 0x5c), 2, 'Track'), ('LANE', (0xf6, 0xec, 0xd2), 3, 'Lane'),
         ('TRUNK', (0xf2, 0xc8, 0x4b), 4, 'Trunk road'))
HUBS = {'VILLAGE': ((0xff, 0xff, 0xff), 5, 'Village'), 'LANDMARK': ((0xd9, 0x4f, 0x3a), 4, 'Landmark'),
        'WAYPOINT': ((0xf2, 0xc8, 0x4b), 3, 'Crossroads')}


class Assets:
    """Block colours and biome tints from the client jar and mod jars, the later jars overriding the earlier."""

    def __init__(self, jars):
        self.files = {}
        for jar in jars:
            z = zipfile.ZipFile(jar)
            for name in z.namelist():
                if name.startswith(('assets/', 'data/')) and name.endswith(('.json', '.png')):
                    self.files[name] = z
        self.colours, self.biomes = {}, {}
        self.grass_map = self.image('assets/minecraft/textures/colormap/grass.png')
        self.foliage_map = self.image('assets/minecraft/textures/colormap/foliage.png')

    def read(self, name):
        z = self.files.get(name)
        return z.read(name) if z else None

    def json(self, name):
        data = self.read(name)
        if not data: return None
        try: return json.loads(data)
        except ValueError: return None  # a mod's file the game reads leniently, with comments or a stray comma

    def image(self, name):
        data = self.read(name)
        return np.asarray(Image.open(io.BytesIO(data)).convert('RGBA')) if data else None

    def texture(self, block):
        namespace, path = block.split(':', 1)
        state = self.json(f'assets/{namespace}/blockstates/{path}.json')
        model = None
        if state and 'variants' in state:
            first = next(iter(state['variants'].values()), None)
            first = first[0] if isinstance(first, list) else first
            model = first and first.get('model')
        elif state and 'multipart' in state:
            apply = state['multipart'][0]['apply']
            model = (apply[0] if isinstance(apply, list) else apply).get('model')
        textures = {}
        for _ in range(8):
            if not model:
                break
            ns, name = model.split(':', 1) if ':' in model else ('minecraft', model)
            data = self.json(f'assets/{ns}/models/{name}.json')
            if not data:
                break
            for key, value in data.get('textures', {}).items():
                textures.setdefault(key, value)
            model = data.get('parent')
        for key in TEXTURE_KEYS:
            ref = textures.get(key)
            for _ in range(8):
                if ref and ref.startswith('#'):
                    ref = textures.get(ref[1:])
            if ref:
                ns, name = ref.split(':', 1) if ':' in ref else ('minecraft', ref)
                pixels = self.image(f'assets/{ns}/textures/{name}.png')
                if pixels is not None:
                    return pixels
        return self.image(f'assets/{namespace}/textures/block/{path}.png')

    def colour(self, block):
        """The average colour of a block's top, and whether it takes the grass, foliage or water colour."""
        if block not in self.colours:
            path = block.split(':', 1)[-1]
            pixels = self.texture(block)
            if pixels is None:
                rgb = np.array((128, 128, 128), float)
            else:
                pixels = pixels[:16].reshape(-1, 4).astype(float)
                alpha = pixels[:, 3:4] / 255
                rgb = (pixels[:, :3] * alpha).sum(0) / max(alpha.sum(), 1e-6)
            grey = rgb.max() - rgb.min() < 24
            tint = None
            if path in FIXED:
                rgb, tint = np.array(FIXED[path], float), None
            elif path == 'water' or path.endswith('water'):
                tint = 'water'
            elif grey and (path in GRASS or 'grass' in path):
                tint = 'grass'
            elif grey and ('leaves' in path or path == 'vine'):
                tint = 'foliage'
            self.colours[block] = (rgb, tint)
        return self.colours[block]

    def biome(self, biome):
        """Grass, foliage and water colours of a biome."""
        if biome not in self.biomes:
            namespace, path = biome.split(':', 1)
            data = self.json(f'data/{namespace}/worldgen/biome/{path}.json') or {}
            effects = data.get('effects', {})
            temperature = min(max(float(data.get('temperature', 0.8)), 0), 1)
            downfall = min(max(float(data.get('downfall', 0.4)), 0), 1) * temperature
            x, y = int((1 - temperature) * 255), int((1 - downfall) * 255)

            def pick(key, colormap, fallback):
                if key in effects:
                    value = int(effects[key])
                    return np.array(((value >> 16) & 255, (value >> 8) & 255, value & 255), float)
                return colormap[y, x, :3].astype(float) if colormap is not None else np.array(fallback, float)

            grass = pick('grass_color', self.grass_map, (0x91, 0xbd, 0x59))
            modifier = effects.get('grass_color_modifier')
            if modifier == 'swamp':
                grass = np.array((0x6a, 0x70, 0x39), float)
            elif modifier == 'dark_forest':
                grass = (grass + np.array((0x28, 0x34, 0x0a), float)) / 2
            foliage = pick('foliage_color', self.foliage_map, (0x77, 0xab, 0x2f))
            water = pick('water_color', None, (0x3f, 0x76, 0xe4))
            self.biomes[biome] = {'grass': grass, 'foliage': foliage, 'water': water}
        return self.biomes[biome]


def unpack(longs, bits, count):
    """Values packed into longs, as chunk sections and height maps store them since 1.16."""
    longs = np.asarray(longs, dtype=np.int64).view(np.uint64)
    per = 64 // bits
    shifts = (np.arange(per, dtype=np.uint64) * np.uint64(bits))
    values = (longs[:, None] >> shifts[None, :]) & np.uint64((1 << bits) - 1)
    return values.reshape(-1)[:count].astype(np.int64)


def palette_name(entry):
    return str(entry['Name']) if 'Name' in entry else str(entry)


def read_chunk(file, index):
    file.seek(4 * index)
    offset = int.from_bytes(file.read(4), 'big') >> 8
    if not offset:
        return None
    file.seek(4096 * offset)
    length, compression = struct.unpack('>IB', file.read(5))
    if compression != 2:
        return None
    return nbtlib.File.parse(io.BytesIO(zlib.decompress(file.read(length - 1))))


_ASSETS = {}


def draw_region(job):
    """The colour and height of every column of one region file that falls in the area."""
    region, rx, rz, area, jars = job
    if tuple(jars) not in _ASSETS:
        _ASSETS[tuple(jars)] = Assets(jars)
    assets = _ASSETS[tuple(jars)]
    x1, z1, x2, z2 = area
    rgb = np.zeros((512, 512, 3), float)
    height = np.full((512, 512), np.nan)
    with open(region, 'rb') as file:
        for index in range(1024):
            cx, cz = rx * 32 + index % 32, rz * 32 + index // 32
            if cx * 16 > x2 or cx * 16 + 15 < x1 or cz * 16 > z2 or cz * 16 + 15 < z1:
                continue
            chunk = read_chunk(file, index)
            if chunk is None or str(chunk.get('Status', '')) not in ('minecraft:full', 'full'):
                continue
            min_y = int(chunk.get('yPos', -4)) * 16
            maps = chunk.get('Heightmaps', {})
            if 'WORLD_SURFACE' not in maps:
                continue
            # 256 heights, as many to a long as fit: 9 bits each for a 384 block high world.
            bits = 64 // -(-256 // len(maps['WORLD_SURFACE']))
            surface = unpack(maps['WORLD_SURFACE'], bits, 256) + min_y - 1
            floor = unpack(maps['OCEAN_FLOOR'], bits, 256) + min_y - 1 if 'OCEAN_FLOOR' in maps else surface
            sections = {int(s['Y']): s for s in chunk['sections']}
            cache = {}
            for column in range(256):
                lx, lz = column % 16, column // 16
                y = int(surface[column])
                block, biome = 'minecraft:air', 'minecraft:plains'
                for _ in range(4):
                    section = sections.get(y >> 4)
                    if section is None or 'block_states' not in section:
                        break
                    if y >> 4 not in cache:
                        states = section['block_states']
                        names = [palette_name(p) for p in states['palette']]
                        blocks = (unpack(states['data'], max(4, (len(names) - 1).bit_length()), 4096)
                                  if len(names) > 1 else np.zeros(4096, np.int64))
                        biomes = section.get('biomes', {'palette': ['minecraft:plains']})
                        biome_names = [str(b) for b in biomes['palette']]
                        cells = (unpack(biomes['data'], max(1, (len(biome_names) - 1).bit_length()), 64)
                                 if len(biome_names) > 1 else np.zeros(64, np.int64))
                        cache[y >> 4] = (names, blocks, biome_names, cells)
                    names, blocks, biome_names, cells = cache[y >> 4]
                    block = names[blocks[((y & 15) * 16 + lz) * 16 + lx]]
                    biome = biome_names[cells[(((y & 15) >> 2) * 4 + (lz >> 2)) * 4 + (lx >> 2)]]
                    if block.split(':', 1)[-1] not in SEE_THROUGH:
                        break
                    y -= 1
                colour, tint = assets.colour(block)
                if tint:
                    colour = colour / 255 * assets.biome(biome)[tint]
                if tint == 'water':
                    depth = max(0, y - int(floor[column]))
                    colour = colour * (1 - min(depth, 20) / 40)
                px, pz = (cx & 31) * 16 + lx, (cz & 31) * 16 + lz
                rgb[pz, px] = colour
                height[pz, px] = y if tint != 'water' else y - 0.5
    return rx, rz, rgb, height


def overlay(picture, dump, x1, z1, factor):
    """Draws the roads and places of a network dump over the map, leaving out what lies over chunks never generated."""
    at = lambda x, z: ((x - x1 + 0.5) * factor, (z - z1 + 0.5) * factor)
    routes, hubs = [], []
    for line in Path(dump).read_text(encoding='utf-8', errors='replace').splitlines():
        part = line.split()
        if part[:1] == ['r']:
            routes.append((part[2], [at(*map(int, point.split(',')[:2])) for point in part[5:]]))
        elif part[:1] == ['h'] and part[1] in HUBS:
            hubs.append((part[1], at(int(part[2]), int(part[3]))))
    alpha = picture.getchannel('A')
    base = Image.blend(picture.convert('RGB'), Image.new('RGB', picture.size, (16, 20, 24)), 0.25)
    layer = Image.new('RGBA', picture.size)
    draw = ImageDraw.Draw(layer)
    for kind, colour, width, _ in ROADS:
        for k, points in routes:
            if k == kind and len(points) > 1:
                draw.line(points, fill=(24, 20, 16, 220), width=width + 2, joint='curve')
    for kind, colour, width, _ in ROADS:
        for k, points in routes:
            if k == kind and len(points) > 1:
                draw.line(points, fill=colour, width=width, joint='curve')
    for kind, (x, z) in hubs:
        colour, r, _ = HUBS[kind]
        shape = [(x, z - r - 1), (x + r + 1, z), (x, z + r + 1), (x - r - 1, z)] if kind == 'LANDMARK' else None
        if shape:
            draw.polygon(shape, fill=colour, outline=(24, 20, 16), width=2)
        else:
            draw.ellipse((x - r, z - r, x + r, z + r), fill=colour, outline=(24, 20, 16), width=2)
    base.paste(layer, (0, 0), Image.composite(layer, Image.new('RGBA', picture.size), alpha).getchannel('A'))
    legend(ImageDraw.Draw(base))
    base.putalpha(alpha)
    return base


def legend(draw):
    font = ImageFont.load_default(size=16)
    items = [(name, colour, width, None) for _, colour, width, name in reversed(ROADS)]
    items += [(name, colour, r, kind) for kind, (colour, r, name) in HUBS.items()]
    draw.rounded_rectangle((12, 12, 168, 24 + 22 * len(items)), 6, fill=(16, 20, 24))
    for i, (name, colour, size, kind) in enumerate(items):
        y = 30 + 22 * i
        if kind is None:
            draw.line((24, y, 52, y), fill=colour, width=size)
        elif kind == 'LANDMARK':
            draw.polygon([(38, y - size - 1), (39 + size, y), (38, y + size + 1), (37 - size, y)], fill=colour)
        else:
            draw.ellipse((38 - size, y - size, 38 + size, y + size), fill=colour)
        draw.text((62, y), name, fill=(236, 232, 220), font=font, anchor='lm')


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('world', type=Path)
    parser.add_argument('out', type=Path)
    parser.add_argument('area', type=int, nargs=4, metavar=('X1', 'Z1', 'X2', 'Z2'))
    parser.add_argument('--jar', action='append', required=True, help='client jar first, then mod jars')
    parser.add_argument('--scale', type=int, default=1, help='pixels per block')
    parser.add_argument('--width', type=int, help='width of the picture in pixels, instead of --scale')
    parser.add_argument('--network', type=Path, help='road network dump to draw over the map')
    args = parser.parse_args()
    x1, z1, x2, z2 = args.area
    regions = args.world / 'region'
    if (args.world / 'dimensions/minecraft/overworld/region').is_dir():
        regions = args.world / 'dimensions/minecraft/overworld/region'
    jobs = []
    for rx in range(x1 >> 9, (x2 >> 9) + 1):
        for rz in range(z1 >> 9, (z2 >> 9) + 1):
            region = regions / f'r.{rx}.{rz}.mca'
            if region.exists():
                jobs.append((region, rx, rz, (x1, z1, x2, z2), args.jar))
    width, depth = x2 - x1 + 1, z2 - z1 + 1
    rgb = np.zeros((depth, width, 3), float)
    height = np.full((depth, width), np.nan)
    with ProcessPoolExecutor() as pool:
        for rx, rz, part, heights in pool.map(draw_region, jobs):
            bx, bz = rx * 512, rz * 512
            sx1, sz1 = max(x1, bx), max(z1, bz)
            sx2, sz2 = min(x2, bx + 511), min(z2, bz + 511)
            rgb[sz1 - z1:sz2 - z1 + 1, sx1 - x1:sx2 - x1 + 1] = part[sz1 - bz:sz2 - bz + 1, sx1 - bx:sx2 - bx + 1]
            height[sz1 - z1:sz2 - z1 + 1, sx1 - x1:sx2 - x1 + 1] = heights[sz1 - bz:sz2 - bz + 1, sx1 - bx:sx2 - bx + 1]
    # Light from the north-west: a column higher than its north and west neighbours is lit, a lower one shaded.
    filled = np.where(np.isnan(height), np.nanmedian(height) if np.isfinite(height).any() else 0, height)
    north = np.vstack([filled[:1], filled[:-1]])
    west = np.hstack([filled[:, :1], filled[:, :-1]])
    slope = np.clip((filled - north) + (filled - west), -4, 4)
    shade = 1 + slope * 0.045
    image = np.clip(rgb * shade[:, :, None], 0, 255).astype(np.uint8)
    alpha = np.where(np.isnan(height), 0, 255).astype(np.uint8)
    picture = Image.fromarray(np.dstack([image, alpha]), 'RGBA')
    factor = args.width / width if args.width else args.scale
    if factor != 1:
        size = (round(width * factor), round(depth * factor))
        picture = picture.resize(size, Image.LANCZOS if factor < 1 else Image.NEAREST)
    if args.network:
        picture = overlay(picture, args.network, x1, z1, factor)
    args.out.parent.mkdir(parents=True, exist_ok=True)
    picture.save(args.out)
    print(f'{args.out}: {width} x {depth} blocks, {len(jobs)} region files')


if __name__ == '__main__':
    main()
