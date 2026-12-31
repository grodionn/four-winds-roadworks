"""Check roadside trees in two 1.21.1 saves with the default 0.8 road layout."""
import argparse
from collections import deque
from pathlib import Path

from check_road_changes import compare
from saved_world import World


def check_road(before, after, bounds):
    diff = compare(before, after, bounds)
    if diff['verdict'] != 'MATCH':
        raise ValueError(f'Road floors or signs changed in {bounds}: {diff}')
    print(bounds, 'matching road floors', diff['floors'][0])


def supported_pine(world, point):
    # The tallest pine at these sites has five layers of needles above its last log.
    queue = deque([(point, 0)])
    seen = {point}
    while queue:
        (x, y, z), distance = queue.popleft()
        block = world.block(x, y, z)[0]
        if block in ('tfc:wood/log/pine', 'tfc:wood/wood/pine'):
            return True
        if block != 'tfc:wood/leaves/pine' or distance == 5:
            continue
        for neighbour in (
            (x + 1, y, z), (x - 1, y, z), (x, y + 1, z), (x, y - 1, z), (x, y, z + 1), (x, y, z - 1),
        ):
            if neighbour not in seen:
                seen.add(neighbour)
                queue.append((neighbour, distance + 1))
    return False


def pine(before, after):
    check_road(before, after, (-120, 146, -113, 157))
    # The road used to cut through these trees. Their crowns now reach over the verge.
    for point in [(-1902, 83, 2521), (-1905, 81, 2517), (-1902, 81, 2521),
                  (-1864, 79, 2479), (-1902, 79, 2521)]:
        after.expect(*point, 'tfc:wood/leaves/pine')
        if not supported_pine(after, point):
            raise ValueError(f'Detached pine leaves at {point}')
    after.expect(-1822, 69, 2467, 'tfc:rock/gravel/dolomite')
    after.expect(-1822, 90, 2467, 'minecraft:air')
    print('Five pine leaves connected to wood, no treetop above the gravel')


def inspect(before, after):
    for x in (-31, -50):
        check_road(before, after, (x, -21, x + 7, -10))

    for cx, cz in [(-438, -241), (-441, -249)]:
        for x in range(cx - 2, cx + 3):
            for z in range(cz - 2, cz + 3):
                for y in range(66, 73):
                    if after.block(x, y, z)[0] in ('minecraft:red_mushroom_block', 'minecraft:mushroom_stem'):
                        raise ValueError(f'Mushroom remnant at {x}, {y}, {z}')
    # The trunk is on the first column of the chunk. Leave room to ride under its crown.
    for y in range(67, 73):
        after.expect(-720, y, -215, 'minecraft:birch_log')
    for y in range(66, 69):
        after.expect(-718, y, -215, 'minecraft:air')
    leaves = sum(after.block(x, y, z)[0] == 'minecraft:birch_leaves'
                 for x in (-719, -718) for y in (70, 71) for z in range(-217, -212))
    if leaves < 8:
        raise ValueError(f'Only {leaves} leaves remain on the road side of the birch')

    for z in (-281, -280):
        after.expect(-438, 69, z, 'minecraft:spruce_fence')
        for y in range(70, 74):
            if after.block(-438, y, z)[0].endswith('_leaves'):
                raise ValueError(f'Leaves above the fence at -438, {y}, {z}')
    print('Both caps gone, birch intact, road-facing leaves', leaves)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('before', type=Path)
    parser.add_argument('after', type=Path)
    parser.add_argument('--tfc', action='store_true', help='check the TFC 4.2.16 pine forest instead')
    args = parser.parse_args()
    seed = 38473917 if args.tfc else -2978297211422994489
    check = pine if args.tfc else inspect
    check(World(args.before, seed), World(args.after, seed))
