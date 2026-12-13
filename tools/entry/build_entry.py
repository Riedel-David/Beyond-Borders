#!/usr/bin/env python3
"""Build app/src/main/assets/entry.json: per destination, the official portal where a traveller applies or
registers for entry (e-visa, ETA, ETIAS, arrival card). Per destination, not per passport. Never fees, steps or
processing times: only the URL.

  build_entry.py [--places FILE] [--out FILE] [--previous FILE] [--hold-out FILE] [--today YYYY-MM-DD]
                 [--cache DIR] [--no-check]

Sources (licences in tools/entry/ATTRIBUTION.txt): the UK FCDO
travel-advice entry-requirements links (OGL), the external links of Wikipedia's "Visa policy of <country>"
(CC BY-SA), and Wikidata P856 of the electronic-visa scheme items (CC0). The rules are in rules.py: own-government
hosts only, ranked by what the host says, published when two sources agree, Wikidata names it, or the host is named
like a portal. Every kept link passes a link check (linkcheck.py).

Each destination also gets "validity" ({"n", "u": "m"|"d", "f": "a"|"l"}) when the FCDO "Passport validity
requirements" text matches one strict pattern (validity.py). Such a row may have no url: it exists for the validity alone.

Exit 0: written. Exit 3: written, but the review gate (gate.py) wants a human; "WARNING: gate:" lines say why and
--hold-out gets a marker line for the data PR's hold. Exit 1: a source is unreachable or implausible, the output
fails its sanity checks, or coverage collapsed against the previous file; nothing is written.
--cache DIR keeps every fetched response, so a rerun (and the tests) need no network.
"""
import argparse
import json
import os
import sys
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # python3 -I does not add the script directory
import gate  # noqa: E402
import linkcheck  # noqa: E402
import rules  # noqa: E402
import sources  # noqa: E402
import validity  # noqa: E402

SCHEMA_VERSION = 1
MIN_FCDO_PAGES = 150          # r1 measured 226
MIN_WIKI_PAGES_WITH_LINKS = 60
MAX_SOURCE_FAILURE_SHARE = 0.10
COVERAGE_COLLAPSE = 0.7       # new count below this share of the previous count fails the run
SOURCES = {
    "fcdo": {"name": "UK FCDO travel advice, entry requirements", "licence": "Open Government Licence v3.0",
             "url": "https://www.gov.uk/foreign-travel-advice"},
    "wikipedia": {"name": "Wikipedia, Visa policy of <country>", "licence": "CC BY-SA 4.0",
                  "url": "https://en.wikipedia.org/wiki/Category:Visa_policy_by_country"},
    "wikidata": {"name": "Wikidata P856 of electronic-visa scheme items", "licence": "CC0 1.0",
                 "url": "https://www.wikidata.org"},
}


def load_json(path):
    try:
        doc = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return doc if isinstance(doc, dict) and isinstance(doc.get("places"), dict) else None


def wiki_titles(place, wd_titles):
    """Article titles to try for one place: its Wikidata visa-policy items that name it, else a name guess."""
    name = place["name"].lower()
    titles = wd_titles.get(place["code"], [])
    named = [t for t in titles if name in t.lower()]
    if named:
        return named
    if len(titles) == 1:
        return titles
    return [f"Visa policy of {place['name']}"]


def collect(places, fetcher, log):
    """{ISO: [(source, url, text)]}, {ISO: asOf date from FCDO}, warnings, {ISO: passport validity}, {ISO whose FCDO
    page could not be read}."""
    pool = {p["code"]: [] for p in places}
    fcdo_date, warnings, valid, unread = {}, [], {}, set()
    index = sources.fcdo_index(fetcher)
    slug_cc = rules.match_names(places, index)
    unmatched = sorted(n for s, n, _ in index if s not in slug_cc)
    log(f"entry: FCDO lists {len(index)} countries, {len(slug_cc)} matched to a place; unmatched: {', '.join(unmatched)}")
    pages = failed = 0
    for slug, cc in sorted(slug_cc.items()):
        try:
            body, updated = sources.fcdo_entry_body(fetcher, slug)
        except sources.FetchError as e:
            failed += 1
            unread.add(cc)
            log(f"entry: {e}")
            continue
        pages += 1
        pool[cc] += [("fcdo", u, t) for u, t in sources.anchors(body)]
        v = validity.extract(body)
        if v:
            valid[cc] = v
        if updated:
            fcdo_date[cc] = updated
    if pages < MIN_FCDO_PAGES or failed > MAX_SOURCE_FAILURE_SHARE * len(slug_cc):
        raise sources.FetchError(f"FCDO: only {pages} pages read, {failed} failed")
    wd_titles = sources.wikidata_titles(fetcher)
    with_links = failed = tried = 0
    for p in places:
        for title in wiki_titles(p, wd_titles):
            tried += 1
            try:
                links = sources.wiki_links(fetcher, title)
            except sources.FetchError as e:
                failed += 1
                log(f"entry: {e}")
                continue
            with_links += bool(links)
            pool[p["code"]] += [("wikipedia", u, "") for u in links]
    if with_links < MIN_WIKI_PAGES_WITH_LINKS or failed > MAX_SOURCE_FAILURE_SHARE * tried:
        raise sources.FetchError(f"Wikipedia: {with_links} pages with links of {tried}, {failed} failed")
    schemes = sources.wikidata_schemes(fetcher)
    for cc, urls in schemes.items():
        if cc in pool:
            pool[cc] += [("wikidata", u, "") for u in urls]
            if any(cc in codes for _, _, codes in rules.SCHEMES) and not any(
                    rules.scheme_match(n, cc) for n in filter(None, map(rules.normalize_url, urls))):
                warnings.append(f"WARNING: scheme: Wikidata names {urls[0]} for {cc}, which the scheme allow-list does not")
    return pool, fcdo_date, warnings, valid, unread


def build(places, fetcher, previous, today, do_check=True, check=linkcheck.check, log=print):
    pool, fcdo_date, warnings, valid, unread = collect(places, fetcher, log)
    chosen = {}
    for p in places:
        sel = rules.select(p["code"], pool[p["code"]])
        if sel:
            sel["asOf"] = fcdo_date.get(p["code"]) if "fcdo" in sel["sources"] else None
            chosen[p["code"]] = sel
    log(f"entry: {len(chosen)} destinations have a candidate")
    prev_places = (previous or {}).get("places", {})
    results = {}
    if do_check:
        for cc, e in sorted(chosen.items()):
            results[cc] = check(e["url"])
        tally = {k: sum(v == k for v in results.values()) for k in ("ok", "gone", "unknown")}
        log(f"entry: link check {tally}")
    else:
        results = {cc: "ok" for cc in chosen}
    entries, notes = linkcheck.apply(chosen, prev_places, results, today)
    for n in notes:
        log(f"entry: {n}")
    for e in entries.values():
        if e.get("asOf") is None:
            e["asOf"] = today
    # Passport validity is its own fact, per destination, whether or not a portal was published for it. A page that
    # could not be read this run keeps what the previous file said; a page that was read and no longer matches loses it.
    for cc in unread:
        old = (prev_places.get(cc) or {}).get("validity")
        if old and cc not in valid:
            valid[cc] = old
    for e in entries.values():
        e.pop("validity", None)
    for cc, v in valid.items():
        entries.setdefault(cc, {})["validity"] = v
    log(f"entry: passport validity read for {len(valid)} destinations")
    return {"schema": SCHEMA_VERSION, "asOf": today, "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
            "sources": SOURCES, "places": entries}, warnings


def sanity(doc, previous):
    """Reasons the output must not be written (fail closed)."""
    bad = []
    for cc, e in doc["places"].items():
        if "url" not in e and e.get("validity"):
            v = e["validity"]
            if not (isinstance(v.get("n"), int) and v.get("u") in ("m", "d") and v.get("f") in ("a", "l")):
                bad.append(f"{cc}: malformed validity {v!r}")
            continue
        u = e.get("url", "")
        if rules.normalize_url(u) != u or not u.startswith("https://"):
            bad.append(f"{cc}: unusable url {u[:80]!r}")
        if len(u) > rules.MAX_URL:
            bad.append(f"{cc}: url over {rules.MAX_URL} characters")
    prev = len(gate.urls(previous or {}))
    now = len(gate.urls(doc))
    if prev >= 10 and now < COVERAGE_COLLAPSE * prev:
        bad.append(f"coverage collapsed: {now} destinations, previously {prev}")
    return bad


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[1])
    ap.add_argument("--places", default="app/src/main/assets/places.json")
    ap.add_argument("--out", default="app/src/main/assets/entry.json")
    ap.add_argument("--previous")
    ap.add_argument("--hold-out")
    ap.add_argument("--today")
    ap.add_argument("--cache")
    ap.add_argument("--no-check", action="store_true")
    a = ap.parse_args(argv)
    today = a.today or datetime.now(timezone.utc).strftime("%Y-%m-%d")
    try:
        places = json.loads(Path(a.places).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"entry: cannot read {a.places}: {e}", file=sys.stderr)
        return 1
    previous = load_json(a.previous or a.out)
    try:
        doc, warnings = build(places, sources.Fetcher(a.cache), previous, today, not a.no_check)
    except sources.FetchError as e:
        print(f"entry: a source is unreachable or implausible: {e}", file=sys.stderr)
        return 1
    bad = sanity(doc, previous)
    if bad:
        for b in bad[:20]:
            print(f"entry: sanity check failed: {b}", file=sys.stderr)
        return 1
    findings = warnings + gate.check(previous, doc)
    for w in findings:
        print(w)
    out = Path(a.out)
    tmp = out.with_name(out.name + ".tmp")
    tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    os.replace(tmp, out)
    print(f"entry: wrote {out} with {len(doc['places'])} destinations")
    if any(f.startswith("WARNING: gate:") for f in findings):
        if a.hold_out:
            Path(a.hold_out).write_text("entry gate tripped\n", encoding="utf-8")
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
