"""Carry the live Pages site into a new one, so a deploy that replaces the whole site deletes nothing.

Usage: python3 -I tools/datasets/carry_live.py fetch-manifest <base-url> <dest>
       python3 -I tools/datasets/carry_live.py datasets <base-url> <site-dir>
       python3 -I tools/datasets/carry_live.py site <base-url> <site-dir> <fallback-advisory.json> [--require-signature]

  fetch-manifest  copies the live datasets.json to <dest> (input for make_datasets.py --live); no verification.
  datasets        writes the live datasets.json, datasets.sig and every file it lists (the advisory entry lists the
                  root advisory.json) into <site-dir>, after
                  checking the signature against the keys the app trusts and every sha256/size. Used by the
                  visa and advisory publishers, whose deploy would otherwise delete them.
  site            writes the live visa files (manifest.json, manifest.sig, visa_*.json, verified against the live
                  manifest), advisory.json and the live advisory heartbeat into an empty <site-dir>: the pieces
                  datasets-publish.yml must not delete. The heartbeat is carried, never refreshed: it proves the
                  advisory job ran, and this job did not. The advisory logic is tools/advisory/make_site.py's.

Exit 0 carried, 3 the file is not published yet (404, or Pages' first-request 503 on an up site), 1 anything
else; nothing half-written is left behind that a later step would trust (writes are atomic, manifest last).
"""
import importlib.util
import base64
import binascii
import hashlib
import json
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]


def _load(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


fetch_live = _load(TOOLS / "advisory" / "fetch_live.py", "carry_fetch_live")
manifest_sig = _load(TOOLS / "visa" / "manifest_sig.py", "carry_manifest_sig")
adv_site = _load(TOOLS / "advisory" / "make_site.py", "carry_advisory_make_site")
mk = _load(Path(__file__).resolve().parent / "make_datasets.py", "carry_make_datasets")

ABSENT, OK, ERROR = fetch_live.ABSENT, fetch_live.OK, fetch_live.ERROR


class CarryError(Exception):
    pass


def live_get(base: str, name: str, fetch=fetch_live.get, sleep=time.sleep):
    """(OK, bytes) or (ABSENT, None); raises CarryError for anything else."""
    base = base.rstrip("/")
    try:
        return fetch_live.fetch_live(f"{base}/{name}", f"{base}/manifest.json", fetch=fetch, sleep=sleep)
    except fetch_live.LiveError as e:
        raise CarryError(str(e))


def carry_datasets(base: str, keys: list, fetch=fetch_live.get, sleep=time.sleep, verify=manifest_sig.openssl_verify):
    """Returns (OK, {file name: bytes}) or (ABSENT, {}); raises CarryError on anything that does not verify."""
    code, raw = live_get(base, "datasets.json", fetch, sleep)
    if code == ABSENT:
        return ABSENT, {}
    code, sig = live_get(base, "datasets.sig", fetch, sleep)
    if code == ABSENT:
        raise CarryError("the live datasets.json has no datasets.sig: carrying it unsigned would make apps reject it")
    try:
        der = base64.b64decode(sig.strip(), validate=True)
    except (binascii.Error, ValueError):
        raise CarryError("the live datasets.sig is not valid base64")
    if not der:
        raise CarryError("the live datasets.sig is empty")
    if keys and not any(verify(raw, der, k) for k in keys):
        raise CarryError("the live datasets.sig does not verify against datasets.json with any key the app trusts "
                         "(a deploy may still be propagating; re-run later)")
    try:
        manifest = json.loads(raw)
        entries = manifest["datasets"]
    except (ValueError, KeyError, TypeError) as e:
        raise CarryError(f"the live datasets.json is unusable: {e!r}")
    if not isinstance(entries, dict) or not entries:
        raise CarryError("the live datasets.json lists no datasets")
    files = {"datasets.json": raw, "datasets.sig": sig}
    for ds_id, e in sorted(entries.items()):
        if ds_id not in mk.IDS or not isinstance(e, dict) or e.get("file") != mk.entry_file(ds_id):
            raise CarryError(f"the live datasets.json lists an unexpected entry {ds_id!r}")
        code, body = live_get(base, e["file"], fetch, sleep)
        if code == ABSENT:
            raise CarryError(f"{e['file']} is listed by the live datasets.json but not served")
        if len(body) != e.get("bytes") or hashlib.sha256(body).hexdigest() != e.get("sha256"):
            raise CarryError(f"{e['file']} does not match the live datasets.json's size and sha256")
        files[e["file"]] = body
    return OK, files


def carry_site(base: str, fallback_advisory: bytes, require_signature: bool, keys: list = None,
               fetch=fetch_live.get, sleep=time.sleep, now: datetime = None) -> dict:
    """The live visa files, advisory.json and the live heartbeat as {file name: bytes}."""
    code, advisory = live_get(base, "advisory.json", fetch, sleep)
    if code == ABSENT:
        advisory = fallback_advisory  # nothing live yet; same rule as visa-refresh.yml
    def get(url):
        status, body = fetch(url)
        if status != 200:
            raise adv_site.SiteError(f"cannot fetch {url}: HTTP {status}")
        return body
    def get_optional(url):
        status, body = fetch(url)
        if status == 404:
            return None
        if status != 200:
            raise adv_site.SiteError(f"cannot fetch {url}: HTTP {status}")
        return body
    try:
        files = adv_site.build(advisory, base, get=get, now=now, get_optional=get_optional,
                               require_signature=require_signature, keys=keys)
        files.pop(adv_site.HEARTBEAT_FILE, None)
        code, beat = live_get(base, adv_site.HEARTBEAT_FILE, fetch, sleep)
        if code == OK:
            adv_site.check_heartbeat(beat, now or datetime.now(timezone.utc))
            files[adv_site.HEARTBEAT_FILE] = beat
    except adv_site.SiteError as e:
        raise CarryError(str(e))
    return files


def without_existing_roots(files: dict, out: Path) -> dict:
    """Drops the root-level files a dataset entry lists (advisory.json) when <out> already has one. The caller
    put it there on purpose: advisory-refresh.yml has just built a NEW advisory.json and re-lists it itself
    (with_advisory.py), so carrying the live bytes over it would sign last week's data."""
    roots = set(mk.ENTRY_FILES.values())
    return {k: v for k, v in files.items() if not (k in roots and (out / k).exists())}


def write_all(out: Path, files: dict) -> None:
    for name, raw in sorted(files.items(), key=lambda kv: kv[0] in ("datasets.json", "manifest.json")):
        mk.write_atomic(out / name, raw)  # the manifests last


def main(argv) -> int:
    require = "--require-signature" in argv
    argv = [a for a in argv if a != "--require-signature"]
    if len(argv) < 3 or argv[0] not in ("fetch-manifest", "datasets", "site"):
        print(__doc__, file=sys.stderr)
        return 2
    cmd, base = argv[0], argv[1]
    try:
        if cmd == "fetch-manifest":
            code, raw = live_get(base, "datasets.json")
            if code == ABSENT:
                print("no live datasets.json (first publish)")
                return ABSENT
            mk.write_atomic(Path(argv[2]), raw)
            return OK
        out = Path(argv[2])
        if cmd == "datasets":
            keys = manifest_sig.app_keys(manifest_sig.KEYS_FILE.read_text(encoding="utf-8"))
            code, files = carry_datasets(base, keys)
            if code == ABSENT:
                print("no live datasets.json yet; nothing to carry")
                return ABSENT
            files = without_existing_roots(files, out)
        else:
            if len(argv) != 4:
                print(__doc__, file=sys.stderr)
                return 2
            if out.exists() and any(out.iterdir()):
                raise CarryError(f"{out} is not empty")
            files = carry_site(base, Path(argv[3]).read_bytes(), require)
        write_all(out, files)
    except (CarryError, OSError) as e:
        print(f"carry FAILED, nothing deployed from this run: {e}", file=sys.stderr)
        return ERROR
    print(f"carried {len(files)} live file(s) into {out}")
    return OK


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
