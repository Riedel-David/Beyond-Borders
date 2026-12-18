import copy
import hashlib
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import content_gate as g  # noqa: E402

BASE = "https://h/site"


def visa_doc(rows):
    return json.dumps({"passport": "AA", "requirements": [{"code": c, "category": cat, "days": d} for c, cat, d in rows]}).encode()


def entry(stance):
    return {"stance": stance, "label": f"L{stance}", "updated": "2026-12-01", "url": "https://www.gov.uk/x"}


def adv(rows):
    return {"countries": {c: {s: entry(v) for s, v in src.items()} for c, src in rows.items()}}


class Decide(unittest.TestCase):
    def test_within_limits_passes(self):
        d = g.decide(100, 100, "visa rows")
        self.assertFalse(d.hold)
        self.assertEqual(d.reasons, [])

    def test_over_the_limit_holds_and_says_how_many(self):
        d = g.decide(101, 100, "visa rows")
        self.assertTrue(d.hold)
        self.assertIn("101 changed visa rows", d.reason)

    def test_a_multi_level_drop_holds_even_when_the_count_is_small(self):
        d = g.decide(1, 250, "advisory entries", ["FR US: stance 3 -> 0"])
        self.assertTrue(d.hold)
        self.assertIn("FR US: stance 3 -> 0", d.reason)

    def test_the_override_publishes_but_still_reports(self):
        d = g.decide(500, 100, "visa rows", allow_big=True)
        self.assertFalse(d.hold)
        self.assertTrue(d.overridden)
        self.assertIn("500", d.reason)


class Visa(unittest.TestCase):
    def test_counts_changed_rows_across_passports_and_skips_new_passports(self):
        live = {"visa_aa.json": visa_doc([("FR", "VISA_FREE", 90), ("DE", "VISA_FREE", 90)])}
        new = {"visa_aa.json": visa_doc([("FR", "VISA_REQUIRED", None), ("DE", "VISA_FREE", 90)]),
               "visa_bb.json": visa_doc([("FR", "VISA_FREE", 90)])}
        n, sections = g.visa_changes(live, new)
        self.assertEqual(n, 1)
        self.assertEqual(sections[0][0], "visa_aa.json")

    def test_a_days_only_change_counts_and_asof_alone_does_not(self):
        live = {"visa_aa.json": visa_doc([("FR", "VISA_FREE", 90)])}
        self.assertEqual(g.visa_changes(live, {"visa_aa.json": visa_doc([("FR", "VISA_FREE", 30)])})[0], 1)
        self.assertEqual(g.visa_changes(live, {"visa_aa.json": visa_doc([("FR", "VISA_FREE", 90)])})[0], 0)

    def test_an_unreadable_file_is_an_error_not_zero_changes(self):
        with self.assertRaises(ValueError):
            g.visa_changes({"visa_aa.json": b"<html>"}, {"visa_aa.json": visa_doc([])})


class Advisory(unittest.TestCase):
    def test_a_fall_of_two_levels_is_reported_a_fall_of_one_and_any_rise_are_not(self):
        old = adv({"FR": {"US": 3, "UK": 3}, "DE": {"US": 0}, "ES": {"US": 2}})
        new = adv({"FR": {"US": 0, "UK": 2}, "DE": {"US": 3}, "ES": {"US": 0}})
        n, drops = g.advisory_changes(old, new)
        self.assertEqual(drops, ["ES US: stance 2 -> 0", "FR US: stance 3 -> 0"])
        self.assertEqual(n, 4)

    def test_a_warned_row_that_vanished_counts_as_a_drop_but_a_calm_one_does_not(self):
        old = adv({"FR": {"US": 3, "UK": 1}, "DE": {"US": 2}, "ES": {"US": 2}})
        new = adv({"FR": {"UK": 1}, "ES": {"US": 2}})  # FR US row gone, DE gone entirely
        _, drops = g.advisory_changes(old, new)
        self.assertEqual(drops, ["DE US: stance 2 -> row gone", "FR US: stance 3 -> row gone"])
        self.assertEqual(g.advisory_changes(adv({"FR": {"US": 1}}), adv({}))[1], [])

    def test_a_non_object_entry_is_a_clean_value_error(self):
        with self.assertRaises(ValueError):
            g.advisory_changes({"countries": {"FR": {"US": "x"}}}, adv({"FR": {"US": 1}}))
        with self.assertRaises(ValueError):
            g.advisory_changes(adv({"FR": {"US": 1}}), {"countries": {"FR": {"US": 5}}})

    def test_unchanged_is_zero(self):
        a = adv({"FR": {"US": 1}})
        self.assertEqual(g.advisory_changes(a, a), (0, []))

    def test_text_added_to_every_entry_is_not_counted_as_a_change(self):
        old = adv({"FR": {"US": 1, "UK": 1}, "DE": {"US": 0}})
        new = copy.deepcopy(old)
        for row in new["countries"].values():
            for e in row.values():
                e["text"] = ["a whole advisory page"]
        self.assertEqual(g.advisory_changes(old, new), (0, []))


class SizeHold(unittest.TestCase):
    CAP = g.OLD_APP_ADVISORY_BYTES

    def test_crossing_the_old_apps_cap_is_a_reason(self):
        self.assertIn("0.12.1", g.size_reason(200_000, self.CAP + 1))

    def test_a_file_at_the_cap_is_fine(self):
        self.assertIsNone(g.size_reason(200_000, self.CAP))

    def test_a_live_file_already_over_the_cap_is_not_judged_again(self):
        self.assertIsNone(g.size_reason(self.CAP + 1, self.CAP + 500_000))

    def test_the_reason_holds_and_the_override_releases_it(self):
        reason = g.size_reason(1, self.CAP + 1)
        self.assertTrue(g.decide(0, 100, "advisory entries", extra=[reason]).hold)
        self.assertFalse(g.decide(0, 100, "advisory entries", allow_big=True, extra=[reason]).hold)


class FetchLiveVisa(unittest.TestCase):
    def site(self, body_override=None):
        body = visa_doc([("FR", "VISA_FREE", 90)])
        manifest = {"passports": {"AA": {"file": "visa_aa.json", "bytes": len(body), "sha256": hashlib.sha256(body).hexdigest()}}}
        files = {"manifest.json": json.dumps(manifest).encode(), "visa_aa.json": body_override or body}
        return lambda url: (200, files[url[len(BASE) + 1:]]) if url[len(BASE) + 1:] in files else (404, b"")

    def test_returns_verified_files(self):
        self.assertEqual(list(g.fetch_live_visa(BASE, self.site())), ["visa_aa.json"])

    def test_a_file_that_does_not_match_the_live_manifest_is_an_error(self):
        with self.assertRaises(ValueError):
            g.fetch_live_visa(BASE, self.site(b"{}"))

    def test_no_live_manifest_is_none(self):
        self.assertIsNone(g.fetch_live_visa(BASE, lambda url: (404, b"")))

    def test_an_outage_is_an_error(self):
        with self.assertRaises(ValueError):
            g.fetch_live_visa(BASE, lambda url: (500, b""), sleep=lambda s: None)


class Main(unittest.TestCase):
    def run_advisory(self, old, new, env=None):
        with tempfile.TemporaryDirectory() as t:
            t = Path(t)
            (t / "old.json").write_text(json.dumps(old))
            (t / "new.json").write_text(json.dumps(new))
            with mock.patch.dict(os.environ, env or {}, clear=False), mock.patch("sys.stdout"):
                os.environ.pop("PREDEPLOY_ALLOW_BIG_CHANGE", None) if not env else None
                rc = g.main(["advisory", str(t / "new.json"), str(t / "old.json"), "--github-output", str(t / "out")])
            return rc, (t / "out").read_text()

    def test_a_held_run_writes_hold_true_and_a_one_line_reason(self):
        rc, out = self.run_advisory(adv({"FR": {"US": 3}}), adv({"FR": {"US": 0}}))
        self.assertEqual(rc, 0)
        self.assertIn("hold=true", out)
        self.assertEqual(len([l for l in out.splitlines() if l.startswith("reason=")]), 1)

    def test_a_file_that_grows_past_the_old_cap_is_held_even_with_no_entry_changes(self):
        old = adv({"FR": {"US": 1}})
        new = adv({"FR": {"US": 1}})
        new["countries"]["FR"]["US"]["text"] = ["x" * g.OLD_APP_ADVISORY_BYTES]
        rc, out = self.run_advisory(old, new)
        self.assertEqual(rc, 0)
        self.assertIn("hold=true", out)
        self.assertIn("0.12.1", out)

    def test_the_same_growth_passes_with_the_override(self):
        old = adv({"FR": {"US": 1}})
        new = adv({"FR": {"US": 1}})
        new["countries"]["FR"]["US"]["text"] = ["x" * g.OLD_APP_ADVISORY_BYTES]
        rc, out = self.run_advisory(old, new, {"PREDEPLOY_ALLOW_BIG_CHANGE": "1"})
        self.assertIn("hold=false", out)

    def test_a_quiet_week_is_not_held(self):
        rc, out = self.run_advisory(adv({"FR": {"US": 1}}), adv({"FR": {"US": 2}}))
        self.assertEqual((rc, "hold=false" in out), (0, True))

    def test_the_override_lets_a_big_change_through(self):
        rc, out = self.run_advisory(adv({"FR": {"US": 3}}), adv({"FR": {"US": 0}}), {"PREDEPLOY_ALLOW_BIG_CHANGE": "1"})
        self.assertIn("hold=false", out)

    def test_no_live_file_is_no_hold(self):
        with tempfile.TemporaryDirectory() as t:
            (Path(t) / "new.json").write_text(json.dumps(adv({"FR": {"US": 0}})))
            with mock.patch("sys.stdout"):
                self.assertEqual(g.main(["advisory", f"{t}/new.json", f"{t}/none.json", "--github-output", f"{t}/o"]), 0)
            self.assertIn("hold=false", (Path(t) / "o").read_text())

    def test_an_unreadable_live_file_fails_closed(self):
        with tempfile.TemporaryDirectory() as t:
            (Path(t) / "new.json").write_text("{}")
            (Path(t) / "old.json").write_text("<html>")
            with mock.patch("sys.stderr"):
                self.assertEqual(g.main(["advisory", f"{t}/new.json", f"{t}/old.json"]), 1)


if __name__ == "__main__":
    unittest.main()
