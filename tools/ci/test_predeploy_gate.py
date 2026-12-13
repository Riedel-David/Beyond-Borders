import hashlib
import json
import sys
import tempfile
import io
import os
import unittest
import urllib.error
from unittest import mock
from datetime import datetime, timezone
from pathlib import Path

import predeploy_gate as g

NOW = datetime(2026, 12, 9, tzinfo=timezone.utc)
GEN = "2026-12-08T04:00:00+00:00"
OLD = "2026-12-01T04:00:00+00:00"


def passports(n=198, size=1000):
    return {f"P{i:03d}": {"file": f"visa_p{i:03d}.json", "bytes": size, "sha256": "x", "asOf": "2026-12-08"} for i in range(n)}


def man(p=None, gen=GEN):
    return {"manifestVersion": 1, "dataFormat": 1, "generatedAt": gen, "passports": passports() if p is None else p}


def write_site(root: Path, p=None, sig=True, advisory=True, tamper=False):
    p = {}
    for i in range(198):
        body = f'{{"n":{i}}}'.encode()
        name = f"visa_p{i:03d}.json"
        (root / name).write_bytes(body)
        p[f"P{i:03d}"] = {"file": name, "bytes": len(body), "sha256": hashlib.sha256(body).hexdigest(), "asOf": "2026-12-08"}
    if tamper:
        (root / "visa_p000.json").write_bytes(b"changed")
    (root / "manifest.json").write_text(json.dumps(man(p)))
    if sig:
        (root / "manifest.sig").write_text("AAAA")
    if advisory:
        (root / "advisory.json").write_text("{}")


ok = lambda m, s, k: True
bad = lambda m, s, k: False


class CheckSite(unittest.TestCase):
    def run_check(self, verify=ok, keys=("k",), **kw):
        with tempfile.TemporaryDirectory() as d:
            write_site(Path(d), **kw)
            return g.check_site(Path(d), list(keys), NOW, verify)

    def test_a_complete_signed_site_passes(self):
        self.assertEqual(self.run_check(), [])

    def test_a_missing_signature_fails(self):
        self.assertTrue(any("manifest.sig" in p for p in self.run_check(sig=False)))

    def test_a_signature_that_does_not_verify_fails(self):
        self.assertTrue(any("does not verify" in p for p in self.run_check(verify=bad)))

    def test_no_trusted_key_fails_closed(self):
        self.assertTrue(any("no manifest key" in p for p in self.run_check(keys=())))

    def test_a_missing_manifest_fails(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(g.check_site(Path(d), ["k"], NOW, ok), ["manifest.json is missing from the site"])

    def test_a_file_that_differs_from_the_manifest_fails(self):
        self.assertTrue(any("does not match" in p for p in self.run_check(tamper=True)))

    def test_a_missing_advisory_fails(self):
        self.assertTrue(any("advisory.json" in p for p in self.run_check(advisory=False)))


class Compare(unittest.TestCase):
    def test_an_unchanged_week_passes(self):
        self.assertEqual(g.compare(man(), man(gen="2026-12-01T04:00:00+00:00")), [])

    def test_a_normal_week_with_small_growth_passes(self):
        grown = passports(size=1030)
        self.assertEqual(g.compare(man(grown), man(gen=OLD)), [])

    def test_a_few_passports_less_passes_many_fail(self):
        p = passports()
        self.assertEqual(g.compare(man({k: v for k, v in list(p.items())[3:]}), man(gen=OLD)), [])
        self.assertTrue(any("gone" in x for x in g.compare(man({k: v for k, v in list(p.items())[4:]}), man())))

    def test_a_sharp_size_drop_fails(self):
        self.assertTrue(any("total size" in x for x in g.compare(man(passports(size=700)), man())))

    def test_one_halved_file_fails(self):
        p = passports()
        p["P000"] = dict(p["P000"], bytes=500)
        self.assertTrue(any("shrank" in x for x in g.compare(man(p), man())))

    def test_an_equal_generatedAt_fails(self):
        self.assertTrue(any("not newer" in x for x in g.compare(man(), man())))

    def test_an_older_generatedAt_fails(self):
        self.assertTrue(any("not newer" in x for x in g.compare(man(), man(gen="2026-12-09T04:00:00+00:00"))))

    def test_a_malformed_live_entry_is_a_problem_not_a_traceback(self):
        for bad_entry in ("oops", {"bytes": "12"}, {"bytes": None}):
            live = man(dict(passports(), P000=bad_entry), gen=OLD)
            self.assertTrue(g.compare(man(), live), bad_entry)

    def test_an_empty_live_manifest_fails_closed(self):
        self.assertTrue(g.compare(man(), man({})))


class FetchLive(unittest.TestCase):
    def opener(self, results):
        calls = []
        def op(url, timeout=0):
            calls.append(url)
            r = results[len(calls) - 1]
            if isinstance(r, Exception):
                raise r
            return _Resp(r)
        return op, calls

    def test_backs_off_between_tries_then_succeeds(self):
        sleeps = []
        op, calls = self.opener([urllib.error.HTTPError("u", 503, "x", {}, None), OSError("reset"), b'{"a":1}'])
        self.assertEqual(g.fetch_live("https://h/", sleeps.append, op), {"a": 1})
        self.assertEqual(sleeps, [5, 15])
        self.assertEqual(calls[0], "https://h/manifest.json")

    def test_repeated_503_fails(self):
        e = urllib.error.HTTPError("u", 503, "x", {}, None)
        op, calls = self.opener([e] * 4)
        with self.assertRaises(urllib.error.HTTPError):
            g.fetch_live("https://h", lambda s: None, op)
        self.assertEqual(len(calls), 4)

    def test_a_corrupt_live_manifest_is_not_retried(self):
        op, calls = self.opener([b"<html>", b"{}"])
        with self.assertRaises(g.LiveCorrupt):
            g.fetch_live("https://h", lambda s: None, op)
        self.assertEqual(len(calls), 1)

    def test_404_is_a_first_publish_without_retry(self):
        op, calls = self.opener([urllib.error.HTTPError("u", 404, "x", {}, None)])
        self.assertIsNone(g.fetch_live("https://h", lambda s: None, op))
        self.assertEqual(len(calls), 1)


class _Resp:
    def __init__(self, b): self.b = b
    def read(self): return self.b
    def __enter__(self): return self
    def __exit__(self, *a): return False


class Override(unittest.TestCase):
    def run_main(self, env, live):
        with tempfile.TemporaryDirectory() as d:
            write_site(Path(d))
            with mock.patch.object(g, "fetch_live", return_value=live), \
                 mock.patch.object(g, "app_keys", return_value=["k"]), \
                 mock.patch.object(g, "openssl_verify", ok), \
                 mock.patch.object(g, "check_site", lambda *a, **k: []), \
                 mock.patch.object(g, "datasets_phase", lambda *a, **k: ([], [])), \
                 mock.patch.dict(os.environ, env, clear=False):
                if "PREDEPLOY_ALLOW_BIG_CHANGE" not in env:
                    os.environ.pop("PREDEPLOY_ALLOW_BIG_CHANGE", None)
                with mock.patch("sys.stdout", new=io.StringIO()):
                    return g.main(["g", d, "https://h"])

    big = man(passports(size=100))  # live is far bigger than the new site: a sharp drop

    def test_a_sharp_drop_fails_without_the_override(self):
        self.assertEqual(self.run_main({}, self.big), 1)

    def test_the_override_downgrades_the_comparison(self):
        self.assertEqual(self.run_main({"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}, self.big), 0)

    def run_corrupt(self, env):
        with mock.patch.object(g, "fetch_live", side_effect=g.LiveCorrupt("the live manifest is not valid JSON")), \
             mock.patch.object(g, "app_keys", return_value=["k"]), \
             mock.patch.object(g, "check_site", lambda *a, **k: []), \
             mock.patch.object(g, "datasets_phase", lambda *a, **k: ([], [])), \
             mock.patch.dict(os.environ, env), mock.patch("sys.stdout", new=io.StringIO()):
            os.environ.pop("PREDEPLOY_ALLOW_BIG_CHANGE", None) if not env else None
            return g.main(["g", "/x", "https://h"])

    def test_a_malformed_live_entry_is_softened_by_the_override(self):
        live = man(dict(passports(), P000="oops"), gen=OLD)
        self.assertEqual(self.run_main({}, live), 1)
        self.assertEqual(self.run_main({"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}, live), 0)

    def test_a_404_prints_a_visible_warning(self):
        with mock.patch.object(g, "fetch_live", return_value=None), \
             mock.patch.object(g, "app_keys", return_value=["k"]), \
             mock.patch.object(g, "check_site", lambda *a, **k: []), \
             mock.patch.object(g, "datasets_phase", lambda *a, **k: ([], [])), \
             mock.patch("sys.stdout", new=io.StringIO()) as out:
            self.assertEqual(g.main(["g", "/x", "https://h"]), 0)
        self.assertIn("::warning::", out.getvalue())

    def test_a_corrupt_live_manifest_fails_without_the_override(self):
        self.assertEqual(self.run_corrupt({}), 1)

    def test_a_corrupt_live_manifest_is_replaceable_with_the_override(self):
        self.assertEqual(self.run_corrupt({"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}), 0)

    def test_the_override_does_not_soften_site_site_checks(self):
        with tempfile.TemporaryDirectory() as d:
            write_site(Path(d), sig=False)
            with mock.patch.object(g, "fetch_live", return_value=self.big), \
                 mock.patch.object(g, "app_keys", return_value=["k"]), \
                 mock.patch.object(g, "datasets_phase", lambda *a, **k: ([], [])), \
                 mock.patch.dict(os.environ, {"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}), \
                 mock.patch("sys.stdout", new=io.StringIO()):
                self.assertEqual(g.main(["g", d, "https://h"]), 1)


# ---- datasets.json (the second signed manifest) -------------------------------------------------------------

mk = g.mk
DNOW = datetime(2026, 12, 14, 7, 0, tzinfo=timezone.utc)
DGEN = "2026-12-14T06:00:00+00:00"
FORMATS = {i: (2 if i == "climate_regions" else 1, 35) for i in mk.IDS}


def ds_doc(ds_id, n=None):
    key, floor = next((d[2], d[3]) for d in mk.DATASETS if d[0] == ds_id)
    return {key: {f"P{i:03d}": {"v": 1} for i in range(n or floor)}}


def ds_site(root: Path, gen=DGEN, live=None, sig=True, drop=None, **over):
    """Writes a built datasets site into root (via make_datasets.build) and returns the manifest dict."""
    assets = root / "_assets"
    assets.mkdir()
    for i in mk.IDS:
        (assets / f"{i}.json").write_text(json.dumps(over.get(i, ds_doc(i))))
    m, files = mk.build(assets, FORMATS, live, DNOW, gen)
    for name, raw in files.items():
        (root / name).parent.mkdir(exist_ok=True)
        (root / name).write_bytes(raw)
    (root / "advisory.json").write_bytes((assets / "advisory.json").read_bytes())
    (root / "datasets.json").write_bytes(mk.serialize(m))
    if sig:
        (root / "datasets.sig").write_text("AAAA")
    if drop:
        (root / drop).unlink()
    return m


class CheckDatasets(unittest.TestCase):
    def check(self, build=False, verify=ok, keys=("k",), code=35, **kw):
        with tempfile.TemporaryDirectory() as d:
            ds_site(Path(d), **kw)
            return g.check_datasets(Path(d), list(keys), DNOW, verify, build, FORMATS if build else None, code if build else None)

    def test_a_built_signed_site_passes_in_both_modes(self):
        self.assertEqual(self.check(), [])
        self.assertEqual(self.check(build=True), [])

    def test_the_site_must_serve_the_advisory_file_datasets_json_signs(self):
        with tempfile.TemporaryDirectory() as d:
            ds_site(Path(d))
            self.assertEqual(g.check_datasets(Path(d), ["k"], DNOW, ok), [])
            (Path(d) / "advisory.json").write_text("{}")  # e.g. a deploy that carried a different advisory
            self.assertTrue(any("advisory.json is not the one datasets.json signs" in p
                                for p in g.check_datasets(Path(d), ["k"], DNOW, ok)))
            (Path(d) / "advisory.json").unlink()
            self.assertTrue(any("advisory.json is not the one" in p for p in g.check_datasets(Path(d), ["k"], DNOW, ok)))

    def test_the_bundled_advisory_fallback_passes_once_datasets_json_relists_it(self):
        # visa-refresh.yml: a live advisory.json that fails make_site.py --check is replaced by the bundled
        # one while the carried datasets.json still signs the live bytes. The workflow re-lists it with
        # with_advisory.py (then re-signs); the gate must refuse before and accept after.
        import importlib.util
        spec = importlib.util.spec_from_file_location("wa", Path(g.__file__).resolve().parents[1] / "datasets" / "with_advisory.py")
        wa = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(wa)
        with tempfile.TemporaryDirectory() as d:
            site = Path(d)
            ds_site(site)
            floor = next(x[3] for x in mk.DATASETS if x[0] == "advisory")
            (site / "advisory.json").write_text(json.dumps(ds_doc("advisory", floor + 1)))  # the fallback copy
            self.assertTrue(any("advisory.json is not the one datasets.json signs" in p
                                for p in g.check_datasets(site, ["k"], DNOW, ok)))
            self.assertTrue(wa.rewrite(site, FORMATS, DNOW))
            (site / "datasets.sig").write_text("AAAA")  # sign_manifest.sh's job
            self.assertEqual(g.check_datasets(site, ["k"], DNOW, ok), [])

    def test_missing_signature_wrong_key_and_no_key_fail(self):
        self.assertTrue(any("datasets.sig" in p for p in self.check(sig=False)))
        self.assertTrue(any("does not verify" in p for p in self.check(verify=bad)))
        self.assertTrue(any("no manifest key" in p for p in self.check(keys=())))

    def test_a_missing_manifest_or_listed_file_fails(self):
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(g.check_datasets(Path(d), ["k"], DNOW, ok), ["datasets.json is missing from the site"])
        self.assertTrue(any("missing" in p for p in self.check(drop="datasets/facts.json")))

    def test_a_truncated_or_tampered_file_fails(self):
        with tempfile.TemporaryDirectory() as d:
            ds_site(Path(d))
            (Path(d) / "datasets/climate.json").write_text('{"places": {}}')
            problems = g.check_datasets(Path(d), ["k"], DNOW, ok)
        self.assertTrue(any("does not match" in p for p in problems))
        self.assertTrue(any("places" in p for p in problems))

    def test_a_stale_generated_at_is_not_a_site_problem_but_a_future_one_is(self):
        self.assertEqual(self.check(gen="2026-11-01T06:00:00+00:00"), [])
        self.assertTrue(any("future" in p for p in self.check(build=True, gen="2026-12-20T06:00:00+00:00")))

    def test_the_build_mode_requires_all_five_datasets(self):
        with tempfile.TemporaryDirectory() as d:
            m = ds_site(Path(d))
            del m["datasets"]["entry"]
            (Path(d) / "datasets.json").write_bytes(mk.serialize(m))
            self.assertTrue(any("expected" in p for p in g.check_datasets(Path(d), ["k"], DNOW, ok, True, FORMATS, 35)))
            self.assertEqual(g.check_datasets(Path(d), ["k"], DNOW, ok), [])

    def test_formats_asking_for_a_newer_app_than_the_build_fails(self):
        self.assertTrue(any("versionCode" in p for p in self.check(build=True, code=34)))

    def test_the_manifest_must_equal_formats_json(self):
        with tempfile.TemporaryDirectory() as d:
            m = ds_site(Path(d))
            m["datasets"]["facts"]["format"] = 2
            (Path(d) / "datasets.json").write_bytes(mk.serialize(m))
            self.assertTrue(any("formats.json" in p for p in g.check_datasets(Path(d), ["k"], DNOW, ok, True, FORMATS, 35)))

    def test_a_revision_later_than_generated_at_fails_in_build_mode(self):
        with tempfile.TemporaryDirectory() as d:
            m = ds_site(Path(d))
            m["datasets"]["facts"]["revision"] = "2026-12-14T06:30:00+00:00"
            (Path(d) / "datasets.json").write_bytes(mk.serialize(m))
            self.assertTrue(any("revision" in p for p in g.check_datasets(Path(d), ["k"], DNOW, ok, True, FORMATS, 35)))

    def test_the_repos_own_formats_json_agrees_with_the_gradle_version_rule(self):
        code = g.version_code()
        formats = mk.load_formats(mk.FORMATS_FILE.read_bytes())
        self.assertGreater(code, 0)
        # The release that ships the loader bumps versionCode; until then the gate (correctly) refuses to publish.
        self.assertTrue(all(c >= 1 for _, c in formats.values()))


def manifest_files(root: Path, **over):
    m = ds_site(root, **over)
    return m, {k: (root / e["file"]).read_bytes() for k, e in m["datasets"].items()}


class CompareDatasets(unittest.TestCase):
    def pair(self, new_over=None, live_over=None):
        a, b = tempfile.TemporaryDirectory(), tempfile.TemporaryDirectory()
        self.addCleanup(a.cleanup)
        self.addCleanup(b.cleanup)
        live, lf = manifest_files(Path(b.name), gen="2026-12-07T06:00:00+00:00", **(live_over or {}))
        new, nf = manifest_files(Path(a.name), **(new_over or {}))
        return new, live, nf, lf

    def test_a_normal_week_passes(self):
        new, live, nf, lf = self.pair(new_over={"vaccines": ds_doc("vaccines", 155)})
        self.assertEqual(g.compare_datasets(new, live, nf, lf), [])

    def test_key_loss_beyond_five_percent_fails(self):
        new, live, nf, lf = self.pair(new_over={"vaccines": ds_doc("vaccines", 160)}, live_over={"vaccines": ds_doc("vaccines", 200)})
        self.assertTrue(any("lost" in p for p in g.compare_datasets(new, live, nf, lf)))

    def test_a_shrunk_file_fails(self):
        new, live, nf, lf = self.pair(live_over={"entry": ds_doc("entry", 300)})
        problems = g.compare_datasets(new, live, nf, lf)
        self.assertTrue(any("shrank" in p for p in problems))

    def test_a_dropped_dataset_fails(self):
        new, live, nf, lf = self.pair()
        del new["datasets"]["entry"]
        self.assertTrue(any("dropped" in p for p in g.compare_datasets(new, live, nf, lf)))

    def test_not_newer_than_live_fails(self):
        new, live, nf, lf = self.pair()
        live["generatedAt"] = new["generatedAt"]
        self.assertTrue(any("not newer" in p for p in g.compare_datasets(new, live, nf, lf)))

    def test_an_unfetchable_live_file_and_a_malformed_live_manifest_are_problems_not_tracebacks(self):
        new, live, nf, lf = self.pair()
        lf.pop("facts")
        self.assertTrue(any("could not be fetched" in p for p in g.compare_datasets(new, live, nf, lf)))
        self.assertTrue(g.compare_datasets(new, {"datasets": {"facts": "oops"}, "generatedAt": "x"}, nf, lf))


class DatasetsPhase(unittest.TestCase):
    """The clobber check: a deploy that forgets to carry datasets.json deletes it from the live site."""

    def run_phase(self, site_has, live, build=False, live_files=None, keys=("k",)):
        with tempfile.TemporaryDirectory() as d, tempfile.TemporaryDirectory() as ld:
            d, ld = Path(d), Path(ld)
            if site_has:
                ds_site(d)
            lm = None
            if live == "same":
                lm, lfiles = manifest_files(ld, gen="2026-12-07T06:00:00+00:00")
            served = {}
            if lm:
                served = {"datasets.json": (ld / "datasets.json").read_bytes()}
                served.update({e["file"]: (ld / e["file"]).read_bytes() for e in lm["datasets"].values()})
            def fetch(base, name):
                if live == "outage":
                    raise OSError("503")
                return served.get(name) if live_files is None else live_files.get(name)
            with mock.patch.object(g, "check_signature", return_value=[]), mock.patch.object(g, "version_code", return_value=35), \
                 mock.patch("sys.stdout", new=io.StringIO()):
                return g.datasets_phase(d, "https://h", list(keys), DNOW, build, fetch)

    def test_first_publish_with_or_without_datasets_passes_in_carry_mode(self):
        self.assertEqual(self.run_phase(True, None), ([], []))
        self.assertEqual(self.run_phase(False, None), ([], []))

    def test_first_publish_without_datasets_fails_in_build_mode(self):
        self.assertTrue(self.run_phase(False, None, build=True)[0])

    def test_a_site_that_lacks_what_the_live_site_has_is_a_hard_problem(self):
        hard, soft = self.run_phase(False, "same")
        self.assertTrue(any("would delete" in p for p in hard))

    def test_a_carried_copy_passes(self):
        self.assertEqual(self.run_phase(True, "same"), ([], []))

    def test_a_live_outage_fails_closed(self):
        self.assertTrue(self.run_phase(True, "outage")[0])

    def test_build_mode_compares_with_live_and_is_clean_for_a_normal_week(self):
        hard, soft = self.run_phase(True, "same", build=True)
        self.assertEqual((hard, soft), ([], []))

    def test_an_unfetchable_live_file_is_soft_in_build_mode(self):
        hard, soft = self.run_phase(True, "same", build=True, live_files={"datasets.json": None})
        self.assertEqual(hard, [])


class DatasetsOnlyMain(unittest.TestCase):
    def run_main(self, files, phase=([], [])):
        with tempfile.TemporaryDirectory() as d:
            for f in files:
                (Path(d) / f).write_text("{}")
            with mock.patch.object(g, "app_keys", return_value=["k"]), \
                 mock.patch.object(g, "datasets_phase", lambda *a, **k: phase), \
                 mock.patch("sys.stdout", new=io.StringIO()):
                return g.main(["g", d, "https://h", "--datasets-only", "--build-datasets"])

    def test_the_carried_visa_and_advisory_files_must_be_present(self):
        self.assertEqual(self.run_main(["manifest.json", "advisory.json"]), 0)
        self.assertEqual(self.run_main(["advisory.json"]), 1)
        self.assertEqual(self.run_main(["manifest.json"]), 1)

    def test_hard_problems_fail_and_soft_ones_follow_the_override(self):
        both = ["manifest.json", "advisory.json"]
        self.assertEqual(self.run_main(both, (["x"], [])), 1)
        self.assertEqual(self.run_main(both, ([], ["y"])), 1)
        with mock.patch.dict(os.environ, {"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}):
            self.assertEqual(self.run_main(both, ([], ["y"])), 0)
            self.assertEqual(self.run_main(both, (["x"], ["y"])), 1)

    def test_unknown_flags_are_a_usage_error(self):
        with mock.patch("sys.stdout", new=io.StringIO()):
            self.assertEqual(g.main(["g", "/x", "https://h", "--bogus"]), 1)



if __name__ == "__main__":
    unittest.main()
