"""Health check of the PUBLISHED datasets manifest (what the app's dataset updater reads).

Usage: python3 -I tools/datasets/check_datasets_published.py [base-url]
Prints one problem per line and always exits 0; visa-freshness.yml turns the lines into an issue. Nothing
printed means healthy: datasets.json reachable, datasets.sig verifies with a key the app trusts, generatedAt
at most 10 days old (the publisher re-signs at least weekly, so older means it stopped), and every listed file
served with the sha256 and size the manifest states.
"""
import hashlib
import json
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "visa"))
from check_published import check_signature, get  # noqa: E402
from manifest_sig import KEYS_FILE, app_keys, openssl_verify  # noqa: E402
from make_site import validate_generated_at  # noqa: E402

BASE = "https://riedel-david.github.io/Beyond-Borders"
MAX_AGE = timedelta(days=10)
FILE_RE_PREFIX = "datasets/"


def check(raw: bytes, sig, files: dict, keys: list, now: datetime, verify=openssl_verify) -> list:
    """files: {listed file name: bytes or None}. Pure; the network is in main."""
    problems = [p.replace("manifest.sig", "datasets.sig").replace("manifest.json", "datasets.json")
                for p in check_signature(raw, None if sig is None else sig.decode("utf-8", "replace"), keys, verify)]
    try:
        m = json.loads(raw)
        entries = m["datasets"]
        if not isinstance(entries, dict) or not entries:
            raise TypeError("no datasets listed")
    except (ValueError, KeyError, TypeError) as e:
        return problems + [f"datasets.json is unusable: {e!r}"]
    if m.get("manifestVersion") != 1:
        problems.append(f"datasets.json manifestVersion is {m.get('manifestVersion')!r}, expected 1")
    try:
        generated = validate_generated_at(m.get("generatedAt"))
        if now - generated > MAX_AGE:
            problems.append(f"datasets.json generatedAt {m['generatedAt']} is older than {MAX_AGE.days} days")
        if generated - now > timedelta(days=1):
            problems.append(f"datasets.json generatedAt {m['generatedAt']} is in the future")
    except ValueError as e:
        problems.append(str(e))
    for ds_id, e in sorted(entries.items()):
        name = e.get("file") if isinstance(e, dict) else None
        body = files.get(name)
        if body is None:
            problems.append(f"{ds_id}: the listed file is not served")
        elif hashlib.sha256(body).hexdigest() != e.get("sha256") or len(body) != e.get("bytes"):
            problems.append(f"{ds_id}: the served file does not match datasets.json")
    return problems


def main(argv: list) -> int:
    base = (argv[1] if len(argv) > 1 else BASE).rstrip("/")
    try:
        raw = get(f"{base}/datasets.json")
        if raw is None:
            print("datasets.json is not published (HTTP 404)")
            return 0
        sig = get(f"{base}/datasets.sig")
        entries = json.loads(raw).get("datasets", {})
        files = {}
        for e in entries.values() if isinstance(entries, dict) else ():
            name = e.get("file") if isinstance(e, dict) else None
            if isinstance(name, str) and name.startswith(FILE_RE_PREFIX) and ".." not in name:
                files[name] = get(f"{base}/{name}")
    except Exception as e:  # noqa: BLE001
        print(f"datasets.json could not be fetched or read: {e}")
        return 0
    keys = app_keys(KEYS_FILE.read_text(encoding="utf-8"))
    for p in check(raw, sig, files, keys, datetime.now(timezone.utc)):
        print(p)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
