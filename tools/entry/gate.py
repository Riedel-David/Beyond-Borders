"""Review gate for entry.json: what may merge unattended and what waits for a human.

"WARNING: gate: ..." lines, the format tools/ci/auto_merge_hold.py parses. Any finding means exit 3: the file is
written, the data PR opens, but it is not armed for auto-merge.
  - no previous file (the first publication is always reviewed)
  - more than MAX_CHANGED destinations whose URL was added, removed or replaced in one run
  - any previously published URL replaced by a URL on a different host
"""
MAX_CHANGED = 10


def urls(doc):
    return {cc: e["url"] for cc, e in (doc.get("places") or {}).items() if isinstance(e, dict) and "url" in e}


def host_of(url):
    h = url.split("/")[2].lower() if url.count("/") >= 2 else url
    return h[4:] if h.startswith("www.") else h


def diff(prev, new):
    """(added, removed, replaced) sorted ISO codes."""
    p, n = urls(prev), urls(new)
    return (sorted(n.keys() - p.keys()), sorted(p.keys() - n.keys()),
            sorted(c for c in p.keys() & n.keys() if p[c] != n[c]))


def check(prev, new):
    if prev is None:
        return ["WARNING: gate: no previous entry.json, so the first publication needs a human review"]
    added, removed, replaced = diff(prev, new)
    out = []
    n = len(added) + len(removed) + len(replaced)
    if n > MAX_CHANGED:
        out.append(f"WARNING: gate: {n} destinations changed their entry URL (more than {MAX_CHANGED})")
    p, nu = urls(prev), urls(new)
    moved = [c for c in replaced if host_of(p[c]) != host_of(nu[c])]
    if moved:
        out.append(f"WARNING: gate: published URL replaced by another host for {len(moved)} destination(s): {', '.join(moved[:12])}")
    return out
