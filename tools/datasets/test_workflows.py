"""Lint of the three workflows that deploy the Pages site: a deploy replaces the whole site, so each must carry
the datasets files (or build them), and each must run the pre-deploy gate with its datasets check."""
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
WF = ROOT / ".github" / "workflows"


def text(name):
    return (WF / name).read_text(encoding="utf-8")


class PublishWorkflows(unittest.TestCase):
    def test_every_workflow_that_deploys_pages_mentions_datasets_json(self):
        deployers = [p.name for p in sorted(WF.glob("*.y*ml")) if "deploy-pages" in p.read_text(encoding="utf-8")]
        self.assertEqual(deployers, ["advisory-refresh.yml", "datasets-publish.yml", "visa-refresh.yml"])
        for name in deployers:
            self.assertIn("datasets.json", text(name), name)

    def test_the_two_old_publishers_carry_datasets_and_gate_the_result(self):
        for name in ("visa-refresh.yml", "advisory-refresh.yml"):
            t = text(name)
            self.assertIn("tools/datasets/carry_live.py datasets", t, name)
            self.assertIn("tools/ci/predeploy_gate.py", t, name)
            self.assertLess(t.index("carry_live.py datasets"), t.index("predeploy_gate.py"), name)
            self.assertLess(t.index("predeploy_gate.py"), t.index("upload-pages-artifact"), name)

    def test_the_datasets_publisher_builds_signs_gates_then_deploys_in_the_shared_group(self):
        t = text("datasets-publish.yml")
        order = ["carry_live.py site https", "make_datasets.py app/src", 'sign_manifest.sh "$RUNNER', 'predeploy_gate.py "$RUNNER',
                 "uses: actions/upload-pages-artifact", "uses: actions/deploy-pages"]
        idx = [t.index(s) for s in order]
        self.assertEqual(idx, sorted(idx))
        self.assertIn("--build-datasets", t)
        self.assertRegex(t, r"concurrency:\s*\n\s*group: pages-publish\s*\n\s*cancel-in-progress: false")
        self.assertIn("github.ref == 'refs/heads/main'", t)

    def test_the_datasets_publisher_signs_the_advisory_file_it_carries(self):
        t = text("datasets-publish.yml")
        self.assertIn('--advisory "$RUNNER_TEMP/site/advisory.json"', t)

    def test_advisory_refresh_lists_and_signs_the_new_advisory_before_the_gate_and_the_deploy(self):
        t = text("advisory-refresh.yml")
        order = ["python3 -I tools/datasets/carry_live.py datasets", "python3 -I tools/datasets/with_advisory.py",
                 "bash tools/visa/sign_manifest.sh", "python3 -I tools/ci/predeploy_gate.py", "uses: actions/upload-pages-artifact"]
        idx = [t.index(s) for s in order]
        self.assertEqual(idx, sorted(idx))
        self.assertIn("MANIFEST_SIGNING_KEY: ${{ secrets.MANIFEST_SIGNING_KEY }}", t)

    def test_both_content_gates_run_before_anything_is_assembled_and_deployed(self):
        v, a = text("visa-refresh.yml"), text("advisory-refresh.yml")
        self.assertLess(v.index("python3 -I tools/ci/content_gate.py visa"), v.index("bash tools/visa/sign_manifest.sh"))
        self.assertLess(v.index("python3 -I tools/ci/content_gate.py visa"), v.index("python3 -I tools/datasets/carry_live.py datasets"))
        self.assertLess(a.index("python3 -I tools/ci/content_gate.py advisory"), a.index("python3 -I tools/advisory/make_site.py"))
        for t in (v, a):
            self.assertIn("allow_big_change", t)
            self.assertIn("needs.publish.outputs.held == 'true'", t)

    def test_all_three_publishers_share_the_pages_concurrency_group(self):
        for name in ("visa-refresh.yml", "advisory-refresh.yml", "datasets-publish.yml"):
            self.assertIn("group: pages-publish", text(name), name)

    def test_actions_are_pinned_to_a_commit(self):
        for p in WF.glob("*.y*ml"):
            for m in re.finditer(r"^\s*-?\s*uses:\s*(\S+)", p.read_text(encoding="utf-8"), re.M):
                self.assertRegex(m.group(1), r"@[0-9a-f]{40}$", f"{p.name}: {m.group(1)}")

    def test_the_signing_key_is_only_a_secret_reference(self):
        for p in WF.glob("*.y*ml"):
            self.assertNotRegex(p.read_text(encoding="utf-8"), r"BEGIN [A-Z ]*PRIVATE KEY", p.name)

    def test_freshness_checks_the_published_datasets(self):
        t = text("visa-freshness.yml")
        self.assertIn("datasets.json", t)
        self.assertIn("check_datasets_published.py", t)

    def test_vaccines_refresh_is_weekly_on_tuesdays(self):
        self.assertRegex(text("vaccines-refresh.yml"), r'cron: "30 8 \* \* 2"')


if __name__ == "__main__":
    unittest.main()
