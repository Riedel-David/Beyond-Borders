import hashlib
import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

import predeploy_gate as g

NOW = datetime(2026, 12, 9, tzinfo=timezone.utc)
GEN = "2026-12-08T04:00:00+00:00"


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
        self.assertEqual(g.compare(man(grown), man()), [])

    def test_a_few_passports_less_passes_many_fail(self):
        p = passports()
        self.assertEqual(g.compare(man({k: v for k, v in list(p.items())[3:]}), man()), [])
        self.assertTrue(any("gone" in x for x in g.compare(man({k: v for k, v in list(p.items())[4:]}), man())))

    def test_a_sharp_size_drop_fails(self):
        self.assertTrue(any("total size" in x for x in g.compare(man(passports(size=700)), man())))

    def test_one_halved_file_fails(self):
        p = passports()
        p["P000"] = dict(p["P000"], bytes=500)
        self.assertTrue(any("shrank" in x for x in g.compare(man(p), man())))

    def test_an_older_generatedAt_fails(self):
        self.assertTrue(any("older" in x for x in g.compare(man(), man(gen="2026-12-09T04:00:00+00:00"))))

    def test_an_empty_live_manifest_fails_closed(self):
        self.assertTrue(g.compare(man(), man({})))


if __name__ == "__main__":
    unittest.main()
