import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import held_prs as h  # noqa: E402

NOW = datetime(2026, 12, 14, 9, 30, tzinfo=timezone.utc)


def pr(branch, created="2026-12-08T07:00:00Z", n=1):
    return {"number": n, "headRefName": branch, "createdAt": created}


def merged(branch, at):
    return {"headRefName": branch, "mergedAt": at}


class Problems(unittest.TestCase):
    def test_nothing_open_is_fine(self):
        self.assertEqual(h.problems([], [], NOW), [])

    def test_a_weekly_pr_is_judged_by_the_last_merge_not_by_its_own_age(self):
        open_ = [pr("data/vaccines-2026-12-09")]
        self.assertEqual(h.problems(open_, [merged("data/vaccines-2026-12-02", "2026-12-03T00:00:00Z")], NOW), [])
        got = h.problems(open_, [merged("data/vaccines-2026-11-18", "2026-11-18T00:00:00Z")], NOW)
        self.assertEqual([k for k, _ in got], ["vaccines"])
        self.assertIn("26 days", got[0][1])

    def test_a_weekly_pr_with_no_merge_on_record_alarms(self):
        self.assertEqual([k for k, _ in h.problems([pr("data/visa-2026-12-14")], [], NOW)], ["visa"])

    def test_a_fresh_weekly_pr_after_a_quiet_spell_does_not_alarm(self):
        old_merge = [merged("data/visa-2026-10-01", "2026-10-02T00:00:00Z")]
        self.assertEqual(h.problems([pr("data/visa-2026-12-14", "2026-12-14T07:00:00Z")], old_merge, NOW), [])
        self.assertEqual([k for k, _ in h.problems([pr("data/visa-2026-12-10", "2026-12-10T07:00:00Z")], old_merge, NOW)], ["visa"])

    def test_another_kinds_merge_does_not_count(self):
        got = h.problems([pr("data/advisory-2026-12-14")], [merged("data/visa-2026-12-13", "2026-12-13T00:00:00Z")], NOW)
        self.assertEqual([k for k, _ in got], ["advisory"])

    def test_a_monthly_pr_is_judged_by_its_own_age(self):
        self.assertEqual(h.problems([pr("data/facts-2026-12-02", "2026-12-02T06:30:00Z")], [], NOW), [])
        got = h.problems([pr("data/facts-2026-11-02", "2026-11-02T06:30:00Z", 7)], [], NOW)
        self.assertEqual([k for k, _ in got], ["facts"])
        self.assertIn("#7", got[0][1])

    def test_a_yearly_pr_and_an_unrelated_branch(self):
        got = h.problems([pr("data/climate-2026-07-15", "2026-07-15T07:00:00Z"), pr("dependabot/gradle/x", "2020-01-01T00:00:00Z")], [], NOW)
        self.assertEqual([k for k, _ in got], ["climate"])

    def test_an_unreadable_date_is_not_waved_through(self):
        self.assertEqual([k for k, _ in h.problems([pr("data/entry-2026-12-03", "garbage")], [], NOW)], ["entry"])


class Cli(unittest.TestCase):
    def run_cli(self, a, b):
        with tempfile.TemporaryDirectory() as t:
            Path(t, "a").write_text(a)
            Path(t, "b").write_text(b)
            import io
            from contextlib import redirect_stdout
            out = io.StringIO()
            with redirect_stdout(out):
                rc = h.main([f"{t}/a", f"{t}/b", "--today", "2026-12-14T09:30:00Z"])
            return rc, out.getvalue()

    def test_exit_and_kind_prefixed_lines(self):
        rc, out = self.run_cli(json.dumps([pr("data/visa-2026-12-14")]), "[]")
        self.assertEqual(rc, 1)
        self.assertTrue(out.startswith("visa|"))

    def test_clean_run_prints_nothing(self):
        self.assertEqual(self.run_cli("[]", "[]"), (0, ""))

    def test_garbage_input_is_a_problem_line_not_a_traceback(self):
        rc, out = self.run_cli("<html>", "[]")
        self.assertEqual(rc, 1)
        self.assertTrue(out.startswith("held-prs|"))


if __name__ == "__main__":
    unittest.main()
