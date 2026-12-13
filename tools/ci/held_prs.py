#!/usr/bin/env python3
"""Alarm for a data pull request that has been held for too long.

A held data PR (tools/ci/auto_merge_hold.py) is not published for the datasets that ship from main (vaccines, facts,
entry, climate), and for visa and advisory it freezes the copy bundled in the app. The weekly refreshes close an
older open PR in favour of a new one, so a PR never gets old by itself: a weekly kind is judged by "an open PR
exists, is at least MIN_OPEN_DAYS old, and nothing of that kind has merged for MAX_HELD_DAYS", the monthly and yearly kinds (their next run is
weeks away) by the age of the open PR itself.

Usage: python3 -I tools/ci/held_prs.py OPEN_PRS_JSON MERGED_PRS_JSON [--today ISO-DATE]
  OPEN_PRS_JSON    `gh pr list --state open   --limit 100 --json number,headRefName,createdAt`
  MERGED_PRS_JSON  `gh pr list --state merged --limit 100 --json headRefName,mergedAt`
Prints one problem per line as KIND|message (KIND: the data/ branch prefix, e.g. vaccines) and exits 1 if there are
any; exit 0 and no output otherwise. A file that cannot be read is a problem line too (kind "held-prs"), never a
traceback: a check that cannot see must not report "fine".
"""
import json
import sys
from pathlib import Path
from datetime import datetime, timezone

MAX_HELD_DAYS = 14
MIN_OPEN_DAYS = 3  # a weekly kind's PR must itself be this old: a quiet spell and then a fresh PR is not a hold
WEEKLY = ("visa", "advisory", "vaccines")
KINDS = ("visa", "advisory", "vaccines", "facts", "entry", "climate")


def _time(value):
    try:
        t = datetime.fromisoformat(str(value).replace("Z", "+00:00"))
    except ValueError:
        return None
    return t if t.tzinfo else t.replace(tzinfo=timezone.utc)


def kind_of(branch) -> str:
    for k in KINDS:
        if isinstance(branch, str) and branch.startswith(f"data/{k}-"):
            return k
    return ""


def problems(open_prs: list, merged_prs: list, now: datetime) -> list:
    out = []
    for kind in KINDS:
        opened = [(_time(p.get("createdAt")), p.get("number")) for p in open_prs
                  if isinstance(p, dict) and kind_of(p.get("headRefName")) == kind]
        if not opened:
            continue
        oldest = min((t for t, _ in opened if t), default=None)
        number = next((n for t, n in opened if t == oldest), opened[0][1])
        if kind in WEEKLY:
            merges = [t for t in (_time(p.get("mergedAt")) for p in merged_prs
                                  if isinstance(p, dict) and kind_of(p.get("headRefName")) == kind) if t]
            last = max(merges, default=None)
            age = (now - last).days if last else None
            fresh = oldest is not None and (now - oldest).days < MIN_OPEN_DAYS
            if not fresh and (last is None or age > MAX_HELD_DAYS):
                since = f"{age} days" if last else "as far back as the last 100 merged PRs go"
                out.append((kind, f"A {kind} data PR (#{number}) is open and none has merged for {since}: it looks held and "
                                  f"the data is frozen. Read its body for the reason, then merge it or fix the cause."))
        elif oldest is None or (now - oldest).days > MAX_HELD_DAYS:
            out.append((kind, f"The {kind} data PR #{number} has been open for "
                              f"{'an unknown time' if oldest is None else str((now - oldest).days) + ' days'}: it looks held and "
                              f"the data is frozen. Read its body for the reason, then merge it or fix the cause."))
    return out


def main(argv) -> int:
    args = list(argv)
    today = None
    if "--today" in args:
        i = args.index("--today")
        today = args[i + 1] if i + 1 < len(args) else None
        del args[i:i + 2]
    if len(args) != 2:
        print(__doc__, file=sys.stderr)
        return 2
    now = _time(today) if today else datetime.now(timezone.utc)
    try:
        docs = [json.loads(Path(p).read_text(encoding="utf-8")) for p in args]
        if not all(isinstance(d, list) for d in docs) or now is None:
            raise ValueError("expected two JSON arrays")
    except (OSError, ValueError) as e:
        print(f"held-prs|The list of data PRs could not be read ({e}), so held ones cannot be checked.")
        return 1
    found = problems(docs[0], docs[1], now)
    for kind, message in found:
        print(f"{kind}|{message}")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
