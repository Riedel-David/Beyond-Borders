"""Host tests for climate_grid.py and the grid check wired into build_climate.main: no network."""
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_climate as bc  # noqa: E402
import climate_grid as cg  # noqa: E402


def cell(lon, lat):
    return round((lat - cg.LAT0) / cg.STEP) * cg.NCOL + round((lon - cg.LON0) / cg.STEP)


def square(x0, y0, x1, y1):
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)]


def feat(rid, iso, name, polys, label):
    return {"properties": {"adm1_code": rid, "iso_a2": iso, "name_en": name, "code_hasc": iso + ".XX",
                           "longitude": label[0], "latitude": label[1]},
            "geometry": {"type": "MultiPolygon", "coordinates": polys}}


def grid_lines(values, short=False):
    """A decade file: 120 months of 360 rows of 720 integers, south-first, -999 for sea."""
    out = []
    for m in range(120):
        for j in range(cg.NROW):
            row = ["-999"] * cg.NCOL
            for c, vs in values.items():
                if c // cg.NCOL == j:
                    row[c % cg.NCOL] = str(vs[m % 12])
            out.append(" ".join(row) + "\n")
    return iter(out)


class MeansTest(unittest.TestCase):
    def setUp(self):
        # NN: two cells at 10 C, 30 C (and a 5 C islet with no cell centre inside); OK: one cell.
        self.cells = [cell(10.25, 5.25), cell(10.75, 5.25), cell(30.25, 5.25)]
        self.geo = {"features": [
            feat("NN-1", "NN", "Hills", [[square(10, 5, 11, 5.5)]], (10.5, 5.25)),
            feat("NN-2", "NN", "Plain", [[square(30, 5, 30.5, 5.5)]], (30.2, 5.2)),
            feat("NN-3", "NN", "Islet", [[square(70, 5, 70.1, 5.1)]], (70.05, 5.05)),
            feat("IS-1", "IS", "Rock", [[square(80, 5, 80.1, 5.1)]], (80.05, 5.05)),
        ]}
        self.land = set(self.cells) | {cell(70.25, 5.25), cell(80.25, 5.25)}

    def means(self):
        regions, _ = cg.load_regions(self.geo, {"NN", "IS"})
        temp = {self.cells[0]: [100] * 12, self.cells[1]: [200] * 12, self.cells[2]: [300] * 12,
                cell(70.25, 5.25): [0] * 12, cell(80.25, 5.25): [0] * 12}
        pre = {c: [50] * 12 for c in temp}
        readers = []
        for var, vals in (("tmp", temp), ("pre", pre)):
            for per in cg.PERIODS:
                readers.append((f"{var}.{per}", var, lambda vals=vals: grid_lines(vals)))
        members, nearest, acc_t, acc_p, _ = cg.compute(regions, self.land, readers)
        return cg.country_grid_means(regions, members, nearest, acc_t, acc_p)

    def test_a_country_mean_is_the_weighted_mean_of_the_cells_inside_its_borders(self):
        nn = self.means()["NN"]
        self.assertEqual(nn["cells"], 3)
        self.assertAlmostEqual(nn["t"], 20.0, delta=0.01)   # (10 + 20 + 30) / 3, same latitude
        self.assertAlmostEqual(nn["p"], 12 * 5.0, delta=0.01)  # 50 tenths of mm a month

    def test_a_country_with_no_cell_centre_inside_has_no_entry_rather_than_a_borrowed_one(self):
        self.assertNotIn("IS", self.means())

    def test_the_nepal_case_end_to_end_a_cru_cy_row_far_from_the_grid_is_dropped(self):
        grid = self.means()
        row = {"t": [100] * 12, "p": [5] * 12}      # 10 C, 60 mm; the grid says 20 C
        why = cg.disagreement(grid["NN"]["t"], grid["NN"]["p"], sum(row["t"]) / 120, sum(row["p"]))
        self.assertIn("grid 20.0 C", why)
        out = {"NN": row}
        with mock.patch.object(bc, "MIN_CHECKED", 1), mock.patch.object(bc, "REQUIRED", ()):
            dropped, unchecked = bc.grid_check(out, grid)
        self.assertEqual(list(dropped), ["NN"])


class DisagreementTest(unittest.TestCase):
    def test_tolerances(self):
        self.assertIsNone(cg.disagreement(12.0, 800, 10.0, 800))       # exactly 2.0 C
        self.assertIsNotNone(cg.disagreement(12.1, 800, 10.0, 800))
        self.assertIsNone(cg.disagreement(10.0, 230, 10.0, 332))        # rainfall gaps are not compared


class CacheTest(unittest.TestCase):
    def test_a_file_is_downloaded_once_and_replayed_from_disk(self):
        calls = []

        class Resp:
            def __init__(self, data):
                self.data = data
            def read(self, n=-1):
                d, self.data = self.data, b""
                return d
            def __enter__(self):
                return self
            def __exit__(self, *a):
                return False

        def fake_open(url, ua, retries=3):
            calls.append(url)
            return Resp(b"hello")

        with tempfile.TemporaryDirectory() as d, mock.patch.object(cg, "http_open", fake_open):
            c = cg.Cache(os.path.join(d, "c"), "ua")
            self.assertEqual(c.text("https://x.org/a/b.txt"), "hello")
            self.assertEqual(cg.Cache(os.path.join(d, "c"), "ua").text("https://x.org/a/b.txt"), "hello")
            self.assertEqual(calls, ["https://x.org/a/b.txt"])
            self.assertEqual([n for n in os.listdir(os.path.join(d, "c")) if n.endswith(".part")], [])


class SourceTest(unittest.TestCase):
    def test_both_scripts_import_the_one_shared_module(self):
        here = os.path.dirname(os.path.abspath(__file__))
        for rel in ("build_climate.py", os.path.join("regions", "build_regions.py")):
            with open(os.path.join(here, rel), encoding="utf-8") as f:
                self.assertIn("climate_grid", f.read())


if __name__ == "__main__":
    unittest.main()
