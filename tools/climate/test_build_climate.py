"""Host tests for build_climate.py: a fake CRU server, no network."""
import json
import os
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import build_climate as bc  # noqa: E402

ROOT = bc.ROOT_URL
TS = ROOT + "cru_ts_4.10/"
CRUCY = "crucy.2606161920.v4.10"
BASE = f"{TS}{CRUCY}/countries/"

HEAD = {
    "tmp": "Country = {n:<20}: parameter = Mean Temperature               : Units = degrees Celsius",
    "pre": "Country = {n:<20}: parameter = Precipitation                  : Units = millimetres",
}


def per_text(name, var, monthly, first=1901, last=2025, hole=None):
    """A CRU-CY file whose every year has the same twelve values (the 1991-2020 mean is then
    exactly them); hole=(year, month) writes -999 there."""
    lines = ["Climatic Research Unit Country File created on Tue 16 Jun 19:20:14 BST 2026",
             HEAD[var].format(n=name),
             "Period = 1901.2025 : missing value = -999.0 : format = (i5,17f8.1)",
             " YEAR     JAN     FEB     MAR     APR     MAY     JUN     JUL     AUG     SEP     OCT"
             "     NOV     DEC     MAM     JJA     SON     DJF     ANN"]
    for y in range(first, last + 1):
        vals = list(monthly)
        if hole and hole[0] == y:
            vals[hole[1]] = -999.0
        cells = vals + [0.0] * 5
        lines.append(f"{y:5d}" + "".join(f"{v:8.1f}" for v in cells))
    return "\n".join(lines) + "\n"


# r3 audit values for the three spot-check countries; the rest are plain.
TH_T = [24.3, 25.9, 28.0, 29.3, 28.8, 28.2, 27.7, 27.5, 27.2, 26.7, 25.7, 24.1]
TH_P = [26, 19, 49, 93, 192, 215, 226, 276, 264, 165, 85, 46]
NO_T = [-4.7, -4.9, -2.8, 1.0, 5.4, 9.3, 12.2, 11.5, 7.7, 2.8, -1.3, -3.6]
NO_P = [115, 92, 88, 65, 67, 82, 91, 109, 115, 131, 114, 127]
MA_T = [10.0, 11.5, 14.2, 16.1, 19.4, 23.1, 26.2, 26.3, 22.9, 19.1, 14.5, 11.2]
MA_P = [42, 38, 41, 30, 19, 6, 3, 7, 17, 36, 43, 50]
PLAIN_T = [15.0] * 12
PLAIN_P = [50.0] * 12

PLACES = [
    {"code": "TH", "name": "Thailand", "areaKm2": 516669, "bbox": [97.3, 5.6, 105.6, 20.5]},
    {"code": "NO", "name": "Norway", "areaKm2": 313760, "bbox": [4.6, 57.9, 31.1, 71.2]},
    {"code": "MA", "name": "Morocco", "areaKm2": 593815, "bbox": [-13.2, 27.6, -1.0, 35.9]},
    {"code": "US", "name": "United States", "areaKm2": 9448205, "bbox": [-171.8, 18.9, -66.9, 71.4]},
    {"code": "CL", "name": "Chile", "areaKm2": 735714, "bbox": [-75.6, -55.9, -66.4, -17.5]},
    {"code": "AD", "name": "Andorra", "areaKm2": 452, "bbox": [1.4, 42.4, 1.8, 42.7]},
    {"code": "VA", "name": "Vatican City", "areaKm2": 0, "bbox": [12.4, 41.9, 12.5, 41.9]},
]
SERIES = {
    "Thailand": (TH_T, TH_P), "Norway": (NO_T, NO_P), "Morocco": (MA_T, MA_P),
    "USA": (PLAIN_T, PLAIN_P), "Chile": (PLAIN_T, PLAIN_P), "Andorra": (PLAIN_T, PLAIN_P),
}
# Test mapping: the real map restricted to the fixture (the module-level maps are the real ones).
EXTRA_LISTED = ["all", "Hawaii", "Zzz_New_Entry"]


def index(names, var):
    links = "".join(f'<a href="crucy.v4.10.1901.2025.{n}.{var}.per">x</a>\n' for n in names)
    return f'<html><a href="https://example.org/">u</a>\n{links}</html>'


class FakeCru:
    def __init__(self, series=None, drop=None, extra=EXTRA_LISTED, hole=None, versions=("4.09", "4.10"),
                 crucy=(CRUCY, "crucy.2501010000.v4.10")):
        self.series = dict(series or SERIES)
        self.drop = drop
        self.extra = extra
        self.hole = hole
        self.versions = versions
        self.crucy = crucy
        self.calls = []

    def __call__(self, url):
        self.calls.append(url)
        if url == ROOT:
            return "".join(f'<a href="cru_ts_{v}">v</a>\n<a href="https://x/">z</a>' for v in self.versions)
        if url == TS:
            return "".join(f'<a href="{c}">c</a>' for c in self.crucy)
        for var in ("tmp", "pre"):
            if url == f"{BASE}{var}/":
                names = [n for n in self.series if n != self.drop] + list(self.extra)
                return index(names, var)
            pre = f"{BASE}{var}/crucy.v4.10.1901.2025."
            if url.startswith(pre):
                name = url[len(pre):-len(f".{var}.per")]
                t, p = self.series[name]
                return per_text(name, var, t if var == "tmp" else p, hole=self.hole)
        raise AssertionError("unexpected url " + url)


def grid_like(series=None, **override):
    """The grid agrees with every CRU-CY row exactly; override replaces one code's (t C, p mm)."""
    names = {n: c for n, c in bc.NAME_TO_CODE.items() if n in SERIES}
    out = {}
    for name, (t, p) in (series or SERIES).items():
        out[names[name]] = {"t": sum(t) / 12, "p": float(sum(p)), "cells": 9}
    for code, (t, p) in override.items():
        out[code] = {"t": t, "p": p, "cells": 9}
    return out


# the real name map, narrowed to what the fixture serves, so check_mapping's gates run for real
def build(fake=None, places=PLACES, spot=bc.SPOT_CHECKS, min_places=3, grid=None, required=(),
          max_dropped=bc.MAX_DROPPED, min_checked=3):
    fake = fake or FakeCru()
    saved = (bc.MIN_PLACES, bc.NAME_TO_CODE, bc.ABSENT_PLACES, bc.REQUIRED, bc.MAX_DROPPED, bc.MIN_CHECKED)
    bc.MIN_PLACES = min_places
    bc.NAME_TO_CODE = {n: c for n, c in saved[1].items() if n in SERIES}
    bc.ABSENT_PLACES = {"VA": "Vatican City"}
    bc.REQUIRED, bc.MAX_DROPPED, bc.MIN_CHECKED = required, max_dropped, min_checked
    try:
        return bc.build(places, grid if grid is not None else grid_like(), fake, spot_checks=spot)
    finally:
        (bc.MIN_PLACES, bc.NAME_TO_CODE, bc.ABSENT_PLACES, bc.REQUIRED, bc.MAX_DROPPED,
         bc.MIN_CHECKED) = saved


class DiscoverTest(unittest.TestCase):
    def test_picks_the_newest_version_and_the_latest_crucy_directory(self):
        version, stamp, base = bc.discover(FakeCru())
        self.assertEqual((version, stamp, base), ("4.10", "2606161920", BASE))

    def test_numeric_version_order_not_text_order(self):
        v, _, _ = bc.discover(FakeCru(versions=("4.9", "4.10")))
        self.assertEqual(v, "4.10")

    def test_no_directories_fails(self):
        with self.assertRaises(bc.BuildError):
            bc.discover(lambda url: "<html></html>")

    def test_stamp_is_read_as_a_date(self):
        self.assertEqual(bc.stamp_to_date("2606161920"), "2026-06-16")
        with self.assertRaises(bc.BuildError):
            bc.stamp_to_date("2613991920")


class ParseTest(unittest.TestCase):
    def test_normals_are_the_mean_of_the_thirty_years(self):
        years = bc.parse_per(per_text("Thailand", "tmp", TH_T), "Mean Temperature", "t")
        self.assertEqual(len(years), 125)
        self.assertEqual([round(v, 1) for v in bc.normals(years, "t")], TH_T)

    def test_window_is_1991_to_2020_only(self):
        text = per_text("X", "tmp", [10.0] * 12)
        years = bc.parse_per(text, "Mean Temperature", "x")
        for y in list(years):
            if y < 1991 or y > 2020:
                years[y] = [99.0] * 12  # would wreck the mean if it leaked in
        self.assertEqual(bc.normals(years, "x"), [10.0] * 12)

    def test_a_missing_value_in_the_window_fails(self):
        years = bc.parse_per(per_text("X", "tmp", [10.0] * 12, hole=(2005, 3)), "Mean Temperature", "x")
        with self.assertRaises(bc.BuildError):
            bc.normals(years, "x")

    def test_a_missing_value_outside_the_window_is_harmless(self):
        years = bc.parse_per(per_text("X", "tmp", [10.0] * 12, hole=(1950, 3)), "Mean Temperature", "x")
        self.assertEqual(bc.normals(years, "x")[3], 10.0)

    def test_a_series_ending_before_2020_fails(self):
        years = bc.parse_per(per_text("X", "tmp", [10.0] * 12, last=2015), "Mean Temperature", "x")
        with self.assertRaises(bc.BuildError):
            bc.normals(years, "x")

    def test_wrong_parameter_or_layout_fails(self):
        with self.assertRaises(bc.BuildError):
            bc.parse_per(per_text("X", "pre", [1.0] * 12), "Mean Temperature", "x")
        with self.assertRaises(bc.BuildError):
            bc.parse_per("garbage\n", "Mean Temperature", "x")
        bad = per_text("X", "tmp", [1.0] * 12).replace(" JAN ", " FEB ", 1)
        with self.assertRaises(bc.BuildError):
            bc.parse_per(bad, "Mean Temperature", "x")


class BuildTest(unittest.TestCase):
    def test_builds_rounded_integers_in_tenths_and_millimetres(self):
        doc, report = build()
        th = doc["places"]["TH"]
        self.assertEqual(th["t"], [round(v * 10) for v in TH_T])
        self.assertEqual(th["p"], TH_P)
        self.assertTrue(all(isinstance(v, int) for v in th["t"] + th["p"]))
        self.assertEqual((doc["schema"], doc["asOf"], doc["source"]["period"]), (1, "2026-06-16", "1991-2020"))
        self.assertIn("Climatic Research Unit, University of East Anglia", doc["attribution"])

    def test_places_without_a_cru_file_stay_absent(self):
        doc, report = build()
        self.assertNotIn("VA", doc["places"])
        self.assertTrue(any("places with data: 6 of 7" in l for l in report))


    def test_unmapped_cru_entries_are_reported_not_fatal(self):
        _, report = build()
        warn = [l for l in report if l.startswith("WARNING")]
        self.assertEqual(len(warn), 1)
        self.assertIn("Zzz_New_Entry", warn[0])
        self.assertNotIn("Hawaii", warn[0])  # deliberately unused entries are not noise

    def test_region_varies_flags_large_or_long_countries_only(self):
        doc, _ = build()
        flagged = {c for c, r in doc["places"].items() if r.get("regionVaries")}
        self.assertEqual(flagged, {"US", "CL"})  # by area, and by 38 degrees of latitude
        self.assertNotIn("regionVaries", doc["places"]["TH"])

    def test_output_is_deterministic_and_compact(self):
        a = bc.serialise(build()[0])
        b = bc.serialise(build()[0])
        self.assertEqual(a, b)
        self.assertNotIn(" ", a.split('"places":')[1].split('},"schema"')[0])
        json.loads(a)

    def test_a_mapped_name_that_disappears_fails(self):
        with self.assertRaisesRegex(bc.BuildError, "Thailand"):
            build(FakeCru(drop="Thailand"))

    def test_a_new_place_without_a_decision_fails(self):
        places = PLACES + [{"code": "ZZ", "name": "Newland", "areaKm2": 10, "bbox": [0, 0, 1, 1]}]
        with self.assertRaisesRegex(bc.BuildError, "ZZ"):
            build(places=places)

    def test_a_hole_in_the_window_fails_the_whole_build(self):
        with self.assertRaises(bc.BuildError):
            build(FakeCru(hole=(2000, 0)))

    def test_spot_check_catches_a_shifted_series(self):
        shifted = dict(SERIES, Thailand=(TH_T[6:] + TH_T[:6], TH_P))
        with self.assertRaisesRegex(bc.BuildError, "spot check"):
            build(FakeCru(series=shifted))

    def test_implausible_temperature_fails(self):
        hot = dict(SERIES, Andorra=([80.0] * 12, PLAIN_P))
        with self.assertRaisesRegex(bc.BuildError, "temperature"):
            build(FakeCru(series=hot))

    def test_implausible_precipitation_fails(self):
        wet = dict(SERIES, Andorra=(PLAIN_T, [5000.0] * 12))
        with self.assertRaisesRegex(bc.BuildError, "precipitation"):
            build(FakeCru(series=wet))

    def test_too_few_places_fails(self):
        with self.assertRaisesRegex(bc.BuildError, "only"):
            build(min_places=50)


class GridCheckTest(unittest.TestCase):
    """The agreement check against the CRU TS grid: drops, keeps, and fails closed."""

    def test_a_country_that_disagrees_by_more_than_two_degrees_is_dropped_and_reported(self):
        doc, report = build(grid=grid_like(AD=(15.0 + 2.5, 600.0)))
        self.assertNotIn("AD", doc["places"])
        self.assertEqual(set(doc["places"]), {"TH", "NO", "MA", "US", "CL"})
        line = [l for l in report if "dropped: disagrees with the grid" in l]
        self.assertEqual(len(line), 1)
        self.assertTrue(line[0].startswith("WARNING"))  # the workflow lifts WARNING lines into the summary
        self.assertIn("AD CRU-CY 15.0 C / 600 mm, grid 17.5 C / 600 mm", line[0])

    def test_agreeing_countries_are_all_kept_and_two_degrees_exactly_is_kept(self):
        doc, report = build(grid=grid_like(AD=(17.0, 600.0)))
        self.assertEqual(set(doc["places"]), {"TH", "NO", "MA", "US", "CL", "AD"})
        self.assertFalse(any("dropped: disagrees" in l for l in report))

    def test_a_rainfall_gap_alone_never_drops_a_country(self):
        kept, _ = build(grid=grid_like(AD=(15.0, 1500.0)))   # grid 2.5x the row's 600 mm
        self.assertIn("AD", kept["places"])

    def test_a_dropped_country_is_dropped_whole_the_others_are_untouched(self):
        with_ad, _ = build()
        without, _ = build(grid=grid_like(AD=(30.0, 600.0)))
        for code in without["places"]:
            self.assertEqual(without["places"][code], with_ad["places"][code])

    def test_a_required_country_that_would_be_dropped_fails_the_build(self):
        with self.assertRaisesRegex(bc.BuildError, "required.*AD"):
            build(grid=grid_like(AD=(30.0, 600.0)), required=("AD",))

    def test_more_dropped_countries_than_allowed_fails_the_build(self):
        two = grid_like(AD=(30.0, 600.0), US=(30.0, 600.0))
        with self.assertRaisesRegex(bc.BuildError, "broken join"):
            build(grid=two, max_dropped=1)
        doc, _ = build(grid=two, max_dropped=2)
        self.assertEqual(set(doc["places"]), {"TH", "NO", "MA", "CL"})

    def test_a_check_that_could_not_run_fails_the_build(self):
        with self.assertRaisesRegex(bc.BuildError, "grid check ran on only 0"):
            build(grid={"XX": {"t": 1.0, "p": 1.0, "cells": 1}})

    def test_a_country_with_no_grid_cell_is_kept_and_listed_as_unchecked(self):
        grid = grid_like()
        del grid["AD"]
        doc, report = build(grid=grid)
        self.assertIn("AD", doc["places"])
        self.assertTrue(any("kept, unchecked): AD" in l for l in report))

    def test_the_shipped_limits(self):
        self.assertEqual(bc.MAX_DROPPED, 6)
        self.assertEqual(set(bc.REQUIRED), {"TH", "VN", "CL", "US", "RU", "BR", "AU", "IN", "CN", "ID", "MX",
                                             "CA", "ZA", "KE", "MY", "DE", "FR", "GB", "JP", "NO", "MA"})
        self.assertNotIn("NP", bc.REQUIRED)
        self.assertNotIn("BT", bc.REQUIRED)

    def test_main_writes_nothing_when_the_grid_cannot_be_fetched(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "climate.json")
            with open(out, "w") as f:
                f.write("old")
            with open(os.path.join(d, "places.json"), "w") as f:
                json.dump(PLACES, f)
            def down(url, ua, retries=3):
                raise bc.BuildError("download failed: " + url)
            with mock.patch.object(bc.cg, "http_open", down), mock.patch("sys.stderr"):
                rc = bc.main(["--out", out, "--places", os.path.join(d, "places.json"),
                              "--cache-dir", os.path.join(d, "cache")])
            self.assertEqual(rc, 1)
            with open(out) as f:
                self.assertEqual(f.read(), "old")
            self.assertFalse(os.path.exists(out + ".tmp"))


class LicenceTest(unittest.TestCase):
    def test_the_file_names_its_licences_by_uri_and_says_share_alike_applies(self):
        doc, _ = build()
        self.assertEqual(doc["licenceUri"], {"ODbL": "https://opendatacommons.org/licenses/odbl/1-0/",
                                             "DbCL": "https://opendatacommons.org/licenses/dbcl/1-0/"})
        self.assertIn("share-alike applies to the database", doc["attribution"])
        self.assertIn("Climatic Research Unit, University of East Anglia", doc["attribution"])
        self.assertIn("Open Database License (database)", doc["licence"])  # existing key unchanged


class RealMapTest(unittest.TestCase):
    """The shipped name map against the shipped places.json, offline."""

    @classmethod
    def setUpClass(cls):
        path = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..",
                            "app", "src", "main", "assets", "places.json")
        with open(path, encoding="utf-8") as f:
            cls.places = json.load(f)

    def test_every_place_is_mapped_or_explicitly_absent(self):
        codes = {p["code"] for p in self.places}
        mapped = set(bc.NAME_TO_CODE.values())
        self.assertEqual(codes - mapped - set(bc.ABSENT_PLACES), set())
        self.assertEqual(mapped & set(bc.ABSENT_PLACES), set())
        self.assertEqual((mapped | set(bc.ABSENT_PLACES)) - codes, set())

    def test_no_name_is_both_mapped_and_unused(self):
        self.assertEqual(set(bc.NAME_TO_CODE) & set(bc.NOT_USED), set())

    def test_big_countries_are_flagged_and_compact_ones_are_not(self):
        flagged = {p["code"] for p in self.places if bc.region_varies(p)}
        for code in ("US", "RU", "AU", "BR", "CA", "CN", "IN", "CL"):
            self.assertIn(code, flagged)
        for code in ("TH", "NO", "MA", "DE", "GB", "JP"):
            self.assertNotIn(code, flagged)


class WriteTest(unittest.TestCase):
    def test_a_failed_build_leaves_the_existing_file_alone(self):
        with tempfile.TemporaryDirectory() as d:
            out = os.path.join(d, "climate.json")
            with open(out, "w") as f:
                f.write("old")
            # main() reads places and then downloads; an unreadable places file fails first.
            rc = bc.main(["--out", out, "--places", os.path.join(d, "missing.json")])
            self.assertEqual(rc, 1)
            with open(out) as f:
                self.assertEqual(f.read(), "old")
            self.assertEqual(os.listdir(d), ["climate.json"])


if __name__ == "__main__":
    unittest.main()
