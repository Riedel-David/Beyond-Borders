import unittest
from datetime import date

import upstream_age as u

TODAY = date(2026, 12, 10)


def man(*as_of):
    return {"generatedAt": "2026-12-10T00:00:00+00:00",
            "passports": {f"P{i}": {"asOf": a} for i, a in enumerate(as_of)}}


def adv(us="2026-12-01", uk="2026-12-01", de="2026-12-01"):
    row = lambda d: None if d is None else {"updated": d}
    return {"generatedAt": "2026-12-10T00:00:00Z",
            "countries": {"AD": {"US": row(us), "UK": row(uk), "DE": row(de)}}}


class VisaTest(unittest.TestCase):
    def test_a_recent_asof_is_fine(self):
        self.assertEqual(u.check(man("2026-12-07"), None, TODAY), [])

    def test_exactly_at_the_limit_is_fine_and_one_day_over_is_not(self):
        self.assertEqual(u.check(man("2026-11-19"), None, TODAY), [])
        self.assertEqual(len(u.check(man("2026-11-18"), None, TODAY)), 1)

    def test_the_newest_passport_decides_not_the_oldest(self):
        self.assertEqual(u.check(man("2026-01-01", "2026-12-08"), None, TODAY), [])

    def test_a_fresh_generatedat_does_not_hide_old_asof(self):
        self.assertEqual(len(u.check(man("2026-10-01"), None, TODAY)), 1)

    def test_no_readable_asof_is_a_problem(self):
        self.assertEqual(len(u.check(man("garbage"), None, TODAY)), 1)
        self.assertEqual(len(u.check({"passports": {}}, None, TODAY)), 1)


class AdvisoryTest(unittest.TestCase):
    def test_recent_sources_are_fine(self):
        self.assertEqual(u.check(None, adv(), TODAY), [])

    def test_limit_boundary(self):
        self.assertEqual(u.check(None, adv(us="2026-10-26"), TODAY), [])
        self.assertEqual(len(u.check(None, adv(us="2026-10-25"), TODAY)), 1)

    def test_each_stale_source_is_named_on_its_own(self):
        out = u.check(None, adv(us="2026-01-01", uk="2026-01-01"), TODAY)
        self.assertEqual(len(out), 2)
        self.assertTrue(any("US" in p for p in out) and any("UK" in p for p in out))

    def test_one_fresh_country_keeps_a_source_alive(self):
        a = adv(us="2026-01-01")
        a["countries"]["AE"] = {"US": {"updated": "2026-12-05"}}
        self.assertEqual(u.check(None, a, TODAY), [])

    def test_a_source_with_no_entries_is_its_own_problem(self):
        out = u.check(None, adv(de=None), TODAY)
        self.assertEqual(len(out), 1)
        self.assertIn("DE", out[0])
        self.assertIn("no entries", out[0])

    def test_empty_countries_reports_all_three(self):
        self.assertEqual(len(u.check(None, {"countries": {}}, TODAY)), 3)


class AbsentTest(unittest.TestCase):
    def test_nothing_published_is_not_a_problem(self):
        self.assertEqual(u.check(None, None, TODAY), [])


class LoadTest(unittest.TestCase):
    def run_main(self, content):
        import io, os, tempfile
        from contextlib import redirect_stdout
        d = tempfile.mkdtemp()
        p = os.path.join(d, "m.json")
        if content is not None:
            with open(p, "w") as f:
                f.write(content)
        buf = io.StringIO()
        with redirect_stdout(buf):
            rc = u.main(["--manifest", p])
        return rc, buf.getvalue()

    def test_an_unreadable_file_is_a_problem_line_not_a_traceback(self):
        for content in ("{not json", None):
            rc, out = self.run_main(content)
            self.assertEqual(rc, 1)
            self.assertTrue(out.startswith("visa|the published manifest is unreadable"), out)

    def test_every_problem_line_carries_its_kind(self):
        kinds = [k for k, _ in u.check_kinds(man("2020-01-01"), adv(us="2020-01-01"), TODAY)]
        self.assertEqual(sorted(kinds), ["advisory-US", "visa"])


if __name__ == "__main__":
    unittest.main()
