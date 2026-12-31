"""Fast checks for the saved-world comparison, without Minecraft."""
from contextlib import redirect_stderr
from io import StringIO
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import check_network_roads
from check_116_roads import clear_patch, valid_lines
from check_forest import supported_pine
from check_road_changes import Roads, collect, compare, differences, verdict
from draw_map import biome_cells, route_points
from saved_world import palette_entry


class RoadChangesTest(unittest.TestCase):
    @staticmethod
    def chunk(floors):
        return {'xPos': -2, 'zPos': -1, 'yPos': -4, 'Status': 'minecraft:full',
                'neoforge:attachments': {'fourwindsroadworks:road_tread': {'floors': floors}},
                'block_entities': [{'id': 'minecraft:sign', 'text': 'sign.fourwindsroadworks.village',
                                    'x': -29, 'y': 65, 'z': -1}]}

    def test_biome_palette_resolution_is_per_section(self):
        one = biome_cells({'palette': ['plains']})
        self.assertEqual(one.shape, (1, 1, 1))
        names = ['plains', 'river']
        coarse = biome_cells({'palette': names, 'data': [1 << 27]})
        self.assertEqual(coarse.shape, (4, 4, 4))
        self.assertEqual(coarse[1, 2, 3], 1)
        words = [0] * 64
        words[4] = 1 << 35
        full = biome_cells({'palette': names, 'data': words})
        self.assertEqual(full.shape, (16, 16, 16))
        self.assertEqual(full[1, 2, 3], 1)
        self.assertEqual(full[1, 2, 2], 0)

    def test_modern_heights_and_packed_offsets(self):
        roads = Roads()
        collect(roads, self.chunk([0, (128 << 8) | 0xf3]), -2, -1, lambda *pos: 'stone')
        self.assertEqual(roads.floors, {(-32, -64, -16): 'stone', (-29, 64, -1): 'stone'})
        self.assertEqual(roads.signs, {(-29, 65, -1)})

    def test_loot_does_not_inflate_waypost_counts(self):
        data = self.chunk([])
        data['block_entities'].extend([
            {'id': 'minecraft:barrel', 'LootTable': 'fourwindsroadworks:chests/roadside', 'x': -27, 'y': 63, 'z': -1},
            {'id': 'minecraft:sign', 'text': 'Keep out', 'x': -28, 'y': 65, 'z': -1},
        ])
        roads = Roads()
        collect(roads, data, -2, -1, lambda *pos: 'stone')
        self.assertEqual(roads.signs, {(-29, 65, -1)})

    def test_old_attachment_and_empty_surface(self):
        roads = Roads()
        data = {'Level': {'xPos': 0, 'zPos': 0, 'Status': 'full'},
                'fourwindsroadworks': {'road_tread': {'floors': [63 << 8]}, 'surveyed_surface': {}}}
        collect(roads, data, 0, 0, lambda *pos: 'path')
        self.assertEqual(roads.floors, {(0, 63, 0): 'path'})
        self.assertEqual(roads.empty_tags, 1)

    def test_reject_incomplete_misplaced_or_corrupt_chunks(self):
        for data in (dict(self.chunk([]), Status='light'), dict(self.chunk([]), xPos=2),
                     self.chunk([2, 1]), self.chunk([1, 1]), self.chunk([-1])):
            with self.subTest(data=data), self.assertRaises(ValueError):
                collect(Roads(), data, -2, -1, lambda *pos: 'stone')

    def test_matching_totals_can_hide_changes(self):
        a, b = (0, 64, 0), (1, 65, 0)
        ref = Roads({a: 'stone'}, {b})
        for changed in (Roads({b: 'stone'}, {b}), Roads({a: 'path'}, {b}), Roads({a: 'stone'}, {a})):
            self.assertEqual(verdict(differences(ref, changed)), 'DIFFERENT')
        self.assertEqual(verdict(differences(ref, ref)), 'MATCH')

    def test_empty_walk_and_unused_tags(self):
        self.assertEqual(verdict(differences(Roads(), Roads())), 'NO_ROAD')
        ref = Roads({(0, 0, 0): 'stone'})
        extra = Roads(ref.floors, empty_tags=1)
        self.assertEqual(verdict(differences(ref, extra)), 'MORE_EMPTY_TAGS')
        self.assertEqual(verdict(differences(extra, ref)), 'MATCH')

    def test_network_check_rejects_unrelated_saves_before_reading_chunks(self):
        source = SimpleNamespace(seed=42, version='1.21.1', generator='minecraft:noise')
        for option in ('--control', '--other'):
            for key, value in [('seed', 0), ('version', '26.3'), ('generator', 'tfc:overworld')]:
                other = SimpleNamespace(**{**vars(source), key: value})
                message = StringIO()
                with self.subTest(option=option, key=key), redirect_stderr(message), \
                        patch.object(check_network_roads, 'World', side_effect=[source, other]), \
                        self.assertRaises(SystemExit) as exit_status:
                    check_network_roads.main(['world', '--area', '0', '0', '15', '15', option, 'other'])
                self.assertEqual(exit_status.exception.code, 2)
                self.assertIn('same seed', message.getvalue())

    def test_block_states_before_and_after_26(self):
        self.assertEqual(palette_entry('minecraft:air'), ('minecraft:air', {}))
        self.assertEqual(palette_entry({'': 'minecraft:air'}), ('minecraft:air', {}))
        log = 'minecraft:oak_log'
        props = {'axis': 'x'}
        for state in [{'Name': log, 'Properties': props}, {'id': log, 'properties': props}]:
            self.assertEqual(palette_entry(state), (log, props))

    def test_incompatible_inputs(self):
        profile = dict(seed=42, version='26.3', generator={'type': 'minecraft:noise'})
        a = SimpleNamespace(**profile)
        for key, value in [('seed', 0), ('version', '1.16.5'), ('generator', {'type': 'tfc:overworld'})]:
            with self.assertRaisesRegex(ValueError, 'same seed'):
                compare(a, SimpleNamespace(**{**profile, key: value}), [0, 0, 0, 0])
        with self.assertRaisesRegex(ValueError, 'bounds'):
            compare(a, a, [1, 0, -1, 0])


class Wayposts116Test(unittest.TestCase):
    crossing = {"translate": "sign.fourwindsroadworks.crossing"}
    village = {"translate": "sign.fourwindsroadworks.village"}
    north = {"translate": "sign.fourwindsroadworks.north"}
    empty = {"text": ""}

    @staticmethod
    def board(name, distance="≈45", direction="3"):
        return {"translate": "sign.fourwindsroadworks.arm", "with": [name, distance, direction]}

    def test_two_boards_and_overflow_on_the_fourth_line(self):
        first = self.board(self.crossing, "≈780", "11")
        second = self.board(self.village, "≈464", "15")
        self.assertTrue(valid_lines([first, second, self.empty, self.empty]))
        label = {"translate": "sign.fourwindsroadworks.destination", "with": [{"translate": "structure.mod.hut"}]}
        fourth = dict(first, extra=[self.board(label, "≈1", "0")])
        self.assertTrue(valid_lines([first, second, first, fourth]))
        fourth["extra"][0]["with"][2] = "16"
        self.assertFalse(valid_lines([first, second, first, fourth]))

    def test_named_village_and_localised_biome(self):
        title = {"translate": "sign.fourwindsroadworks.destination", "with": [{"text": "Redford"}]}
        route = {"text": "≈127 · ", "extra": [{"translate": "biome.minecraft.plains"}]}
        single = [title, self.north, route, self.empty]
        multiple = [self.board(title, route), self.board(self.village), self.empty, self.empty]
        self.assertTrue(valid_lines(single))
        self.assertTrue(valid_lines(multiple))
        title["with"] = ["Redford"]
        self.assertTrue(valid_lines(multiple))
        title["with"] = [""]
        self.assertFalse(valid_lines(single))
        title["with"] = ["Redford"]
        route["extra"] = [self.north]
        self.assertFalse(valid_lines(single))
        self.assertFalse(valid_lines(multiple))

    def test_reject_incomplete_or_malformed_boards(self):
        good = self.board(self.crossing)
        for bad in (self.board(self.north), self.board(self.village, "45"), self.board(self.village, "≈?"),
                    self.board(self.village, direction="-1"), self.board(self.village, direction="east"),
                    {"translate": good["translate"], "with": [self.crossing]},
                    {"translate": "unknown", "with": good["with"]}):
            with self.subTest(line=bad):
                self.assertFalse(valid_lines([good, bad, self.empty, self.empty]))
        self.assertFalse(valid_lines([good, self.empty, self.empty, self.empty]))
        self.assertFalse(valid_lines([good, self.empty, good, self.empty]))

    def test_original_crossing_and_single_turn(self):
        across = {"translate": "sign.fourwindsroadworks.west_east"}
        south = {"translate": "sign.fourwindsroadworks.south"}
        distance = {"translate": "sign.fourwindsroadworks.distance", "with": ["32"]}
        self.assertTrue(valid_lines([self.crossing, self.north, across, south]))
        self.assertTrue(valid_lines([self.village, self.north, distance, self.empty]))
        turn = {"text": "← ", "extra": [self.north]}
        self.assertTrue(valid_lines([self.crossing, turn, distance, self.empty]))
        self.assertFalse(valid_lines([self.village, turn, across, self.empty]))

    def test_clear_paving_must_belong_to_the_road(self):
        bricks = {"Palette": [{"Name": "minecraft:stone_bricks"}]}
        sections = {4: bricks}
        floors = {(79 << 8) + i + 16 * j for i in range(2) for j in range(3)}
        self.assertEqual(clear_patch(sections, floors), (0, 79, 0))
        self.assertIsNone(clear_patch(sections, floors - {79 << 8}))
        self.assertIsNone(clear_patch({4: bricks, 5: bricks}, floors))
        self.assertIsNone(clear_patch(sections, {n + 15 for n in floors}))


class SavedRoadTest(unittest.TestCase):
    def test_count_columns_inside_the_requested_rectangle(self):
        area = (-4, 1, 0, 4)
        floors = {(x, 66, z): 'minecraft:gravel' for x in range(-4, 1) for z in range(1, 5)}
        floors[0, 65, 1] = 'minecraft:stone'
        roads = Roads({**floors, (1, 66, 1): 'minecraft:dirt_path'})
        with patch.object(check_network_roads, 'snapshot', return_value=roads):
            sample = check_network_roads.road_floors(None, area)
        self.assertEqual(floors, sample)
        self.assertEqual(20, check_network_roads.check_road_present(sample, area))
        del sample[-4, 66, 1]
        with self.assertRaisesRegex(ValueError, '19 recorded'):
            check_network_roads.check_road_present(sample, area)

    def test_a_saved_tread_can_lose_its_block(self):
        floors = {(x, 66, 0): 'minecraft:gravel' for x in range(20)}
        for missing in ('air', 'cave_air', 'water'):
            floors[6, 66, 0] = 'minecraft:' + missing
            with self.subTest(missing=missing), self.assertRaisesRegex(ValueError, 'Missing road surface'):
                check_network_roads.check_road_present(floors, (0, 0, 19, 0))

    def test_dripstone_paving_at_the_recorded_height(self):
        def paved(x, y, z):
            if y != 66:
                return 'minecraft:air', {}
            return ('minecraft:dripstone_block' if (x, z) == (-1063, 2631) else 'minecraft:gravel'), {}

        def grass(x, y, z):
            return ('minecraft:grass_block' if y == 66 else 'minecraft:air'), {}

        area = (-1063, 2631, -1063, 2631)
        world, control = SimpleNamespace(block=paved), SimpleNamespace(block=grass)
        neighbours = {(-1064, 66, 2631), (-1062, 66, 2631), (-1063, 66, 2630)}
        check_network_roads.check_no_holes(world, area, control, neighbours | {(-1063, 66, 2631)})
        check_network_roads.check_no_holes(world, area, control, set())
        for incomplete in (set(), {(-1063, 65, 2631)}):
            with self.subTest(floors=incomplete), self.assertRaisesRegex(ValueError, 'hole'):
                check_network_roads.check_no_holes(world, area, control, neighbours | incomplete)


    def test_pebbles_need_paving_underneath(self):
        def gravel(x, y, z):
            return ('minecraft:gravel' if y in (65, 66) else 'minecraft:air'), {}

        def pebble(x, y, z):
            return ('minecraft:stone_button', {}) if y == 66 else gravel(x, y, z)

        world, control = SimpleNamespace(block=pebble), SimpleNamespace(block=gravel)
        neighbours = {(1, 65, 0), (-1, 65, 0), (0, 65, 1)}
        area = (0, 0, 0, 0)
        check_network_roads.check_no_holes(world, area, control, neighbours | {(0, 65, 0)})
        with self.assertRaisesRegex(ValueError, 'hole'):
            check_network_roads.check_no_holes(world, area, control, neighbours)


class PineTest(unittest.TestCase):
    def test_pine_needles_have_to_touch_the_next_branch(self):
        leaves = 'tfc:wood/leaves/pine'
        blocks = {(0, 0, 0): leaves, (0, 0, 1): leaves, (0, 1, 1): leaves, (0, 2, 1): 'tfc:wood/wood/pine'}
        world = SimpleNamespace(block=lambda *p: (blocks.get(p, 'minecraft:air'), {}))
        self.assertTrue(supported_pine(world, (0, 0, 0)))
        del blocks[0, 0, 1]
        self.assertFalse(supported_pine(world, (0, 0, 0)))


class NetworkMapTest(unittest.TestCase):
    def test_chain_metadata_does_not_extend_a_route(self):
        route = 'r -1 TRUNK JUNCTION TEE -1056,2839,0 -1055,2843,1'
        for suffix in ('', ' chain=-1052:2860:-989:2333:ordinary+fork'):
            with self.subTest(suffix=suffix):
                self.assertEqual(route_points((route + suffix).split()), [(-1056, 2839), (-1055, 2843)])

    def test_bad_coordinates_are_not_skipped(self):
        for samples in ('', 'chain=1:2:3:4:ordinary', '1,2,0 bad', '3,z,0', '1,2,bad', '1,2,0 chain=a 4,5,0'):
            with self.subTest(samples=samples), self.assertRaises(ValueError):
                route_points(('r 2 LANE TEE TEE ' + samples).split())


if __name__ == '__main__':
    unittest.main()
