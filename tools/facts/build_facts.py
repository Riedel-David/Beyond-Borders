#!/usr/bin/env python3
"""Build app/src/main/assets/facts.json: basic country facts for the places in places.json.

  build_facts.py [--places FILE] [--out FILE] [--previous FILE] [--hold-out FILE]
                 [--today YYYY-MM-DD] [--source DIR]

Sources (licences in tools/facts/ATTRIBUTION.txt):
  time zones        IANA tz database, zone1970.tab
  currencies        Unicode CLDR currencyData (cross-checked against SIX ISO 4217 list one)
  languages         Unicode CLDR territoryInfo (official and de facto official; regional kept apart)
  emergency, plugs, driving side, calling code
                    Wikidata (SPARQL; P2852, P2853, P1622, P474), behind patterns and a diff gate
  public holidays   python-holidays, for the current and the next year, English names
Every field is {"v": value, "s": source id, "a": as-of}; "from" names the sovereign a territory inherits
from, and only the few inheritances in INHERIT exist. Nothing is invented, defaulted or hand-edited: a value
a source lacks, or one that fails its pattern, leaves the field out.

Exit 0: written, nothing unusual. Exit 3: written, but the review gate (gate.py) or the ISO 4217 cross-check
found something: the "WARNING: gate:" lines say what, and --hold-out gets one line for the data PR's hold.
Exit 1: a source is unreachable or implausible; nothing is written. --source DIR reads the files named in
SOURCE_FILES from DIR instead of the network (tests).
"""
import argparse
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))  # python3 -I does not add the script directory
import gate  # noqa: E402
import sources  # noqa: E402

SCHEMA_VERSION = 1
UA = "BeyondBorders-facts-build (+https://github.com/Riedel-David/Beyond-Borders)"
IANA = "https://data.iana.org/time-zones/tzdb/"
CLDR = "https://raw.githubusercontent.com/unicode-org/cldr-json/main/cldr-json/cldr-core/"
SIX = "https://www.six-group.com/dam/download/financial-information/data-center/iso-currrency/lists/list-one.xml"
SPARQL = "https://query.wikidata.org/sparql"
SOURCE_FILES = {"tzversion": "tzversion", "zone": "zone1970.tab", "cldrpkg": "cldr_package.json",
                "currency": "currencyData.json", "territory": "territoryInfo.json", "six": "six.xml",
                "emergency": "P2852.json", "plugs": "P2853.json", "driving": "P1622.json", "calling": "P474.json"}
# P2852 points at an item per number ("112"), whose English label is the number itself; the other three
# properties hold their value directly (a Q-id for plug and side, a string for the calling code). The role of
# a number is the P366 "has use" qualifier on the country's own statement (not on the shared number item);
# BestRank keeps the same statements wdt: would, and one row comes back per qualifier value.
WD_QUERIES = {
    "emergency": "SELECT ?iso ?v ?use WHERE { ?c wdt:P297 ?iso. ?c p:P2852 ?st. ?st a wikibase:BestRank; ps:P2852 ?e. "
                 "?e rdfs:label ?v. FILTER(LANG(?v) = 'en') OPTIONAL { ?st pq:P366 ?use. } }",
    "plugs": "SELECT ?iso ?v WHERE { ?c wdt:P297 ?iso. ?c wdt:P2853 ?v. }",
    "driving": "SELECT ?iso ?v WHERE { ?c wdt:P297 ?iso. ?c wdt:P1622 ?v. }",
    "calling": "SELECT ?iso ?v WHERE { ?c wdt:P297 ?iso. ?c wdt:P474 ?v. }",
}

# Territories that take a missing value from their sovereign (r4: where the sovereign's value is the
# territory's too). {field: {territory: sovereign}}. Anything not listed stays absent.
INHERIT = {"emergency": {"BL": "FR", "MF": "FR", "GF": "FR", "WF": "FR"},
           "callingCodes": {"AX": "FI", "SJ": "NO", "CX": "AU"}}

# Plug types Wikidata cannot give: BR and ZA use items it lacks or maps to several letters (IEC 60906-1,
# Q1653438), so the builder drops their whole plug field. Fixed by owner decision from the IEC World Plugs list
# (https://www.iec.ch/world-plugs): Brazil C and N (ABNT NBR 14136, the 2-pin and 3-pin round-pin standard),
# South Africa C, M and N (SANS 164-1 15 A type M, SANS 164-2 type N). Applied ONLY when Wikidata gave the
# country no plugs, so a mapped Wikidata value wins later and the override is never stacked on it. Tagged "std".
PLUG_OVERRIDES = {"BR": ["C", "N"], "ZA": ["C", "M", "N"]}

# Below these a source has clearly broken (r4 measured 226, 222, 247, 243, 247, 250, 246, 250 of 252).
# Hard floors, not the gate: they fail the run and write nothing.
FLOORS = {"timezones": 200, "currencies": 220, "languages": 200, "emergency": 150, "plugs": 150,
          "driving": 170, "callingCodes": 170, "holidays": 200}


def http_get(url, params=None, accept=None, tries=4):
    if params:
        url += "?" + urllib.parse.urlencode(params)
    last = None
    for i in range(tries):
        req = urllib.request.Request(url, headers={"User-Agent": UA, **({"Accept": accept} if accept else {})})
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            last = f"HTTP {e.code}"
            if e.code not in (429, 500, 502, 503, 504):
                break
        except Exception as e:  # noqa: BLE001 - reported below
            last = type(e).__name__
        time.sleep(5 * (i + 1))
    raise sources.SourceError(f"{url.split('?')[0]}: {last}")


def fetch_all(source_dir):
    """{name: bytes} for every input, from the network or from SOURCE_FILES under source_dir."""
    if source_dir:
        try:
            return {k: (Path(source_dir) / f).read_bytes() for k, f in SOURCE_FILES.items()}
        except OSError as e:
            raise sources.SourceError(f"--source: {e}")
    raw = {"tzversion": http_get(IANA + "version"), "zone": http_get(IANA + "zone1970.tab"),
           "cldrpkg": http_get(CLDR + "package.json"),
           "currency": http_get(CLDR + "supplemental/currencyData.json"),
           "territory": http_get(CLDR + "supplemental/territoryInfo.json"), "six": http_get(SIX)}
    for name, q in WD_QUERIES.items():
        raw[name] = http_get(SPARQL, {"query": q}, accept="application/sparql-results+json")
    return raw


def load_json(raw, what):
    try:
        return json.loads(raw.decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        raise sources.SourceError(f"{what}: not JSON")


def field(v, s, a, frm=None, roles=None):
    return {"v": v, "s": s, "a": a, **({"from": frm} if frm else {}), **({"roles": roles} if roles else {})}


def check_inheritance(places):
    """INHERIT names sovereigns by code; confirm places.json agrees, so a renamed row cannot slip by."""
    name = {p["code"]: p["name"] for p in places}
    sov = {p["code"]: p["sovereign"] for p in places}
    for table in INHERIT.values():
        for terr, parent in table.items():
            if sov.get(terr) != name.get(parent):
                raise sources.SourceError(f"INHERIT: {terr} sovereign is {sov.get(terr)!r}, not {name.get(parent)!r}")


def build(places, raw, today, previous, holidays_lib, floors=None):
    """(facts document, findings). Raises SourceError when a source is unusable."""
    codes = {p["code"] for p in places}
    check_inheritance(places)
    years = [int(today[:4]), int(today[:4]) + 1]

    tzv = raw["tzversion"].decode("utf-8", "replace").strip()
    if not tzv or len(tzv) > 12:
        raise sources.SourceError("tz version unreadable")
    cldr_v = str(load_json(raw["cldrpkg"], "CLDR package.json").get("version", "")).strip()
    if not cldr_v:
        raise sources.SourceError("CLDR version unreadable")
    lib_v = getattr(holidays_lib, "__version__", "")
    if not lib_v:
        raise sources.SourceError("python-holidays version unreadable")

    tz = sources.parse_zone1970(raw["zone"].decode("utf-8"), codes)
    cur = sources.parse_currencies(load_json(raw["currency"], "CLDR currencyData"), codes)
    lang = sources.parse_languages(load_json(raw["territory"], "CLDR territoryInfo"), codes)
    six = sources.parse_six_codes(raw["six"])
    warnings = []
    wd = {}
    for name, fn in (("emergency", sources.wd_emergency), ("plugs", sources.wd_plugs),
                     ("driving", sources.wd_driving), ("callingCodes", sources.wd_calling)):
        key = "calling" if name == "callingCodes" else name
        rows = sources.sparql_rows(load_json(raw[key], f"Wikidata {key}"))
        wd[name], w = fn(rows, codes)
        warnings += w
        if name == "emergency":
            roles = sources.wd_emergency_roles(rows, codes, wd[name])
    hol = sources.holiday_lists(codes, years, holidays_lib)

    out = {}

    def put(cc, name, f):
        out.setdefault(cc, {})[name] = f

    for cc, v in tz.items():
        put(cc, "timezones", field(v, "tz", tzv))
    for cc, v in cur.items():
        put(cc, "currencies", field(v, "cldr", cldr_v))
    for cc, v in lang.items():
        put(cc, "languages", field(v, "cldr", cldr_v))
    for name, vals in wd.items():
        r = roles if name == "emergency" else {}
        for cc, v in vals.items():
            put(cc, name, field(v, "wd", today, roles=r.get(cc)))
        for terr, parent in INHERIT.get(name, {}).items():
            if terr not in vals and parent in vals:
                put(terr, name, field(vals[parent], "wd", today, parent, r.get(parent)))
    for cc, v in PLUG_OVERRIDES.items():
        if cc in codes and cc not in wd["plugs"]:
            put(cc, "plugs", field(list(v), "std", today))
    for cc, v in hol.items():
        put(cc, "holidays", field(v, "hol", lib_v))

    floors = floors or FLOORS
    cover = {n: sum(1 for f in out.values() if n in f) for n in FLOORS}
    low = [f"{n} {c} < {floors[n]}" for n, c in cover.items() if c < floors[n]]
    if low:
        raise sources.SourceError("implausibly low coverage: " + "; ".join(low))

    doc = {"version": SCHEMA_VERSION, "generatedAt": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
           "holidayYears": years,
           "sources": {
               "tz": {"name": "IANA time zone database (zone1970.tab)", "license": "Public domain", "url": IANA, "version": tzv},
               "cldr": {"name": "Unicode CLDR (currencyData, territoryInfo)", "license": "Unicode License v3",
                        "url": "https://github.com/unicode-org/cldr-json", "version": cldr_v},
               "wd": {"name": "Wikidata (P2852 with P366, P2853, P1622, P474)", "license": "CC0 1.0",
                      "url": "https://www.wikidata.org", "retrieved": today},
               "std": {"name": "IEC World Plugs list and national plug standards (fixed override for BR and ZA)",
                       "license": "Facts, entered by hand", "url": "https://www.iec.ch/world-plugs"},
               "hol": {"name": "python-holidays", "license": "MIT", "url": "https://github.com/vacanza/holidays",
                       "version": lib_v}},
           "places": {cc: out[cc] for cc in sorted(out)}}

    findings = [f"WARNING: gate: currency {c} ({cc}) is not in the ISO 4217 list one"
                for cc, f in sorted(out.items()) for c in f.get("currencies", {}).get("v", []) if c not in six]
    findings += gate.check(previous, doc)
    return doc, warnings, findings, cover


def role_stats(doc):
    """(numbers with a role, all emergency numbers, countries with a role) for the coverage line."""
    lab = tot = cty = 0
    for f in doc["places"].values():
        e = f.get("emergency")
        if e:
            tot += len(e["v"])
            lab += len(e.get("roles") or {})
            cty += bool(e.get("roles"))
    return lab, tot, cty


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    root = Path(__file__).resolve().parents[2]
    ap.add_argument("--places", default=str(root / "app/src/main/assets/places.json"))
    ap.add_argument("--out", default=str(root / "app/src/main/assets/facts.json"))
    ap.add_argument("--previous", help="the previously published facts.json (default: the file at --out)")
    ap.add_argument("--hold-out", help="written with one line when the gate asks for a human, else removed")
    ap.add_argument("--today", default=datetime.now(timezone.utc).strftime("%Y-%m-%d"))
    ap.add_argument("--source", help="read the inputs from DIR (see SOURCE_FILES) instead of the network")
    a = ap.parse_args(argv)

    try:
        import holidays as holidays_lib
    except ImportError:
        print("error: python-holidays is not installed (pip install -r tools/facts/requirements.txt)", file=sys.stderr)
        return 1
    prev_path = Path(a.previous or a.out)
    previous = None
    if prev_path.is_file():
        try:
            previous = json.loads(prev_path.read_text(encoding="utf-8"))
        except (OSError, ValueError):
            print(f"error: the previous file {prev_path} is unreadable; refusing to judge a run without it", file=sys.stderr)
            return 1
    try:
        places = json.loads(Path(a.places).read_text(encoding="utf-8"))
        doc, warnings, findings, cover = build(places, fetch_all(a.source), a.today, previous, holidays_lib)
    except (sources.SourceError, OSError, ValueError, KeyError) as e:
        print(f"error: {e}", file=sys.stderr)
        return 1

    for line in warnings:
        print(line)
    lab, tot, cty = role_stats(doc)
    print(f"facts: emergency roles {lab} of {tot} numbers labelled, in {cty} countries")
    print("facts: coverage " + ", ".join(f"{n} {c}/{len(places)}" for n, c in cover.items()))
    tmp = Path(a.out + ".tmp")
    tmp.write_text(json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n", encoding="utf-8")
    os.replace(tmp, a.out)
    print(f"facts: wrote {a.out} ({Path(a.out).stat().st_size} bytes)")
    for line in findings:
        print(line)
    if a.hold_out:
        if findings:
            Path(a.hold_out).write_text(f"facts gate: {len(findings)} finding(s); first: {findings[0][len('WARNING: gate: '):][:300]}\n",
                                        encoding="utf-8")
        elif os.path.exists(a.hold_out):
            os.remove(a.hold_out)
    return 3 if findings else 0


if __name__ == "__main__":
    sys.exit(main())
