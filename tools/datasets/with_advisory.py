"""Re-list advisory.json in the carried datasets.json, so advisory-refresh.yml can ship a new advisory file
together with a manifest that signs it (a deploy is atomic; the manifest and the file it vouches for must change
in the same one).

Usage: python3 -I tools/datasets/with_advisory.py <site-dir> [--formats tools/datasets/formats.json]

<site-dir> holds the verified live datasets.json (tools/datasets/carry_live.py datasets) and the advisory.json
this run publishes. Rewrites datasets.json with only the advisory entry changed and generatedAt renewed; the five
other entries are copied as published. The caller signs the result (tools/visa/sign_manifest.sh <site-dir>
datasets.json); the stale datasets.sig is deleted here so nothing can deploy a signature for the old bytes.

Exit 0 written, 3 there is no datasets.json in <site-dir> (the datasets were never published: datasets-publish.yml
will list the advisory when it first runs), 1 anything else (nothing written).
"""
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import make_datasets as mk  # noqa: E402


def rewrite(site: Path, formats: dict, now: datetime) -> bool:
    """False when there is no datasets.json to extend. Raises mk.DatasetError / OSError / ValueError."""
    path = site / "datasets.json"
    if not path.is_file():
        return False
    live = json.loads(path.read_bytes())
    if not isinstance(live, dict) or not isinstance(live.get("datasets"), dict) or not live["datasets"]:
        raise mk.DatasetError("the carried datasets.json is not a manifest")
    manifest = mk.with_advisory(live, (site / "advisory.json").read_bytes(), formats, now)
    sig = site / "datasets.sig"
    if sig.exists():
        sig.unlink()
    mk.write_atomic(path, mk.serialize(manifest))
    return True


def main(argv) -> int:
    if not argv or argv[0].startswith("-"):
        print(__doc__, file=sys.stderr)
        return 2
    formats_file = Path(argv[argv.index("--formats") + 1]) if "--formats" in argv else mk.FORMATS_FILE
    try:
        done = rewrite(Path(argv[0]), mk.load_formats(formats_file.read_bytes()), datetime.now(timezone.utc))
    except (mk.DatasetError, ValueError, OSError) as e:
        print(f"with_advisory FAILED, nothing deployed from this run: {e}", file=sys.stderr)
        return 1
    if not done:
        print("no datasets.json in the site; the advisory is listed when datasets-publish.yml first runs")
        return 3
    print("datasets.json now lists the advisory.json this run publishes")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
