#!/usr/bin/env python3
"""Build app/src/main/assets/vaccines.json: per country, which vaccines TravelHealthPro lists under its fixed tiers
(Certificate requirements, Most travellers, Some travellers), as ids from a closed list plus a "regional" flag and
the page URL. Ids and flags only: no sentence of the site is copied, the app shows its own words.

  build_vaccines.py [--places FILE] [--out FILE] [--previous FILE] [--hold-out FILE] [--today YYYY-MM-DD]
                    [--cache DIR] [--report FILE]

Source: UKHSA TravelHealthPro (NaTHNaC) country pages, Open Government Licence v3.0 (tools/vaccines/ATTRIBUTION.txt).
The page list comes from the site's own /countries index; pages are mapped to places by folded name plus the
explicit alias table in mapping.py. The 'All travellers' tier is routine-schedule advice, identical on every page
and not a destination fact: it is counted in the report and not written.

Exit 0: written. Exit 3: written, but the review gate (gate.py) wants a human; "WARNING: gate:" lines say why and
--hold-out gets a marker line for the data PR's hold. Exit 1: the crawl or the parse is implausible, a heading
maps to two ids, coverage collapsed against the previous file; nothing is written.
--cache DIR keeps every fetched response, so a rerun (and the tests) need no network.
"""
import argparse
import json
import os
import sys
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # python3 -I does not add the script directory
import gate  # noqa: E402
import mapping  # noqa: E402
import sources  # noqa: E402

SCHEMA_VERSION = 1
MIN_PAGES = 200
MAX_EMPTY_SHARE = 0.10
MIN_COVERAGE = 0.80            # new places count below this share of the previous count fails the run
SOURCE = {"name": "UK Health Security Agency, TravelHealthPro (NaTHNaC), country pages", "licence": "Open Government Licence v3.0",
          "url": "https://travelhealthpro.org.uk/countries/<slug>"}


class BuildError(Exception):
    pass


def crawl(fetcher, log):
    """{slug: parsed page}, {slug: [anchor names]}, [slugs that could not be fetched]."""
    fetcher.load_robots()
    index = sources.parse_index(fetcher.get(sources.INDEX).decode("utf-8", "replace"))
    pages, failed = {}, []
    for slug in sorted(index):
        try:
            pages[slug] = sources.parse_page(fetcher.get(sources.page_url(slug)).decode("utf-8", "replace"))
        except sources.FetchError as e:
            failed.append(slug)
            if len(failed) <= 10:
                log(f"vaccines: {e}")
    return pages, index, failed


def classify_page(page):
    """({tier: sorted ids}, regional, dropped headings [(tier, heading, why)]) for one parsed page."""
    ids = {"req": set(), "most": set(), "some": set()}
    regional, dropped = False, []
    for tier in ids:
        if tier == "req":
            found = mapping.ids_in_prose(" ".join(page["text"].get("req", [])))
            ids["req"] |= found
            regional |= bool(found) and sources.is_regional(" ".join(page["text"].get("req", [])))
            continue
        heads = page["headings"].get(tier, [])
        texts = page["text"].get(tier, [])[1:]  # slot 0 is the tier's own prose
        for i, h in enumerate(heads):
            vid, why = mapping.map_heading(h)
            if vid is None:
                dropped.append((tier, h, why))
                continue
            ids[tier].add(vid)
            regional |= i < len(texts) and sources.is_regional(texts[i])
    return {t: sorted(v) for t, v in ids.items()}, regional, dropped


def build(places, fetcher, previous, today, log=print):
    pages, index, failed = crawl(fetcher, log)
    log(f"vaccines: {len(index)} pages on the index, {len(pages)} fetched, {len(failed)} failed")
    if len(pages) < MIN_PAGES:
        raise BuildError(f"only {len(pages)} country pages crawled (minimum {MIN_PAGES})")
    empty = [s for s, p in pages.items() if not any(t in p["tiers"] for t in ("req", "most", "some"))]
    if len(empty) > MAX_EMPTY_SHARE * len(pages):
        raise BuildError(f"{len(empty)} of {len(pages)} pages parse to no tier: {', '.join(empty[:10])}")
    pagecodes, unmatched = mapping.match_pages(places, index)
    log(f"vaccines: {len(pagecodes)} pages mapped to places; unmatched pages: {', '.join(unmatched) or '-'}")
    heading_counts = {t: Counter() for t in ("req", "most", "some", "all")}
    dropped_counts = Counter()
    out = {}
    for slug, codes in sorted(pagecodes.items()):
        if slug not in pages:
            continue
        page = pages[slug]
        for t in heading_counts:
            heading_counts[t].update(set(page["headings"].get(t, [])))
        ids, regional, dropped = classify_page(page)
        dropped_counts.update(f"{t}: {h}" for t, h, _ in dropped)
        if not any(ids.values()) and not any(t in page["tiers"] for t in ("req", "most", "some")):
            continue  # a page with none of the tiers says nothing; absent, not "no vaccines"
        for cc in codes:
            out[cc] = {**ids, "url": sources.page_url(slug), "regional": regional}
    covered = {c for cs in pagecodes.values() for c in cs}
    nopage = [f"{p['code']} {p['name']}" for p in places if p["code"] not in covered]
    log(f"vaccines: {len(out)} places covered, {len(nopage)} without a page")
    doc = {"schema": SCHEMA_VERSION, "asOf": today,
           "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
           "source": SOURCE, "places": out}
    report = {"pages": len(pages), "unmatched_pages": unmatched, "places_without_page": nopage,
              "headings": {t: dict(c.most_common()) for t, c in heading_counts.items()},
              "dropped": dict(dropped_counts.most_common())}
    return doc, report


def sanity(doc, previous):
    """Reasons the output must not be written (fail closed)."""
    bad = []
    known = set(mapping.OUTPUT_IDS)
    for cc, e in doc["places"].items():
        if not e["url"].startswith("https://travelhealthpro.org.uk/countries/"):
            bad.append(f"{cc}: unusable url {e['url'][:80]!r}")
        for t in ("req", "most", "some"):
            for i in e[t]:
                if i not in known:
                    bad.append(f"{cc}: unknown id {i!r}")
    prev = len((previous or {}).get("places", {}))
    if prev >= 10 and len(doc["places"]) < MIN_COVERAGE * prev:
        bad.append(f"coverage collapsed: {len(doc['places'])} places, previously {prev}")
    return bad


def load_json(path):
    try:
        doc = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return doc if isinstance(doc, dict) and isinstance(doc.get("places"), dict) else None


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[1])
    ap.add_argument("--places", default="app/src/main/assets/places.json")
    ap.add_argument("--out", default="app/src/main/assets/vaccines.json")
    ap.add_argument("--previous")
    ap.add_argument("--hold-out")
    ap.add_argument("--today")
    ap.add_argument("--cache")
    ap.add_argument("--report")
    a = ap.parse_args(argv)
    today = a.today or datetime.now(timezone.utc).strftime("%Y-%m-%d")
    try:
        places = json.loads(Path(a.places).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"vaccines: cannot read {a.places}: {e}", file=sys.stderr)
        return 1
    previous = load_json(a.previous or a.out)
    try:
        mapping.check_table()
        doc, report = build(places, sources.Fetcher(a.cache), previous, today)
    except (sources.FetchError, BuildError, mapping.MappingError) as e:
        print(f"vaccines: crawl or parse implausible: {e}", file=sys.stderr)
        return 1
    bad = sanity(doc, previous)
    if bad:
        for b in bad[:20]:
            print(f"vaccines: sanity check failed: {b}", file=sys.stderr)
        return 1
    if a.report:
        Path(a.report).write_text(json.dumps(report, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    findings = gate.check(previous, doc)
    for w in findings:
        print(w)
    out = Path(a.out)
    tmp = out.with_name(out.name + ".tmp")
    tmp.write_text(json.dumps(doc, ensure_ascii=False, indent=1, sort_keys=True) + "\n", encoding="utf-8")
    os.replace(tmp, out)
    print(f"vaccines: wrote {out} with {len(doc['places'])} places")
    if findings:
        if a.hold_out:
            Path(a.hold_out).write_text("vaccines gate tripped\n", encoding="utf-8")
        return 3
    return 0


if __name__ == "__main__":
    sys.exit(main())
