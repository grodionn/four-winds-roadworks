"""Check a stretch of road in a saved Minecraft 1.18.2+ world.

Give --area in block coordinates, including both endpoints. Save and close all worlds first.
Use --control for the same area without Roadworks and --other for a different chunk order.
Both comparisons need the same seed, game version and Overworld generator.
The test area must include at least 20 columns marked as road in the save.
"""

import argparse
from pathlib import Path

from check_road_changes import snapshot
from check_track_support import check as check_treads
from saved_world import World, require_same_worldgen

EARTH = {'minecraft:' + b for b in ('dirt_path', 'coarse_dirt', 'mud_brick_slab', 'mud_brick_stairs')}
DRESSED = {
    'minecraft:' + b
    for b in (
        'stone_bricks',
        'stone_brick_slab',
        'stone_brick_stairs',
        'polished_andesite',
        'chiseled_stone_bricks',
    )
}
ROAD = (
    EARTH
    | DRESSED
    | {
        'minecraft:' + b
        for b in (
            'gravel',
            'cobblestone',
            'mossy_cobblestone',
            'andesite',
            'tuff',
            'cobblestone_slab',
            'cobblestone_stairs',
            'mossy_cobblestone_slab',
            'mossy_cobblestone_stairs',
            'mossy_stone_bricks',
            'cracked_stone_bricks',
            'sandstone',
            'cut_sandstone',
            'red_sandstone',
            'cut_red_sandstone',
            'sandstone_slab',
            'sandstone_stairs',
            'spruce_planks',
            'spruce_slab',
            'spruce_stairs',
        )
    }
)
SKIP = {
    'minecraft:' + b
    for b in (
        'air',
        'cave_air',
        'short_grass',
        'tall_grass',
        'fern',
        'large_fern',
        'dandelion',
        'poppy',
        'snow',
        'sugar_cane',
        'azure_bluet',
        'oxeye_daisy',
        'cornflower',
        'allium',
        'lily_of_the_valley',
        'sweet_berry_bush',
        'dead_bush',
        'bush',
        'firefly_bush',
        'leaf_litter',
        'wildflowers',
        'pink_petals',
        'short_dry_grass',
        'tall_dry_grass',
    )
}
JOINED = {
    'minecraft:oak_fence',
    'minecraft:spruce_fence',
    'minecraft:cobblestone_wall',
    'minecraft:mossy_cobblestone_wall',
}
# Outside villages we use these blocks to identify road furniture and bridge decks.
PLACED = (
    DRESSED
    | JOINED
    | {
        'minecraft:' + b
        for b in (
            'oak_sign',
            'stripped_spruce_log',
            'spruce_slab',
            'spruce_stairs',
            'spruce_planks',
            'stone_brick_wall',
            'mossy_stone_bricks',
            'cracked_stone_bricks',
            'cobblestone_slab',
            'cobblestone_stairs',
            'mossy_cobblestone_slab',
            'mossy_cobblestone_stairs',
            'mud_brick_slab',
            'mud_brick_stairs',
        )
    }
)
# A verge can be grass in a meadow or exposed rock in a cutting.
TURF = {
    'minecraft:' + b
    for b in (
        'grass_block',
        'podzol',
        'mycelium',
        'stone',
        'andesite',
        'diorite',
        'granite',
        'tuff',
        'deepslate',
        'calcite',
    )
}
LOOSE = {'minecraft:' + b for b in ('sand', 'red_sand', 'water', 'ice', 'snow_block')}
# Leaves, logs and plants can overhang a road. Turf, earth and rock should not.
OPEN = SKIP | {'minecraft:vine'}


# Match modded plants by path. Different mods use the same names.
PLANT_WORDS = (
    'clover',
    'lupin',
    'sage',
    'barley',
    'cattail',
    'litter',
    'petals',
    'sprout',
    'bush',
    'fern',
    'flower',
    'grass',
    'reed',
    'moss_carpet',
    'mushroom',
    'shrub',
    'weed',
    'daisy',
    'lily',
    'ivy',
    'vine',
)


GROUND_WORDS = (
    'dirt',
    'mud',
    'stone',
    'sand',
    'gravel',
    'grass_block',
    'podzol',
    'mycelium',
    'clay',
    'terracotta',
    'basalt',
    'deepslate',
    'tuff',
    'calcite',
    'granite',
    'diorite',
    'andesite',
    'snow',
    'ice',
    'moss_block',
    'magma',
    'soil',
    'peat',
    'silt',
    'ash',
    'chalk',
    'slate',
    'marble',
    'limestone',
)


def ground_like(block):
    name = block.split(':')[-1]
    return not name.endswith(('_slab', '_stairs', '_wall', '_bricks')) and any(
        word in name for word in GROUND_WORDS
    )


def growing(block):
    name = block.split(':')[-1]
    if (
        not block.startswith(('minecraft:', 'tfc:'))
        and not name.endswith(('_block', '_path', '_dirt'))
        and any(word in name for word in PLANT_WORDS)
    ):
        return True
    return (
        block in OPEN
        or block.endswith(('_flower', '_tulip', '_leaves', '_log', '_sapling'))
        or block.startswith(
            (
                'tfc:plant/',
                'tfc:groundcover/',
                'tfc:rock/loose/',
                'tfc:rock/mossy_loose/',
                'tfc:wood/leaves/',
                'tfc:wood/log/',
                'tfc:wood/branch/',
                'tfc:wood/twig/',
                'tfc:wood/fallen_leaves/',
            )
        )
    )


def road_surface(world, x, z, top=150):
    for y in range(top, 40, -1):
        block = world.block(x, y, z)[0]
        if not growing(block):
            return y, block
    return None, None


def is_road(block):
    return block in ROAD or block.startswith(
        (
            'tfc:grass_path/',
            'tfc:coarse_dirt/',
            'tfc:rock/cobble/',
            'tfc:rock/mossy_cobble/',
            'tfc:rock/bricks/',
            'tfc:rock/mossy_bricks/',
            'tfc:rock/cracked_bricks/',
            'tfc:rock/smooth/',
            'tfc:rock/gravel/',
            'tfc:mud_bricks/',
            'tfc:wood/planks/',
            'tfc:raw_sandstone/',
            'tfc:cut_sandstone/',
        )
    )


def road_floors(world, area):
    x1, z1, x2, z2 = area
    roads = snapshot(world, (x1 >> 4, z1 >> 4, x2 >> 4, z2 >> 4))
    return {(x, y, z): block for (x, y, z), block in roads.floors.items() if x1 <= x <= x2 and z1 <= z <= z2}


def check_road_present(floors, area):
    # A gravel beach can fill the whole sample without a single road.
    count = len({(x, z) for x, _, z in floors})
    if count < 20:
        raise ValueError(f'No road in {area}: {count} recorded road columns')
    for pos, block in floors.items():
        if block in ('minecraft:air', 'minecraft:cave_air', 'minecraft:void_air', 'minecraft:water'):
            raise ValueError(f'Missing road surface at {pos}: {block}')
    return count


def check_finish_fade(world, area, control=None):
    # Natural coarse dirt on a bank can touch paving. Only flag a jump between two road finishes.
    x1, z1, x2, z2 = area
    tops = {(x, z): road_surface(world, x, z) for x in range(x1, x2 + 2) for z in range(z1, z2 + 2)}
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            y, block = tops[x, z]
            if block not in DRESSED:
                continue
            for nx, nz in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)):
                ny, other = tops.get((nx, nz), (None, None))
                if other in EARTH and abs(ny - y) <= 1:
                    if control and road_surface(control, nx, nz)[1] == other:
                        continue
                    raise ValueError(f'Dressed stone at {x}, {y}, {z} meets bare earth at {nx}, {ny}, {nz}')


def check_roadside_boundaries(world, area):
    sides = {'north': (0, -1), 'south': (0, 1), 'east': (1, 0), 'west': (-1, 0)}
    x1, z1, x2, z2 = area
    found = 0
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            for y in range(50, 150):
                block, state = world.block(x, y, z)
                if block not in JOINED:
                    continue
                found += 1
                for side, (dx, dz) in sides.items():
                    if str(state.get(side, 'false')) in ('false', 'none'):
                        continue
                    other = world.block(x + dx, y, z + dz)[0]
                    if other in SKIP or other.endswith(('_flower', '_tulip')):
                        raise ValueError(f'{block} at {x}, {y}, {z} reaches {side} into {other}')
    return found


def check_no_overhangs(world, area, control=None):
    # A cut through a bank should leave no floating soil over the verge.
    x1, z1, x2, z2 = area
    tops = {(x, z): road_surface(world, x, z) for x in range(x1 - 2, x2 + 3) for z in range(z1 - 2, z2 + 3)}
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            near = [
                tops[x + dx, z + dz][0]
                for dx in range(-2, 3)
                for dz in range(-2, 3)
                if is_road(tops[x + dx, z + dz][1] or '')
            ]
            if not near:
                continue
            y, block = tops[x, z]
            if y is None or is_road(block) or growing(block) or block.endswith(('_fence', '_wall', '_sign')):
                continue
            below = world.block(x, y - 1, z)[0]
            if growing(below) and y - 1 > min(near) + 1:
                if control and growing(control.block(x, y - 1, z)[0]):
                    continue
                raise ValueError(f'{block} at {x}, {y}, {z} hangs over a hollow beside the road')


def check_no_holes(world, area, control, floors):
    heights = {}
    for x, y, z in floors:
        heights.setdefault((x, z), set()).add(y)

    x1, z1, x2, z2 = area
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            # A gravel bank can look just like paving. Count the neighbours marked by RoadPace.
            around = (heights.get(key, ()) for key in ((x + 1, z), (x - 1, z), (x, z + 1), (x, z - 1)))
            nearby = [column for column in around if column]
            if len(nearby) < 3:
                continue
            y, block = road_surface(world, x, z)
            if y is None or (x, y, z) in floors:
                continue
            if sum(any(abs(h - y) <= 1 for h in column) for column in nearby) < 3:
                continue
            # Some pebbles are stone buttons sitting on top of a tread.
            if block.endswith('_button') and (x, y - 1, z) in floors:
                continue
            if (
                is_road(block)
                or block in TURF
                or block in LOOSE
                or block.startswith(('tfc:grass/', 'tfc:clay_grass/', 'tfc:sand/'))
            ):
                continue
            height, natural = road_surface(control, x, z)
            if height != y or (natural == block and ground_like(block)):
                continue
            raise ValueError(f'{block} at {x}, {y}, {z} leaves a hole in the road')


def check_same_roads(world, other, area):
    # Overlapping ore veins can change with chunk order. Compare only the road surface and furniture.
    x1, z1, x2, z2 = area
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            a, b = road_surface(world, x, z), road_surface(other, x, z)
            if a != b and (is_road(a[1] or '') or is_road(b[1] or '')):
                raise ValueError(f'{x}, {z}: road surface {a} in one chunk order, {b} in the other')
            for y in range(50, 150):
                a, b = world.block(x, y, z)[0], other.block(x, y, z)[0]
                if a != b and (a in PLACED or b in PLACED):
                    raise ValueError(f'{x}, {y}, {z}: {a} in one chunk order, {b} in the other')


def main(argv=None):
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('world', type=Path)
    cli.add_argument(
        '--area', nargs=4, type=int, action='append', required=True, metavar=('X', 'Z', 'END_X', 'END_Z')
    )
    cli.add_argument('--control', type=Path, help='The same area generated without Roadworks')
    cli.add_argument('--other', type=Path, help='The same area generated in another chunk order')
    args = cli.parse_args(argv)
    world = World(args.world)
    control = World(args.control) if args.control else None
    other = World(args.other) if args.other else None
    for reference in (control, other):
        if reference:
            try:
                require_same_worldgen(world, reference)
            except ValueError as error:
                cli.error(str(error))
    areas = [tuple(a) for a in args.area]
    for area in areas:
        floors = road_floors(world, area)
        roads = check_road_present(floors, area)
        check_finish_fade(world, area, control)
        posts = check_roadside_boundaries(world, area)
        check_no_overhangs(world, area, control)
        if control:
            check_no_holes(world, area, control, floors)
        if other:
            alternate = road_floors(other, area)
            if alternate != floors:
                positions = sorted(floors.keys() | alternate.keys())
                pos = next(p for p in positions if floors.get(p) != alternate.get(p))
                raise ValueError(f'Different saved roads at {pos}: {floors.get(pos)} and {alternate.get(pos)}')
            check_same_roads(world, other, area)
        print(f'{area}: {roads} recorded road columns, {posts} rails and walls, paving and banks checked')
    chunks, exposed, existing, findings = check_treads(world, areas, control)
    if findings:
        raise SystemExit(f'{len(findings)} unsupported treads, first at {findings[0][:3]}')
    print(f'{chunks} chunks, {exposed} exposed treads, {existing} unsupported in the control, no new unsupported treads')
    if other:
        print('Same road blocks in both chunk orders')


if __name__ == '__main__':
    main()
