import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
RUNBOOK = ROOT / "RUNBOOK.md"


class RunbookTest(unittest.TestCase):
    def text(self):
        self.assertTrue(RUNBOOK.is_file(), "RUNBOOK.md is missing from the repo root")
        return RUNBOOK.read_text(encoding="utf-8")

    def test_runbook_exists_and_is_not_empty(self):
        self.assertGreater(len(self.text().strip()), 500)

    def test_runbook_names_every_workflow_file(self):
        text = self.text()
        workflows = sorted(p.name for p in (ROOT / ".github" / "workflows").glob("*.y*ml"))
        self.assertTrue(workflows)
        missing = [w for w in workflows if w not in text]
        self.assertEqual(missing, [], f"RUNBOOK.md does not mention: {missing}")

    def test_runbook_names_every_secret_and_variable_the_workflows_use(self):
        text = self.text()
        used = set()
        for p in (ROOT / ".github" / "workflows").glob("*.y*ml"):
            used |= set(re.findall(r"\b(?:secrets|vars)\.([A-Z][A-Z0-9_]+)", p.read_text(encoding="utf-8")))
        missing = sorted(n for n in used if n not in text)
        self.assertEqual(missing, [], f"RUNBOOK.md does not name: {missing}")

    def test_runbook_contains_no_secret_looking_material(self):
        text = self.text()
        checks = {
            "private key header": r"-----BEGIN [A-Z ]*PRIVATE KEY-----",
            "GitHub token": r"\bgh[pousr]_[A-Za-z0-9]{10,}",
            "long base64 or hex blob": r"[A-Za-z0-9+/=_-]{40,}",
            "email address": r"[\w.+-]+@[\w-]+\.[\w.-]+",
            "token in a URL": r"https?://[^\s/]*:[^\s/]*@",
        }
        for label, pattern in checks.items():
            m = re.search(pattern, text)
            self.assertIsNone(m, f"RUNBOOK.md looks like it contains a {label}: {m and m.group(0)[:12]}...")


if __name__ == "__main__":
    unittest.main()
