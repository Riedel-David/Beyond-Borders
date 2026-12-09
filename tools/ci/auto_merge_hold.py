#!/usr/bin/env python3
"""Decide whether a weekly data PR looks unusual enough that it must not arm auto-merge.

    auto_merge_hold.py visa     BODY_FILE BUILD_LOG    prints the reason to hold, nothing when normal
    auto_merge_hold.py advisory BODY_FILE SIDECAR BUILD_LOG   (SIDECAR: build_advisory --quarantine-out)

A held PR stays open for a human; the live Pages publish does not depend on it. Exit 0 either way.
An input that cannot be read or parsed counts as unusual: a guard that cannot see must not wave through.
"""

import json
import re
import sys
from pathlib import Path

# Past visa data PRs (merged, #50 #56 #74 #79 #101) changed about 22, 38, 3 and 48 rows (#56 states no count); 100 is twice
# the largest, so a normal week passes and a re-categorised region does not.
VISA_MAX_CHANGED_ROWS = 100
# Past advisory PRs (#86, #108) listed 12 and 122 changed (country, source) entries out of roughly 750
# possible; 250 is twice the largest, a third of everything.
ADVISORY_MAX_CHANGES = 250


def visa_hold(body: str, build_log: str):
    warnings = [l for l in build_log.splitlines() if l.startswith("WARNING:")]
    if warnings:
        return f"the visa build printed {len(warnings)} warning(s); first: {warnings[0][:160]}"
    m = re.search(r"(\d+) changed row\(s\)\.", body)
    if m is None and "No category or stay changes" not in body:
        return "the changed-row count could not be read from the PR body"
    n = int(m.group(1)) if m else 0
    if n > VISA_MAX_CHANGED_ROWS:
        return f"{n} changed rows (more than {VISA_MAX_CHANGED_ROWS})"
    return None


# build_advisory.py warn() lines the sidecar already reports (skipped, carried, withheld rows). Matched
# by prefix only: a line that merely mentions "withheld" (a dropped-note message) is not one of them.
_COVERED_BY_SIDECAR = re.compile(r"warning: (SKIPPED |CARRIED |DE \S+ (entry )?withheld)")


def advisory_warnings(build_log: str) -> list:
    """The build's 'warning:' lines that are not about a skipped, carried or withheld record (drift,
    a situation flag, notes left out, an overlong note)."""
    return [l for l in build_log.splitlines()
            if l.startswith("warning:") and not _COVERED_BY_SIDECAR.match(l)]


def advisory_hold(body: str, sidecar, build_log: str = ""):
    """sidecar: the parsed quarantine list, or None when unreadable."""
    if not isinstance(sidecar, list):
        return "the build's withheld/skipped list could not be read"
    if sidecar:
        carried = sum(1 for r in sidecar if isinstance(r, dict) and (r.get("carried") or r.get("carriedForward")))
        skipped = sum(1 for r in sidecar if isinstance(r, dict) and r.get("skipped") and not r.get("carried"))
        return (f"the build skipped {skipped}, carried {carried} and withheld "
                f"{len(sidecar) - skipped - carried} (or other) record(s)")
    warnings = advisory_warnings(build_log)
    if warnings:
        return f"the advisory build printed {len(warnings)} warning(s); first: {warnings[0][:160]}"
    m = re.search(r"(\d+) change\(s\)", body)
    if m is None:
        return "the change count could not be read from the PR body"
    if int(m.group(1)) > ADVISORY_MAX_CHANGES:
        return f"{m.group(1)} changed entries (more than {ADVISORY_MAX_CHANGES})"
    return None


def _read(path):
    try:
        return Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None


def main(argv=None) -> int:
    a = list(sys.argv[1:] if argv is None else argv)
    if a[:1] not in (["visa"], ["advisory"]) or len(a) != (3 if a[0] == "visa" else 4):
        print(__doc__, file=sys.stderr)
        return 2
    body = _read(a[1])
    if body is None:
        print("the PR body file could not be read")
        return 0
    if a[0] == "visa":
        log = _read(a[2])
        reason = "the build log could not be read" if log is None else visa_hold(body, log)
    else:
        try:
            sidecar = json.loads(_read(a[2]) or "")
        except ValueError:
            sidecar = None
        log = _read(a[3])
        reason = "the build log could not be read" if log is None else advisory_hold(body, sidecar, log)
    if reason:
        print(reason)
    return 0


if __name__ == "__main__":
    sys.exit(main())
