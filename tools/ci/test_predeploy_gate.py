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
                 mock.patch.dict(os.environ, {"PREDEPLOY_ALLOW_BIG_CHANGE": "1"}), \
                 mock.patch("sys.stdout", new=io.StringIO()):
                self.assertEqual(g.main(["g", d, "https://h"]), 1)


if __name__ == "__main__":
    unittest.main()
