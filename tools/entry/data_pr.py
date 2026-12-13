"""What changed between two entry.json files, for the monthly data pull request.

  data_pr.py changed OLD NEW      prints "true" or "false"
  data_pr.py body OLD NEW         prints the changed rows and a "N changed row(s)." count line

Ignored, because they move on every build: generatedAt, asOf and each row's checkedAt/asOf. A file older than
STALE_DAYS counts as changed regardless, so the check dates the app reads are renewed before they run out.
Standard library only; run with python3 -I.
"""
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

STALE_DAYS = 90
LIMIT = 40
VOLATILE = ("checkedAt", "asOf")


def load(path):
    try:
        doc = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return doc if isinstance(doc, dict) and isinstance(doc.get("places"), dict) else None


def comparable(doc):
    return {cc: {k: v for k, v in e.items() if k not in VOLATILE} for cc, e in doc["places"].items()}


def changed(old, new, now=None):
    if old is None or comparable(old) != comparable(new):
        return True
    try:
        t = datetime.fromisoformat(old["generatedAt"].replace("Z", "+00:00"))
        return ((now or datetime.now(timezone.utc)) - t).days > STALE_DAYS
    except (KeyError, ValueError, AttributeError, TypeError):
        return True


def label(e):
    if not e:
        return None
    v = e.get("validity")
    base = e.get("url") or "(no portal)"
    return base + (f" [validity {v['n']}{v['u']}/{v['f']}]" if isinstance(v, dict) and {"n", "u", "f"} <= v.keys() else "")


def rows(old, new):
    o = comparable(old) if old else {}
    n = comparable(new)
    return [(cc, label(o.get(cc)), label(n.get(cc)))
            for cc in sorted(o.keys() | n.keys()) if o.get(cc) != n.get(cc)]


def body(old, new, limit=LIMIT):
    rs = rows(old, new)
    lines = [f"{cc}: {a or '(none)'} -> {b or '(none)'}".replace("`", "'") for cc, a, b in rs[:limit]]
    if len(rs) > limit:
        lines.append(f"... and {len(rs) - limit} more")
    lines.append(f"{len(rs)} changed row(s).")
    return "\n".join(lines)


def main(argv):
    if len(argv) != 4 or argv[1] not in ("changed", "body"):
        print(__doc__, file=sys.stderr)
        return 2
    new = load(argv[3])
    if new is None:
        print("the new entry.json is unreadable", file=sys.stderr)
        return 1
    old = load(argv[2])
    print(("true" if changed(old, new) else "false") if argv[1] == "changed" else body(old, new))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
