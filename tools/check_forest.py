"""Real-world regression for a dark forest road and a birch at a chunk edge."""
import argparse
from pathlib import Path

from check_road_changes import compare
from saved_world import World


def check_road(before, after, bounds):
    diff = compare(before, after, bounds)
    if diff['verdict'] != 'MATCH':
        raise ValueError(f'Road floors or signs changed in {bounds}: {diff}')
    print(bounds, 'matching road floors', diff['floors'][0])


def pine(before, after):
    check_road(before, after, (-120, 146, -113, 157))
    # The final tip of the tall pine sits five blocks above its top wood block.
    for point in [(-1902, 83, 2521), (-1905, 81, 2517), (-1902, 81, 2521),
                  (-1864, 79, 2479), (-1902, 79, 2521), (-1822, 90, 2467)]:
        after.expect(*point, 'minecraft:air')
    print('No detached pine leaves at the recorded positions')


def inspect(before, after):
    for x in (-31, -50):
        check_road(before, after, (x, -21, x + 7, -10))

    for cx, cz in [(-438, -241), (-441, -249)]:
        for x in range(cx - 2, cx + 3):
            for z in range(cz - 2, cz + 3):
                for y in range(66, 73):
                    if after.block(x, y, z)[0] in ('minecraft:red_mushroom_block', 'minecraft:mushroom_stem'):
                        raise ValueError(f'Mushroom remnant at {x}, {y}, {z}')
    for y in range(64, 69):
        after.expect(-742, y, -224, 'minecraft:birch_log')
    # Facing the road, above the three clear blocks. Corner leaf placement may vary.
    leaves = sum(after.block(x, y, z)[0] == 'minecraft:birch_leaves'
                 for x in (-744, -743) for y in range(67, 70) for z in range(-226, -221))
    if leaves < 8:
        raise ValueError(f'Only {leaves} leaves remain on the road side of the birch')
    after.expect(-743, 65, -218, 'minecraft:oak_fence')
    for z in range(-219, -216):
        for y in (66, 67):
            if after.block(-743, y, z)[0] == 'minecraft:birch_leaves':
                raise ValueError(f'Detached leaves resting on a fence at -743, {y}, {z}')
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
