"""Regression checks for build_geo.dissolve_touching: `python3 -m unittest` in tools/geo."""
import unittest

import build_geo as bg


def sq(x0, y0, x1, y1):
    # Counter-clockwise, closed.
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)]


class DissolveTest(unittest.TestCase):
    def test_two_squares_sharing_an_edge_become_one_polygon(self):
        polys = [[sq(0, 0, 1, 1)], [sq(1, 0, 2, 1)]]
        self.assertGreater(bg.reverse_edge_pairs(polys), 0)
        out, pinched = bg.dissolve_touching(polys)
        self.assertEqual(len(out), 1)
        self.assertFalse(pinched)
        self.assertEqual(bg.reverse_edge_pairs(out), 0)
        self.assertAlmostEqual(bg.ring_area(out[0][0]), 2.0)

    def test_pinched_boundary_is_split_instead_of_left_unmerged(self):
        # A 3x3 block without its centre and without the corner (2,2): the hole
        # then touches the outside at vertex (3,3)... here (2,2), so the merged
        # boundary visits that vertex twice and has to be split there.
        tiles = [sq(x, y, x + 1, y + 1) for x in range(3) for y in range(3)
                 if (x, y) not in ((1, 1), (2, 2))]
        out, pinched = bg.dissolve_touching([[t] for t in tiles])
        self.assertTrue(pinched)
        self.assertEqual(bg.reverse_edge_pairs(out), 0)
        self.assertEqual(len(out), 1)
        self.assertAlmostEqual(sum(bg.ring_area(r) for r in out[0][:1]) - sum(bg.ring_area(r) for r in out[0][1:]), 7.0)

    def test_pinched_ring_with_a_real_hole_keeps_the_hole(self):
        # Two squares meeting at one vertex only, each pair joined by a third
        # square, leaves a hole; a diamond of four squares around (1,1).
        tiles = [sq(0, 0, 1, 1), sq(1, 0, 2, 1), sq(1, 1, 2, 2), sq(0, 1, 1, 2)]
        # Remove nothing: the four share edges and meet at (1,1); no hole.
        out, _ = bg.dissolve_touching([[t] for t in tiles])
        self.assertEqual(len(out), 1)
        self.assertEqual(len(out[0]), 1)
        # Now leave a gap: a ring of 8 tiles around an empty centre.
        ring = [sq(x, y, x + 1, y + 1) for x in range(3) for y in range(3) if (x, y) != (1, 1)]
        out, _ = bg.dissolve_touching([[t] for t in ring])
        self.assertEqual(len(out), 1)
        self.assertEqual(len(out[0]), 2)
        self.assertEqual(bg.reverse_edge_pairs(out), 0)

    def test_hole_goes_to_the_outer_that_contains_it(self):
        # Two separate blocks; the hole is a gap in the second, so it must not
        # be attached to the first (the bigger one, listed first in the output).
        big = [sq(x, y, x + 1, y + 1) for x in range(3) for y in range(3)]
        far = [sq(10 + x, y, 11 + x, y + 1) for x in range(3) for y in range(3)
               if (x, y) != (1, 1)]
        out, _ = bg.dissolve_touching([[t] for t in big + far])
        self.assertEqual(len(out), 2)
        by_size = sorted(out, key=lambda p: len(p))
        self.assertEqual([len(p) for p in by_size], [1, 2])
        self.assertGreater(min(v[0] for v in by_size[1][0]), 5)
        self.assertEqual(bg.reverse_edge_pairs(out), 0)

    def test_needle_loop_at_a_seam_is_dropped_and_reported(self):
        # B's side of the seam has one vertex nudged by 1e-5, so after the
        # matching edges cancel a hairline loop is left beside the seam.
        a = [(0, 0), (1, 0), (1, 1), (1, 2), (1, 3), (0, 3), (0, 0)]
        b = [(1, 3), (1, 2.0 + 1e-5), (1, 1), (1, 0), (2, 0), (2, 3), (1, 3)]
        dropped = []
        out, _ = bg.dissolve_touching([[a], [b]], dropped)
        self.assertEqual(len(out), 1)
        self.assertEqual(len(out[0]), 1)
        self.assertEqual(len(dropped), 1)
        self.assertLess(dropped[0][0], bg.HAIRLINE_MAX_KM2)

    def test_a_compact_hole_beside_a_seam_is_kept(self):
        tiles = [sq(x, y, x + 1, y + 1) for x in range(3) for y in range(3) if (x, y) != (1, 1)]
        dropped = []
        out, _ = bg.dissolve_touching([[t] for t in tiles], dropped)
        self.assertEqual(dropped, [])
        self.assertEqual(len(out[0]), 2)

    def test_a_junction_is_rounded_the_same_on_every_arc_that_meets_there(self):
        # Georgia's Adjara seam (4 decimals) met the mainland coast (3 decimals)
        # at one vertex that came out as 41.7739 on one side and 41.774 on the
        # other: a 13 km needle in the fill. Squares of very different size
        # share the edge x=1; the junction (1, 0.12345) must match on both.
        big = {"pts": [(0, 0), (1, 0), (1, 0.12345), (1, 9), (0, 9)], "eps": 1e-9, "dec": 3}
        small = {"pts": [(1, 0.12345), (1, 0), (2, 0), (2, 0.5), (1, 0.5)], "eps": 1e-9, "dec": 4}
        rings = bg.simplify_shared_borders([big, small])
        shared = {tuple(p) for p in rings[0]} & {tuple(p) for p in rings[1]}
        self.assertIn((1, 0.1235), shared)
        for ring in rings:
            self.assertFalse(any(abs(p[1] - 0.1234) < 1e-9 or abs(p[1] - 0.12345) < 1e-9
                                 for p in ring))


if __name__ == "__main__":
    unittest.main()
