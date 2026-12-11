import hashlib
import json
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import check_datasets_published as c  # noqa: E402
import make_datasets as mk  # noqa: E402
from test_make_datasets import FORMATS, GEN, NOW, write_assets  # noqa: E402

SIG = b"AAAA"
ok = lambda m, s, k: True
bad = lambda m, s, k: False


def fixture(gen=GEN):
    with tempfile.TemporaryDirectory() as d:
        write_assets(Path(d))
        m, files = mk.build(Path(d), FORMATS, None, NOW, gen)
    return mk.serialize(m), files


class Check(unittest.TestCase):
    def test_a_healthy_site_has_no_problems(self):
        raw, files = fixture()
        self.assertEqual(c.check(raw, SIG, files, ["k"], NOW, ok), [])

    def test_stale_future_unsigned_badly_signed_and_broken_files_are_reported(self):
        raw, files = fixture()
        late = NOW + timedelta(days=11)
        self.assertTrue(any("older than" in p for p in c.check(raw, SIG, files, ["k"], late, ok)))
        early = NOW - timedelta(days=3)
        self.assertTrue(any("future" in p for p in c.check(raw, SIG, files, ["k"], early, ok)))
        self.assertTrue(any("datasets.sig" in p for p in c.check(raw, None, files, ["k"], NOW, ok)))
        self.assertTrue(any("does not verify" in p for p in c.check(raw, SIG, files, ["k"], NOW, bad)))
        self.assertTrue(any("not served" in p for p in c.check(raw, SIG, dict(files, **{"datasets/facts.json": None}), ["k"], NOW, ok)))
        self.assertTrue(any("does not match" in p for p in c.check(raw, SIG, dict(files, **{"datasets/facts.json": b"{}"}), ["k"], NOW, ok)))

    def test_garbage_is_a_problem_not_a_traceback(self):
        self.assertTrue(c.check(b"<html>", SIG, {}, ["k"], NOW, ok))
        self.assertTrue(c.check(b'{"datasets": []}', SIG, {}, ["k"], NOW, ok))


if __name__ == "__main__":
    unittest.main()
