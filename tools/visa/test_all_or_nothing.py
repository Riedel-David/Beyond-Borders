"""Build safety nets that the Kotlin suite cannot see.

Run: python3 -m unittest tools/visa/test_all_or_nothing.py
Needs the cached dataset (tools/visa/cache/visa-requirements, gitignored, made by
a build); the tests that need it are skipped without it.
"""
import contextlib
import hashlib
import io
import json
import os
import shutil
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent))
import build_visa  # noqa: E402

HAVE_CACHE = (build_visa.DEFAULT_SOURCE / "index.json").exists()


def snapshot(assets: Path, docs: Path) -> dict[str, str]:
    files = list(assets.glob("visa*.json")) + list(docs.glob("*.txt"))
    return {p.name: hashlib.sha256(p.read_bytes()).hexdigest() for p in files}


@unittest.skipUnless(HAVE_CACHE, "no cached dataset; run a full build once")
class FullBuild(unittest.TestCase):
    """Runs the real build against a throwaway copy of the assets and docs."""

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)
        self.assets = self.tmp / "assets"
        self.docs = self.tmp / "docs"
        self.assets.mkdir()
        self.docs.mkdir()
        for p in build_visa.ASSETS.glob("visa*.json"):
            shutil.copy(p, self.assets / p.name)
        shutil.copy(build_visa.REVISIONS_FILE, self.docs)
        self.patches = [
            mock.patch.object(build_visa, "REPO", self.tmp),
            mock.patch.object(build_visa, "ASSETS", self.assets),
            mock.patch.object(build_visa, "REVISIONS_FILE", self.docs / "rev.txt"),
            mock.patch.object(build_visa, "GAP_FILE", self.docs / "gap.txt"),
            # The bundled assets age; the carry-forward age limit must not make these
            # tests date-dependent.
            mock.patch.object(build_visa, "_today", lambda: build_visa.date(2026, 12, 9)),
        ]
        # A real GITHUB_STEP_SUMMARY (CI) must not receive these tests' warnings.
        env = mock.patch.dict("os.environ")
        env.start()
        self.addCleanup(env.stop)
        os.environ.pop("GITHUB_STEP_SUMMARY", None)
        for p in self.patches:
            p.start()
            self.addCleanup(p.stop)

    def run_main_loud(self):
        """run_main without swallowing stdout, so a test can read the warnings."""
        argv = ["build_visa.py", "--source", str(build_visa.DEFAULT_SOURCE)]
        with mock.patch.object(sys, "argv", argv), \
                mock.patch.object(build_visa, "fetch", lambda d: None):
            return build_visa.main()

    def run_main(self, *extra, **patches):
        argv = ["build_visa.py", "--source", str(build_visa.DEFAULT_SOURCE), *extra]
        with contextlib.ExitStack() as stack:
            stack.enter_context(mock.patch.object(sys, "argv", argv))
            stack.enter_context(mock.patch.object(build_visa, "fetch", lambda d: None))
            for name, value in patches.items():
                stack.enter_context(mock.patch.object(build_visa, name, value))
            with contextlib.redirect_stdout(io.StringIO()):
                return build_visa.main()

    def test_a_failed_check_writes_and_deletes_nothing(self):
        # A too-thin passport's stale asset is present, and a check fails afterwards.
        (self.assets / "visa_xn.json").write_text("{}")
        before = snapshot(self.assets, self.docs)
        with self.assertRaises(SystemExit):
            self.run_main(check_esta=lambda usage: ["forced failure"])
        self.assertEqual(before, snapshot(self.assets, self.docs))
        self.assertTrue((self.assets / "visa_xn.json").exists())

    def test_an_unused_warning_class_rule_warns_and_the_build_still_writes(self):
        (self.assets / "visa_xn.json").write_text("{}")
        with mock.patch.dict(build_visa.rules.IGNORED_DESTINATIONS, {"ZZ": "unused"}):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                self.assertEqual(0, self.run_main_loud())
        self.assertIn("WARNING: IGNORED_DESTINATIONS[ZZ]", out.getvalue())
        self.assertFalse((self.assets / "visa_xn.json").exists())
        self.assertTrue((self.assets / "visa.json").exists())

    def test_warnings_are_appended_to_the_github_step_summary(self):
        summary = self.tmp / "summary.md"
        with mock.patch.dict("os.environ", {"GITHUB_STEP_SUMMARY": str(summary)}), \
                contextlib.redirect_stdout(io.StringIO()):
            build_visa.report_warnings(["something unused"])
        self.assertIn("- something unused", summary.read_text())

    def test_a_stale_sovereign_gap_entry_warns_is_left_out_of_the_allowlist_and_the_build_writes(self):
        pair = ("DE", "ZZ")
        with mock.patch.object(build_visa.rules, "SOVEREIGN_GAP_PAIRS",
                               set(build_visa.rules.SOVEREIGN_GAP_PAIRS) | {pair}):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                self.assertEqual(0, self.run_main_loud())
        self.assertIn("WARNING: SOVEREIGN_GAP_PAIRS('DE', 'ZZ')", out.getvalue())
        self.assertNotIn("pair DE ZZ", (self.docs / "gap.txt").read_text())
        self.assertTrue((self.assets / "visa.json").exists())

    def test_a_too_thin_passports_stale_asset_is_deleted_by_a_good_build(self):
        (self.assets / "visa_xn.json").write_text("{}")
        self.run_main()
        self.assertFalse((self.assets / "visa_xn.json").exists())
        self.assertTrue((self.assets / "visa.json").exists())
        self.assertTrue((self.docs / "gap.txt").exists())

    def test_a_shipped_passport_the_dataset_lost_is_a_failure(self):
        (self.assets / "visa_zz.json").write_text("{}")
        with self.assertRaises(SystemExit):
            self.run_main()
        self.assertTrue((self.assets / "visa_zz.json").exists())

    def test_one_passport_failing_carries_its_published_file_forward(self):
        before = (self.assets / "visa_fr.json").read_bytes()
        real = build_visa.build

        def flaky(code, *args, **kw):
            if code == "FR":
                raise SystemExit("FR: forced odd value")
            return real(code, *args, **kw)

        out = io.StringIO()
        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(out):
            self.assertEqual(0, self.run_main_loud())
        self.assertEqual(before, (self.assets / "visa_fr.json").read_bytes())
        self.assertIn("WARNING: FR could not be built (FR: forced odd value); its "
                      "previously published file is carried forward", out.getvalue())
        self.assertIn("FR ", (self.docs / "rev.txt").read_text())
        self.assertIn("carried forward", (self.docs / "rev.txt").read_text())

    def test_a_carried_passports_gap_excuses_survive_and_do_not_warn(self):
        pair = next(iter(sorted(build_visa.rules.SOVEREIGN_GAP_PAIRS)))
        real = build_visa.build

        def flaky(code, *args, **kw):
            if code == pair[0]:
                raise SystemExit("forced")
            return real(code, *args, **kw)

        out = io.StringIO()
        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(out):
            self.assertEqual(0, self.run_main_loud())
        self.assertIn(f"pair {pair[0]} {pair[1]}", (self.docs / "gap.txt").read_text())
        self.assertNotIn(f"SOVEREIGN_GAP_PAIRS{pair}", out.getvalue())

    def test_a_failing_passport_leaves_no_partial_usage_and_key_errors_are_caught(self):
        real = build_visa.build
        seen = {}

        def flaky(code, ds, advice, usage):
            if code == "FR":
                usage.eta_rules.add("partial")
                usage.sov_gaps.add(("FR", "ZZ"))
                usage.unknown_statuses["partial"] = 1
                raise KeyError("odd shape")
            return real(code, ds, advice, usage)

        orig = build_visa.write_gap_allowlist
        def spy(usage):
            seen.update(eta=set(usage.eta_rules), gaps=set(usage.sov_gaps),
                        st=dict(usage.unknown_statuses))
            return orig(usage)

        with mock.patch.object(build_visa, "build", flaky), \
                mock.patch.object(build_visa, "write_gap_allowlist", spy), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.run_main_loud())
        self.assertNotIn("partial", seen["eta"])
        self.assertNotIn(("FR", "ZZ"), seen["gaps"])
        self.assertEqual({}, seen["st"])

    def test_the_carried_files_old_as_of_is_recorded_in_the_notes(self):
        real = build_visa.build
        old = json.loads((self.assets / "visa_fr.json").read_text())["asOf"]
        out = io.StringIO()

        def flaky(code, *args, **kw):
            if code == "FR":
                raise SystemExit("forced")
            return real(code, *args, **kw)

        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(out):
            self.run_main_loud()
        self.assertIn(f"asOf {old}", out.getvalue())
        self.assertIn(f"carried forward, asOf {old}", (self.docs / "rev.txt").read_text())

    def test_a_carried_file_older_than_28_days_fails_the_run(self):
        usage = build_visa.Usage()
        usage.carried_as_of = {"FR": "2026-01-01", "DE": "2026-12-01"}
        problems = build_visa.carried_age_problems(usage, build_visa.date(2026, 12, 9))
        self.assertEqual(1, len(problems))
        self.assertIn("FR", problems[0])
        usage.carried_as_of = {"FR": "not a date"}
        self.assertEqual(1, len(build_visa.carried_age_problems(
            usage, build_visa.date(2026, 12, 9))))

    def test_any_exception_in_one_passport_carries_it_forward(self):
        real = build_visa.build

        def flaky(code, *args, **kw):
            if code == "FR":
                raise AttributeError("odd shape")
            return real(code, *args, **kw)

        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.run_main_loud())

    def test_a_carried_file_that_is_unreadable_fails_the_run_but_a_missing_one_does_not(self):
        real = build_visa.build

        def flaky(code, *args, **kw):
            if code == "FR":
                raise SystemExit("forced")
            return real(code, *args, **kw)

        (self.assets / "visa_fr.json").write_text("not json")
        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit):
                self.run_main_loud()
        (self.assets / "visa_fr.json").unlink()
        with mock.patch.object(build_visa, "build", flaky), \
                contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, self.run_main_loud())

    def test_many_passports_failing_is_still_fatal_and_writes_nothing(self):
        before = snapshot(self.assets, self.docs)

        def always(code, *args, **kw):
            raise SystemExit(f"{code}: systemic")

        with mock.patch.object(build_visa, "build", always):
            with self.assertRaises(SystemExit):
                self.run_main()
        self.assertEqual(before, snapshot(self.assets, self.docs))


class SinglePassport(unittest.TestCase):
    def test_single_passport_build_refuses_to_download(self):
        argv = ["build_visa.py", "--passport", "GB"]
        fetched = []
        with mock.patch.object(sys, "argv", argv), \
                mock.patch.object(build_visa, "fetch", lambda d: fetched.append(d)):
            with self.assertRaises(SystemExit) as cm:
                build_visa.main()
        self.assertIn("--source", str(cm.exception))
        self.assertEqual([], fetched)


def tiny_dataset(root: Path, generated_at: str = "2026-10-30T15:07:24+00:00", n: int = 1,
                 schema_version: str = "1.0.0"):
    """n passports AA, AB, ...; Dataset.open wants 150, a bare Dataset does not."""
    (root / "passports").mkdir(parents=True)
    codes = [chr(65 + i // 26) + chr(65 + i % 26) for i in range(n)]
    index = {"generated_at": generated_at, "schema_version": schema_version,
             "passports": {c: {"file": f"passports/{c}.json", "source_revision": 1}
                           for c in codes}}
    (root / "index.json").write_text(json.dumps(index))
    for c in codes:
        (root / "passports" / f"{c}.json").write_text(json.dumps({"passport": c}))
    return build_visa.Dataset(root, index)


class Provenance(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.tmp, True)

    def test_digest_changes_when_a_passport_file_changes(self):
        ds = tiny_dataset(self.tmp / "d")
        before = ds.sha256
        self.assertEqual(64, len(before))
        (self.tmp / "d" / "passports" / "AA.json").write_text('{"passport": "AB"}')
        self.assertEqual(before, ds.sha256, "computed once per Dataset")
        self.assertNotEqual(before, build_visa.Dataset(ds.root, ds.index).sha256)

    def test_a_missing_indexed_passport_file_is_a_clear_error(self):
        ds = tiny_dataset(self.tmp / "d")
        (self.tmp / "d" / "passports" / "AA.json").unlink()
        with self.assertRaises(SystemExit) as cm:
            ds.sha256
        self.assertIn("passports/AA.json", str(cm.exception))

    def test_revisions_file_records_the_digest_and_the_generated_at(self):
        ds = tiny_dataset(self.tmp / "d")
        out = self.tmp / "rev.txt"
        with mock.patch.object(build_visa, "REVISIONS_FILE", out):
            build_visa.write_revisions(ds, ["AA"], ["XN"])
        text = out.read_text()
        self.assertIn(f"{ds.sha256}\n", text)
        self.assertIn("# index.json generated_at: 2026-10-30T15:07:24+00:00", text)
        self.assertLess(text.index("# not shipped"), text.index("# passport  source_revision"))

    def test_expected_digest_is_normalised(self):
        h = "ab" * 32
        for given in (h, h.upper(), f"  sha256:{h.upper()}\n", f"SHA256:{h}"):
            self.assertEqual(h, build_visa.normalise_sha256(given), given)
        for bad in ("", "abc", "g" * 64, h + "0", "sha256:"):
            with self.assertRaises(SystemExit, msg=bad) as cm:
                build_visa.normalise_sha256(bad)
            self.assertIn("64 hex", str(cm.exception))

    def run_main(self, *argv):
        fetched = []
        with mock.patch.object(sys, "argv", ["build_visa.py", *argv]), \
                mock.patch.object(build_visa, "fetch", lambda d: fetched.append(d)), \
                contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaises(SystemExit) as cm:
                build_visa.main()
        self.assertEqual([], fetched)
        return str(cm.exception)

    def test_expect_sha256_without_source_is_refused_before_any_download(self):
        (self.tmp / "advice.json").write_text("{}")
        msg = self.run_main("--expect-sha256", "0" * 64,
                            "--advice", str(self.tmp / "advice.json"))
        self.assertIn("--source", msg)

    def test_a_wrong_expected_digest_refuses_before_writing_anything(self):
        assets, docs, advice = self.tmp / "assets", self.tmp / "docs", self.tmp / "advice.json"
        assets.mkdir()
        docs.mkdir()
        advice.write_text("{}")
        tiny_dataset(self.tmp / "src", n=150)
        cache = build_visa.CACHE
        cache_before = sorted(str(p) for p in cache.rglob("*")) if cache.exists() else None
        with mock.patch.object(build_visa, "ASSETS", assets), \
                mock.patch.object(build_visa, "REVISIONS_FILE", docs / "rev.txt"), \
                mock.patch.object(build_visa, "GAP_FILE", docs / "gap.txt"):
            msg = self.run_main("--source", str(self.tmp / "src"),
                                "--expect-sha256", "0" * 64, "--advice", str(advice))
        self.assertIn("sha256 mismatch", msg)
        self.assertEqual([], list(assets.iterdir()) + list(docs.iterdir()))
        cache_after = sorted(str(p) for p in cache.rglob("*")) if cache.exists() else None
        self.assertEqual(cache_before, cache_after)


class IndexShape(unittest.TestCase):
    def test_entries_must_be_dicts_naming_their_own_file(self):
        build_visa.check_index_files({"passports": {"DE": {"file": "passports/DE.json"}}})
        for bad in ("passports/DE.json", {"file": "../x.json"}, {"file": "passports/FR.json"}):
            with self.assertRaises(SystemExit):
                build_visa.check_index_files({"passports": {"DE": bad}})


class Notes(unittest.TestCase):
    def test_short_notes_pass_through(self):
        self.assertEqual("a b", build_visa.trim_note(" a\n b ", 10))

    def test_cut_at_the_last_sentence_end(self):
        text = "First sentence here. Second sentence goes on and on without end"
        self.assertEqual("First sentence here. …", build_visa.trim_note(text, 40))

    def test_a_limit_on_a_word_boundary_keeps_the_word(self):
        self.assertEqual("one two three …", build_visa.trim_note("one two three four", 13))

    def test_an_unbroken_string_is_cut_rather_than_emptied(self):
        self.assertEqual("abcde …", build_visa.trim_note("abcdefghij", 5))


class Esta(unittest.TestCase):
    def rec(self, notes):
        return {"passport": "XX", "destination": "US", "status": "visa_free",
                "alternative_statuses": [], "allowed_stay_days": None, "notes": notes}

    def category(self, notes):
        usage = build_visa.Usage()
        return build_visa.row_from_record(self.rec(notes), usage).category, usage

    def test_required_exempt_and_unclassified(self):
        self.assertEqual("ETA", self.category("ESTA required.")[0])
        self.assertEqual("VISA_FREE", self.category("ESTA exempt. Do not need one.")[0])
        for exempt in ("ESTA not required", "No ESTA required",
                       "Not required to obtain an ESTA.", "Citizens do not need an ESTA."):
            cat, usage = self.category(exempt)
            self.assertEqual(("VISA_FREE", []), (cat, usage.esta_unclassified), exempt)
        for required in ("ESTA is valid for 2 years.", "On arrival; ESTA (valid 2 years) required",
                         "90 days. ESTA and passport with National ID number required."):
            self.assertEqual("ETA", self.category(required)[0], required)
        # One note, both statements: a requirement for the US, an exemption for Guam.
        self.assertEqual("ETA", self.category(
            "ESTA (valid for 1 years) required by air.\nESTA is not required for Guam.")[0])
        cat, usage = self.category("Travellers may be asked about ESTA at the gate.")
        self.assertEqual(1, len(usage.esta_unclassified))
        self.assertTrue(build_visa.check_esta(usage))


class TravelBan(unittest.TestCase):
    """Schema 1.1.0's `travel_ban`: the traveller's own government forbids the trip."""

    def rec(self, status="travel_ban", alternatives=(), notes=None, days=None):
        return {"passport": "KR", "destination": "AF", "status": status,
                "alternative_statuses": list(alternatives), "allowed_stay_days": days,
                "notes": notes}

    def row(self, **kw):
        usage = build_visa.Usage()
        return build_visa.row_from_record(self.rec(**kw), usage), usage

    def test_a_travel_ban_ships_as_a_low_confidence_check_row_with_the_upstream_note(self):
        row, _ = self.row(notes="Travel banned by the Korean government.")
        self.assertEqual(("CHECK", None, True), (row.category, row.days, row.noted))
        self.assertEqual(build_visa.rules.TRAVEL_BAN_FALLBACK_NOTE
                         + " Travel banned by the Korean government.", row.note)

    def test_a_travel_ban_without_a_note_gets_its_own_fallback_not_the_special_one(self):
        row, _ = self.row()
        self.assertEqual(build_visa.rules.TRAVEL_BAN_FALLBACK_NOTE, row.note)
        self.assertNotEqual(build_visa.rules.SPECIAL_FALLBACK_NOTE, row.note)
        self.assertIn("own government forbids", row.note)

    def test_a_destination_only_note_on_a_combined_cell_still_starts_with_the_ban(self):
        row, _ = self.row(alternatives=["evisa"], notes="eVisa available")
        self.assertTrue(row.note.startswith(build_visa.rules.TRAVEL_BAN_FALLBACK_NOTE))
        self.assertTrue(row.note.endswith("eVisa available"))

    def test_a_special_note_is_not_prefixed(self):
        row, _ = self.row(status="special", notes="Tourist card required.")
        self.assertEqual("Tourist card required.", row.note)

    def test_a_travel_ban_to_an_esta_destination_never_becomes_eta(self):
        record = self.rec(alternatives=["eta"], notes="ESTA required.")
        record["destination"] = "US"
        usage = build_visa.Usage()
        row = build_visa.row_from_record(record, usage)
        self.assertEqual("CHECK", row.category)
        self.assertEqual(([], set()), (usage.esta_unclassified, usage.eta_rules))

    def test_the_destinations_own_rule_in_alternatives_never_loosens_a_ban(self):
        for alt in (["evisa"], ["visa_free"], ["eta"], ["evisa", "eta"]):
            row, usage = self.row(alternatives=alt, notes="eVisa / Travel banned")
            self.assertEqual("CHECK", row.category, alt)
            self.assertEqual(set(), usage.eta_rules, alt)

    def test_the_eta_rule_still_fires_for_visa_free_and_only_there(self):
        row, usage = self.row(status="visa_free", alternatives=["eta"])
        self.assertEqual(("ETA", {"alternative"}), (row.category, usage.eta_rules))

    def test_a_partial_ban_filed_as_special_is_unchanged(self):
        row, _ = self.row(status="special", notes="Travel banned in most areas.")
        self.assertEqual(("CHECK", "special"), (row.category, row.status))

    def test_a_status_outside_the_vocabulary_ships_as_a_low_confidence_check_and_is_reported(self):
        row, usage = self.row(status="travel_forbidden")
        self.assertEqual(("CHECK", None, True), (row.category, row.days, row.noted))
        self.assertEqual(build_visa.rules.SPECIAL_FALLBACK_NOTE, row.note)
        self.assertEqual({"travel_forbidden": 1}, usage.unknown_statuses)
        self.assertTrue(any("'travel_forbidden'" in w
                            for w in build_visa.tolerated_warnings(usage)))

    def test_an_unknown_status_keeps_the_upstream_note_and_never_gets_days(self):
        row, _ = self.row(status="travel_forbidden", notes="New rule.", days=30)
        self.assertEqual(("CHECK", None, "New rule."), (row.category, row.days, row.note))

    def test_x_codes_and_unknown_destinations_are_skipped_not_fatal(self):
        recs = [dict(self.rec(status="visa_free"), destination=d, area=None)
                for d in ("XQ", "QQ", "FR")]
        doc = {"passport": "KR", "records": recs}
        usage = build_visa.Usage()
        rows = build_visa.load_row(doc, {"FR"}, usage)
        self.assertEqual({"FR"}, set(rows))
        self.assertEqual({"QQ": 1}, usage.unknown_dests)
        self.assertEqual({"XQ"}, usage.x_skipped)

    def test_both_1_0_0_and_1_1_0_datasets_open(self):
        for version in ("1.0.0", "1.1.0"):
            root = Path(tempfile.mkdtemp())
            self.addCleanup(shutil.rmtree, root, True)
            tiny_dataset(root / "d", n=150, schema_version=version)
            ds = build_visa.Dataset.open(root / "d")
            self.assertEqual(version, ds.index["schema_version"])

    def test_a_new_major_version_is_refused(self):
        root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, root, True)
        tiny_dataset(root / "d", n=150, schema_version="2.0.0")
        with self.assertRaises(SystemExit):
            build_visa.Dataset.open(root / "d")


if __name__ == "__main__":
    unittest.main()
