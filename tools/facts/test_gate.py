import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import gate  # noqa: E402


def with_roles(d, cc, roles):
    d["places"][cc]["emergency"]["roles"] = roles
    return d


def doc(**fields):
    """doc(emergency={"DE": ["112"]}, ...) -> a facts document."""
    places = {}
    for name, per in fields.items():
        for cc, v in per.items():
            places.setdefault(cc, {})[name] = {"v": v, "s": "wd", "a": "2026-12-01"}
    return {"places": places}


class GateTests(unittest.TestCase):
    def test_no_previous_file_always_asks_for_review(self):
        self.assertEqual(len(gate.check(None, doc(emergency={"DE": ["112"]}))), 1)

    def test_identical_data_passes(self):
        d = doc(emergency={"DE": ["112"]}, plugs={"DE": ["C"]})
        self.assertEqual(gate.check(d, d), [])

    def test_a_changed_emergency_number_holds(self):
        r = gate.check(doc(emergency={"DE": ["112"]}), doc(emergency={"DE": ["112", "110"]}))
        self.assertEqual(len(r), 1)
        self.assertIn("emergency", r[0])
        self.assertTrue(r[0].startswith("WARNING: gate:"))

    def test_a_changed_added_or_removed_role_holds_like_a_changed_number(self):
        def d(roles):
            return with_roles(doc(emergency={"CH": ["112", "117"]}), "CH", roles) if roles else doc(emergency={"CH": ["112", "117"]})
        same = gate.check(d({"117": ["police"]}), d({"117": ["police"]}))
        self.assertEqual(same, [])
        for old, new in [({"117": ["police"]}, {"117": ["fire"]}), ({"117": ["police"]}, None),
                         (None, {"117": ["police"]}), ({"117": ["police"]}, {"117": ["fire", "police"]})]:
            r = gate.check(d(old), d(new))
            self.assertEqual(len(r), 1, (old, new))
            self.assertIn("emergency changed", r[0])

    def test_a_changed_plug_holds(self):
        self.assertEqual(len(gate.check(doc(plugs={"DE": ["C"]}), doc(plugs={"DE": ["F"]}))), 1)

    def test_an_emergency_number_where_there_was_none_passes(self):
        self.assertEqual(gate.check(doc(emergency={"DE": ["112"]}), doc(emergency={"DE": ["112"], "FR": ["15"]})), [])

    def test_a_removed_emergency_number_holds(self):
        self.assertTrue(gate.check(doc(emergency={"DE": ["112"], "FR": ["15"]}), doc(emergency={"DE": ["112"]})))

    def test_six_countries_changing_driving_side_hold_but_five_do_not(self):
        base = {c: "right" for c in "ABCDEF"}
        flip = lambda n: {c: ("left" if i < n else "right") for i, c in enumerate("ABCDEF")}  # noqa: E731
        self.assertEqual(gate.check(doc(driving=base), doc(driving=flip(5))), [])
        r = gate.check(doc(driving=base), doc(driving=flip(6)))
        self.assertEqual(len(r), 1)
        self.assertIn("6 countries", r[0])

    def test_coverage_dropping_by_four_holds_and_by_three_does_not(self):
        base = {c: ["+1"] for c in "ABCDEFG"}
        self.assertEqual(gate.check(doc(callingCodes=base), doc(callingCodes={c: ["+1"] for c in "ABCD"})), [])
        r = gate.check(doc(callingCodes=base), doc(callingCodes={c: ["+1"] for c in "ABC"}))
        self.assertTrue(any("coverage dropped by 4" in l for l in r))

    def test_changes_to_other_sources_do_not_count(self):
        old, new = doc(emergency={"DE": ["112"]}), doc(emergency={"DE": ["112"]})
        new["places"]["DE"]["currencies"] = {"v": ["EUR"], "s": "cldr", "a": "49"}
        self.assertEqual(gate.check(old, new), [])


if __name__ == "__main__":
    unittest.main()
