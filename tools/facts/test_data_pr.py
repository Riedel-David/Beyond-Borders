import copy
import importlib.util
import sys
import unittest
from datetime import datetime, timezone
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import data_pr as d  # noqa: E402

spec = importlib.util.spec_from_file_location("auto_merge_hold", HERE.parent / "ci" / "auto_merge_hold.py")
hold = importlib.util.module_from_spec(spec)
spec.loader.exec_module(hold)

NOW = datetime(2026, 12, 11, tzinfo=timezone.utc)


def facts(gen="2026-12-01T00:00:00Z", **extra):
    return {"generatedAt": gen, "holidayYears": [2026, 2027],
            "sources": {"wd": {"name": "Wikidata", "retrieved": "2026-12-01"}, "hol": {"name": "h", "version": "0.110"}},
            "places": {"DE": {"emergency": {"v": ["112"], "s": "wd", "a": "2026-12-01"},
                              "holidays": {"v": {"years": {"2026": [["01-01", "x"]]}}, "s": "hol", "a": "0.110"}}, **extra}}


class DataPrTests(unittest.TestCase):
    def test_only_stamps_moving_is_not_a_change(self):
        new = copy.deepcopy(facts())
        new["generatedAt"] = "2026-12-10T00:00:00Z"
        new["places"]["DE"]["emergency"]["a"] = "2026-12-10"
        new["sources"]["wd"]["retrieved"] = "2026-12-10"
        new["sources"]["hol"]["version"] = "0.111"
        self.assertFalse(d.changed(facts(), new, NOW))

    def test_a_value_change_is_a_change(self):
        new = facts()
        new["places"]["DE"]["emergency"]["v"] = ["110", "112"]
        self.assertTrue(d.changed(facts(), new, NOW))

    def test_a_file_older_than_ninety_days_is_renewed_even_when_nothing_moved(self):
        self.assertTrue(d.changed(facts(gen="2026-08-01T00:00:00Z"), facts(), NOW))

    def test_a_missing_old_file_counts_as_changed(self):
        self.assertTrue(d.changed(None, facts(), NOW))

    def test_body_counts_rows_apart_from_holidays_and_lists_them(self):
        new = facts(FR={"emergency": {"v": ["15"], "s": "wd", "a": "x"}})
        new["places"]["DE"]["holidays"]["v"] = {"years": {"2027": []}}
        text = d.body(facts(), new)
        self.assertIn("FR emergency: (none) -> [\"15\"]", text)
        self.assertIn("Holiday lists changed for 1 countr", text)
        self.assertTrue(text.endswith("1 changed row(s)."))

    def test_the_body_is_readable_by_the_existing_auto_merge_hold_for_a_normal_run(self):
        new = facts(FR={"emergency": {"v": ["15"], "s": "wd", "a": "x"}})
        self.assertIsNone(hold.visa_hold(d.body(facts(), new), "facts: wrote x\n"))

    def test_the_gate_warning_lines_hold_through_the_existing_auto_merge_hold(self):
        log = "facts: wrote x\nWARNING: gate: emergency changed or removed for 1 countr(ies): DE\n"
        self.assertIn("warning", hold.visa_hold("1 changed row(s).", log))


if __name__ == "__main__":
    unittest.main()
