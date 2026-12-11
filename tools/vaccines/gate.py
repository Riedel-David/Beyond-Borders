"""Review gate for vaccines.json: what may merge unattended and what waits for a human.

"WARNING: gate: ..." lines, the format tools/ci/auto_merge_hold.py parses. Any finding means exit 3: the file is
written, the data PR opens, but it is not armed for auto-merge.
  - no previous file (the first publication is always reviewed)
  - any country whose certificate-requirement list (req) changed, appeared or disappeared: a required vaccine
    is the one claim that must never move unreviewed
  - more than MAX_CHANGED countries changed in any field
"""
MAX_CHANGED = 25
FIELDS = ("req", "most", "some", "regional", "url")


def places(doc):
    return {cc: e for cc, e in (doc.get("places") or {}).items() if isinstance(e, dict)}


def changed(prev, new):
    """Sorted ISO codes whose entry differs in any compared field, or that were added or removed."""
    p, n = places(prev), places(new)
    out = set(p.keys() ^ n.keys())
    out |= {c for c in p.keys() & n.keys() if any(p[c].get(f) != n[c].get(f) for f in FIELDS)}
    return sorted(out)


def req_changed(prev, new):
    p, n = places(prev), places(new)
    return sorted(c for c in p.keys() | n.keys() if (p.get(c) or {}).get("req") != (n.get(c) or {}).get("req"))


def check(prev, new):
    if prev is None:
        return ["WARNING: gate: no previous vaccines.json, so the first publication needs a human review"]
    out = []
    r = req_changed(prev, new)
    if r:
        out.append(f"WARNING: gate: the certificate-requirement list changed for {len(r)} countr(ies): {', '.join(r[:12])}")
    n = len(changed(prev, new))
    if n > MAX_CHANGED:
        out.append(f"WARNING: gate: {n} countries changed (more than {MAX_CHANGED})")
    return out
