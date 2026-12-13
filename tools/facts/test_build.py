import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import build_facts as b  # noqa: E402
import sources as s  # noqa: E402
from test_sources import FakeHolidays  # noqa: E402

PLACES = [{"code": c, "name": n, "sovereign": sv} for c, n, sv in [
    ("DE", "Germany", "Germany"), ("FR", "France", "France"), ("GF", "French Guiana", "France"),
    ("BL", "Saint Barthelemy", "France"), ("MF", "Saint Martin", "France"), ("WF", "Wallis", "France"),
    ("FI", "Finland", "Finland"), ("AX", "Aland", "Finland"), ("NO", "Norway", "Norway"), ("SJ", "Svalbard", "Norway"),
    ("AU", "Australia", "Australia"), ("CX", "Christmas Island", "Australia"), ("XN", "Custom", "Custom"),
    ("BR", "Brazil", "Brazil"), ("ZA", "South Africa", "South Africa")]]
LOW = {k: 1 for k in b.FLOORS}


def sparql(*pairs):
    out = []
    for iso, v, *use in pairs:
        uri = v.startswith("Q")
        row = {"iso": {"value": iso}, "v": {"type": "uri" if uri else "literal",
                                             "value": ("http://www.wikidata.org/entity/" if uri else "") + v}}
        if use:
            row["use"] = {"type": "uri", "value": "http://www.wikidata.org/entity/" + use[0]}
        out.append(row)
    return json.dumps({"results": {"bindings": out}}).encode()


def inputs(**over):
    raw = {
        "tzversion": b"2026f\n",
        "zone": b"DE\t+5230+01322\tEurope/Berlin\nFR\t+4852+00220\tEurope/Paris\nGF\t+0456-05220\tAmerica/Cayenne\n",
        "cldrpkg": b'{"version":"49.0.0"}',
        "currency": json.dumps({"supplemental": {"currencyData": {"region": {
            "DE": [{"EUR": {"_from": "1999"}}], "FR": [{"EUR": {"_from": "1999"}}]}}}}).encode(),
        "territory": json.dumps({"supplemental": {"territoryInfo": {
            "DE": {"languagePopulation": {"de": {"_populationPercent": "95", "_officialStatus": "official"}}}}}}).encode(),
        "six": ("<r>" + "".join(f"<e><Ccy>{c}</Ccy></e>" for c in ["EUR"] + [f"A{i:02d}" for i in range(110)]) + "</r>").encode(),
        "emergency": sparql(("DE", "112"), ("DE", "110"), ("FR", "112"), ("FR", "15"), ("FI", "112")),
        "plugs": sparql(("DE", "Q1378312"), ("DE", "Q1123613")),
        "driving": sparql(("DE", "Q14565199")),
        "calling": sparql(("FI", "358"), ("NO", "47"), ("AU", "61"), ("DE", "49")),
    }
    raw.update(over)
    return raw


class BuildTests(unittest.TestCase):
    def build(self, raw=None, previous=None, floors=LOW):
        return b.build(PLACES, raw or inputs(), "2026-12-11", previous, FakeHolidays, floors)

    def test_every_field_carries_source_and_as_of_and_nothing_is_defaulted(self):
        doc, _, _, _ = self.build()
        for cc, fields in doc["places"].items():
            for name, f in fields.items():
                self.assertTrue(f["s"] in doc["sources"] and f["a"], (cc, name))
        self.assertEqual(set(doc["places"]["XN"]), {"holidays"})  # only what a source gave: no zone, no currency
        self.assertNotIn("currencies", doc["places"]["GF"])
        self.assertEqual(doc["holidayYears"], [2026, 2027])
        self.assertEqual(set(doc["places"]["DE"]["holidays"]["v"]["years"]), {"2026", "2027"})

    def test_a_territory_inherits_only_where_the_table_says_and_is_flagged(self):
        doc, _, _, _ = self.build()
        p = doc["places"]
        self.assertEqual(p["BL"]["emergency"], {"v": ["112", "15"], "s": "wd", "a": "2026-12-11", "from": "FR"})
        self.assertEqual(p["AX"]["callingCodes"]["from"], "FI")
        self.assertEqual(p["SJ"]["callingCodes"]["v"], ["+47"])
        self.assertEqual(p["CX"]["callingCodes"]["v"], ["+61"])
        self.assertNotIn("plugs", p["GF"])       # plugs never inherit
        self.assertNotIn("driving", p.get("GF", {}))
        self.assertNotIn("emergency", p.get("XN", {}))

    def test_roles_follow_the_exact_number_and_are_inherited_with_it(self):
        raw = inputs(emergency=sparql(("FR", "112"), ("FR", "15", "Q860447"), ("FR", "17", "Q35535"), ("FR", "17", "Q204310"),
                                      ("FR", "18", "Q6498663"), ("FR", "18", "Q860447"), ("FR", "114", "Q114953"),
                                      ("DE", "112"), ("FI", "112", "Q5070802")))
        doc, _, _, _ = self.build(raw)
        p = doc["places"]
        self.assertEqual(p["FR"]["emergency"]["v"], ["112", "114", "15", "17", "18"])
        self.assertEqual(p["FR"]["emergency"]["roles"], {"15": ["ambulance"], "17": ["police"], "18": ["ambulance", "fire"]})
        self.assertEqual(p["BL"]["emergency"]["roles"], p["FR"]["emergency"]["roles"])
        self.assertNotIn("roles", p["DE"]["emergency"])   # nothing labelled: the shape is exactly today's
        self.assertNotIn("roles", p["FI"]["emergency"])   # a non-whitelisted qualifier is ignored
        lab, tot, cty = b.role_stats(doc)
        self.assertEqual((lab, cty), (15, 5))   # FR and its four inheriting territories, 3 labelled numbers each

    def test_a_changed_role_against_the_previous_file_holds_the_run(self):
        prev, _, _, _ = self.build(inputs(emergency=sparql(("DE", "110", "Q35535"), ("DE", "112"), ("FR", "15"), ("FI", "112"))))
        raw = inputs(emergency=sparql(("DE", "110", "Q6498663"), ("DE", "112"), ("FR", "15"), ("FI", "112")))
        _, _, findings, _ = self.build(raw, previous=prev)
        self.assertTrue(any("emergency changed" in f for f in findings))

    def test_own_value_wins_over_inheritance(self):
        raw = inputs(emergency=sparql(("FR", "112"), ("GF", "17")))
        doc, _, _, _ = self.build(raw)
        self.assertEqual(doc["places"]["GF"]["emergency"]["v"], ["17"])
        self.assertNotIn("from", doc["places"]["GF"]["emergency"])
        self.assertEqual(doc["places"]["BL"]["emergency"]["from"], "FR")

    def test_a_currency_missing_from_iso_4217_holds_the_run(self):
        raw = inputs(currency=json.dumps({"supplemental": {"currencyData": {"region": {"DE": [{"QQQ": {"_from": "1999"}}]}}}}).encode())
        _, _, findings, _ = self.build(raw)
        self.assertTrue(any("QQQ" in f and f.startswith("WARNING: gate:") for f in findings))

    def test_a_changed_plug_against_the_previous_file_holds_the_run(self):
        prev, _, _, _ = self.build()
        raw = inputs(plugs=sparql(("DE", "Q1378312")))
        _, _, findings, _ = self.build(raw, previous=prev)
        self.assertTrue(any("plugs changed" in f for f in findings))

    def test_the_plug_override_fills_br_and_za_only_where_wikidata_gave_nothing(self):
        doc, _, _, _ = self.build()
        p = doc["places"]
        self.assertEqual(p["BR"]["plugs"], {"v": ["C", "N"], "s": "std", "a": "2026-12-11"})
        self.assertEqual(p["ZA"]["plugs"]["v"], ["C", "M", "N"])
        self.assertEqual(p["DE"]["plugs"]["s"], "wd")  # not overridden

    def test_a_mapped_wikidata_plug_beats_the_override_and_is_not_stacked(self):
        doc, _, _, _ = self.build(inputs(plugs=sparql(("DE", "Q1378312"), ("BR", "Q1123613"))))
        self.assertEqual(doc["places"]["BR"]["plugs"], {"v": ["F"], "s": "wd", "a": "2026-12-11"})
        self.assertEqual(doc["places"]["ZA"]["plugs"]["s"], "std")

    def test_a_rerun_on_the_same_inputs_has_no_findings(self):
        prev, _, _, _ = self.build()
        _, _, findings, _ = self.build(previous=prev)
        self.assertEqual(findings, [])

    def test_implausibly_low_coverage_refuses_instead_of_writing(self):
        with self.assertRaises(s.SourceError):
            self.build(floors=b.FLOORS)

    def test_an_inheritance_that_places_json_contradicts_refuses(self):
        places = [dict(p, sovereign="Elsewhere") if p["code"] == "AX" else p for p in PLACES]
        with self.assertRaises(s.SourceError):
            b.check_inheritance(places)

    def test_the_real_places_json_agrees_with_the_inheritance_table(self):
        path = Path(__file__).resolve().parents[2] / "app/src/main/assets/places.json"
        b.check_inheritance(json.loads(path.read_text(encoding="utf-8")))


class MainTests(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.src = self.tmp / "src"
        self.src.mkdir()
        for k, v in inputs().items():
            (self.src / b.SOURCE_FILES[k]).write_bytes(v)
        (self.tmp / "places.json").write_text(json.dumps(PLACES))

    def run_main(self, *extra):
        argv = ["--places", str(self.tmp / "places.json"), "--out", str(self.tmp / "facts.json"),
                "--hold-out", str(self.tmp / "hold.txt"), "--today", "2026-12-11", "--source", str(self.src), *extra]
        with mock.patch.dict(sys.modules, {"holidays": FakeHolidays}), mock.patch.object(b, "FLOORS", LOW):
            return b.main(argv)

    def test_first_run_writes_the_file_and_the_hold_marker_and_exits_3(self):
        self.assertEqual(self.run_main(), 3)
        self.assertTrue((self.tmp / "facts.json").is_file())
        self.assertIn("first publication", (self.tmp / "hold.txt").read_text())

    def test_second_run_against_its_own_output_exits_0_and_clears_a_stale_marker(self):
        self.run_main()
        self.assertEqual(self.run_main(), 0)
        self.assertFalse((self.tmp / "hold.txt").exists())

    def test_an_unreachable_source_writes_nothing_and_exits_1(self):
        (self.src / "P2852.json").unlink()
        self.assertEqual(self.run_main(), 1)
        self.assertFalse((self.tmp / "facts.json").exists())

    def test_an_unreadable_previous_file_refuses(self):
        (self.tmp / "facts.json").write_text("{not json")
        self.assertEqual(self.run_main(), 1)


if __name__ == "__main__":
    unittest.main()
