"""Compare generated road floors and sign positions in two saved worlds, Minecraft 1.16.5+."""
import argparse
import json
from dataclasses import dataclass, field
from pathlib import Path

from check_116_roads import block as legacy_block
from saved_world import World, road_attachments


@dataclass
class Roads:
    floors: dict = field(default_factory=dict)
    signs: set = field(default_factory=set)
    empty_tags: int = 0


def collect(roads, data, cx, cz, material):
    chunk = data.get('Level', data)
    if (int(chunk['xPos']), int(chunk['zPos'])) != (cx, cz):
        raise ValueError(f'Wrong chunk at {cx}, {cz}')
    if str(chunk.get('Status')) not in ('minecraft:full', 'full'):
        raise ValueError(f'Incomplete chunk at {cx}, {cz}')
    bottom = 0 if 'Level' in data else int(chunk['yPos']) * 16
    for kind, tag in road_attachments(data):
        if kind == 'surface':
            roads.empty_tags += int(not tag.get('roadsPlaced'))
            continue
        floors = [int(n) for n in tag['floors']]
        # RoadPace.tread does a binary search on the saved array.
        if floors != sorted(set(floors)) or (floors and floors[0] < 0):
            raise ValueError(f'Invalid floor array at {cx}, {cz}')
        for n in floors:
            point = (cx * 16 + (n & 15), bottom + (n >> 8), cz * 16 + ((n >> 4) & 15))
            if point in roads.floors:
                raise ValueError(f'Duplicate tread at {point}')
            roads.floors[point] = material(*point)
    for entity in chunk.get('block_entities', chunk.get('TileEntities', ())):
        if 'fourwindsroadworks' in str(entity).lower():
            roads.signs.add(tuple(int(entity[k]) for k in 'xyz'))


def snapshot(world, bounds):
    x1, z1, x2, z2 = bounds
    if x1 > x2 or z1 > z2:
        raise ValueError('Chunk bounds must be ordered')
    result = Roads()
    for cx in range(x1, x2 + 1):
        for cz in range(z1, z2 + 1):
            if world.version == '1.16.5':
                raw = world.raw_chunk(cx, cz)
                sections = {int(s['Y']): s for s in raw['Level']['Sections']}
                collect(result, raw, cx, cz, lambda x, y, z: legacy_block(sections, x, y, z))
            else:
                collect(result, world.chunk(cx, cz), cx, cz, lambda x, y, z: world.block(x, y, z)[0])
    return result


def differences(a, b):
    shared = a.floors.keys() & b.floors.keys()
    changed = [(pos, a.floors[pos], b.floors[pos]) for pos in sorted(shared)
               if a.floors[pos] != b.floors[pos]]
    return dict(floors=[len(a.floors), len(b.floors)],
                removed=sorted(a.floors.keys() - b.floors.keys()),
                added=sorted(b.floors.keys() - a.floors.keys()),
                materials=changed, signs=[len(a.signs), len(b.signs)],
                signs_removed=sorted(a.signs - b.signs), signs_added=sorted(b.signs - a.signs),
                empty_tags=[a.empty_tags, b.empty_tags])


def verdict(diff):
    if any(diff[k] for k in ('removed', 'added', 'materials', 'signs_removed', 'signs_added')):
        return 'DIFFERENT'
    if diff['empty_tags'][1] > diff['empty_tags'][0]:
        return 'MORE_EMPTY_TAGS'
    return 'MATCH' if all(diff['floors']) else 'NO_ROAD'


def compare(a, b, bounds):
    if (a.seed, a.version, a.generator) != (b.seed, b.version, b.generator):
        raise ValueError('Compare worlds with the same seed, game version and generator')
    diff = differences(snapshot(a, bounds), snapshot(b, bounds))
    return dict(version=a.version, seed=a.seed, chunks=bounds, verdict=verdict(diff), **diff)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('baseline', type=Path)
    parser.add_argument('candidate', type=Path)
    parser.add_argument('--chunks', nargs=4, required=True, type=int, metavar=('X1', 'Z1', 'X2', 'Z2'),
                        help='inclusive chunk coordinates, in the same region of each world')
    args = parser.parse_args()
    report = compare(World(args.baseline), World(args.candidate), args.chunks)
    print(json.dumps(report, indent=2))
    return 0 if report['verdict'] == 'MATCH' else 1


if __name__ == '__main__':
    raise SystemExit(main())
