"""Check the roads in saved Minecraft 1.18.2+ worlds.

Generate an area along a road on the seeds in CONTRIBUTING.md, save and close the world, then pass the
world directory (the one containing level.dat) and the area. The script checks that the area holds a
road, that dressed stone never meets bare earth on the road surface, that every rail or wall beside the
road meets another post, that no lip of turf or rock is left hanging over the road or its verge, that nothing
left standing makes a hole in the carriageway, and that no trodden tread hangs over air or water. With --control, a world on
the same seed generated without Roadworks separates village streets from road treads. With --other, a
second world generated over the same area in another chunk order must hold the same road blocks.
Requires nbtlib.
"""
import argparse
from pathlib import Path

from check_track_support import check as check_treads
from saved_world import World

EARTH = {'minecraft:' + b for b in ('dirt_path', 'coarse_dirt', 'mud_brick_slab', 'mud_brick_stairs')}
DRESSED = {'minecraft:' + b for b in ('stone_bricks', 'stone_brick_slab', 'stone_brick_stairs', 'polished_andesite',
                                      'chiseled_stone_bricks')}
ROAD = EARTH | DRESSED | {'minecraft:' + b for b in ('gravel', 'cobblestone', 'mossy_cobblestone', 'andesite', 'tuff',
                                                      'cobblestone_slab', 'cobblestone_stairs', 'mossy_cobblestone_slab',
                                                      'mossy_cobblestone_stairs', 'mossy_stone_bricks', 'cracked_stone_bricks',
                                                      'sandstone', 'cut_sandstone', 'red_sandstone', 'cut_red_sandstone',
                                                      'sandstone_slab', 'sandstone_stairs', 'spruce_planks', 'spruce_slab',
                                                      'spruce_stairs')}
SKIP = {'minecraft:' + b for b in ('air', 'cave_air', 'short_grass', 'tall_grass', 'fern', 'large_fern', 'dandelion',
                                   'poppy', 'snow', 'sugar_cane', 'azure_bluet', 'oxeye_daisy', 'cornflower', 'allium',
                                   'lily_of_the_valley', 'sweet_berry_bush', 'dead_bush', 'bush', 'firefly_bush',
                                   'leaf_litter', 'wildflowers', 'pink_petals', 'short_dry_grass', 'tall_dry_grass')}
JOINED = {'minecraft:oak_fence', 'minecraft:spruce_fence', 'minecraft:cobblestone_wall', 'minecraft:mossy_cobblestone_wall'}
# Blocks that only Roadworks puts outside a village: decks, parapets, posts, rails and walls.
PLACED = DRESSED | JOINED | {'minecraft:' + b for b in ('oak_sign', 'stripped_spruce_log', 'spruce_slab', 'spruce_stairs',
                                                        'spruce_planks', 'stone_brick_wall', 'mossy_stone_bricks',
                                                        'cracked_stone_bricks', 'cobblestone_slab', 'cobblestone_stairs',
                                                        'mossy_cobblestone_slab', 'mossy_cobblestone_stairs',
                                                        'mud_brick_slab', 'mud_brick_stairs')}
# Natural ground a lane leaves at its ragged verge: turf on a meadow, bare rock in a cutting.
TURF = {'minecraft:' + b for b in ('grass_block', 'podzol', 'mycelium', 'stone', 'andesite', 'diorite', 'granite',
                                   'tuff', 'deepslate', 'calcite')}
LOOSE = {'minecraft:' + b for b in ('sand', 'red_sand', 'water', 'ice', 'snow_block')}
# Leaves, logs and plants can overhang a road. Turf, earth and rock should not.
OPEN = SKIP | {'minecraft:vine'}


# Words that name small plants in the generator mods, whatever their namespace.
PLANT_WORDS = ('clover', 'lupin', 'sage', 'barley', 'cattail', 'litter', 'petals', 'sprout', 'bush', 'fern', 'flower',
               'grass', 'reed', 'moss_carpet', 'mushroom', 'shrub', 'weed', 'daisy', 'lily', 'ivy', 'vine')


GROUND_WORDS = ('dirt', 'mud', 'stone', 'sand', 'gravel', 'grass_block', 'podzol', 'mycelium', 'clay', 'terracotta',
                'basalt', 'deepslate', 'tuff', 'calcite', 'granite', 'diorite', 'andesite', 'snow', 'ice', 'moss_block',
                'magma', 'soil', 'peat', 'silt', 'ash', 'chalk', 'slate', 'marble', 'limestone')


def ground_like(block):
    name = block.split(':')[-1]
    return not name.endswith(('_slab', '_stairs', '_wall', '_bricks')) and any(word in name for word in GROUND_WORDS)


def growing(block):
    name = block.split(':')[-1]
    if not block.startswith(('minecraft:', 'tfc:')) and not name.endswith(('_block', '_path', '_dirt'))             and any(word in name for word in PLANT_WORDS):
        return True
    return (block in OPEN or block.endswith(('_flower', '_tulip', '_leaves', '_log', '_sapling'))
            or block.startswith(('tfc:plant/', 'tfc:groundcover/', 'tfc:rock/loose/', 'tfc:rock/mossy_loose/',
                                 'tfc:wood/leaves/', 'tfc:wood/log/',
                                 'tfc:wood/branch/', 'tfc:wood/twig/', 'tfc:wood/fallen_leaves/')))


def road_surface(world, x, z, top=150):
    # The ground itself: plants, fallen cones and twigs, and the trees above are passed over.
    for y in range(top, 40, -1):
        block = world.block(x, y, z)[0]
        if not growing(block):
            return y, block
    return None, None


def is_road(block):
    return block in ROAD or block.startswith(('tfc:grass_path/', 'tfc:coarse_dirt/', 'tfc:rock/cobble/', 'tfc:rock/mossy_cobble/',
                                              'tfc:rock/bricks/', 'tfc:rock/mossy_bricks/', 'tfc:rock/cracked_bricks/',
                                              'tfc:rock/smooth/', 'tfc:rock/gravel/', 'tfc:mud_bricks/', 'tfc:wood/planks/',
                                              'tfc:raw_sandstone/', 'tfc:cut_sandstone/'))


def check_road_present(world, area):
    x1, z1, x2, z2 = area
    count = sum(1 for x in range(x1, x2 + 1) for z in range(z1, z2 + 1) if is_road(road_surface(world, x, z)[1] or ''))
    if count < 20:
        raise ValueError(f'No road in {area}: {count} road columns')
    return count


def check_finish_fade(world, area, control=None):
    # Paving fades one grade at a time. Dressed stone from a deck never meets bare earth on the road surface.
    # Coarse dirt that the terrain itself has on top at that spot is the verge, even where a bank has lowered it.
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
    # Every rail or wall section beside the road meets another post. None ends in mid-air.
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
    # A cutting is open to the sky. Beside the road no turf, earth or rock is left over a hollow cut beneath it.
    x1, z1, x2, z2 = area
    tops = {(x, z): road_surface(world, x, z) for x in range(x1 - 2, x2 + 3) for z in range(z1 - 2, z2 + 3)}
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            near = [tops[x + dx, z + dz][0] for dx in range(-2, 3) for dz in range(-2, 3)
                    if is_road(tops[x + dx, z + dz][1] or '')]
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


def check_no_holes(world, area, control):
    # A block that could not be cleared, such as a modded plant or boulder, would leave a hole in the road. Only
    # surface that Roadworks laid counts as road here, so a natural gravel shore beside it is not mistaken for one.
    # Turf between the ruts, the lane's own sand and standing water are part of the ground it crosses.
    x1, z1, x2, z2 = area
    keys = [(x, z) for x in range(x1 - 1, x2 + 2) for z in range(z1 - 1, z2 + 2)]
    tops = {k: road_surface(world, *k) for k in keys}
    natural = {k: road_surface(control, *k) for k in keys}
    laid = {k for k in keys if is_road(tops[k][1] or '') and tops[k] != natural[k]}
    for x in range(x1, x2 + 1):
        for z in range(z1, z2 + 1):
            y, block = tops[x, z]
            if y is None or (x, z) in laid or is_road(block) or block in TURF or block in LOOSE                     or block.startswith(('tfc:grass/', 'tfc:clay_grass/', 'tfc:sand/')):
                continue
            # Rock or earth cut down or built up to the grade is the road's own bed, not an obstacle left in it.
            if natural[x, z][0] != y:
                continue
            # The ground itself, left at its own height on the uphill verge of a cross-slope, is not a hole.
            if natural[x, z][1] == block and ground_like(block):
                continue
            around = [(x + dx, z + dz) for dx, dz in ((1, 0), (-1, 0), (0, 1), (0, -1))]
            if sum(1 for k in around if k in laid and abs(tops[k][0] - y) <= 1) >= 3:
                raise ValueError(f'{block} at {x}, {y}, {z} leaves a hole in the road')


def check_same_roads(world, other, area):
    # The same seed gives the same roads whichever chunk is generated first. Vanilla ore and stone blobs can
    # differ between chunk orders where they overlap a chunk edge, so only the road surface and the blocks
    # that only Roadworks places are compared.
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


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('world', type=Path)
    cli.add_argument('--area', nargs=4, type=int, action='append', required=True, metavar=('X', 'Z', 'END_X', 'END_Z'))
    cli.add_argument('--control', type=Path, help='The same area generated without Roadworks')
    cli.add_argument('--other', type=Path, help='The same area generated in another chunk order')
    args = cli.parse_args()
    world = World(args.world)
    areas = [tuple(a) for a in args.area]
    for area in areas:
        roads = check_road_present(world, area)
        check_finish_fade(world, area, World(args.control) if args.control else None)
        posts = check_roadside_boundaries(world, area)
        check_no_overhangs(world, area, World(args.control) if args.control else None)
        if args.control:
            check_no_holes(world, area, World(args.control))
        print(f'{area}: {roads} road columns, {posts} rails and walls, finish, boundaries, banks and treads OK')
    chunks, exposed, existing, findings = check_treads(world, areas, World(args.control) if args.control else None)
    if findings:
        raise SystemExit(f'{len(findings)} unsupported treads, first at {findings[0][:3]}')
    print(f'{chunks} chunks, {exposed} exposed treads, none over air or water')
    if args.other:
        other = World(args.other)
        for area in areas:
            check_same_roads(world, other, area)
        print('Same road blocks in both chunk orders')
