"""Read raw chunks from 1.16.5+ and blocks from 1.18.2+ saves. Requires nbtlib."""
import io
import struct
import zlib
from functools import lru_cache

import nbtlib


def chunk_status(chunk):
    # 26.4 changed the spelling on disk. Upgraded worlds can contain both formats.
    return chunk.get('status', chunk.get('Status'))


def is_road_sign(entity):
    # Barrels also mention the mod in their loot table. Only Forge 1.12.2 uses a custom tile.
    kind = str(entity.get('id', ''))
    if kind in ('fourwindsroadworks:waypost', 'fourwindsroadworks:tfc_waypost'):
        return True
    return kind == 'minecraft:sign' and 'sign.fourwindsroadworks.' in str(entity)


def road_attachments(tag):
    """On 1.16.5 the loader can store attachments outside the Level tag."""
    for key, value in tag.items():
        if key in ('road_tread', 'fourwindsroadworks:road_tread'):
            yield 'floor', value
        elif key in ('surveyed_surface', 'fourwindsroadworks:surveyed_surface'):
            yield 'surface', value
        elif isinstance(value, dict):
            yield from road_attachments(value)


class World:
    def __init__(self, path, seed=None):
        self.path = path
        level = nbtlib.load(path / 'level.dat')['Data']
        self.version = str(level['Version']['Name'])
        # In 26.x the Overworld has its own region folder and world generation settings moved out of level.dat.
        self.regions = path / 'region'
        if (path / 'dimensions/minecraft/overworld/region').is_dir():
            self.regions = path / 'dimensions/minecraft/overworld/region'
        if 'WorldGenSettings' in level:
            generation = level['WorldGenSettings']
        else:
            generation = nbtlib.load(path / 'data/minecraft/world_gen_settings.dat')['data']
        self.seed = int(generation['seed'])
        self.generator = generation['dimensions']['minecraft:overworld']['generator'].unpack(json=True)
        if seed is not None and self.seed != seed:
            raise ValueError(f'{path}: expected seed {seed}, found {self.seed}')

        # Keep each save's decoded chunks local to that World, even when comparing two saves.
        self.chunk = lru_cache(maxsize=32)(self.chunk)
        self.section = lru_cache(maxsize=128)(self.section)

    def raw_chunk(self, cx, cz):
        region = self.regions / f'r.{cx // 32}.{cz // 32}.mca'
        with region.open('rb') as file:
            file.seek(4 * (cx % 32 + 32 * (cz % 32)))
            offset = int.from_bytes(file.read(4), 'big') >> 8
            if not offset:
                raise ValueError(f'Missing chunk {cx}, {cz} in {region}')
            file.seek(4096 * offset)
            length, compression = struct.unpack('>IB', file.read(5))
            if compression != 2:
                raise ValueError(f'Unsupported region compression {compression} in {region}')
            return nbtlib.File.parse(io.BytesIO(zlib.decompress(file.read(length - 1))))

    def chunk(self, cx, cz):
        data = self.raw_chunk(cx, cz)
        if str(chunk_status(data)) not in ('minecraft:full', 'full'):
            raise ValueError(f'Generate and save chunk {cx}, {cz} first')
        return data

    def section(self, cx, sy, cz):
        return next((s['block_states'] for s in self.chunk(cx, cz)['sections']
                     if int(s['Y']) == sy and 'block_states' in s), None)

    def block(self, x, y, z):
        section = self.section(x // 16, y // 16, z // 16)
        if section is None:
            return 'minecraft:air', {}
        palette = section['palette']
        index = 0
        if len(palette) > 1:
            bits = max(4, (len(palette) - 1).bit_length())
            packed, slot = divmod((y % 16) * 256 + (z % 16) * 16 + x % 16, 64 // bits)
            index = (int(section['data'][packed]) >> (slot * bits)) & ((1 << bits) - 1)
        return palette_entry(palette[index])

    def expect(self, x, y, z, name, **properties):
        block, state = self.block(x, y, z)
        if block != name or any(str(state.get(k)) != v for k, v in properties.items()):
            raise ValueError(f'{x}, {y}, {z}: expected {name} {properties}, found {block} {state}')


def require_same_worldgen(a, b):
    if (a.seed, a.version, a.generator) != (b.seed, b.version, b.generator):
        raise ValueError('Compare worlds with the same seed, game version and generator')


def palette_entry(entry):
    # Since 26.x a state without properties may be a bare id. Some nbtlib versions wrap it under an empty key.
    if isinstance(entry, str):
        return str(entry), {}
    if '' in entry:
        return str(entry['']), {}
    if 'id' in entry:
        return str(entry['id']), entry.get('properties', {})
    return str(entry['Name']), entry.get('Properties', {})
