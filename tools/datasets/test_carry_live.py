import base64
import hashlib
import json
import sys
import tempfile
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import carry_live as cl  # noqa: E402
import make_datasets as mk  # noqa: E402
from test_make_datasets import FORMATS, GEN, NOW, write_assets  # noqa: E402

BASE = "https://h/site"
SIG = base64.b64encode(b"sig").decode()
ok_verify = lambda m, s, k: True
bad_verify = lambda m, s, k: False


class Site:
    """A fake live site: path -> bytes. fetch(url) -> (status, body) like fetch_live.get."""

    def __init__(self, files):
        self.files = dict(files)
        self.calls = []

    def fetch(self, url):
        self.calls.append(url)
        name = url[len(BASE) + 1:]
        if name in self.files:
            v = self.files[name]
            return (v, b"") if isinstance(v, int) else (200, v)
        return 404, b""


def datasets_files(tmp: Path):
    write_assets(tmp)
    m, files = mk.build(tmp, FORMATS, None, NOW, GEN, advisory=ADVISORY)
    out = {"datasets.json": mk.serialize(m), "datasets.sig": SIG.encode()}
    out.update(files)
    out["advisory.json"] = ADVISORY
    return out


def visa_files(n=3):
    files, passports = {}, {}
    for i in range(n):
        name = f"visa_a{chr(97 + i)}.json"
        body = f'{{"i":{i}}}'.encode()
        files[name] = body
        passports[f"A{i}"] = {"file": name, "bytes": len(body), "sha256": hashlib.sha256(body).hexdigest()}
    files["manifest.json"] = json.dumps({"passports": passports}).encode()
    return files


ADVISORY = json.dumps({"dataFormat": 1, "countries": {f"C{i}": {} for i in range(160)}}).encode()
NOSLEEP = lambda s: None


class CarryDatasets(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.live = datasets_files(Path(self.tmp.name))

    def carry(self, files=None, keys=("k",), verify=ok_verify):
        site = Site(self.live if files is None else files)
        return cl.carry_datasets(BASE, list(keys), site.fetch, NOSLEEP, verify)

    def test_carries_every_listed_file(self):
        code, files = self.carry()
        self.assertEqual(code, cl.OK)
        self.assertEqual(sorted(files), sorted(self.live))

    def test_not_published_yet_is_absent_not_an_error(self):
        self.assertEqual(self.carry({"manifest.json": b"{}"}), (cl.ABSENT, {}))

    def test_an_outage_is_an_error(self):
        with self.assertRaises(cl.CarryError):
            self.carry({"datasets.json": 500, "manifest.json": b"{}"})

    def test_a_missing_signature_a_bad_signature_and_a_bad_file_are_errors(self):
        no_sig = {k: v for k, v in self.live.items() if k != "datasets.sig"}
        with self.assertRaises(cl.CarryError):
            self.carry(no_sig)
        with self.assertRaises(cl.CarryError):
            self.carry(verify=bad_verify)
        tampered = dict(self.live, **{"datasets/facts.json": b"{}"})
        with self.assertRaises(cl.CarryError):
            self.carry(tampered)
        gone = {k: v for k, v in self.live.items() if k != "datasets/entry.json"}
        with self.assertRaises(cl.CarryError):
            self.carry(gone)

    def test_a_manifest_naming_another_path_is_refused(self):
        m = json.loads(self.live["datasets.json"])
        m["datasets"]["climate"]["file"] = "../x.json"
        evil = dict(self.live, **{"datasets.json": json.dumps(m).encode()})
        with self.assertRaises(cl.CarryError):
            self.carry(evil)
        m = json.loads(self.live["datasets.json"])
        m["datasets"]["other"] = m["datasets"]["climate"]
        with self.assertRaises(cl.CarryError):
            self.carry(dict(self.live, **{"datasets.json": json.dumps(m).encode()}))

    def test_write_all_puts_the_manifest_last_and_leaves_no_temp_files(self):
        _, files = self.carry()
        with tempfile.TemporaryDirectory() as o:
            cl.write_all(Path(o), files)
            names = sorted(str(p.relative_to(o)) for p in Path(o).rglob("*") if p.is_file())
            self.assertEqual(names, sorted(files))


class CarryKeepsNewAdvisory(unittest.TestCase):
    def test_the_site_keeps_the_new_advisory_when_the_live_manifest_lists_the_advisory(self):
        with tempfile.TemporaryDirectory() as t:
            live = datasets_files(Path(t))  # its manifest lists "advisory"
            self.assertIn("advisory", json.loads(live["datasets.json"])["datasets"])
            _, files = cl.carry_datasets(BASE, ["k"], Site(live).fetch, NOSLEEP, ok_verify)
            site = Path(t) / "site"
            site.mkdir()
            (site / "advisory.json").write_bytes(b"NEW")
            cl.write_all(site, cl.without_existing_roots(files, site))
            self.assertEqual((site / "advisory.json").read_bytes(), b"NEW")
            self.assertTrue((site / "datasets.json").is_file())

    def test_without_a_site_advisory_the_live_one_is_carried(self):
        with tempfile.TemporaryDirectory() as t:
            live = datasets_files(Path(t))
            _, files = cl.carry_datasets(BASE, ["k"], Site(live).fetch, NOSLEEP, ok_verify)
            self.assertIn("advisory.json", cl.without_existing_roots(files, Path(t) / "empty"))


class CarrySite(unittest.TestCase):
    def carry(self, files, **kw):
        site = Site(files)
        return cl.carry_site(BASE, b"", kw.pop("require", False), keys=[], fetch=site.fetch, sleep=NOSLEEP,
                             now=datetime(2026, 12, 14, tzinfo=timezone.utc), **kw)

    def test_visa_advisory_and_the_live_heartbeat_are_carried_unchanged(self):
        beat = b'{"refreshedAt": "2026-12-08T08:00:00Z"}\n'
        live = dict(visa_files(), **{"advisory.json": ADVISORY, "advisory-heartbeat.json": beat})
        out = self.carry(live)
        self.assertEqual(sorted(out), sorted(live))
        self.assertEqual(out["advisory-heartbeat.json"], beat)  # not refreshed to "now"

    def test_no_live_heartbeat_means_none_is_invented(self):
        out = self.carry(dict(visa_files(), **{"advisory.json": ADVISORY}))
        self.assertNotIn("advisory-heartbeat.json", out)

    def test_a_visa_file_that_does_not_match_its_manifest_refuses(self):
        live = dict(visa_files(), **{"advisory.json": ADVISORY})
        live["visa_aa.json"] = b"tampered"
        with self.assertRaises(cl.CarryError):
            self.carry(live)

    def test_a_signature_is_required_when_signing_is_live(self):
        live = dict(visa_files(), **{"advisory.json": ADVISORY})
        with self.assertRaises(cl.CarryError):
            self.carry(live, require=True)
        self.assertIn("manifest.sig", self.carry(dict(live, **{"manifest.sig": SIG.encode()}), require=True))

    def test_the_whole_output_tree_holds_visa_advisory_and_datasets_together(self):
        with tempfile.TemporaryDirectory() as t:
            ds = datasets_files(Path(t))
            live = dict(visa_files(), **ds)
            site = Site(live)
            _, dfiles = cl.carry_datasets(BASE, ["k"], site.fetch, NOSLEEP, ok_verify)
            files = self.carry(live)
            merged = dict(files, **dfiles)
            for needed in ("manifest.json", "visa_aa.json", "advisory.json", "datasets.json", "datasets.sig",
                           "datasets/vaccines.json"):
                self.assertIn(needed, merged)


if __name__ == "__main__":
    unittest.main()
