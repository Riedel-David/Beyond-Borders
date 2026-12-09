"""Alarm for a dead upstream, judged on the dates the upstream itself stamped.

visa-refresh and advisory-refresh stamp generatedAt with the publish time, so an upstream that stopped
updating keeps being republished as "fresh". The dates used here are the ones the sources carry:
the manifest's per-passport asOf (the Visa-requirements dataset's own generated_at) and the advisory
entries' `updated` per source. generatedAt is never read.

Usage: python3 -I tools/ci/upstream_age.py [--manifest FILE] [--advisory FILE]
A file that is not given is not checked (absent on a first publish). Prints one problem per line as
KIND|message (KIND: visa, advisory-US, advisory-UK, advisory-DE, advisory; the workflow files one issue per
kind) and exits 1 if there are any; exit 0 and no output otherwise. A file that cannot be read is a problem
line too, never a traceback.
"""
import json
import sys
from datetime import date

VISA_MAX_AGE_DAYS = 21
ADVISORY_MAX_AGE_DAYS = 45
ADVISORY_SOURCES = ("US", "UK", "DE")


def _day(value):
    try:
        return date.fromisoformat(str(value)[:10])
    except ValueError:
        return None


def check_visa(manifest: dict, today: date) -> list:
    days = [d for d in (_day(p.get("asOf")) for p in (manifest.get("passports") or {}).values()
                        if isinstance(p, dict)) if d]
    if not days:
        return ["Visa data: the published manifest has no readable asOf date for any passport."]
    age = (today - max(days)).days
    if age > VISA_MAX_AGE_DAYS:
        return [f"Visa data: the newest upstream asOf is {max(days)} ({age} days old, limit {VISA_MAX_AGE_DAYS}); "
                "the Visa-requirements upstream looks dead although the site is republished weekly."]
    return []


def check_advisory(advisory: dict, today: date) -> list:
    return [m for _, m in advisory_problems(advisory, today)]


def advisory_problems(advisory: dict, today: date) -> list:
    """(kind, message) pairs, kind = advisory-<source>."""
    newest = {s: None for s in ADVISORY_SOURCES}
    for rows in (advisory.get("countries") or {}).values():
        if not isinstance(rows, dict):
            continue
        for s in ADVISORY_SOURCES:
            row = rows.get(s)
            d = _day(row.get("updated")) if isinstance(row, dict) else None
            if d and (newest[s] is None or d > newest[s]):
                newest[s] = d
    out = []
    for s, d in newest.items():
        if d is None:
            out.append((f"advisory-{s}", f"Advisory data: source {s} has no entries with a readable updated date."))
        elif (today - d).days > ADVISORY_MAX_AGE_DAYS:
            out.append((f"advisory-{s}", f"Advisory data: the newest {s} update is {d} ({(today - d).days} days old, "
                        f"limit {ADVISORY_MAX_AGE_DAYS}); the {s} feed looks dead."))
    return out


def check_kinds(manifest, advisory, today: date) -> list:
    """(kind, message) pairs; a None input (not published yet) is not checked."""
    out = []
    if manifest is not None:
        out += [("visa", m) for m in check_visa(manifest, today)]
    if advisory is not None:
        out += advisory_problems(advisory, today)
    return out


def check(manifest, advisory, today: date) -> list:
    return [m for _, m in check_kinds(manifest, advisory, today)]


def load(path, what):
    """(data, None), or (None, problem pair) when the file cannot be read as JSON."""
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f), None
    except (OSError, ValueError) as e:
        kind = "visa" if what == "manifest" else "advisory"
        return None, (kind, f"the published {what if what == 'manifest' else 'advisory.json'} is unreadable: {e}"[:300])


def main(argv) -> int:
    paths = {"--manifest": None, "--advisory": None}
    for flag, value in zip(argv[::2], argv[1::2]):
        if flag not in paths:
            print(f"unknown argument {flag}", file=sys.stderr)
            return 2
        paths[flag] = value
    problems, data = [], {}
    for flag, what in (("--manifest", "manifest"), ("--advisory", "advisory")):
        data[what] = None
        if paths[flag] is not None:
            data[what], err = load(paths[flag], what)
            if err:
                problems.append(err)
    problems += check_kinds(data["manifest"], data["advisory"], date.today())
    print("\n".join(f"{k}|{m}" for k, m in problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
