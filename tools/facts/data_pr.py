"""What changed between two facts.json files, for the monthly data pull request.

  data_pr.py changed OLD NEW      prints "true" or "false"
  data_pr.py body OLD NEW         prints the changed rows, one line each, and a "N changed row(s)." count line

"Changed" ignores what moves on every build: generatedAt, every field's asOf and the sources' version and
retrieved stamps. A run that changed nothing else still counts as changed when OLD's generatedAt is older than
STALE_DAYS, so the asOf dates the app uses to hide old rows are renewed before they run out.

The count line has the shape tools/ci/auto_merge_hold.py reads from a visa PR body ("N changed row(s)."), and
the holiday lists are counted apart (they roll over every January by design): the line counts everything else.

Standard library only; run with python3 -I.
"""
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

STALE_DAYS = 90
LIMIT = 40
VOLATILE_SOURCE_KEYS = ("version", "retrieved")


def load(path):
    try:
        doc = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return doc if isinstance(doc, dict) and isinstance(doc.get("places"), dict) else None


def comparable(doc):
    out = {"holidayYears": doc.get("holidayYears"),
           "sources": {k: {a: b for a, b in v.items() if a not in VOLATILE_SOURCE_KEYS} if isinstance(v, dict) else v
                       for k, v in (doc.get("sources") or {}).items()},
           "places": {}}
    for cc, fields in doc["places"].items():
        out["places"][cc] = {name: ({a: b for a, b in f.items() if a != "a"} if isinstance(f, dict) else f)
                             for name, f in fields.items()}
    return out


def _age_days(doc, now):
    try:
        t = datetime.fromisoformat(doc["generatedAt"].replace("Z", "+00:00"))
        return (now - t).days
    except (KeyError, ValueError, AttributeError, TypeError):
        return None  # unreadable counts as old


def changed(old, new, now=None):
    if old is None:
        return True
    if comparable(old) != comparable(new):
        return True
    age = _age_days(old, now or datetime.now(timezone.utc))
    return age is None or age > STALE_DAYS


def rows(old, new):
    """[(code, field, old value, new value)] for every changed (country, field), sorted."""
    op, np_ = (old or {}).get("places", {}), new["places"]
    out = []
    for cc in sorted(op.keys() | np_.keys()):
        for field in sorted(set(op.get(cc, {})) | set(np_.get(cc, {}))):
            a, b = op.get(cc, {}).get(field), np_.get(cc, {}).get(field)
            if (a or {}).get("v") != (b or {}).get("v") or (a or {}).get("from") != (b or {}).get("from"):
                out.append((cc, field, (a or {}).get("v"), (b or {}).get("v")))
    return out


def _short(v, cap=60):
    s = "(none)" if v is None else json.dumps(v, ensure_ascii=False, separators=(",", ":"))
    s = s.replace("`", "'")
    return s if len(s) <= cap else s[:cap - 3] + "..."


def body(old, new, limit=LIMIT):
    allrows = rows(old, new)
    plain = [r for r in allrows if r[1] != "holidays"]
    hol = [r for r in allrows if r[1] == "holidays"]
    lines = [f"{cc} {field}: {_short(a)} -> {_short(b)}" for cc, field, a, b in plain[:limit]]
    if len(plain) > limit:
        lines.append(f"... and {len(plain) - limit} more")
    if hol:
        lines.append(f"Holiday lists changed for {len(hol)} countr(ies) (python-holidays output, rolls over each January).")
    lines.append(f"{len(plain)} changed row(s).")
    return "\n".join(lines)


def main(argv):
    if len(argv) != 4 or argv[1] not in ("changed", "body"):
        print(__doc__, file=sys.stderr)
        return 2
    new = load(argv[3])
    if new is None:
        print("the new facts.json is unreadable", file=sys.stderr)
        return 1
    old = load(argv[2])
    print(("true" if changed(old, new) else "false") if argv[1] == "changed" else body(old, new))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
