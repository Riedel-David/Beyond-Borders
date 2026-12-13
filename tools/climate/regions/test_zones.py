import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import zones as zn  # noqa: E402


def sq(x0, y0, x1, y1):
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)]


def strip(n, hot_from):
    """n unit squares side by side west to east; the ones from hot_from on are a different climate."""
    out = []
    for i in range(n):
        hot = i >= hot_from
        out.append({"polys": [[sq(i, 0, i + 1, 1)]], "label": (i + 0.5, 0.5), "w": 1.0,
                    "t": [300 if hot else 100] * 12, "p": [200 if hot else 20] * 12})
    return out


class ClusterTest(unittest.TestCase):
    def test_neighbours_are_found_from_shared_vertices(self):
        adj = zn.adjacency(strip(3, 1))
        self.assertEqual(adj, {0: {1}, 1: {0, 2}, 2: {1}})

    def test_an_island_is_joined_to_its_nearest_unit(self):
        units = strip(2, 1) + [{"polys": [[sq(10, 0, 10.2, 0.2)]], "label": (10.1, 0.1), "w": 1.0, "t": [1] * 12, "p": [1] * 12}]
        self.assertEqual(zn.adjacency(units)[2], {1})

    def test_two_climates_make_two_zones_and_alike_units_merge(self):
        units = strip(10, 6)
        self.assertEqual(zn.cluster(units, zn.adjacency(units)), [[0, 1, 2, 3, 4, 5], [6, 7, 8, 9]])

    def test_one_climate_is_one_zone(self):
        units = strip(6, 6)
        self.assertEqual(len(zn.cluster(units, zn.adjacency(units))), 1)

    def test_a_zone_is_always_one_connected_piece(self):
        # hot, cold, hot in a row: the two hot ends are alike but not neighbours, so they stay apart
        units = strip(9, 0)
        for i in (3, 4, 5):
            units[i]["t"], units[i]["p"] = [100] * 12, [20] * 12
        groups = zn.cluster(units, zn.adjacency(units))
        self.assertEqual(groups, [[0, 1, 2], [3, 4, 5], [6, 7, 8]])

    def test_never_more_than_four_zones(self):
        units = strip(12, 12)
        for i, u in enumerate(units):
            u["t"] = [100 + 60 * i] * 12
        self.assertLessEqual(len(zn.cluster(units, zn.adjacency(units))), zn.MAX_ZONES)

    def test_a_sliver_is_absorbed_even_when_it_differs(self):
        units = strip(30, 30)
        units[29]["w"] = 0.01
        units[29]["t"] = [300] * 12
        units[10]["t"], units[10]["p"] = [200] * 12, [90] * 12
        groups = zn.cluster(units, zn.adjacency(units))
        self.assertTrue(all(len(g) > 1 for g in groups) or len(groups) == 1)


class NamesTest(unittest.TestCase):
    def test_a_line_from_north_to_south(self):
        labels, _ = zn.assign_names([(0.0, 0.9), (0.0, 0.0), (0.0, -0.9)], [1, 1, 1])
        self.assertEqual(labels, ["N", "C", "S"])

    def test_labels_are_never_repeated(self):
        labels, _ = zn.assign_names([(0.1, 0.7), (0.0, 0.8), (-0.1, 0.6), (0.2, 0.7)], [1, 1, 1, 1])
        self.assertEqual(len(set(labels)), 4)

    def test_the_big_zone_gets_the_label_that_suits_it(self):
        labels, _ = zn.assign_names([(0.0, 0.3), (0.3, 0.0)], [10, 1])
        self.assertEqual(labels[0], "C")

    def test_every_label_has_a_name_in_every_language(self):
        for lg, names in zn.NAMES.items():
            self.assertEqual(set(names), set(zn.ORDER), lg)

    def test_a_thin_country_stays_north_to_south(self):
        pts = [[(0.0, 0.0), (1.0, 1.0)], [(0.0, 10.0), (1.0, 11.0)], [(0.0, 20.0), (1.0, 21.0)]]
        off = zn.centre_offsets([[0], [1], [2]], lambda i: pts[i], lambda i: pts[i][0])
        self.assertEqual(zn.assign_names(off, [1, 1, 1])[0], ["S", "C", "N"])


class OutlineTest(unittest.TestCase):
    def test_a_shared_border_disappears_from_the_union(self):
        units = strip(2, 1)
        zn.significant_parts(units)
        rings = zn.union_rings(units, [0, 1])
        self.assertEqual(len(rings), 1)
        self.assertEqual(sorted(rings[0]), sorted([(0, 0), (1, 0), (2, 0), (2, 1), (1, 1), (0, 1)]))

    def test_units_touching_at_one_vertex_give_two_closed_rings(self):
        units = [{"polys": [[sq(0, 0, 1, 1)]], "label": (0.5, 0.5)}, {"polys": [[sq(1, 1, 2, 2)]], "label": (1.5, 1.5)}]
        zn.significant_parts(units)
        rings = zn.union_rings(units, [0, 1])
        self.assertEqual(sorted(len(r) for r in rings), [4, 4])

    def test_the_outline_fits_the_box_and_islands_are_not_drawn(self):
        units = strip(2, 1) + [{"polys": [[sq(50, 0, 50.1, 0.1)]], "label": (50, 0), "w": 1.0, "t": [0] * 12, "p": [0] * 12}]
        zn.significant_parts(units)
        fr = zn.frame(units)
        self.assertEqual(max(fr["w"], fr["h"]), zn.BOX)
        rings = zn.outline(units, [0, 1], fr)
        self.assertTrue(rings and all(0 <= v <= zn.BOX for r in rings for v in r))

    def test_a_country_across_the_antimeridian_is_one_piece(self):
        units = [{"polys": [[sq(170, 0, 179, 5)]], "label": (175, 2), "w": 1.0}, {"polys": [[sq(-179, 0, -170, 5)]], "label": (-175, 2), "w": 1.0}]
        zn.significant_parts(units)
        fr = zn.frame(units)
        xs = [x for u in (0, 1) for r in zn.outline(units, [u], fr) for x in r[0::2]]
        self.assertLessEqual(max(xs) - min(xs), zn.BOX)
        self.assertGreater(min(xs), -1)


if __name__ == "__main__":
    unittest.main()
