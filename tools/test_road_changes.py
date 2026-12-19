"""Fast checks for the saved-world comparison, without Minecraft."""
from types import SimpleNamespace
import unittest

from check_road_changes import Roads, collect, compare, differences, verdict


class RoadChangesTest(unittest.TestCase):
    @staticmethod
    def chunk(floors):
        return {'xPos': -2, 'zPos': -1, 'yPos': -4, 'Status': 'minecraft:full',
                'neoforge:attachments': {'fourwindsroadworks:road_tread': {'floors': floors}},
                'block_entities': [{'id': 'minecraft:sign', 'text': 'sign.fourwindsroadworks.village',
                                    'x': -29, 'y': 65, 'z': -1}]}

    def test_modern_heights_and_packed_offsets(self):
        roads = Roads()
        collect(roads, self.chunk([0, (128 << 8) | 0xf3]), -2, -1, lambda *pos: 'stone')
        self.assertEqual(roads.floors, {(-32, -64, -16): 'stone', (-29, 64, -1): 'stone'})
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

    def test_incompatible_inputs(self):
        profile = dict(seed=42, version='26.3', generator={'type': 'minecraft:noise'})
        a = SimpleNamespace(**profile)
        for key, value in [('seed', 0), ('version', '1.16.5'), ('generator', {'type': 'tfc:overworld'})]:
            with self.assertRaisesRegex(ValueError, 'same seed'):
                compare(a, SimpleNamespace(**{**profile, key: value}), [0, 0, 0, 0])
        with self.assertRaisesRegex(ValueError, 'bounds'):
            compare(a, a, [1, 0, -1, 0])


if __name__ == '__main__':
    unittest.main()
