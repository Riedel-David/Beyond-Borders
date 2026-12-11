#!/usr/bin/env python3
"""Sanity gate between "assemble and sign the site" and "deploy to Pages".

    predeploy_gate.py SITE_DIR LIVE_BASE_URL

Prints one problem per line and exits 1 if there is any (fail closed); exits 0 and prints a summary
otherwise. A Pages deployment replaces the whole site and the app trusts whatever manifest it finds,
so this is the last chance to stop a truncated or unsigned publication. The previous deployment stays
up when this fails. PREDEPLOY_ALLOW_BIG_CHANGE=1 downgrades only the live comparison to warnings.

Checks on the assembled site: manifest.json is sound (same rules visa-freshness applies to the live
one), manifest.sig exists and verifies against the keys the app trusts, every listed passport file is
present and matches its sha256/bytes, advisory.json is present.

Checks against the live manifest (skipped, with a note, only when the live site answers 404, i.e. the
very first publish; any other fetch failure fails the gate):
  - passport count may fall by at most MAX_PASSPORTS_LOST (a real week changes none).
  - total bytes may change by at most MAX_TOTAL_CHANGE (a real week moves a few dozen rows out of
    ~198 passports x ~200 rows, well under 5 %; asOf alone changes the sha of every file, so hashes
    say nothing and sizes are the usable signal).
  - no single file may shrink by more than MAX_FILE_SHRINK (a half-empty passport file).
  - generatedAt must be strictly newer than the live one (the app only accepts a strictly newer one).

Datasets (datasets.json, the second signed manifest: tools/datasets/make_datasets.py), same fail-closed rules:
    predeploy_gate.py SITE_DIR LIVE_BASE_URL                      visa-refresh: the manifest checks above, plus
                                                                  the carried datasets must be sound and present
    predeploy_gate.py SITE_DIR LIVE_BASE_URL --datasets-only      advisory-refresh: only the datasets part, plus
                                                                  manifest.json and advisory.json being carried
    predeploy_gate.py SITE_DIR LIVE_BASE_URL --datasets-only --build-datasets
                                                                  datasets-publish: the datasets were just built
Always (hard, never softened): datasets.json present when the live site has one (a deploy that forgets to carry
it deletes it), valid signature, every listed file present with matching sha256/bytes and the structure the
app's parser needs. With --build-datasets also: all five datasets listed, generatedAt/revision not in the
future and revision <= generatedAt, flags equal to formats.json, minAppVersionCode <= the versionCode in
app/build.gradle.kts. Against the live datasets.json (build only, softened by PREDEPLOY_ALLOW_BIG_CHANGE=1):
generatedAt strictly newer, no dataset dropped, no file shrinking more than 40 %, no file losing more than 5 %
of its place keys, total size moving at most 20 %.
"""
import importlib.util
import json
import os
import re
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path

# -I drops the script directory from sys.path; the visa tools are reused, not copied.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "visa"))
from check_published import check, check_signature  # noqa: E402
from make_site import validate_generated_at  # noqa: E402
from manifest_sig import KEYS_FILE, app_keys, openssl_verify  # noqa: E402

import hashlib  # noqa: E402

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "datasets"))
import make_datasets as mk  # noqa: E402


def _by_path(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


# The advisory tool's 404-versus-outage logic (a never-served path answers 503 first), loaded by path
# because tools/advisory also has a make_site.py.
live_fetch = _by_path(Path(__file__).resolve().parents[1] / "advisory" / "fetch_live.py", "gate_fetch_live")
GRADLE = Path(__file__).resolve().parents[2] / "app" / "build.gradle.kts"

MAX_PASSPORTS_LOST = 3
MAX_KEYS_LOST = 0.05
MAX_TOTAL_CHANGE = 0.20
MAX_FILE_SHRINK = 0.40


def check_site(site: Path, keys: list, now: datetime, verify=openssl_verify) -> list:
    manifest_path = site / "manifest.json"
    if not manifest_path.is_file():
        return ["manifest.json is missing from the site"]
    raw = manifest_path.read_bytes()
    problems = check(raw.decode("utf-8", "replace"), now)
    sig = site / "manifest.sig"
    problems += check_signature(raw, sig.read_text(encoding="utf-8", errors="replace") if sig.is_file() else None,
                                keys, verify)
    if not keys:  # check_signature then only checks the shape; at publish time that is not enough
        problems.append("the app trusts no manifest key, so the signature cannot be verified")
    try:
        passports = json.loads(raw)["passports"]
    except (ValueError, KeyError, TypeError):
        return problems
    if isinstance(passports, dict):
        for code, e in sorted(passports.items()):
            f = site / str(e.get("file", "")) if isinstance(e, dict) else None
            if f is None or not f.is_file():
                problems.append(f"{code}: the listed file is missing")
            elif hashlib.sha256(f.read_bytes()).hexdigest() != e.get("sha256") or f.stat().st_size != e.get("bytes"):
                problems.append(f"{code}: {f.name} does not match the manifest")
    if not (site / "advisory.json").is_file():
        problems.append("advisory.json is missing from the site (the deploy would delete the live one)")
    return problems


def compare(new: dict, live: dict) -> list:
    try:
        return _compare(new, live)
    except (AttributeError, TypeError, ValueError) as e:
        # A live manifest entry of the wrong shape (non-dict, non-numeric bytes): a comparison problem,
        # so the override can replace it, rather than a traceback.
        return [f"the live manifest could not be compared: {type(e).__name__}: {e}"]


def _compare(new: dict, live: dict) -> list:
    problems = []
    np_, lp = new.get("passports", {}), live.get("passports", {})
    if not isinstance(lp, dict) or not lp:
        return ["the live manifest has no passports to compare with"]
    lost = len(set(lp) - set(np_))
    if lost > MAX_PASSPORTS_LOST:
        problems.append(f"{lost} passports are gone compared with the live site (limit {MAX_PASSPORTS_LOST})")
    if not all(isinstance(e, dict) and type(e.get("bytes", 0)) is int for e in lp.values()):
        raise TypeError("a live passport entry is not an object with integer bytes")
    old_total = sum(e.get("bytes", 0) for e in lp.values())
    new_total = sum(e.get("bytes", 0) for e in np_.values())
    if old_total and abs(new_total - old_total) / old_total > MAX_TOTAL_CHANGE:
        problems.append(f"total size moved from {old_total} to {new_total} bytes (limit {MAX_TOTAL_CHANGE:.0%})")
    shrunk = [c for c, e in np_.items() if c in lp and lp[c].get("bytes", 0)
              and e.get("bytes", 0) < lp[c]["bytes"] * (1 - MAX_FILE_SHRINK)]
    if shrunk:
        problems.append(f"{len(shrunk)} file(s) shrank by more than {MAX_FILE_SHRINK:.0%}: {', '.join(sorted(shrunk)[:5])}")
    try:
        if validate_generated_at(new.get("generatedAt")) <= validate_generated_at(live.get("generatedAt")):
            problems.append("generatedAt is not newer than the live manifest's")
    except ValueError:
        pass  # check_site already reports an unusable generatedAt of the new one; a bad live one must not block a fix
    return problems


BACKOFF = (5, 15, 30)  # seconds before tries 2, 3 and 4; Pages blips (503, resets) last seconds


class LiveCorrupt(Exception):
    """The live manifest answered 200 but is not a JSON object; retrying cannot help."""


def fetch_live(base: str, sleep=time.sleep, opener=urllib.request.urlopen):
    """Parsed live manifest, None for 404 (first publish); raises after four tries for anything else
    (repeated 503 included: unlike advisory's fetch_live there is no other URL to probe, and
    publishing without the comparison would fail open)."""
    last = None
    for attempt in range(len(BACKOFF) + 1):
        if attempt:
            sleep(BACKOFF[attempt - 1])
        try:
            with opener(base.rstrip("/") + "/manifest.json", timeout=20) as r:
                body = r.read()
            try:
                live = json.loads(body)
            except ValueError as e:
                raise LiveCorrupt(f"the live manifest is not valid JSON: {e}")
            if not isinstance(live, dict):
                raise LiveCorrupt("the live manifest is not a JSON object")
            return live
        except LiveCorrupt:
            raise
        except urllib.error.HTTPError as e:
            if e.code == 404:
                return None
            last = e
        except Exception as e:
            last = e
    raise last


def version_code(gradle: Path = None) -> int:
    m = re.search(r"^\s*versionCode\s*=\s*(\d+)", (gradle or GRADLE).read_text(encoding="utf-8"), re.M)
    if not m:
        raise ValueError("no versionCode in app/build.gradle.kts")
    return int(m.group(1))


def check_datasets(site: Path, keys: list, now: datetime, verify=openssl_verify, build: bool = False,
                   formats: dict = None, code: int = None) -> list:
    """Hard problems with the datasets part of the assembled site; [] when it is sound.
    build=True is for a manifest this run just made (see the module docstring); formats is
    make_datasets.load_formats(...) and code the app's versionCode."""
    path = site / "datasets.json"
    if not path.is_file():
        return ["datasets.json is missing from the site"]
    raw = path.read_bytes()
    sig = site / "datasets.sig"
    problems = [x.replace("manifest.sig", "datasets.sig").replace("manifest.json", "datasets.json")
                for x in check_signature(raw, sig.read_text(encoding="utf-8", errors="replace") if sig.is_file() else None,
                                         keys, verify)]
    if not keys:
        problems.append("the app trusts no manifest key, so datasets.sig cannot be verified")
    try:
        m = json.loads(raw)
        entries = m["datasets"]
        if not isinstance(m, dict) or not isinstance(entries, dict):
            raise TypeError("datasets is not an object")
    except (ValueError, KeyError, TypeError) as e:
        return problems + [f"datasets.json is unusable: {e!r}"]
    if m.get("manifestVersion") != mk.MANIFEST_VERSION:
        problems.append(f"datasets.json manifestVersion is {m.get('manifestVersion')!r}, expected {mk.MANIFEST_VERSION}")
    try:
        generated = validate_generated_at(m.get("generatedAt"))
        if generated - now > (timedelta(0) if build else timedelta(days=1)):
            problems.append(f"datasets.json generatedAt {m['generatedAt']} is in the future")
    except ValueError as e:
        generated = None
        problems.append(str(e))
    if not entries:
        problems.append("datasets.json lists no datasets")
    if build and set(entries) != set(mk.IDS):
        problems.append(f"datasets.json lists {sorted(entries)}, expected {sorted(mk.IDS)}")
    for ds_id, e in sorted(entries.items()):
        if ds_id not in mk.IDS or not isinstance(e, dict):
            problems.append(f"datasets.json lists an unexpected entry {ds_id!r}")
            continue
        if e.get("file") != mk.entry_file(ds_id):
            problems.append(f"{ds_id}: unexpected file name {e.get('file')!r}")
            continue
        f = site / e["file"]
        if not f.is_file():
            problems.append(f"{ds_id}: the listed file is missing")
            continue
        body = f.read_bytes()
        if hashlib.sha256(body).hexdigest() != e.get("sha256") or len(body) != e.get("bytes"):
            problems.append(f"{ds_id}: {f.name} does not match datasets.json")
        try:
            mk.place_keys(ds_id, body)
        except mk.DatasetError as x:
            problems.append(str(x))
        if e.get("large") is not (len(body) >= mk.LARGE_BYTES):
            problems.append(f"{ds_id}: the large flag does not match the size")
        for k in ("format", "minAppVersionCode"):
            if type(e.get(k)) is not int or e[k] < 1:
                problems.append(f"{ds_id}: {k} is {e.get(k)!r}")
        try:
            revision = validate_generated_at(e.get("revision"))
            if build and generated is not None and revision > generated:
                problems.append(f"{ds_id}: revision {e['revision']} is later than generatedAt")
            if revision - now > (timedelta(0) if build else timedelta(days=1)):
                problems.append(f"{ds_id}: revision {e['revision']} is in the future")
        except ValueError as x:
            problems.append(f"{ds_id}: {x}")
        if build and formats and ds_id in formats:
            if (e.get("format"), e.get("minAppVersionCode")) != formats[ds_id]:
                problems.append(f"{ds_id}: format/minAppVersionCode differ from formats.json")
            if code is not None and formats[ds_id][1] > code:
                problems.append(f"{ds_id}: formats.json needs app versionCode {formats[ds_id][1]} but app/build.gradle.kts "
                                f"has {code}; no installed app could use it yet (bump versionCode in the release, or fix formats.json)")
    adv = entries.get("advisory")
    if isinstance(adv, dict):
        # The signed entry and the file installed apps that predate signing read are one file: a site where
        # they differ would make every verifying app reject what the others accept.
        root = site / "advisory.json"
        if not root.is_file() or hashlib.sha256(root.read_bytes()).hexdigest() != adv.get("sha256"):
            problems.append("advisory: the site's advisory.json is not the one datasets.json signs")
    elif build:
        problems.append("datasets.json does not list advisory")
    return problems


def compare_datasets(new: dict, live: dict, new_files: dict, live_files: dict) -> list:
    """Overridable comparison with the live datasets.json. new_files/live_files: {id: bytes} (live_files may
    miss an id whose download failed, which is itself a problem)."""
    try:
        return _compare_datasets(new, live, new_files, live_files)
    except (AttributeError, TypeError, ValueError, KeyError) as e:
        return [f"the live datasets.json could not be compared: {type(e).__name__}: {e}"]


def _compare_datasets(new, live, new_files, live_files) -> list:
    problems = []
    ne, le = new["datasets"], live["datasets"]
    if not isinstance(le, dict) or not all(isinstance(e, dict) and type(e.get("bytes")) is int for e in le.values()):
        raise TypeError("a live dataset entry is not an object with integer bytes")
    dropped = sorted(set(le) - set(ne))
    if dropped:
        problems.append(f"datasets dropped compared with the live site: {', '.join(dropped)}")
    for ds_id in sorted(set(le) & set(ne)):
        old_bytes, new_bytes = le[ds_id]["bytes"], ne[ds_id]["bytes"]
        if old_bytes and new_bytes < old_bytes * (1 - MAX_FILE_SHRINK):
            problems.append(f"{ds_id} shrank from {old_bytes} to {new_bytes} bytes (limit {MAX_FILE_SHRINK:.0%})")
        if ds_id not in live_files:
            problems.append(f"{ds_id}: the live file could not be fetched, so its places cannot be compared")
            continue
        try:
            old_keys = mk.place_keys(ds_id, live_files[ds_id])
        except mk.DatasetError:
            continue  # a broken live file must not block its own replacement
        new_keys = mk.place_keys(ds_id, new_files[ds_id])
        lost = old_keys - new_keys
        if len(lost) > len(old_keys) * MAX_KEYS_LOST:
            problems.append(f"{ds_id} lost {len(lost)} of {len(old_keys)} places (limit {MAX_KEYS_LOST:.0%}): "
                            f"{', '.join(sorted(lost)[:5])}")
    old_total = sum(e["bytes"] for e in le.values())
    new_total = sum(e["bytes"] for e in ne.values())
    if old_total and abs(new_total - old_total) / old_total > MAX_TOTAL_CHANGE:
        problems.append(f"datasets total size moved from {old_total} to {new_total} bytes (limit {MAX_TOTAL_CHANGE:.0%})")
    try:
        if validate_generated_at(new.get("generatedAt")) <= validate_generated_at(live.get("generatedAt")):
            problems.append("datasets.json generatedAt is not newer than the live one's")
    except ValueError:
        pass  # a bad live one must not block a fix; a bad new one is reported by check_datasets
    return problems


def fetch_live_file(base: str, name: str, fetch=live_fetch.get, sleep=time.sleep):
    """(bytes) for a live file, None when it is not published (404, or Pages' first-request 503 on an up site);
    raises for any other failure."""
    base = base.rstrip("/")
    code, body = live_fetch.fetch_live(f"{base}/{name}", f"{base}/manifest.json", fetch=fetch, sleep=sleep)
    return body if code == live_fetch.OK else None


def datasets_phase(site: Path, base: str, keys: list, now: datetime, build: bool, fetch=fetch_live_file) -> tuple:
    """(hard problems, overridable problems) for the datasets part of the site."""
    hard, soft = [], []
    try:
        live_raw = fetch(base, "datasets.json")
    except Exception as e:
        return [f"the live datasets.json could not be fetched for comparison: {e}"], []
    has = (site / "datasets.json").is_file()
    if live_raw is None:
        print("::warning::predeploy gate: no live datasets.json (404); first datasets publish, comparison skipped")
        if not has and build:
            return ["datasets.json is missing from the site"], []
        return (check_datasets(site, keys, now, build=build, **_build_args(build)) if has else []), []
    if not has:
        return ["datasets.json is missing from the site (the deploy would delete the live one)"], []
    hard += check_datasets(site, keys, now, build=build, **_build_args(build))
    if build and not hard:
        try:
            live = json.loads(live_raw)
            if not isinstance(live, dict) or not isinstance(live.get("datasets"), dict):
                raise ValueError("not a datasets manifest")
        except ValueError as e:
            soft.append(f"the live datasets.json is unusable ({e}); comparison skipped")
            return hard, soft
        new = json.loads((site / "datasets.json").read_bytes())
        new_files = {k: (site / e["file"]).read_bytes() for k, e in new["datasets"].items()}
        live_files = {}
        for k, e in live["datasets"].items():
            try:
                body = fetch(base, e["file"]) if isinstance(e, dict) and k in mk.IDS and e.get("file") == mk.entry_file(k) else None
            except Exception:
                body = None
            if body is not None:
                live_files[k] = body
        soft += compare_datasets(new, live, new_files, live_files)
    return hard, soft


def _build_args(build: bool) -> dict:
    if not build:
        return {}
    return {"formats": mk.load_formats(mk.FORMATS_FILE.read_bytes()), "code": version_code()}


def manifest_phase(site: Path, base: str, keys: list, problems: list) -> None:
    problems += check_site(site, keys, datetime.now(timezone.utc))
    if problems:
        return
    try:
        live = fetch_live(base)
    except LiveCorrupt as e:
        # Without the override a corrupt live manifest could never be replaced by a fix.
        if os.environ.get("PREDEPLOY_ALLOW_BIG_CHANGE") == "1":
            print(f"::warning::predeploy gate (override): {e}; comparison skipped")
        else:
            problems.append(str(e))
    except Exception as e:
        problems.append(f"the live manifest could not be fetched for comparison: {e}")
    else:
        if live is None:
            print("::warning::predeploy gate: no live manifest (404); first publish, comparison skipped")
        else:
            diffs = compare(json.loads((site / "manifest.json").read_bytes()), live)
            if diffs and os.environ.get("PREDEPLOY_ALLOW_BIG_CHANGE") == "1":
                # Owner override (workflow_dispatch input): only this comparison is softened.
                for d in diffs:
                    print(f"::warning::predeploy gate (override): {d}")
            else:
                problems += diffs


def main(argv: list) -> int:
    flags = {a for a in argv[1:] if a.startswith("--")}
    args = [a for a in argv[1:] if not a.startswith("--")]
    if len(args) != 2 or flags - {"--datasets-only", "--build-datasets"}:
        print("usage: predeploy_gate.py SITE_DIR LIVE_BASE_URL [--datasets-only] [--build-datasets]")
        return 1
    site, base = Path(args[0]), args[1]
    keys = app_keys(KEYS_FILE.read_text(encoding="utf-8"))
    problems = []
    if "--datasets-only" in flags:
        # The datasets publisher and the advisory publisher carry the visa files verbatim (their own
        # builders verified them); what must not be missing is what a deploy would delete.
        for name in ("manifest.json", "advisory.json"):
            if not (site / name).is_file():
                problems.append(f"{name} is missing from the site (the deploy would delete the live one)")
    else:
        manifest_phase(site, base, keys, problems)
    if not problems:
        hard, soft = datasets_phase(site, base, keys, datetime.now(timezone.utc), "--build-datasets" in flags)
        problems += hard
        if soft and os.environ.get("PREDEPLOY_ALLOW_BIG_CHANGE") == "1":
            for d in soft:
                print(f"::warning::predeploy gate (override): {d}")
        else:
            problems += soft
    for p in problems:
        print(f"::error::predeploy gate: {p}")
    if not problems:
        print("predeploy gate: ok")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
