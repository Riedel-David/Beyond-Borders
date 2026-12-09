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
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

# -I drops the script directory from sys.path; the visa tools are reused, not copied.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "visa"))
from check_published import check, check_signature  # noqa: E402
from make_site import validate_generated_at  # noqa: E402
from manifest_sig import KEYS_FILE, app_keys, openssl_verify  # noqa: E402

import hashlib  # noqa: E402

MAX_PASSPORTS_LOST = 3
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


def main(argv: list) -> int:
    if len(argv) != 3:
        print("usage: predeploy_gate.py SITE_DIR LIVE_BASE_URL")
        return 1
    site = Path(argv[1])
    keys = app_keys(KEYS_FILE.read_text(encoding="utf-8"))
    problems = check_site(site, keys, datetime.now(timezone.utc))
    if not problems:
        try:
            live = fetch_live(argv[2])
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
    for p in problems:
        print(f"::error::predeploy gate: {p}")
    if not problems:
        print("predeploy gate: ok")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
