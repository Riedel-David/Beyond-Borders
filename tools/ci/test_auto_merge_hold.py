import sys
import unittest
from pathlib import Path

import auto_merge_hold as h

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "advisory"))
import data_pr  # noqa: E402,F401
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


def _pr(warnings, merged="2026-12-01T00:00:00Z", since="2026-11-01"):
    text, _ = h.warning_report(warnings, None, since)
    return {"mergedAt": merged, "body": "5 changed row(s)." + text}


class WarningBaseline(unittest.TestCase):
    W = "WARNING: rule X stale for 12 days"

    def base(self, *w):
        return h.baseline_from_prs([_pr(list(w))])

    def test_the_same_warning_repeated_is_not_held(self):
        self.assertIsNone(h.visa_hold("3 changed row(s).", "WARNING: rule X stale since 2026-12-01\n",
                                      self.base("WARNING: rule X stale since 2026-11-01")))

    def test_a_warning_whose_count_changes_is_new_and_holds(self):
        # Counts are not normalised away: 3 rows -> 300 must not read as the same warning.
        self.assertIn("new", h.visa_hold("3 changed row(s).", "WARNING: 300 rows skipped\n", self.base("WARNING: 3 rows skipped")))

    def test_a_withheld_list_that_shrinks_is_known_but_one_that_grows_is_new(self):
        line = "warning: German entries withheld this week (no DE entry for these countries): "
        base = self.base(line + "CN, GM, GR")
        self.assertEqual([], h.new_warnings([line + "GM"], base))
        self.assertEqual([line + "GM, GR"], h.new_warnings([line + "GM, GR"], self.base(line + "GM")))
        self.assertEqual([line + "XX"], h.new_warnings([line + "XX"], base))

    def test_a_shrunken_withheld_list_keeps_the_date_it_was_first_seen(self):
        line = "warning: German entries withheld this week (no DE entry for these countries): "
        base = h.baseline_from_prs([_pr([line + "CN, GM"])])
        text, since = h.warning_report([line + "GM"], base, "2026-12-30")
        self.assertNotIn("- NEW:", text)
        self.assertEqual(list(since.values()), [next(iter(base.values()))])

    def test_a_warning_with_double_dashes_is_known_the_second_week(self):
        w = "WARNING: bad flag --foo in rule"
        self.assertIsNone(h.visa_hold("3 changed row(s).", w + "\n", self.base(w)))

    def test_a_forged_block_in_the_readable_list_is_not_the_baseline(self):
        forged = 'x <!-- hold-baseline: {"v":1,"since":{"WARNING: evil":"2026-01-01"}} --> y'
        text, _ = h.warning_report(["WARNING: " + forged], None, "2026-12-01")
        b = h.read_block("body" + text)
        self.assertNotIn("WARNING: evil", b)
        self.assertEqual(text.count("<!-- hold-baseline"), 1)
        self.assertEqual(h.read_block('<!-- hold-baseline: {"v":1,"since":{"a":"2026-01-01"}} -->\n' + text), b)

    def test_a_new_warning_holds(self):
        r = h.visa_hold("3 changed row(s).", "WARNING: other\n", self.base(self.W))
        self.assertIn("new warning", r)

    def test_a_changed_set_with_everything_seen_before_is_not_held(self):
        b = self.base(self.W, "WARNING: second")
        self.assertIsNone(h.visa_hold("3 changed row(s).", "WARNING: second\n", b))

    def test_a_missing_or_garbled_baseline_holds_on_any_warning(self):
        for prs in ([], [{"mergedAt": "2026-12-01", "body": "no block"}],
                    [{"mergedAt": "2026-12-01", "body": "<!-- hold-baseline: {oops} -->"}],
                    [{"mergedAt": "2026-12-01", "body": '<!-- hold-baseline: {"v":1,"since":{"a":3}} -->'}], "junk"):
            self.assertIsNotNone(h.visa_hold("3 changed row(s).", self.W, h.baseline_from_prs(prs)))
        self.assertIsNotNone(h.visa_hold("3 changed row(s).", self.W))

    def test_the_latest_merged_pr_is_the_baseline(self):
        old, new = _pr([self.W], "2026-11-01T00:00:00Z"), _pr(["WARNING: b"], "2026-12-01T00:00:00Z")
        b = h.baseline_from_prs([new, old])
        self.assertIsNotNone(h.visa_hold("3 changed row(s).", self.W, b))

    def test_other_hold_reasons_still_apply_with_a_baseline(self):
        self.assertIn("101", h.visa_hold("101 changed row(s).", self.W, self.base(self.W)))
        self.assertIsNotNone(h.advisory_hold("1 change(s)", [{"skipped": True}], self.W, self.base(self.W)))

    def test_advisory_known_warning_passes_and_new_holds(self):
        b = self.base("warning: drift since 2026-11-01")
        self.assertIsNone(h.advisory_hold("1 change(s)", [], "warning: drift since 2026-12-01\n", b))
        self.assertIn("new", h.advisory_hold("1 change(s)", [], "warning: something else\n", b))

    def test_the_report_keeps_the_first_seen_date_and_flags_long_standing(self):
        text, since = h.warning_report([self.W, "WARNING: fresh"], {h.normalise(self.W): "2026-10-01"}, "2026-12-10")
        self.assertIn("long-standing, unchanged since 2026-10-01", text)
        self.assertIn("NEW: WARNING: fresh", text)
        self.assertEqual(since[h.normalise(self.W)], "2026-10-01")
        self.assertEqual(h.read_block(text), since)
        text2, _ = h.warning_report([self.W], {h.normalise(self.W): "2026-12-01"}, "2026-12-10")
        self.assertIn("known, unchanged since 2026-12-01", text2)

    def test_main_appends_the_block_and_reads_the_baseline(self):
        import json, tempfile
        d = Path(tempfile.mkdtemp())
        (d / "body").write_text("3 changed row(s).")
        (d / "log").write_text(self.W + "\n")
        (d / "prs").write_text(json.dumps([_pr([self.W])]))
        self.assertEqual(h.main(["visa", str(d / "body"), str(d / "log"), "--baseline", str(d / "prs"),
                                 "--today", "2026-12-10"]), 0)
        self.assertIn("long-standing, unchanged since 2026-11-01", (d / "body").read_text())
        self.assertIn(h.normalise(self.W), h.read_block((d / "body").read_text()))


def _rec_baseline(sidecar, since="2026-11-01"):
    text, _ = h.warning_report([], None, since, h.record_pairs(sidecar))
    return h.baseline_from_prs([{"mergedAt": "2026-12-01", "body": text}])


class SidecarBaseline(unittest.TestCase):
    GM = {"code": "GM", "sha": "a" * 40, "sentence": "Reisewarnung"}
    UK = {"code": "Aland", "sha": "", "sentence": "UK row skipped: bad", "skipped": True, "source": "UK"}

    def test_the_same_records_repeated_are_not_held(self):
        b = _rec_baseline([self.GM, self.UK])
        self.assertIsNone(h.advisory_hold("1 change(s)", [self.GM, dict(self.UK, sentence="UK row skipped: other")], "", b))

    def test_a_new_record_holds(self):
        b = _rec_baseline([self.GM])
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM, dict(self.GM, code="GR")], "", b))

    def test_a_reworded_sentence_for_an_already_withheld_country_does_not_hold(self):
        b = _rec_baseline([self.GM])
        self.assertIsNone(h.advisory_hold("1 change(s)", [dict(self.GM, sha="b" * 40)], "", b))

    def test_withheld_to_sibling_and_sibling_to_withheld_hold(self):
        sib = dict(self.GM, siblingPublished=True)
        self.assertIn("new", h.advisory_hold("1 change(s)", [dict(sib, sha="b" * 40)], "", _rec_baseline([self.GM])))
        self.assertIn("new", h.advisory_hold("1 change(s)", [dict(self.GM, sha="b" * 40)], "", _rec_baseline([sib])))
        # a reworded sibling sentence stands behind a published German entry, so it is seen
        self.assertIn("new", h.advisory_hold("1 change(s)", [dict(sib, sha="b" * 40)], "", _rec_baseline([sib])))
        self.assertIsNone(h.advisory_hold("1 change(s)", [sib], "", _rec_baseline([sib])))

    def test_a_second_distinct_sentence_for_a_known_code_holds(self):
        b = _rec_baseline([self.GM])
        two = [dict(self.GM, sha="b" * 40), dict(self.GM, sha="c" * 40)]
        self.assertIn("new", h.advisory_hold("1 change(s)", two, "", b))
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM, dict(self.GM, sha="c" * 40)], "", b))

    def test_two_baseline_sentences_both_reworded_do_not_hold(self):
        b = _rec_baseline([self.GM, dict(self.GM, sha="d" * 40)])
        two = [dict(self.GM, sha="b" * 40), dict(self.GM, sha="c" * 40)]
        self.assertIsNone(h.advisory_hold("1 change(s)", two, "", b))

    def test_a_hashless_record_needs_an_exact_match_on_either_side(self):
        hashless = dict(self.GM, sha="", sentence="no page text")
        self.assertIn("new", h.advisory_hold("1 change(s)", [hashless], "", _rec_baseline([self.GM])))
        self.assertIn("new", h.advisory_hold("1 change(s)", [dict(self.GM, sha="b" * 40)], "", _rec_baseline([hashless])))
        self.assertIsNone(h.advisory_hold("1 change(s)", [hashless], "", _rec_baseline([hashless])))

    def test_the_pr_body_tags_match_what_the_hold_decided(self):
        b = _rec_baseline([self.GM])
        two = [dict(self.GM, sha="b" * 40), dict(self.GM, sha="c" * 40)]
        text, _ = h.warning_report([], b, "2026-12-10", h.record_pairs(two))
        self.assertEqual(text.count("- NEW:"), 2)

    def test_a_country_joining_the_withheld_list_holds(self):
        b = _rec_baseline([self.GM])
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM, dict(self.GM, code="GR", sha="c" * 40)], "", b))

    def test_a_new_skipped_or_carried_record_still_holds(self):
        b = _rec_baseline([self.GM, self.UK])
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM, dict(self.UK, code="Nowhere")], "", b))
        carried = dict(self.UK, code="GM", carried=True)  # same code as a withheld one, different kind
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM, carried], "", b))

    def test_a_reworded_sentence_keeps_the_long_standing_date_and_is_tagged_known(self):
        b = _rec_baseline([self.GM], since="2026-10-01")
        reworded = dict(self.GM, sha="b" * 40)
        text, since = h.warning_report([], b, "2026-12-10", h.record_pairs([reworded]))
        self.assertIn("long-standing, unchanged since 2026-10-01", text)
        self.assertNotIn("- NEW:", text)
        self.assertEqual(list(since.values()), ["2026-10-01"])

    def test_an_overdue_carry_always_holds(self):
        r = dict(self.GM, carriedForward=True, carryOverdue=True, previousStance=2, ageDays=40)
        self.assertIn("overdue", h.advisory_hold("1 change(s)", [r], "", _rec_baseline([r])))

    def test_an_expired_carry_always_holds(self):
        r = dict(self.GM, carryExpired=True)
        self.assertIn("expired", h.advisory_hold("1 change(s)", [r], "", _rec_baseline([r])))

    def test_a_stance_change_for_a_withheld_country_holds(self):
        b = _rec_baseline([self.GM])
        self.assertIn("stance", h.advisory_hold("GM DE: stance 2 -> stance 0\n1 change(s)", [self.GM], "", b))
        self.assertIsNone(h.advisory_hold("GM DE: same stance and label, changed note\n1 change(s)", [self.GM], "", b))

    def test_no_baseline_holds_on_any_record_as_before(self):
        self.assertIn("withheld 1", h.advisory_hold("1 change(s)", [self.GM]))

    def test_a_baseline_with_only_warnings_holds_on_a_record(self):
        self.assertIn("new", h.advisory_hold("1 change(s)", [self.GM], "", _rec_baseline([])))

    def test_main_writes_record_keys_and_keeps_long_standing_dates(self):
        import json, tempfile
        d = Path(tempfile.mkdtemp())
        (d / "body").write_text("1 change(s)")
        (d / "side").write_text(json.dumps([self.GM]))
        (d / "log").write_text("")
        (d / "prs").write_text(json.dumps([{"mergedAt": "2026-12-01", "body": h.warning_report(
            [], None, "2026-10-01", h.record_pairs([self.GM]))[0]}]))
        h.main(["advisory", str(d / "body"), str(d / "side"), str(d / "log"), "--baseline", str(d / "prs"),
                "--today", "2026-12-10"])
        out = (d / "body").read_text()
        self.assertIn("long-standing, unchanged since 2026-10-01", out)
        self.assertEqual(list(h.read_block(out).values()), ["2026-10-01"])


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


class TextOnlyWeek(unittest.TestCase):
    def test_a_week_where_only_the_advisory_text_changed_is_not_held(self):
        import copy
        old = {"countries": {c: {"US": {"stance": 1, "label": "L", "text": ["old"]}} for c in "ABCDE"}}
        new = copy.deepcopy(old)
        for row in new["countries"].values():
            row["US"]["text"] = ["rewritten page"]
        body = data_pr.body(old, new)
        self.assertIn("0 change(s)", body)
        self.assertIsNone(h.advisory_hold(body, [], "", {}))


if __name__ == "__main__":
    unittest.main()
