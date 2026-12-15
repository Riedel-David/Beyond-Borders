import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gate  # noqa: E402


def doc(**fields):
    """doc(plugs={"DE": ["C"]}, ...) -> a facts document."""
    places = {}
    for name, per in fields.items():
        for cc, v in per.items():
            places.setdefault(cc, {})[name] = {"v": v, "s": "wd", "a": "2026-12-01"}
    return {"places": places}


class GateTests(unittest.TestCase):
    def test_no_previous_file_always_asks_for_review(self):
        self.assertEqual(len(gate.check(None, doc(plugs={"DE": ["C"]}))), 1)

    def test_identical_data_passes(self):
        d = doc(driving={"DE": "right"}, plugs={"DE": ["C"]})
        self.assertEqual(gate.check(d, d), [])

    def test_a_changed_plug_holds(self):
        self.assertEqual(len(gate.check(doc(plugs={"DE": ["C"]}), doc(plugs={"DE": ["F"]}))), 1)

    def test_a_plug_where_there_was_none_passes_and_a_removed_one_holds(self):
        self.assertEqual(gate.check(doc(plugs={"DE": ["C"]}), doc(plugs={"DE": ["C"], "FR": ["E"]})), [])
        r = gate.check(doc(plugs={"DE": ["C"], "FR": ["E"]}), doc(plugs={"DE": ["C"]}))
        self.assertEqual(len(r), 1)
        self.assertTrue(r[0].startswith("WARNING: gate: plugs changed or removed"))

    def test_a_flipped_driving_side_holds_like_a_plug(self):
        r = gate.check(doc(driving={"GB": "left"}), doc(driving={"GB": "right"}))
        self.assertEqual(len(r), 1)
        self.assertTrue(r[0].startswith("WARNING: gate: driving changed or removed"))

    def test_a_driving_side_where_there_was_none_passes(self):
        self.assertEqual(gate.check(doc(driving={"GB": "left"}), doc(driving={"GB": "left", "IE": "left"})), [])

    def test_six_countries_changing_plugs_hold_on_the_count_too(self):
        base = {c: ["C"] for c in "ABCDEF"}
        r = gate.check(doc(plugs=base), doc(plugs={c: ["F"] for c in "ABCDEF"}))
        self.assertTrue(any("6 countries" in l for l in r))

    def test_coverage_dropping_by_four_adds_a_coverage_finding(self):
        base = {c: "right" for c in "ABCDEFG"}
        r = gate.check(doc(driving=base), doc(driving={c: "right" for c in "ABC"}))
        self.assertTrue(any("coverage dropped by 4" in l for l in r))
        r = gate.check(doc(driving=base), doc(driving={c: "right" for c in "ABCD"}))
        self.assertFalse(any("coverage dropped" in l for l in r))

    def test_changes_to_other_sources_do_not_count(self):
        old, new = doc(plugs={"DE": ["C"]}), doc(plugs={"DE": ["C"]})
        new["places"]["DE"]["currencies"] = {"v": ["EUR"], "s": "cldr", "a": "49"}
        self.assertEqual(gate.check(old, new), [])


if __name__ == "__main__":
    unittest.main()
