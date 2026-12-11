"""The review gate for facts.json: what may merge unattended and what waits for a human.

The four Wikidata fields (emergency numbers, plug types, driving side, calling code) are community edited,
so a run is compared with the previously published file. Findings come back as "WARNING: gate: ..." lines,
the format tools/ci/auto_merge_hold.py already parses from a build log. Any finding means: write the file,
exit 3 and leave a hold marker, so the data PR opens but is not armed for auto-merge.

  - any change or removal of an emergency number, an emergency (number, role) pair or a plug value (an addition where there was none passes)
  - more than MAX_COUNTRIES_CHANGED countries with a changed or removed Wikidata value in one run
  - a field whose coverage drops by more than MAX_COVERAGE_DROP
  - no previous file at all (the first publication is always reviewed)
"""

WIKIDATA_FIELDS = ("emergency", "plugs", "driving", "callingCodes")
SAFETY_FIELDS = ("emergency", "plugs")
MAX_COUNTRIES_CHANGED = 5
MAX_COVERAGE_DROP = 3


def _values(doc, field):
    """{country: value}. For emergency the value includes the (number, role) pairs, so a changed or removed
    role label is a change like a changed number: a label next to a safety number is as reviewed as the number."""
    def one(f):
        if field == "emergency":
            return (tuple(f["v"]), tuple(sorted((n, tuple(r)) for n, r in (f.get("roles") or {}).items())))
        return f["v"]
    return {cc: one(fields[field]) for cc, fields in (doc.get("places") or {}).items()
            if isinstance(fields.get(field), dict) and "v" in fields[field]}


def diff_field(prev, new, field):
    """(modified, removed, added): sorted country codes whose value differs / vanished / appeared."""
    p, n = _values(prev, field), _values(new, field)
    return (sorted(c for c in p.keys() & n.keys() if p[c] != n[c]), sorted(p.keys() - n.keys()), sorted(n.keys() - p.keys()))


def check(prev, new):
    """Hold reasons, empty when the run may merge unattended. `prev` None: nothing published yet."""
    if prev is None:
        return ["WARNING: gate: no previous facts.json, so the first publication needs a human review"]
    out, changed = [], set()
    for field in WIKIDATA_FIELDS:
        mod, rem, _added = diff_field(prev, new, field)
        changed.update(mod, rem)
        if field in SAFETY_FIELDS and (mod or rem):
            codes = ", ".join((mod + rem)[:12])
            out.append(f"WARNING: gate: {field} changed or removed for {len(mod) + len(rem)} countr(ies): {codes}")
        drop = len(_values(prev, field)) - len(_values(new, field))
        if drop > MAX_COVERAGE_DROP:
            out.append(f"WARNING: gate: {field} coverage dropped by {drop} (more than {MAX_COVERAGE_DROP})")
    if len(changed) > MAX_COUNTRIES_CHANGED:
        out.append(f"WARNING: gate: {len(changed)} countries changed a Wikidata value (more than {MAX_COUNTRIES_CHANGED})")
    return out
