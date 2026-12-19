"""Read raw chunks from 1.16.5+ and blocks from 1.18.2+ saves. Requires nbtlib."""
import io
import struct
import zlib
from functools import lru_cache

import nbtlib


def road_attachments(tag):
    """Loaders store road data in different wrappers, including outside Level on 1.16.5."""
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
        # Minecraft 26.x keeps each dimension under dimensions/ and the generator settings in their own file.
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

    @lru_cache(maxsize=32)
    def chunk(self, cx, cz):
        data = self.raw_chunk(cx, cz)
        if str(data.get('Status')) not in ('minecraft:full', 'full'):
            raise ValueError(f'Generate and save chunk {cx}, {cz} first')
        return data

    @lru_cache(maxsize=128)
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


def palette_entry(entry):
    """A block-state palette entry as (name, properties). Minecraft 26.x writes a bare id for a block with no
    properties, which nbtlib reads as a compound with an empty key, and spells the keys id and properties."""
    if isinstance(entry, str):
        return str(entry), {}
    if '' in entry:
        return str(entry['']), {}
    if 'id' in entry:
        return str(entry['id']), entry.get('properties', {})
    return str(entry['Name']), entry.get('Properties', {})
