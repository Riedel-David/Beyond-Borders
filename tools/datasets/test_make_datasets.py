import base64
import json
import re
import shutil
import subprocess
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_datasets as mk  # noqa: E402

ROOT = Path(__file__).resolve().parents[2]
NOW = datetime(2026, 12, 14, 6, 0, tzinfo=timezone.utc)
GEN = "2026-12-14T06:00:00+00:00"


def doc(ds_id, n=None, pad=0):
    key, floor = next((d[2], d[3]) for d in mk.DATASETS if d[0] == ds_id)
    places = {f"P{i:03d}": {"v": "x" * pad} for i in range(n or floor)}
    return {key: places}


def write_assets(root: Path, **over):
    for ds_id in mk.IDS:
        d = over.get(ds_id, doc(ds_id))
        (root / f"{ds_id}.json").write_text(json.dumps(d) if not isinstance(d, str) else d)


FORMATS = {i: (1, 35) for i in mk.IDS}


class Build(unittest.TestCase):
    def build(self, live=None, **over):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d), **over)
            return mk.build(Path(d), FORMATS, live, NOW, GEN)

    def test_schema_golden(self):
        m, files = self.build()
        self.assertEqual(list(m), ["manifestVersion", "generatedAt", "datasets"])
        self.assertEqual(m["manifestVersion"], 1)
        self.assertEqual(m["generatedAt"], GEN)
        self.assertEqual(sorted(m["datasets"]), sorted(mk.IDS))
        e = m["datasets"]["vaccines"]
        self.assertEqual(sorted(e), ["bytes", "file", "format", "large", "minAppVersionCode", "revision", "sha256"])
        self.assertEqual(e["file"], "datasets/vaccines.json")
        self.assertEqual((e["format"], e["minAppVersionCode"], e["revision"]), (1, 35, GEN))
        raw = files["datasets/vaccines.json"]
        self.assertEqual(e["bytes"], len(raw))
        import hashlib
        self.assertEqual(e["sha256"], hashlib.sha256(raw).hexdigest())

    def test_large_is_computed_from_the_size(self):
        m, _ = self.build(facts=doc("facts", 150, pad=1000))
        self.assertTrue(m["datasets"]["facts"]["large"])
        self.assertFalse(m["datasets"]["entry"]["large"])

    def test_an_unchanged_sha_keeps_the_live_revision_a_changed_one_gets_generated_at(self):
        first, _ = self.build()
        old_rev = "2026-11-02T06:00:00+00:00"
        for e in first["datasets"].values():
            e["revision"] = old_rev
        second, _ = self.build(live=first, vaccines=doc("vaccines", 160))
        self.assertEqual(second["datasets"]["climate"]["revision"], old_rev)
        self.assertEqual(second["datasets"]["vaccines"]["revision"], GEN)

    def test_a_future_live_revision_is_not_carried(self):
        first, _ = self.build()
        first["datasets"]["climate"]["revision"] = "2027-01-01T00:00:00+00:00"
        second, _ = self.build(live=first)
        self.assertEqual(second["datasets"]["climate"]["revision"], GEN)

    def test_a_malformed_live_manifest_is_ignored(self):
        m, _ = self.build(live={"datasets": {"climate": "oops", "facts": None}})
        self.assertEqual(m["datasets"]["climate"]["revision"], GEN)

    def test_refuses_truncated_unparseable_and_misshapen_files(self):
        for bad in ({"places": {}}, {"nope": 1}, {"places": {"A": {}}}, [1], "{not json"):
            with self.assertRaises(mk.DatasetError, msg=str(bad)):
                self.build(climate=bad)
        with self.assertRaises(mk.DatasetError):
            self.build(climate_regions={"countries": {"A": 1}})

    def test_refuses_a_file_over_the_download_cap(self):
        with self.assertRaises(mk.DatasetError):
            self.build(facts=doc("facts", 150, pad=7000))

    def test_refuses_a_missing_asset(self):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            (Path(d) / "entry.json").unlink()
            with self.assertRaises(mk.DatasetError):
                mk.build(Path(d), FORMATS, None, NOW, GEN)

    def test_generated_at_must_be_the_apps_grammar(self):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            for bad in ("2026-12-14 06:00:00", "2026-12-14T06:00:00+0000", "yesterday"):
                with self.assertRaises(ValueError):
                    mk.build(Path(d), FORMATS, None, NOW, bad)

    def test_real_assets_build_and_the_formats_file_is_complete(self):
        formats = mk.load_formats(mk.FORMATS_FILE.read_bytes())
        m, _ = mk.build(ROOT / "app/src/main/assets", formats, None, NOW, GEN)
        self.assertEqual(sorted(m["datasets"]), sorted(mk.IDS))

    def test_formats_file_rejects_a_missing_or_bad_entry(self):
        good = json.loads(mk.FORMATS_FILE.read_bytes())
        for broken in ({k: v for k, v in good.items() if k != "facts"}, dict(good, facts={"format": 0, "minAppVersionCode": 1}),
                       dict(good, facts={"format": 1}), [1]):
            with self.assertRaises(mk.DatasetError):
                mk.load_formats(json.dumps(broken).encode())


class Skip(unittest.TestCase):
    def manifest(self, gen=GEN):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            return mk.build(Path(d), FORMATS, None, NOW, gen)[0]

    def test_unchanged_and_recent_is_skipped(self):
        live = self.manifest("2026-12-11T06:00:00+00:00")
        self.assertTrue(mk.unchanged(self.manifest(), live, NOW))

    def test_older_than_five_days_is_not_skipped(self):
        live = self.manifest("2026-12-08T05:00:00+00:00")
        self.assertFalse(mk.unchanged(self.manifest(), live, NOW))

    def test_a_changed_sha_or_flag_is_not_skipped(self):
        live = self.manifest("2026-12-13T06:00:00+00:00")
        new = self.manifest()
        new["datasets"]["climate"]["sha256"] = "0" * 64
        self.assertFalse(mk.unchanged(new, live, NOW))
        new = self.manifest()
        new["datasets"]["climate"]["minAppVersionCode"] = 40
        self.assertFalse(mk.unchanged(new, live, NOW))

    def test_a_missing_or_future_live_is_not_skipped(self):
        self.assertFalse(mk.unchanged(self.manifest(), None, NOW))
        self.assertFalse(mk.unchanged(self.manifest(), self.manifest("2026-12-20T06:00:00+00:00"), NOW))


class Cli(unittest.TestCase):
    def test_writes_site_and_reports_skip(self):
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as o:
            write_assets(Path(a))
            out = Path(o) / "site"
            gh = Path(o) / "gh.txt"
            self.assertEqual(mk.main([a, str(out), "--github-output", str(gh)]), 0)
            self.assertTrue((out / "datasets.json").is_file())
            self.assertTrue((out / "datasets" / "climate_regions.json").is_file())
            self.assertEqual(gh.read_text(), "skip=false\n")
            # a second run into the same non-empty dir refuses, and writes nothing more
            self.assertEqual(mk.main([a, str(out)]), 1)

    def test_skip_when_live_matches(self):
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as o:
            write_assets(Path(a))
            live_dir = Path(o) / "live"
            mk.main([a, str(live_dir)])
            gh = Path(o) / "gh.txt"
            self.assertEqual(mk.main([a, str(Path(o) / "new"), "--live", str(live_dir / "datasets.json"),
                                      "--github-output", str(gh)]), 0)
            self.assertEqual(gh.read_text(), "skip=true\n")
            gh.unlink()
            self.assertEqual(mk.main([a, str(Path(o) / "new2"), "--live", str(live_dir / "datasets.json"),
                                      "--no-skip", "--github-output", str(gh)]), 0)
            self.assertEqual(gh.read_text(), "skip=false\n")

    def test_a_bad_asset_writes_nothing(self):
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as o:
            write_assets(Path(a), vaccines={"places": {}})
            out = Path(o) / "site"
            self.assertEqual(mk.main([a, str(out)]), 1)
            self.assertFalse(out.exists())


@unittest.skipUnless(shutil.which("openssl"), "openssl is needed for the signature round trip")
class Signature(unittest.TestCase):
    def test_a_datasets_manifest_signed_with_the_helper_verifies_and_a_changed_byte_does_not(self):
        sys.path.insert(0, str(ROOT / "tools" / "visa"))
        import manifest_sig
        with tempfile.TemporaryDirectory() as d:
            d = Path(d)
            subprocess.run(["openssl", "ecparam", "-name", "prime256v1", "-genkey", "-noout", "-out", str(d / "k.pem")],
                           check=True, capture_output=True)
            pub = subprocess.run(["openssl", "pkey", "-in", str(d / "k.pem"), "-pubout", "-outform", "DER"],
                                 check=True, capture_output=True).stdout
            site = d / "site"
            site.mkdir()
            write_assets(d)
            m, _ = mk.build(d, FORMATS, None, NOW, GEN)
            (site / "datasets.json").write_bytes(mk.serialize(m))
            subprocess.run(["openssl", "dgst", "-sha256", "-sign", str(d / "k.pem"), "-out", str(d / "s.der"),
                            str(site / "datasets.json")], check=True)
            key = base64.b64encode(pub).decode()
            sig = (d / "s.der").read_bytes()
            self.assertTrue(manifest_sig.openssl_verify((site / "datasets.json").read_bytes(), sig, key))
            self.assertFalse(manifest_sig.openssl_verify((site / "datasets.json").read_bytes() + b" ", sig, key))


class SignScript(unittest.TestCase):
    def test_it_refuses_other_file_names_and_a_missing_file(self):
        script = ROOT / "tools" / "visa" / "sign_manifest.sh"
        with tempfile.TemporaryDirectory() as d:
            (Path(d) / "other.json").write_text("{}")
            for name in ("other.json", "datasets.json"):
                r = subprocess.run(["bash", str(script), d, name], capture_output=True, text=True,
                                   env={"PATH": "/usr/bin:/bin", "MANIFEST_SIGNING_KEY": "x"})
                self.assertNotEqual(r.returncode, 0, name)


class Advisory(unittest.TestCase):
    """The sixth entry signs the root advisory.json (the file apps that predate signing read unsigned)."""

    def test_the_entry_lists_the_root_file_and_is_not_copied_under_datasets(self):
        adv = json.dumps(doc("advisory")).encode()
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            m, files = mk.build(Path(d), FORMATS, None, NOW, GEN, advisory=adv)
        e = m["datasets"]["advisory"]
        import hashlib
        self.assertEqual((e["file"], e["sha256"], e["bytes"]), ("advisory.json", hashlib.sha256(adv).hexdigest(), len(adv)))
        self.assertNotIn("advisory.json", files)
        self.assertNotIn("datasets/advisory.json", files)

    def test_advisory_may_exceed_one_megabyte_but_not_four_and_others_stay_at_one(self):
        big = doc("advisory", 200, pad=7000)  # about 1.4 MB
        self.assertGreater(len(json.dumps(big)), mk.MAX_FILE_BYTES)
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d), advisory=big)
            m, _ = mk.build(Path(d), FORMATS, None, NOW, GEN)
            self.assertGreater(m["datasets"]["advisory"]["bytes"], mk.MAX_FILE_BYTES)
            huge = json.dumps(doc("advisory", 200, pad=20000)).encode()  # valid, about 4.0 MB
            self.assertGreater(len(huge), mk.ADVISORY_MAX_BYTES)
            with self.assertRaises(mk.DatasetError):
                mk.build(Path(d), FORMATS, None, NOW, GEN, advisory=huge)
            with self.assertRaises(mk.DatasetError):
                mk.with_advisory({}, huge, FORMATS, NOW, GEN)

    def test_a_truncated_advisory_refuses_the_whole_build(self):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d), advisory=doc("advisory", 10))
            with self.assertRaises(mk.DatasetError):
                mk.build(Path(d), FORMATS, None, NOW, GEN)

    def test_with_advisory_changes_only_the_advisory_entry_and_generated_at(self):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            live, _ = mk.build(Path(d), FORMATS, None, NOW, GEN)
        new_adv = json.dumps(doc("advisory", 200)).encode()
        later = NOW + timedelta(days=7)
        m = mk.with_advisory(live, new_adv, FORMATS, later)
        self.assertEqual(m["generatedAt"], later.isoformat(timespec="seconds"))
        for i in mk.IDS:
            if i != "advisory":
                self.assertEqual(m["datasets"][i], live["datasets"][i], i)
        self.assertNotEqual(m["datasets"]["advisory"]["sha256"], live["datasets"]["advisory"]["sha256"])
        self.assertEqual(m["datasets"]["advisory"]["revision"], later.isoformat(timespec="seconds"))

    def test_with_advisory_keeps_the_revision_of_an_unchanged_file(self):
        with tempfile.TemporaryDirectory() as d:
            write_assets(Path(d))
            live, _ = mk.build(Path(d), FORMATS, None, NOW, GEN)
            same = (Path(d) / "advisory.json").read_bytes()
        m = mk.with_advisory(live, same, FORMATS, NOW + timedelta(days=7))
        self.assertEqual(m["datasets"]["advisory"], live["datasets"]["advisory"])

    def test_with_advisory_script_removes_the_stale_signature_and_reports_a_missing_manifest(self):
        import with_advisory as wa
        with tempfile.TemporaryDirectory() as d:
            site = Path(d)
            self.assertFalse(wa.rewrite(site, FORMATS, NOW))
            assets = site / "assets"
            assets.mkdir()
            write_assets(assets)
            live, _ = mk.build(assets, FORMATS, None, NOW, GEN)
            (site / "datasets.json").write_bytes(mk.serialize(live))
            (site / "datasets.sig").write_text("old")
            (site / "advisory.json").write_text(json.dumps(doc("advisory", 180)))
            self.assertTrue(wa.rewrite(site, FORMATS, NOW + timedelta(days=1)))
            self.assertFalse((site / "datasets.sig").exists())
            self.assertEqual(len(json.loads((site / "datasets.json").read_text())["datasets"]), len(mk.IDS))

    def test_with_advisory_refuses_a_broken_advisory_and_leaves_the_manifest_alone(self):
        import with_advisory as wa
        with tempfile.TemporaryDirectory() as d:
            site = Path(d)
            write_assets(site)
            live, _ = mk.build(site, FORMATS, None, NOW, GEN)
            (site / "datasets.json").write_bytes(mk.serialize(live))
            before = (site / "datasets.json").read_bytes()
            (site / "advisory.json").write_text("<html>")
            with self.assertRaises(mk.DatasetError):
                wa.rewrite(site, FORMATS, NOW)
            self.assertEqual((site / "datasets.json").read_bytes(), before)


if __name__ == "__main__":
    unittest.main()
