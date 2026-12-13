"""Host tests for build_regions.py: small synthetic grids and polygons, no network."""
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_regions as br  # noqa: E402

ASSET = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..",
                     "app", "src", "main", "assets", "climate_regions.json")


def cell(lon, lat):
    """Cell id whose centre is (lon, lat); both must be cell centres (x.25 / x.75)."""
    return round((lat - br.LAT0) / br.STEP) * br.NCOL + round((lon - br.LON0) / br.STEP)


def square(x0, y0, x1, y1):
    return [(x0, y0), (x1, y0), (x1, y1), (x0, y1), (x0, y0)]


def feat(rid, iso, name, polys, hasc="XX.XX", label=(0.0, 0.0), **extra):
    props = {"adm1_code": rid, "iso_a2": iso, "code_hasc": hasc, "name": name, "name_en": name,
             "longitude": label[0], "latitude": label[1]}
    props.update(extra)
    return {"properties": props, "geometry": {"type": "MultiPolygon", "coordinates": polys}}


class FillTest(unittest.TestCase):
    def test_a_cell_belongs_to_the_polygon_holding_its_centre(self):
        land = {cell(10.25, 5.25), cell(10.75, 5.25), cell(11.25, 5.25), cell(10.25, 5.75)}
        reg = [{"polys": [[square(10, 5, 11, 6)]]}]
        owner = br.assign_cells(reg, land)
        self.assertEqual(set(owner), {cell(10.25, 5.25), cell(10.75, 5.25), cell(10.25, 5.75)})

    def test_a_hole_is_left_out(self):
        land = {cell(10.25, 5.25), cell(10.75, 5.75), cell(12.25, 7.25)}
        outer, hole = square(10, 5, 13, 8), square(10.5, 5.5, 11, 6)
        owner = br.assign_cells([{"polys": [[outer, hole]]}], land)
        self.assertEqual(set(owner), {cell(10.25, 5.25), cell(12.25, 7.25)})

    def test_a_shared_edge_is_claimed_once_by_the_first_region(self):
        land = {cell(10.25, 5.25), cell(10.75, 5.25)}
        a = {"polys": [[square(10, 5, 10.5, 6)]]}
        b = {"polys": [[square(10.5, 5, 11, 6)]]}
        owner = br.assign_cells([a, b], land)
        self.assertEqual(owner, {cell(10.25, 5.25): 0, cell(10.75, 5.25): 1})

    def test_a_centre_exactly_on_the_border_goes_to_one_side_only(self):
        land = {cell(10.25, 5.25)}
        a = {"polys": [[square(10, 5, 10.25, 6)]]}
        b = {"polys": [[square(10.25, 5, 11, 6)]]}
        owner = br.assign_cells([a, b], land)
        self.assertEqual(owner, {cell(10.25, 5.25): 1})

    def test_sea_cells_are_never_assigned(self):
        owner = br.assign_cells([{"polys": [[square(10, 5, 11, 6)]]}], set())
        self.assertEqual(owner, {})


class NearestTest(unittest.TestCase):
    def test_picks_the_closest_land_cell(self):
        by_row = {}
        for c in (cell(10.25, 5.25), cell(20.25, 5.25), cell(10.25, 40.25)):
            by_row.setdefault(c // br.NCOL, []).append(c % br.NCOL)
        self.assertEqual(br.nearest_cell((12.0, 5.5), by_row), cell(10.25, 5.25))
        self.assertEqual(br.nearest_cell((19.0, 6.0), by_row), cell(20.25, 5.25))

    def test_wraps_around_the_antimeridian(self):
        by_row = {}
        for c in (cell(179.75, 0.25), cell(-170.25, 0.25)):
            by_row.setdefault(c // br.NCOL, []).append(c % br.NCOL)
        self.assertEqual(br.nearest_cell((-179.9, 0.25), by_row), cell(179.75, 0.25))

    def test_no_land_at_all_fails(self):
        with self.assertRaises(br.BuildError):
            br.nearest_cell((0, 0), {})


class LoadRegionsTest(unittest.TestCase):
    CODES = {"FR", "GF", "TH"}

    def load(self, feats):
        return br.load_regions({"features": feats}, self.CODES)

    def test_overseas_unit_goes_to_its_own_place_by_hasc_prefix(self):
        regs, unknown = self.load([
            feat("FRA-1", "FR", "Nord", [[square(0, 0, 1, 1)]], hasc="FR.NO"),
            feat("FRA-2", "FR", "Guyane", [[square(0, 0, 1, 1)]], hasc="GF.X00~")])
        self.assertEqual({r["id"]: r["code"] for r in regs}, {"FRA-1": "FR", "FRA-2": "GF"})

    def test_units_without_a_place_or_a_name_are_dropped_and_counted(self):
        regs, unknown = self.load([
            feat("A-1", "-1", "Disputed", [[square(0, 0, 1, 1)]]),
            feat("A-2", "TH", None, [[square(0, 0, 1, 1)]], name_en=None),
            feat("A-3", "TH", "Ok", [[square(0, 0, 1, 1)]])])
        self.assertEqual([r["id"] for r in regs], ["A-3"])
        self.assertEqual(unknown, {"-1": 1, "unnamed TH": 1})

    def test_translated_names_are_kept_only_when_they_differ(self):
        regs, _ = self.load([feat("A-1", "TH", "Bangkok", [[square(0, 0, 1, 1)]],
                                  name_de="Bangkok", name_ru="Бангкок", name_fr="")])
        self.assertEqual(regs[0]["names"], {"ru": "Бангкок"})

    def test_sorted_by_adm1_code_and_duplicates_fail(self):
        regs, _ = self.load([feat("B", "TH", "b", [[square(0, 0, 1, 1)]]),
                             feat("A", "TH", "a", [[square(0, 0, 1, 1)]])])
        self.assertEqual([r["id"] for r in regs], ["A", "B"])
        with self.assertRaises(br.BuildError):
            self.load([feat("A", "TH", "a", [[square(0, 0, 1, 1)]]),
                       feat("A", "TH", "a", [[square(0, 0, 1, 1)]])])


def grid_lines(values, bad=None, short=False):
    """A decade file as a lazy line iterator. values: {cell: [12 monthly ints]}, the same each
    year; every other cell is -999 (only rows holding a value are written in full)."""
    rows = {}
    for c, v in values.items():
        rows.setdefault(c // br.NCOL, {})[c % br.NCOL] = v
    n = 120 * br.NROW - (1 if short else 0)
    for k in range(n):
        j, m = k % br.NROW, (k // br.NROW) % 12
        if j in rows:
            toks = ["-999"] * br.NCOL
            for i, v in rows[j].items():
                toks[i] = str(v[m])
            if bad == (j, k // br.NROW):
                toks[next(iter(rows[j]))] = "-999"
            yield " ".join(toks)
        else:
            yield ""


class AccumulateTest(unittest.TestCase):
    def test_sums_every_year_into_its_calendar_month(self):
        c = cell(10.25, 5.25)
        acc = {c: [0] * 12}
        br.accumulate(grid_lines({c: list(range(100, 112))}), {c // br.NCOL: [c % br.NCOL]}, acc, "t")
        self.assertEqual(acc[c], [10 * v for v in range(100, 112)])

    def test_a_missing_value_in_a_needed_cell_fails(self):
        c = cell(10.25, 5.25)
        with self.assertRaises(br.BuildError):
            br.accumulate(grid_lines({c: [1] * 12}, bad=(c // br.NCOL, 7)),
                          {c // br.NCOL: [c % br.NCOL]}, {c: [0] * 12}, "t")

    def test_a_truncated_file_fails(self):
        c = cell(10.25, 5.25)
        with self.assertRaises(br.BuildError):
            br.accumulate(grid_lines({c: [1] * 12}, short=True),
                          {c // br.NCOL: [c % br.NCOL]}, {c: [0] * 12}, "t")


class MeasureTest(unittest.TestCase):
    @staticmethod
    def reg(t, p, cells=5, nearest=False):
        return {"t": [t] * 12, "p": p, "cells": cells, "nearest": nearest}

    WET_AUG = [20, 20, 30, 50, 100, 200, 250, 300, 250, 100, 40, 20]
    WET_NOV = [100, 40, 20, 30, 80, 100, 100, 100, 120, 250, 330, 250]

    def test_same_totals_in_different_seasons_qualify(self):
        a, b = self.reg(270, self.WET_AUG), self.reg(270, self.WET_NOV)
        self.assertAlmostEqual(sum(self.WET_AUG), sum(self.WET_NOV), delta=200)
        sp = br.spread([a, b])
        self.assertGreaterEqual(sp["dS"], br.THRESHOLDS["dS"])
        self.assertTrue(br.qualifies(sp))

    def test_alike_regions_do_not(self):
        sp = br.spread([self.reg(270, self.WET_AUG), self.reg(275, self.WET_AUG)])
        self.assertEqual((sp["dT"], sp["dP"], sp["dS"]), (0.5, 1.0, 0.0))
        self.assertFalse(br.qualifies(sp))

    def test_a_ten_degree_gap_qualifies_on_its_own(self):
        self.assertTrue(br.qualifies(br.spread([self.reg(300, self.WET_AUG), self.reg(190, self.WET_AUG)])))

    def test_a_threefold_rainfall_ratio_qualifies(self):
        dry = [x // 3 for x in self.WET_AUG]
        self.assertTrue(br.qualifies(br.spread([self.reg(270, self.WET_AUG), self.reg(270, dry)])))

    def test_a_desert_cannot_inflate_the_ratio(self):
        desert = [1] * 12
        sp = br.spread([self.reg(270, self.WET_AUG), self.reg(270, desert)])
        self.assertEqual(sp["dP"], 1.0)

    def test_nearest_flagged_and_tiny_regions_are_not_measured(self):
        far = self.reg(50, self.WET_NOV, nearest=True)
        tiny = self.reg(50, self.WET_NOV, cells=br.MIN_CELLS - 1)
        sp = br.spread([self.reg(270, self.WET_AUG), far, tiny])
        self.assertEqual(sp["n"], 1)
        self.assertFalse(br.qualifies(sp))


class AggregateTest(unittest.TestCase):
    def test_cells_are_weighted_by_cos_latitude(self):
        a, b = cell(10.25, 0.25), cell(10.25, 60.25)
        acc_t = {a: [300] * 12, b: [0] * 12}
        acc_p = {a: [0] * 12, b: [100] * 12}
        t, p = br.region_values([a, b], {k: [v * br.YEARS for v in x] for k, x in acc_t.items()},
                                {k: [v * br.YEARS for v in x] for k, x in acc_p.items()})
        wa, wb = 1.0, 0.5  # cos 0.25 deg ~ 1, cos 60.25 deg ~ 0.497
        self.assertAlmostEqual(t[0], 300 * wa / (wa + wb), delta=2)
        self.assertAlmostEqual(p[0], 10 * wb / (wa + wb), delta=0.2)

    def test_disagreement_with_the_country_row_fails(self):
        c = cell(10.25, 5.25)
        acc = {c: [250 * br.YEARS] * 12}
        accp = {c: [500 * br.YEARS] * 12}  # 50 mm a month
        ok = {"t": [250] * 12, "p": [50] * 12}
        br.check_against_country("XX", [[c]], acc, accp, ok)
        with self.assertRaises(br.BuildError):
            br.check_against_country("XX", [[c]], acc, accp, {"t": [100] * 12, "p": [50] * 12})
        # rainfall is not compared (boundary artefacts), see climate_grid.disagreement
        br.check_against_country("XX", [[c]], acc, accp, {"t": [250] * 12, "p": [150] * 12})


class DiscoverTest(unittest.TestCase):
    def test_newest_version_and_stamp_are_scraped(self):
        pages = {
            br.ROOT_URL: '<a href="cru_ts_4.09/">x</a><a href="cru_ts_4.10/">y</a>',
            br.ROOT_URL + "cru_ts_4.10/": '<a href="cruts.2603010000.v4.10">a</a>'
                                          '<a href="cruts.2604091129.v4.10">b</a><a href="crucy.2606161920.v4.10">c</a>'}
        v, stamp, base = br.discover(pages.__getitem__)
        self.assertEqual((v, stamp), ("4.10", "2604091129"))
        self.assertEqual(base, br.ROOT_URL + "cru_ts_4.10/cruts.2604091129.v4.10/")
        self.assertEqual(br.stamp_to_date(stamp), "2026-04-09")


class BuildTest(unittest.TestCase):
    """Two countries on a tiny grid: ZZ has two climates and a tiny island, YY is uniform."""

    def setUp(self):
        self.places = [{"code": "ZZ"}, {"code": "YY"}]
        self.west = [cell(10.25, 5.25), cell(10.75, 5.25), cell(10.25, 5.75), cell(10.75, 5.75)]
        self.east = [cell(30.25, 5.25), cell(30.75, 5.25), cell(30.25, 5.75), cell(30.75, 5.75)]
        self.flat = [cell(50.25, 5.25), cell(50.75, 5.25), cell(50.25, 5.75), cell(50.75, 5.75)]
        self.land = set(self.west + self.east + self.flat)
        aug, nov = MeasureTest.WET_AUG, MeasureTest.WET_NOV
        tenth = lambda v: [10 * x for x in v]
        self.tmp = {c: [260] * 12 for c in self.land}
        self.pre = {**{c: tenth(aug) for c in self.west}, **{c: tenth(nov) for c in self.east},
                    **{c: tenth(aug) for c in self.flat}}
        self.geo = {"features": [
            feat("ZZ-1", "ZZ", "West", [[square(10, 5, 11, 6)]], label=(10.5, 5.5)),
            feat("ZZ-2", "ZZ", "East", [[square(30, 5, 31, 6)]], label=(30.5, 5.5)),
            feat("ZZ-3", "ZZ", "Islet", [[square(70, 5, 70.2, 5.2)]], label=(70.1, 5.1)),
            feat("YY-1", "YY", "A", [[square(50, 5, 51, 5.5)]], label=(50.5, 5.25)),
            feat("YY-2", "YY", "B", [[square(50, 5.5, 51, 6)]], label=(50.5, 5.75))]}
        self.climate = {"places": {
            "ZZ": {"t": [260] * 12, "p": [round(sum(x) / 2) for x in zip(aug, nov)]},
            "YY": {"t": [260] * 12, "p": aug}}}
        self.patches = [mock.patch.object(br, "MIN_UNITS", 4), mock.patch.object(br, "REQUIRED", ("ZZ",)),
                        mock.patch.object(br, "MIN_COVERAGE", 0.5), mock.patch.object(br, "MIN_CELLS", 2)]
        for p in self.patches:
            p.start()
            self.addCleanup(p.stop)

    def readers(self, pre=None):
        pre = pre or self.pre
        out = []
        for var, vals in (("tmp", self.tmp), ("pre", pre)):
            for per in br.PERIODS:
                out.append((f"{var}.{per}", var, lambda vals=vals: grid_lines(vals)))
        return out

    def run_build(self, **kw):
        # Each decade file repeats the same year pattern, so the 30-year mean equals one year's.
        return br.build(self.places, kw.get("climate", self.climate), self.geo, self.land,
                        self.readers(kw.get("pre")), "4.10", "2026-04-09", "http://x/")

    def test_builds_the_country_with_two_climates_and_leaves_the_uniform_one_out(self):
        doc, report = self.run_build()
        self.assertEqual(list(doc["countries"]), ["ZZ"])
        zz = doc["countries"]["ZZ"]
        self.assertEqual(zz["default"], "country")
        self.assertEqual([z["id"] for z in zz["zones"]], ["W", "E"])
        west, east = zz["zones"]
        self.assertEqual(west["p"], MeasureTest.WET_AUG)
        self.assertEqual(east["p"], MeasureTest.WET_NOV)
        self.assertEqual(west["t"], [260] * 12)
        self.assertEqual(doc["asOf"], "2026-04-09")
        self.assertEqual(doc["schema"], 2)
        self.assertEqual((west["name"], west["names"]["de"], east["names"]["de"]), ("West", "Westen", "Osten"))
        self.assertTrue(any("zones per country" in line for line in report))

    def test_the_islet_joins_a_zone_without_changing_its_value(self):
        doc, _ = self.run_build()
        west, east = doc["countries"]["ZZ"]["zones"]
        # The islet has no cell centre of its own (it would take the nearest cell, wet in August) but
        # it sits next to the east; its zone's value is the east's cells alone, not an average with it.
        self.assertEqual([west["units"], east["units"]], [1, 2])
        self.assertEqual(east["p"], MeasureTest.WET_NOV)

    def test_every_zone_carries_an_outline_inside_the_box(self):
        doc, _ = self.run_build()
        zz = doc["countries"]["ZZ"]
        w, h = zz["box"]
        self.assertEqual(max(w, h), 1000)
        for z in zz["zones"]:
            self.assertTrue(z["rings"])
            for ring in z["rings"]:
                self.assertTrue(all(0 <= v <= 1000 for v in ring))

    def test_output_is_deterministic(self):
        a, _ = self.run_build()
        b, _ = self.run_build()
        self.assertEqual(br.serialise(a), br.serialise(b))

    def test_a_qualifying_country_without_a_country_row_is_left_out_not_fatal(self):
        # build_climate.py drops a country whose CRU-CY figure contradicts the grid (Nepal): it has
        # no climate.json row, and its regions must not ship with nothing to default to.
        with mock.patch.object(br, "REQUIRED", ()):
            climate = {"places": {"YY": self.climate["places"]["YY"]}}
            doc, report = self.run_build(climate=climate)
        self.assertNotIn("ZZ", doc["countries"])
        self.assertTrue(any("no country row" in l for l in report))

    def test_a_required_country_without_a_country_row_fails_the_build(self):
        climate = {"places": {"YY": self.climate["places"]["YY"]}}  # REQUIRED is ZZ here
        with self.assertRaisesRegex(br.BuildError, "no country row"):
            self.run_build(climate=climate)

    def test_the_file_carries_licence_uris_and_the_share_alike_statement(self):
        doc, _ = self.run_build()
        self.assertEqual(doc["licenceUri"]["ODbL"], "https://opendatacommons.org/licenses/odbl/1-0/")
        self.assertEqual(doc["licenceUri"]["DbCL"], "https://opendatacommons.org/licenses/dbcl/1-0/")
        self.assertIn("share-alike applies to the database", doc["attribution"])
        self.assertIn("Open Database License (database)", doc["licence"])

    def test_a_required_country_that_stops_qualifying_fails_the_build(self):
        with self.assertRaises(br.BuildError):
            self.run_build(pre={c: [x for x in self.pre[self.west[0]]] for c in self.land})

    def test_a_country_that_disagrees_with_climate_json_fails_when_required(self):
        bad = {"places": {**self.climate["places"], "ZZ": {"t": [100] * 12, "p": [60] * 12}}}
        with self.assertRaises(br.BuildError):
            self.run_build(climate=bad)

    def test_too_few_units_fails(self):
        with mock.patch.object(br, "MIN_UNITS", 50), self.assertRaises(br.BuildError):
            self.run_build()

    def test_low_coverage_fails(self):
        with mock.patch.object(br, "MIN_COVERAGE", 0.99), self.assertRaises(br.BuildError):
            br.build(self.places, self.climate, self.geo, self.land | {cell(100.25, 5.25)},
                     self.readers(), "4.10", "2026-04-09", "http://x/")


class WriteTest(unittest.TestCase):
    def test_failed_main_writes_nothing(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "out.json")
            with mock.patch("sys.stderr"):
                rc = br.main(["--out", out, "--cru-dir", os.path.join(d, "none"), "--as-of", "2026-01-01",
                              "--admin1", os.path.join(d, "none.json")])
            self.assertEqual(rc, 1)
            self.assertEqual(os.listdir(d), [])

    def test_atomic_write_replaces_the_file_and_leaves_no_temp(self):
        with tempfile.TemporaryDirectory() as d:
            p = os.path.join(d, "f.json")
            br.write_atomic(p, "old")
            br.write_atomic(p, "new")
            with open(p) as f:
                self.assertEqual(f.read(), "new")
            self.assertEqual(os.listdir(d), ["f.json"])


@unittest.skipUnless(os.path.exists(ASSET), "asset not generated yet")
class CommittedAssetTest(unittest.TestCase):
    def setUp(self):
        with open(ASSET, encoding="utf-8") as f:
            self.doc = json.load(f)

    def test_it_is_well_formed_and_small(self):
        self.assertLessEqual(os.path.getsize(ASSET), br.MAX_BYTES)
        self.assertEqual(self.doc["schema"], br.SCHEMA)
        br.sanity_doc(self.doc)
        with open(ASSET, encoding="utf-8") as f:
            self.assertEqual(f.read(), br.serialise(self.doc))

    def test_every_country_has_a_climate_json_row_to_default_to(self):
        with open(os.path.join(os.path.dirname(ASSET), "climate.json"), encoding="utf-8") as f:
            places = json.load(f)["places"]
        for code, c in self.doc["countries"].items():
            self.assertIn(code, places)
            self.assertEqual(c["default"], "country")

    def test_thailand_reads_north_central_south(self):
        self.assertEqual([z["id"] for z in self.doc["countries"]["TH"]["zones"]], ["N", "C", "S"])


if __name__ == "__main__":
    unittest.main()
