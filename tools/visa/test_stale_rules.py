"""A stale hand-kept rule warns and is ignored; the guards on upstream data still fail.

Runs build() for DE against the cached dataset (nothing is written) and compares the
text with an unmodified build: ignoring a stale rule must not change a single byte.
"""
import contextlib
import dataclasses
import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import build_visa  # noqa: E402

rules = build_visa.rules
HAVE_CACHE = ((build_visa.DEFAULT_SOURCE / "index.json").exists()
              and build_visa.DEFAULT_ADVICE.exists())


@unittest.skipUnless(HAVE_CACHE, "no cached dataset; run a full build once")
class StaleRules(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.ds = build_visa.Dataset.open(build_visa.DEFAULT_SOURCE)
        cls.places = json.loads(build_visa.REGISTRY.read_text(encoding="utf-8"))
        cls.codes = {p["code"] for p in cls.places}
        cls.row = build_visa.load_row(cls.ds.load("DE"), cls.codes, build_visa.Usage())
        cls.advice = build_visa.load_advice_links(build_visa.DEFAULT_ADVICE)
        cls.baseline = cls.build()[0]

    @classmethod
    def build(cls):
        usage = build_visa.Usage()
        with contextlib.redirect_stdout(io.StringIO()):
            text = build_visa.build("DE", cls.ds, build_visa.DEFAULT_ADVICE, usage)
        return text, usage.warnings

    def assert_ignored(self, fragment):
        text, warnings = self.build()
        self.assertTrue(any(fragment in w for w in warnings), warnings)
        self.assertEqual(self.baseline, text)

    def plain(self):
        return next(c for c, r in sorted(self.row.items())
                    if not r.noted and r.category != "HOME" and c not in rules.CORRECTIONS["DE"])

    def test_a_correction_that_upstream_has_caught_up_with_warns_and_the_dataset_row_ships(self):
        code = self.plain()
        r = self.row[code]
        stale = {**rules.CORRECTIONS["DE"],
                 code: (r.category, r.days, "high", "eu_oct", "stale opinion")}
        with mock.patch.dict(rules.CORRECTIONS, {"DE": stale}):
            self.assert_ignored(f"CORRECTIONS[DE][{code}] now agrees")
            self.assertTrue(any("Its note was discarded: 'stale opinion'" in w
                                for w in self.build()[1]))

    def shadow(self, category):
        code = self.plain()
        real = rules.overrides_for

        def shadowing(passport, reference_row):
            return {**real(passport, reference_row),
                    code: (category(self.row[code]), self.row[code].days, "high", "eu_oct", "shadow")}
        return code, mock.patch.object(rules, "overrides_for", shadowing)

    def test_a_correction_for_a_place_upstream_stopped_answering_ships_as_an_override_and_warns(self):
        code = next(iter(rules.CORRECTIONS["DE"]))
        real = build_visa.load_row

        def without(*a, **kw):
            r = dict(real(*a, **kw))
            r.pop(code)
            return r

        with mock.patch.object(build_visa, "load_row", without):
            text, warnings = self.build()  # must not raise: this used to fail the whole weekly build
        self.assertTrue(any(f"CORRECTIONS[DE][{code}] has no dataset row to correct any more" in w for w in warnings), warnings)
        shipped = {e["code"]: e for e in json.loads(text)["requirements"]}
        before = {e["code"]: e for e in json.loads(self.baseline)["requirements"]}
        self.assertEqual(shipped[code]["source"], "curated")
        for k in ("category", "days", "note"):
            self.assertEqual(shipped[code].get(k), before[code].get(k), k)

    def test_a_curated_override_that_differs_from_the_dataset_row_warns_and_upstream_ships(self):
        code, patch = self.shadow(lambda r: "PERMIT_REQUIRED" if r.category != "PERMIT_REQUIRED" else "E_VISA")
        with patch:
            self.assert_ignored(f"OVERRIDES[{code}] shadows a dataset row")
            self.assertTrue(any("upstream differs, shipping upstream" in w
                                for w in self.build()[1]))

    def test_a_curated_override_that_agrees_with_the_dataset_row_says_to_delete_it(self):
        code, patch = self.shadow(lambda r: r.category)
        with patch:
            self.assert_ignored("upstream agrees, delete the override")

    def test_an_annotation_without_a_plain_dataset_row_warns_and_is_ignored(self):
        code = next(c for c in sorted(self.codes - set(self.row)))
        ann = {**rules.ANNOTATIONS.get("DE", {}),
               code: ("high", "eu_oct", "annotation with nothing to annotate")}
        with mock.patch.dict(rules.ANNOTATIONS, {"DE": ann}):
            self.assert_ignored(f"ANNOTATIONS[DE][{code}] needs a plain")

    def test_a_redundant_aa_page_entry_warns_and_the_places_own_page_is_used(self):
        code = next(c for c in sorted(self.advice) if c in self.codes and c not in rules.AA_PAGE)
        target = next(c for c in sorted(self.advice) if c != code)
        with mock.patch.dict(rules.AA_PAGE, {code: target}):
            self.assert_ignored(f"AA_PAGE[{code}] is redundant")

    def test_an_aa_none_place_that_now_has_a_page_warns_and_the_page_is_used(self):
        code = next(c for c in sorted(self.advice) if c in self.codes and c not in rules.AA_PAGE)
        with mock.patch.object(rules, "AA_NONE", set(rules.AA_NONE) | {code}):
            self.assert_ignored(f"AA_NONE has {code}")

    def test_a_stale_world_fact_in_expected_warns_and_the_computed_answer_ships(self):
        wrong = {"DE": {"CN": ("PERMIT_REQUIRED", "a world that has since changed")}}
        with mock.patch.object(rules, "EXPECTED", wrong):
            self.assert_ignored("EXPECTED[DE][CN]")

    def test_an_override_shadowing_a_special_row_still_fails_the_build(self):
        code = self.plain()
        rows = {**self.row, code: dataclasses.replace(self.row[code], noted=True)}
        with mock.patch.object(build_visa, "load_row", lambda *a: rows), \
                mock.patch.object(rules, "overrides_for",
                                  lambda p, r: {code: ("PERMIT_REQUIRED", None, "high", "eu_oct", "x")}), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_a_correction_on_a_special_row_is_never_dropped_as_caught_up(self):
        code = self.plain()
        r = self.row[code]
        rows = {**self.row, code: dataclasses.replace(r, noted=True)}
        stale = {**rules.CORRECTIONS["DE"],
                 code: (r.category, r.days, "high", "eu_oct", "kept opinion")}
        usage = build_visa.Usage()
        with mock.patch.object(build_visa, "load_row", lambda *a: rows), \
                mock.patch.dict(rules.CORRECTIONS, {"DE": stale}), \
                contextlib.redirect_stdout(io.StringIO()):
            text = build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, usage)
        self.assertFalse(any("now agrees" in w for w in usage.warnings))
        entry = next(e for e in json.loads(text)["requirements"] if e["code"] == code)
        self.assertEqual("correction", entry["source"])

    def test_a_missed_france_or_home_expectation_still_fails_the_build(self):
        for code, wrong in (("FR", "E_VISA"), ("DE", "VISA_FREE")):
            with mock.patch.object(rules, "EXPECTED", {"DE": {code: (wrong, "x")}}), \
                    contextlib.redirect_stdout(io.StringIO()):
                with self.assertRaises(SystemExit):
                    build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_a_dataset_row_where_no_generic_answer_was_expected_warns_and_ships(self):
        code = self.plain()
        with mock.patch.object(rules, "EXPECTED", {"DE": {code: (None, "once no row")}}):
            self.assert_ignored(f"EXPECTED[DE][{code}]")

    def test_a_destination_every_built_passport_answers_is_dropped_and_warned_even_with_a_thin_one(self):
        usage = build_visa.Usage()
        usage.built = {"DE"}
        usage.thin = {"XX"}
        usage.sov_gaps = {("DE", "AA")}
        with mock.patch.object(rules, "SOVEREIGN_GAP_PAIRS", set()), \
                mock.patch.object(rules, "SOVEREIGN_GAP_DESTINATIONS", {"AA", "DD"}):
            gap = Path(tempfile.mkdtemp()) / "gap.txt"
            with mock.patch.object(build_visa, "GAP_FILE", gap):
                build_visa.write_gap_allowlist(usage)
            warned = build_visa.rules_unused_warnings(usage)
        self.assertIn("destination AA", gap.read_text())
        self.assertNotIn("destination DD", gap.read_text())
        self.assertTrue(any("DESTINATIONS[DD]" in w for w in warned))

    def test_an_upstream_row_that_differs_from_a_non_anchor_expectation_warns_and_ships(self):
        code = next(c for c in sorted(self.row) if c not in ("FR", "DE", "US", "GB")
                    and self.row[c].category not in ("ETA", "HOME"))
        with mock.patch.object(rules, "EXPECTED", {"DE": {code: ("E_VISA" if self.row[code].category != "E_VISA" else "VISA_FREE", "x")}}):
            text, warnings = self.build()
        self.assertTrue(any("shipped as published" in w and code in w for w in warnings))
        self.assertEqual(self.baseline, text)

    def test_a_curated_tier_answer_that_differs_from_a_non_anchor_expectation_fails(self):
        code = next(c for c in sorted(self.codes - set(self.row)) if c != "DE")
        with mock.patch.object(rules, "EXPECTED", {"DE": {code: ("E_VISA", "x")}}), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_a_dataset_sourced_eta_anchor_that_differs_still_fails(self):
        with mock.patch.object(rules, "EXPECTED", {"DE": {self.plain(): ("ETA", "anchor")}}), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_a_missed_trap_expectation_still_fails_the_build(self):
        wrong = {"DE": {"VG": ("ETA", "trap")}}
        with mock.patch.object(rules, "EXPECTED", wrong), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_a_stale_gap_entry_for_a_passport_not_built_is_kept_in_the_allowlist(self):
        usage = build_visa.Usage()
        usage.built = {"DE"}
        usage.thin = {"XX"}
        usage.sov_gaps = {("DE", "AA")}
        with mock.patch.object(rules, "SOVEREIGN_GAP_PAIRS", {("DE", "AA"), ("XX", "BB"), ("DE", "CC"), ("GONE", "EE")}), \
                mock.patch.object(rules, "SOVEREIGN_GAP_DESTINATIONS", {"DD"}):
            gap = Path(tempfile.mkdtemp()) / "gap.txt"
            with mock.patch.object(build_visa, "GAP_FILE", gap):
                build_visa.write_gap_allowlist(usage)
            text = gap.read_text()
            warned = build_visa.rules_unused_warnings(usage)
        self.assertIn("pair DE AA", text)
        self.assertIn("pair XX BB", text)
        self.assertNotIn("pair DE CC", text)
        self.assertNotIn("destination DD", text)
        self.assertTrue(any("('DE', 'CC')" in w for w in warned))
        self.assertNotIn("pair GONE EE", text)
        self.assertTrue(any("('GONE', 'EE')" in w and "not in the dataset" in w for w in warned))
        self.assertFalse(any("XX" in w for w in warned))

    def test_a_missed_eta_anchor_on_a_dataset_row_still_fails_the_build(self):
        wrong = {"DE": {self.plain(): ("ETA", "anchor")}}
        with mock.patch.object(rules, "EXPECTED", wrong), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_an_expected_entry_for_a_place_that_does_not_exist_still_fails_the_build(self):
        with mock.patch.object(rules, "EXPECTED", {"DE": {"ZZ": ("VISA_FREE", "typo")}}), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_an_aa_page_pointing_at_a_page_the_feed_lacks_still_fails_the_build(self):
        code = next(c for c in sorted(self.codes) if c not in self.advice and c not in rules.AA_PAGE)
        with mock.patch.dict(rules.AA_PAGE, {code: "ZZ"}), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                build_visa.build("DE", self.ds, build_visa.DEFAULT_ADVICE, build_visa.Usage())

    def test_warnings_from_the_build_reach_the_step_summary(self):
        usage = build_visa.Usage()
        usage.warnings.append("stale thing")
        with mock.patch.dict("os.environ", {"GITHUB_STEP_SUMMARY": "/dev/null"}), \
                contextlib.redirect_stdout(io.StringIO()) as out:
            build_visa.report_warnings(usage.warnings)
        self.assertIn("WARNING: stale thing", out.getvalue())


if __name__ == "__main__":
    unittest.main()
