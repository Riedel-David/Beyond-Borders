import sys
import unittest
from pathlib import Path

import auto_merge_hold as h

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "advisory"))
import build_advisory as ba  # noqa: E402  (for the real sidecar record shapes and warn texts)


class VisaHold(unittest.TestCase):
    def test_a_normal_week_is_not_held(self):
        self.assertIsNone(h.visa_hold("  DE: a -> b\n\n48 changed row(s).", ""))

    def test_a_week_with_only_other_fields_is_not_held(self):
        self.assertIsNone(h.visa_hold("No category or stay changes; only other fields differ.", ""))

    def test_too_many_rows_hold(self):
        self.assertIn("101", h.visa_hold("101 changed row(s).", ""))

    def test_the_limit_itself_passes(self):
        self.assertIsNone(h.visa_hold(f"{h.VISA_MAX_CHANGED_ROWS} changed row(s).", ""))

    def test_a_build_warning_holds(self):
        self.assertIn("warning", h.visa_hold("3 changed row(s).", "ok\nWARNING: stale rule\n"))

    def test_an_unreadable_count_holds(self):
        self.assertIsNotNone(h.visa_hold("garbled", ""))


class AdvisoryHold(unittest.TestCase):
    def test_a_normal_week_is_not_held(self):
        self.assertIsNone(h.advisory_hold("12 change(s), as stance", []))

    def test_a_skipped_and_a_carried_uk_row_are_counted_from_the_real_records(self):
        recs = ba.skip_records([
            {"source": "UK", "name": "Aland", "reason": "bad", "codes": ["AX"]},
            {"source": "UK", "name": "Bland", "reason": "down", "codes": ["BX"], "carried": True,
             "carriedSince": "2026-12-01", "rowUpdated": "2026-11-24"}])
        r = h.advisory_hold("1 change(s)", recs)
        self.assertIn("skipped 1, carried 1", r)

    def test_a_carried_german_entry_counts_as_carried(self):
        self.assertIn("carried 1", h.advisory_hold("1 change(s)", [{"code": "B", "carriedForward": True}]))

    def test_a_withheld_entry_holds(self):
        self.assertIn("withheld 1", h.advisory_hold("1 change(s)", [{"code": "B", "sentence": "x"}]))

    def test_a_drift_warning_holds(self):
        log = ("warning: DE countries rated 'reconsider' or worse moved from 3 to 40 against the previous "
               "file; check that the page extraction still reads the AA's text\n")
        self.assertIn("warning", h.advisory_hold("1 change(s)", [], log))

    def test_a_situation_flag_warning_holds(self):
        self.assertIn("1 warning", h.advisory_hold(
            "1 change(s)", [], "warning: DE AB has a situation warning flag set; the app does not show it yet\n"))

    def test_warnings_the_sidecar_already_reports_are_not_counted_twice(self):
        log = ("warning: SKIPPED UK row for 'X': bad. UK shows 'No data'\n"
               "warning: CARRIED UK row for 'X': down. Last week's row is kept\n"
               "warning: DE AB entry withheld, sibling entry published: abc\n"
               "warning: DE AB withheld, no German entry this week: abc\n")
        self.assertEqual([], h.advisory_warnings(log))

    def test_a_dropped_note_message_that_mentions_withheld_still_holds(self):
        log = "warning: DE AB: note of 300 chars exceeds 200, dropped: 'a withheld thing'...\n"
        self.assertEqual(1, len(h.advisory_warnings(log)))

    def test_too_many_changes_hold(self):
        self.assertIn("251", h.advisory_hold("251 change(s), as", []))

    def test_an_unreadable_sidecar_holds(self):
        self.assertIsNotNone(h.advisory_hold("1 change(s)", None))

    def test_an_unreadable_count_holds(self):
        self.assertIsNotNone(h.advisory_hold("nothing", []))


class EnableScript(unittest.TestCase):
    """Runs enable_auto_merge.sh with a stub gh that logs its arguments."""

    def run_script(self, hold, rules="test\nlint", rules_ok=True, armed_after_disable=False, view_fails=False, expect=0, summary=False):
        import os, subprocess, tempfile
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            (d / "gh").write_text(
                '#!/bin/sh\necho "$*" >> "$STUB_LOG"\n'
                'if [ "$1" = pr ] && [ "$2" = view ] && [ "$STUB_VIEW_FAILS" = 1 ]; then exit 1; fi\n'
                'if [ "$1" = pr ] && [ "$2" = view ]; then [ "$STUB_ARMED" = 1 ] && echo \'{"mergeMethod":"MERGE"}\' || echo; exit 0; fi\n'
                'if [ "$1" = api ]; then [ "$STUB_RULES_OK" = 1 ] && echo "$STUB_RULES"; [ "$STUB_RULES_OK" = 1 ]; exit; fi\n')
            (d / "gh").chmod(0o755)
            (d / "body.md").write_text("body\n")
            (d / "hold.txt").write_text(hold)
            env = {"PATH": f"{d}:{os.environ['PATH']}", "HOME": str(d), "STUB_VIEW_FAILS": "1" if view_fails else "0", "STUB_LOG": str(d / "log"),
                   "STUB_RULES": rules, "STUB_RULES_OK": "1" if rules_ok else "0", "GH_REPO": "o/r", "STUB_ARMED": "1" if armed_after_disable else "0"}
            if summary:
                env["GITHUB_STEP_SUMMARY"] = str(d / "summary")
            script = Path(__file__).with_name("enable_auto_merge.sh")
            r = subprocess.run(["bash", str(script), "data/x", str(d / "body.md"), str(d / "hold.txt")],
                               env=env, capture_output=True, text=True)
            self.assertEqual(expect, r.returncode)
            held = (d / "body.md.held").read_text() if (d / "body.md.held").exists() else ""
            return (d / "log").read_text(), held, r.stdout

    def test_a_hold_disables_an_earlier_arm_and_never_arms(self):
        log, held, out = self.run_script("12 `x` @bob changed\n")
        self.assertIn("pr merge data/x --disable-auto", log)
        self.assertNotIn("--auto --merge", log)
        self.assertIn("Not auto-merged:", out)
        self.assertNotIn("`x", held.split("Not auto-merged:")[1].replace("```", ""))
        self.assertIn("@ bob", held)

    def test_no_hold_arms_and_does_not_disable(self):
        log, _, _ = self.run_script("")
        self.assertIn("pr merge data/x --auto --merge", log)
        self.assertNotIn("--disable-auto", log)

    def test_checks_with_other_names_do_not_satisfy_the_requirement(self):
        log, held, _ = self.run_script("", rules="build test\nstyle lint")
        self.assertIn("required checks missing", held)

    def test_an_unreadable_pr_state_after_a_hold_fails_loudly(self):
        _, _, out = self.run_script("too big", view_fails=True, expect=1)
        self.assertIn("::error::", out)

    def test_a_hold_with_a_step_summary_file_still_succeeds(self):
        log, held, _ = self.run_script("too big", summary=True)
        self.assertIn("too big", held)

    def test_missing_required_checks_hold(self):
        log, held, _ = self.run_script("", rules="test")
        self.assertIn("--disable-auto", log)
        self.assertIn("required checks missing", held)

    def test_unreadable_rules_hold_fail_closed(self):
        log, held, out = self.run_script("", rules_ok=False)
        self.assertNotIn("--auto --merge", log)
        self.assertIn("could not read main's branch rules", held)

    def test_a_pr_that_stays_armed_after_a_hold_fails_loudly(self):
        log, _, out = self.run_script("too big", armed_after_disable=True, expect=1)
        self.assertEqual(2, log.count("--disable-auto"))
        self.assertIn("::error::", out)


if __name__ == "__main__":
    unittest.main()
