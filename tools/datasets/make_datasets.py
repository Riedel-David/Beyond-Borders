"""Build datasets.json, the signed-by-sign_manifest.sh manifest of the five bundled reference datasets
the app can update over the air (climate, climate_regions, facts, entry, vaccines), the byte-identical
copies it lists, and the entry that signs advisory.json (below). Standard library only; run with python3 -I.

Usage: python3 -I tools/datasets/make_datasets.py <assets-dir> <out-dir> [--live live-datasets.json]
           [--advisory FILE] [--formats tools/datasets/formats.json] [--generated-at ISO] [--no-skip] [--github-output FILE]

Writes <out-dir>/datasets.json and <out-dir>/datasets/<id>.json (out-dir must be empty). Schema (the contract
with the app, docs/DATA.md "Datasets over the air"):

    {"manifestVersion": 1, "generatedAt": "...",
     "datasets": {"vaccines": {"file": "datasets/vaccines.json", "sha256": "...", "bytes": 69683,
                               "revision": "...", "format": 1, "minAppVersionCode": 35, "large": false}}}

generatedAt is always fresh (every run is re-signed, so the app's 90-day rule means "no successful publish for
90 days"). revision is when the file's content last changed: copied from the live manifest when the sha256 is
unchanged, else generatedAt. format and minAppVersionCode come from formats.json (edited in the PR that changes
a parser); large is bytes >= LARGE_BYTES, computed. With --live, the run also prints skip=true (and appends it to
--github-output) when nothing changed and the live manifest is younger than SKIP_WITHIN, so the workflow can
leave the site alone.

The sixth entry, "advisory", signs the travel advisories. Its "file" is the root advisory.json, the very file
installed apps that predate signing already fetch unsigned (so there is one copy, and the manifest vouches for
exactly the bytes they read); it is not copied under datasets/. Apps that predate it read only the five ids they
know and ignore this one, so adding it is invisible to them. The bytes listed are --advisory FILE (the advisory
file the site will carry: the live one), default <assets-dir>/advisory.json. with_advisory() re-lists only that
entry in an existing manifest, for advisory-refresh.yml, which must not touch the other five.

Refuses (exit 1, writes nothing) when a file does not parse into the shape the app's parser needs, has too few
places (a truncated build) or is over the app's download cap.
"""
import argparse
import hashlib
import importlib.util
import json
import os
import sys
import tempfile
from datetime import datetime, timedelta, timezone
from pathlib import Path

MANIFEST_VERSION = 1
LARGE_BYTES = 100_000
MAX_FILE_BYTES = 1_000_000  # the app's hard per-file download cap
# advisory.json carries each source's full text; the app's MAX_ADVISORY_BYTES (Advisory.kt) is 4 MiB.
ADVISORY_MAX_BYTES = 4_000_000

SKIP_WITHIN = timedelta(days=5)
FORMATS_FILE = Path(__file__).resolve().parent / "formats.json"

# manifest id (= file stem, what the app's allow-list names), formats.json id, key holding the places, and the
# fewest places a real build has ever come near (a floor against a truncated file, not a quality bar).
DATASETS = (
    ("climate", "climate", "places", 150),
    ("climate_regions", "climate_regions", "countries", 30),
    ("facts", "facts", "places", 150),
    ("entry", "entry", "places", 30),
    ("vaccines", "vaccines", "places", 150),
    ("advisory", "advisory", "countries", 150),
)
IDS = tuple(d[0] for d in DATASETS)
# Where a dataset's file lives in the site when it is not datasets/<id>.json.
ENTRY_FILES = {"advisory": "advisory.json"}


def entry_file(ds_id: str) -> str:
    return ENTRY_FILES.get(ds_id, f"datasets/{ds_id}.json")


class DatasetError(Exception):
    pass


def _load(path: Path, name: str):
    """tools/visa/make_site.py by path: tools/advisory has a module of the same name."""
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


_visa_site = _load(Path(__file__).resolve().parents[1] / "visa" / "make_site.py", "visa_make_site")
validate_generated_at = _visa_site.validate_generated_at


def sha256(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def place_keys(ds_id: str, raw: bytes) -> set:
    """The keys of the dataset's places (countries), after the structural check the app's parser implies:
    a JSON object holding a non-empty object under the dataset's places key, with at least the floor count."""
    spec = next((d for d in DATASETS if d[0] == ds_id), None)
    if spec is None:
        raise DatasetError(f"{ds_id}: not a known dataset")
    try:
        doc = json.loads(raw)
    except ValueError as e:
        raise DatasetError(f"{ds_id}: does not parse: {e}")
    if not isinstance(doc, dict):
        raise DatasetError(f"{ds_id}: is not a JSON object")
    places = doc.get(spec[2])
    if not isinstance(places, dict) or not places:
        raise DatasetError(f"{ds_id}: has no '{spec[2]}' object")
    if len(places) < spec[3]:
        raise DatasetError(f"{ds_id}: only {len(places)} entries under '{spec[2]}', expected at least {spec[3]}")
    if not all(isinstance(v, (dict, list)) for v in places.values()):
        raise DatasetError(f"{ds_id}: an entry under '{spec[2]}' is neither an object nor a list")
    return set(places)


def load_formats(raw: bytes) -> dict:
    """{manifest id: (format, minAppVersionCode)} from formats.json; every dataset must be present."""
    try:
        doc = json.loads(raw)
    except ValueError as e:
        raise DatasetError(f"formats.json does not parse: {e}")
    out = {}
    for ds_id, fid, _, _ in DATASETS:
        e = doc.get(fid) if isinstance(doc, dict) else None
        if not isinstance(e, dict) or not all(type(e.get(k)) is int and e[k] >= 1 for k in ("format", "minAppVersionCode")):
            raise DatasetError(f"formats.json has no usable entry for {fid}")
        out[ds_id] = (e["format"], e["minAppVersionCode"])
    return out


def _live_entries(live) -> dict:
    d = live.get("datasets") if isinstance(live, dict) else None
    return d if isinstance(d, dict) else {}


def _usable_revision(value, now: datetime):
    try:
        return value if validate_generated_at(value) <= now else None
    except ValueError:
        return None


def _entry(ds_id: str, raw: bytes, formats: dict, old, generated_at: str, now: datetime) -> dict:
    digest = sha256(raw)
    revision = generated_at
    if isinstance(old, dict) and old.get("sha256") == digest:
        revision = _usable_revision(old.get("revision"), now) or generated_at
    fmt, min_code = formats[ds_id]
    return {"file": entry_file(ds_id), "sha256": digest, "bytes": len(raw), "revision": revision,
            "format": fmt, "minAppVersionCode": min_code, "large": len(raw) >= LARGE_BYTES}


def with_advisory(live: dict, advisory: bytes, formats: dict, now: datetime, generated_at: str = None) -> dict:
    """The live manifest with only the advisory entry (re)listed and generatedAt renewed; the five other
    entries are copied verbatim, so their revisions and files stay exactly as published."""
    generated_at = generated_at or now.isoformat(timespec="seconds")
    validate_generated_at(generated_at)
    place_keys("advisory", advisory)
    if len(advisory) > ADVISORY_MAX_BYTES:
        raise DatasetError(f"advisory.json is {len(advisory)} bytes, over the app's {ADVISORY_MAX_BYTES} download cap")
    entries = dict(_live_entries(live))
    entries["advisory"] = _entry("advisory", advisory, formats, entries.get("advisory"), generated_at, now)
    return {"manifestVersion": MANIFEST_VERSION, "generatedAt": generated_at, "datasets": entries}


def build(assets: Path, formats: dict, live, now: datetime, generated_at: str = None, advisory: bytes = None):
    """Returns (manifest dict, {relative file name: bytes}). Raises DatasetError. [advisory] is the advisory.json
    to list (default: the one in [assets]); its bytes are not part of the returned files, the site carries them."""
    generated_at = generated_at or now.isoformat(timespec="seconds")
    validate_generated_at(generated_at)
    live_entries = _live_entries(live)
    entries, files = {}, {}
    for ds_id, _, _, _ in DATASETS:
        path = assets / f"{ds_id}.json"
        if ds_id == "advisory" and advisory is not None:
            raw = advisory
        elif not path.is_file():
            raise DatasetError(f"{path.name} is missing from {assets}")
        else:
            raw = path.read_bytes()
        place_keys(ds_id, raw)
        cap = ADVISORY_MAX_BYTES if ds_id == "advisory" else MAX_FILE_BYTES
        if len(raw) > cap:
            raise DatasetError(f"{ds_id}.json is {len(raw)} bytes, over the app's {cap} download cap")
        entries[ds_id] = _entry(ds_id, raw, formats, live_entries.get(ds_id), generated_at, now)
        if ds_id not in ENTRY_FILES:
            files[entry_file(ds_id)] = raw
    return {"manifestVersion": MANIFEST_VERSION, "generatedAt": generated_at, "datasets": entries}, files


def unchanged(manifest: dict, live, now: datetime) -> bool:
    """True when the live manifest already says the same about every file and is recent enough to leave alone."""
    if not isinstance(live, dict):
        return False
    keys = ("file", "sha256", "bytes", "format", "minAppVersionCode", "large")
    old = _live_entries(live)
    new = manifest["datasets"]
    if set(old) != set(new):
        return False
    for k, e in new.items():
        o = old[k]
        if not isinstance(o, dict) or any(o.get(f) != e[f] for f in keys):
            return False
    try:
        age = now - validate_generated_at(live.get("generatedAt"))
    except ValueError:
        return False
    return timedelta(0) <= age < SKIP_WITHIN


def serialize(manifest: dict) -> bytes:
    return (json.dumps(manifest, indent=2, sort_keys=True) + "\n").encode("utf-8")


def write_atomic(path: Path, raw: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp = tempfile.mkstemp(dir=path.parent, prefix=path.name + ".")
    try:
        with os.fdopen(fd, "wb") as f:
            f.write(raw)
        os.replace(tmp, path)
    except BaseException:
        if os.path.exists(tmp):
            os.unlink(tmp)
        raise


def read_live(path):
    """The live manifest as a dict, or None (absent file = first publish; unreadable = treated the same, with a
    warning: every revision then becomes generatedAt, which is only ever newer, never wrong)."""
    if not path or not Path(path).is_file():
        return None
    try:
        doc = json.loads(Path(path).read_bytes())
    except (ValueError, OSError) as e:
        print(f"::warning::the live datasets.json is unreadable ({e}); revisions restart at generatedAt")
        return None
    return doc if isinstance(doc, dict) else None


def main(argv) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("assets")
    ap.add_argument("out")
    ap.add_argument("--live")
    ap.add_argument("--advisory")
    ap.add_argument("--formats", default=str(FORMATS_FILE))
    ap.add_argument("--generated-at")
    ap.add_argument("--no-skip", action="store_true")
    ap.add_argument("--github-output")
    a = ap.parse_args(argv)
    now = datetime.now(timezone.utc)
    out = Path(a.out)
    try:
        if out.exists() and any(out.iterdir()):
            raise DatasetError(f"{out} is not empty")
        live = read_live(a.live)
        manifest, files = build(Path(a.assets), load_formats(Path(a.formats).read_bytes()), live, now, a.generated_at,
                                 Path(a.advisory).read_bytes() if a.advisory else None)
    except (DatasetError, ValueError, OSError) as e:
        print(f"datasets build FAILED, nothing written: {e}", file=sys.stderr)
        return 1
    for name, raw in files.items():
        write_atomic(out / name, raw)
    write_atomic(out / "datasets.json", serialize(manifest))  # last: a half-written site has no manifest
    skip = (not a.no_skip) and unchanged(manifest, live, now)
    print(f"built datasets.json with {len(files)} files; skip={'true' if skip else 'false'}")
    if a.github_output:
        with open(a.github_output, "a", encoding="utf-8") as f:
            f.write(f"skip={'true' if skip else 'false'}\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
