"""Parsers and validators for the sources behind facts.json. Pure functions: no network, no file access.

Every parser returns only what the source says and passes the value through an allow-list. A value that
fails its pattern is dropped together with the rest of that country's field (a half-listed emergency
number or plug set misleads more than an absent one) and reported as a "WARNING:" line, never repaired.
"""
import re
import xml.etree.ElementTree as ET

TZ_RE = re.compile(r"^[A-Za-z]+(/[A-Za-z0-9_+-]+)+$")
CURRENCY_RE = re.compile(r"^[A-Z]{3}$")
LANG_RE = re.compile(r"^[a-z]{2,3}(_[A-Za-z0-9]{2,8})*$")
EMERGENCY_RE = re.compile(r"^[0-9*#+]{2,8}$")
CALLING_RE = re.compile(r"^\+[0-9]{1,4}$")
PLUG_LETTERS = frozenset("ABCDEFGHIJKLMNO")

# Wikidata items for the plug classes P2853 points at, to the IEC World Plugs letter. Fixed table, read off
# the live item labels: an item that is not here is reported and the country's whole plug field dropped.
# Q1653438 (IEC 60906-1) is left out on purpose: it is used for more than one letter, so no letter is certain.
PLUG_QIDS = {
    "Q24288454": "A",  # NEMA 1-15
    "Q24288456": "B",  # NEMA 5-15
    "Q1378312": "C",   # Europlug
    "Q1383497": "D",   # BS 546
    "Q2335536": "E",   # Type E
    "Q1123613": "F",   # Schuko
    "Q1528507": "G",   # BS 1363
    "Q60740126": "G",  # AC power plugs and sockets: British and related types
    "Q1266396": "H",   # Type H
    "Q2335539": "I",   # AS/NZS 3112
    "Q2335530": "J",   # SN 441011
    "Q1502017": "K",   # Type K
    "Q1520890": "L",   # Type L
}
# Roles a P366 "has use" qualifier on a P2852 statement may name, as a closed whitelist (QIDs read off the live
# labels 2026-12-11: police, fire department, emergency medical services). Anything else ("emergency",
# "gendarmerie", "helicopter", an agency) is ignored: the number is then shown bare. "Emergency" (Q5070802)
# is left out on purpose: it is used for lines that are not a general number (IN 108 is an ambulance line).
ROLE_QIDS = {"Q35535": "police", "Q6498663": "fire", "Q860447": "ambulance"}
SIDE_QIDS = {"Q11920728": "left", "Q14565199": "right"}


class SourceError(Exception):
    """A source that is unreadable or implausible: the build refuses to write anything."""


def parse_zone1970(text, valid_codes):
    """{ISO-2: [zone ids]} from zone1970.tab (tab separated; first column a comma list of countries)."""
    out = {}
    for line in text.splitlines():
        if not line or line.startswith("#"):
            continue
        cols = line.split("\t")
        if len(cols) < 3:
            raise SourceError(f"zone1970.tab: unreadable row {line[:60]!r}")
        zone = cols[2].strip()
        if not TZ_RE.match(zone):
            raise SourceError(f"zone1970.tab: unexpected zone id {zone[:40]!r}")
        for cc in cols[0].split(","):
            if cc in valid_codes and zone not in out.setdefault(cc, []):
                out[cc].append(zone)
    return out


def parse_currencies(doc, valid_codes):
    """{ISO-2: [current tender currency codes]} from CLDR supplemental currencyData.json."""
    try:
        region = doc["supplemental"]["currencyData"]["region"]
    except (KeyError, TypeError):
        raise SourceError("CLDR currencyData: unexpected structure")
    out = {}
    for cc, entries in region.items():
        if cc not in valid_codes:
            continue
        cur = []
        for entry in entries:
            for code, meta in entry.items():
                if "_to" in meta or meta.get("_tender") == "false":
                    continue
                if not CURRENCY_RE.match(code):
                    raise SourceError(f"CLDR currencyData: odd currency code {code[:10]!r}")
                if code not in cur:
                    cur.append(code)
        if cur:
            out[cc] = cur
    return out


def parse_languages(doc, valid_codes):
    """{ISO-2: {"official": [...], "regional": [...]}} from CLDR territoryInfo.json. Official means
    official or de facto official; a country with neither gets no entry (regional alone is not shown)."""
    try:
        info = doc["supplemental"]["territoryInfo"]
    except (KeyError, TypeError):
        raise SourceError("CLDR territoryInfo: unexpected structure")
    out = {}
    for cc, t in info.items():
        if cc not in valid_codes:
            continue
        rows = []
        for lang, m in (t.get("languagePopulation") or {}).items():
            status = m.get("_officialStatus")
            if status not in ("official", "de_facto_official", "official_regional"):
                continue
            if not LANG_RE.match(lang):
                raise SourceError(f"CLDR territoryInfo: odd language code {lang[:10]!r}")
            rows.append((-float(m.get("_populationPercent", 0)), lang, status))
        rows.sort()
        off = [l for _, l, s in rows if s != "official_regional"]
        reg = [l for _, l, s in rows if s == "official_regional"]
        if off:
            out[cc] = {"official": off, **({"regional": reg} if reg else {})}
    return out


def parse_six_codes(data):
    """The set of currency codes in SIX ISO 4217 list one (bytes). Used to cross-check CLDR only."""
    if b"<!DOCTYPE" in data or b"<!ENTITY" in data:
        raise SourceError("SIX list one: unexpected DTD")
    try:
        root = ET.fromstring(data)
    except ET.ParseError as e:
        raise SourceError(f"SIX list one: not XML ({e})")
    codes = {e.text.strip() for e in root.iter("Ccy") if e.text}
    if len(codes) < 100:
        raise SourceError(f"SIX list one: only {len(codes)} currency codes")
    return codes


def sparql_rows(doc):
    """[(iso, value)] from a SPARQL JSON result with ?iso and ?v; an item value becomes its Q-id. A row with a
    ?use binding (the P366 qualifier) is (iso, value, use-Q-id); a statement without one is a pair."""
    try:
        bindings = doc["results"]["bindings"]
    except (KeyError, TypeError):
        raise SourceError("Wikidata: unexpected result structure")
    rows = []
    for b in bindings:
        iso, v = b["iso"]["value"], b["v"]["value"]
        if b["v"].get("type") == "uri":
            v = v.rsplit("/", 1)[-1]
        use = b.get("use", {}).get("value")
        rows.append((iso, v, use.rsplit("/", 1)[-1]) if use else (iso, v))
    return rows


def _group(rows, valid_codes):
    g = {}
    for row in rows:
        iso, v = row[0], row[1]
        if iso in valid_codes:
            g.setdefault(iso, []).append(str(v).strip())
    return g


def wd_emergency(rows, valid_codes):
    """({ISO-2: [numbers]}, [warnings])"""
    out, warn = {}, []
    for cc, vals in sorted(_group(rows, valid_codes).items()):
        bad = [v for v in vals if not EMERGENCY_RE.match(v)]
        if bad:
            warn.append(f"WARNING: emergency number for {cc} rejected ({bad[0][:20]!r} fails the pattern); field dropped")
        else:
            out[cc] = sorted(set(vals))
    return out, warn


def wd_emergency_roles(rows, valid_codes, numbers):
    """{ISO-2: {number: [role ids, sorted]}} for the numbers the source labels with a whitelisted role.

    `numbers` is wd_emergency's output: a country that was dropped there gets no roles either. A number
    without a qualifier, or with only non-whitelisted ones, is absent: absence of a label is never a label."""
    out = {}
    for row in rows:
        if len(row) < 3 or row[0] not in numbers:
            continue
        iso, num, role = row[0], str(row[1]).strip(), ROLE_QIDS.get(row[2])
        if role and num in numbers[iso]:
            out.setdefault(iso, {}).setdefault(num, set()).add(role)
    return {cc: {n: sorted(r) for n, r in sorted(m.items())} for cc, m in sorted(out.items())}


def wd_plugs(rows, valid_codes):
    out, warn = {}, []
    for cc, vals in sorted(_group(rows, valid_codes).items()):
        unknown = [v for v in vals if v not in PLUG_QIDS]
        if unknown:
            warn.append(f"WARNING: plug type for {cc} has an unmapped Wikidata item {unknown[0][:20]}; field dropped")
        else:
            out[cc] = sorted({PLUG_QIDS[v] for v in vals})
    return out, warn


def wd_driving(rows, valid_codes):
    out, warn = {}, []
    for cc, vals in sorted(_group(rows, valid_codes).items()):
        sides = {SIDE_QIDS.get(v) for v in vals}
        if len(sides) != 1 or None in sides:
            warn.append(f"WARNING: driving side for {cc} is not a single left/right value; field dropped")
        else:
            out[cc] = sides.pop()
    return out, warn


def wd_calling(rows, valid_codes):
    out, warn = {}, []
    for cc, vals in sorted(_group(rows, valid_codes).items()):
        norm = [("" if v.startswith("+") else "+") + re.sub(r"[\s-]", "", v) for v in vals]
        bad = [v for v in norm if not CALLING_RE.match(v)]
        if bad:
            warn.append(f"WARNING: calling code for {cc} rejected ({bad[0][:20]!r} fails the pattern); field dropped")
        else:
            out[cc] = sorted(set(norm))
    return out, warn


def holiday_lists(codes, years, lib):
    """{ISO-2: {"lang": ..., "years": {"2026": [[MM-DD, name], ...]}}} for the codes python-holidays supports
    (`lib` is the imported module). English names where the library has them, else its default language,
    named in "lang". A country the library does not know, or with no holiday at all, is left out."""
    out = {}
    for cc in sorted(codes):
        try:
            base = lib.country_holidays(cc, years=years)
        except NotImplementedError:
            continue
        lang = "en_US" if "en_US" in (base.supported_languages or ()) else base.default_language
        h = lib.country_holidays(cc, years=years, language=lang) if lang != base.default_language else base
        by_year = {}
        for d, name in sorted(h.items()):
            if d.year in years:
                by_year.setdefault(str(d.year), []).append([d.strftime("%m-%d"), str(name)])
        if any(by_year.values()):
            out[cc] = {"lang": lang or "", "years": by_year}
    return out
