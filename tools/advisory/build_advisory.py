"""Build app/src/main/assets/advisory.json from the US, UK and German government travel advisories.

Usage: python3 -I tools/advisory/build_advisory.py [--source DIR] [--out FILE] [--cache DIR] [--previous FILE]

Without --source the three feeds are downloaded (and the raw payloads saved under --cache, default
tools/advisory/cache/, gitignored, so a failed run can be examined and an offline run repeated):

    US  https://cadataapi.state.gov/api/TravelAdvisories                    one call, level 1-4
    UK  https://www.gov.uk/api/content/foreign-travel-advice[/<slug>]       index + one call per country
    DE  https://www.auswaertiges-amt.de/opendata/travelwarning              one call, warning flags
        https://www.auswaertiges-amt.de/opendata/travelwarning/<node id>    one call per country, page text

With --source DIR nothing is downloaded: DIR holds us.json, de.json, uk_index.json and uk/<slug>.json,
which is exactly what a cache directory looks like (plus de_detail/<node id>.json).

Each source's own rating is kept verbatim in `label`; `stance` (0-3) is only a common key for the
app's agreement count and row colour (no score is blended, so the sources stay comparable).

All or nothing, like tools/visa/build_visa.py: an unreachable feed, a feed with implausibly few
countries, or a country that cannot be mapped to an ISO code is an error that names it, and nothing
is written. A partial file would make the app show "no data" for a country that has data.
"""
import argparse
import copy
import datetime
import difflib
import hashlib
import html
import json
import re
import shutil
import sys
import time
import unicodedata
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

DATA_FORMAT = 1
ROOT = Path(__file__).resolve().parents[2]
PLACES = ROOT / "app/src/main/assets/places.json"
DEFAULT_OUT = ROOT / "app/src/main/assets/advisory.json"
DEFAULT_CACHE = ROOT / "tools/advisory/cache"

US_URL = "https://cadataapi.state.gov/api/TravelAdvisories"
UK_INDEX_URL = "https://www.gov.uk/api/content/foreign-travel-advice"
DE_URL = "https://www.auswaertiges-amt.de/opendata/travelwarning"
# The AA feed has no page address, but each entry's key is the page's node id and
# /de/-/<node id> resolves to the country's own page (it matches the officialUrl in visa.json).
DE_LINK = "https://www.auswaertiges-amt.de/de/-/"

# Hosts an advisory `url` may point at. The app drops any entry whose host is not on its own copy of
# this list (ADVISORY_URL_HOSTS in Advisory.kt): the two must match.
URL_HOSTS = {"travel.state.gov", "www.gov.uk", "www.auswaertiges-amt.de"}

SOURCES = {"US": "US State Department", "UK": "UK FCDO", "DE": "Auswärtiges Amt"}

# Observed 2026-11-24: US 218 entries, UK 226 pages, DE 200 countries. Far fewer means a truncated
# or restructured feed, and a country count that low would silently hide advisories.
MIN_COUNTRIES = {"US": 150, "UK": 150, "DE": 150}

# Names a feed uses that places.json spells differently, and entries that cover several places.
# Matching is on normalised names (see norm), so only genuine differences are listed. Every target
# must be an ISO code in places.json; build() checks that.
US_ALIASES = {
    "macau": ["MO"],
    "gaza": ["PS"],
    "west bank": ["PS"],
    "bonaire": ["BQ"],
    "saba and sint eustatius": ["BQ"],
    "french saint martin": ["MF"],
    "democratic republic of the congo": ["CD"],
    "federated states of micronesia": ["FM"],
    "turkey": ["TR"],
    "mexico travel advisory": ["MX"],
    "burma": ["MM"],
    "kyrgyz republic": ["KG"],
    "gambia": ["GM"],
    "naoero": ["NR"],
    "republic of congo": ["CG"],
    "french west indies": ["GP", "MQ", "BL"],
}
UK_ALIASES = {
    "antarctica british antarctic territory": ["AQ"],
    "bahamas": ["BS"],
    "bonaire st eustatius saba": ["BQ"],
    "bonaire sint eustatius saba": ["BQ"],
    "cape verde": ["CV"],
    "congo": ["CG"],
    "democratic republic of the congo": ["CD"],
    "federated states of micronesia": ["FM"],
    "myanmar burma": ["MM"],
    "naoero": ["NR"],
    "st maarten": ["SX"],
    "st martin and st barthelemy": ["MF", "BL"],
    "turkey": ["TR"],
    "usa": ["US"],
    "cook islands tokelau and niue": ["CK", "TK", "NU"],
    "pitcairn island": ["PN"],
    "south georgia and the south sandwich islands": ["GS"],
    "st helena ascension and tristan da cunha": ["SH"],
    "st kitts and nevis": ["KN"],
    "st lucia": ["LC"],
    "st pierre miquelon": ["PM"],
    "st vincent and the grenadines": ["VC"],
}

UK_PARTS = {"avoid_all_travel_to_parts", "avoid_all_but_essential_travel_to_parts"}
UK_WHOLE = {"avoid_all_travel_to_whole_country", "avoid_all_but_essential_travel_to_whole_country"}
# FCDO's own phrases for each alert_status flag; the feed only carries the flag, not the sentence.
UK_PHRASE = {
    "avoid_all_travel_to_whole_country": "advises against all travel to the whole country",
    "avoid_all_but_essential_travel_to_whole_country": "advises against all but essential travel to the whole country",
    "avoid_all_travel_to_parts": "advises against all travel to parts of the country",
    "avoid_all_but_essential_travel_to_parts": "advises against all but essential travel to parts of the country",
}


class BuildError(Exception):
    pass


class BadDate(BuildError):
    pass


class UnknownFlag(BuildError):
    pass


# A single bad row (an unmapped name, a malformed entry) is skipped for its source and listed, not a
# reason to stop the weekly build for every country. Skipping only ever omits: no value is guessed,
# defaulted or altered, and a code with a skipped entry loses its whole row for that source, so a calm
# sibling entry cannot stand in for the one that was left out. The share of a source that may go this way
# is the app's own fraction (MIN_ADVISORY_RETAINED in Advisory.kt must stay equal to this). The app applies
# it to the whole file against the copy in use; the build applies it per source, which is stricter, so a
# build that passes cannot publish a file the app's floor rejects for skips alone.
MIN_RETAINED = 0.8


def skip(skipped, src: str, who: str, why: str, codes=(), carryable: bool = False) -> None:
    """Records one skipped row and says so in the build log (-> job summary). `skipped` may be None.
    carryable: build() may still replace the skip by last week's row (carry_uk); it then says so itself
    and the 'No data' warning is only given if no carry happens."""
    if not carryable:
        warn(_skip_text(src, who, why))
    if skipped is not None:
        skipped.append({"source": src, "name": who, "reason": why, "codes": sorted(codes), "carryable": carryable})


def _skip_text(src: str, who: str, why: str) -> str:
    return (f"SKIPPED {src} row for {who!r}: {why}. {src} shows 'No data' for this country until it is fixed, "
            f"even if it had a rating last week.")


def carry_uk(per_source: dict, skipped: list, previous_uk: dict, today: datetime.date) -> None:
    """A UK page that could not be fetched or read, or carries an unknown alert flag, keeps last week's
    published UK row instead of becoming 'No data' (decided by the owner), the way a withheld German
    entry keeps last week's stance: the row is last week's exact row, never altered (`updated` stays as it
    was), plus the optional key `carriedSince` (ISO date; today when the row is first carried, kept from
    the previous file on every later carry, absent on a freshly fetched row). The ceiling is measured from
    it, not from `updated`, because most FCDO pages go months without an update. Past DE_MAX_CARRY_DAYS
    (or with an unreadable date, or no previous row) the country is skipped as 'No data' with a warning;
    unlike the German ceiling that is not a build failure. Carried rows count against the skip budget."""
    for rec in skipped:
        if not rec.get("carryable") or rec.get("source") != "UK":
            continue
        why, prev_rows = rec["reason"], {}
        problem = None
        for c in rec["codes"]:
            prev = (previous_uk or {}).get(c)
            if not isinstance(prev, dict) or not isinstance(prev.get("stance"), int):
                problem = "no previous UK row to carry"
                break
            since = prev.get("carriedSince", today.isoformat())
            try:
                age = (today - datetime.date.fromisoformat(since)).days
            except (TypeError, ValueError):
                problem = "last week's UK row has no readable carriedSince date"
                break
            if age > DE_MAX_CARRY_DAYS:
                problem = f"last week's UK row has been carried for {age} days, over the {DE_MAX_CARRY_DAYS}-day carry ceiling"
                break
            prev_rows[c] = (dict(copy.deepcopy(prev), carriedSince=since), age)
        if not rec["codes"]:
            problem = "no country code to carry a row for"
        if problem:
            rec["reason"] = f"{why} ({problem})"
            warn(_skip_text("UK", rec["name"], rec["reason"]))
            continue
        for c, (prev, _age) in prev_rows.items():
            per_source["UK"][c] = prev
        rec["carried"] = True
        rec["carriedSince"] = min(p["carriedSince"] for p, _ in prev_rows.values())
        rec["rowUpdated"] = min(p["updated"] for p, _ in prev_rows.values())
        warn(f"CARRIED UK row for {rec['name']!r}: {why}. Last week's row is kept unchanged and NOT refreshed: "
             f"carried since {rec['carriedSince']} (row last updated {rec['rowUpdated']}); after "
             f"{DE_MAX_CARRY_DAYS} days of carrying the country shows 'No data'.")


def skip_records(skipped: list) -> list:
    """The sidecar form (same keys as a withheld sentence, plus skipped=True; carried=True when last
    week's row was kept instead)."""
    out = []
    for s in skipped:
        if s.get("carried"):
            text = (f"{s['source']} row CARRIED, not refreshed: carried since {s['carriedSince']} (row last "
                    f"updated {s['rowUpdated']}), last week's row kept unchanged: {s['reason']}")
        else:
            text = f"{s['source']} row skipped: {s['reason']}"
        out.append({"code": s["name"], "sha": "", "sentence": text, "skipped": True, "source": s["source"],
                    **({"carried": True} if s.get("carried") else {})})
    return out


def check_skip_budget(per_source: dict, skipped: list) -> None:
    for src, rows in per_source.items():
        # Units are countries: the distinct codes skipped, and one for a skipped row with no known code,
        # against the codes kept (a Gaza and West Bank pair is one code). A skip with no known code (an
        # unmapped name, an unreadable page) counts as one country in the total: it would have been one.
        mine = [s for s in skipped if s["source"] == src]
        n = len({c for s in mine for c in s["codes"]}) + sum(1 for s in mine if not s["codes"])
        # A carried row is in `rows` but was not refreshed: it counts as skipped, not as kept.
        carried = {c for s in mine if s.get("carried") for c in s["codes"]}
        kept = sum(1 for c in rows if c not in carried)
        total = kept + n
        if n and kept < round(MIN_RETAINED * total, 9):
            names = ", ".join(sorted(s["name"] for s in skipped if s["source"] == src)[:10])
            raise BuildError(f"{n} of {total} {src} rows were skipped (more than {1 - MIN_RETAINED:.0%}); that looks "
                             f"like a changed feed, not a stray row: {names}")


def norm(name: str) -> str:
    s = name.replace("’", "").replace("'", "")
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode().lower()
    s = re.sub(r"[^a-z0-9]+", " ", s).strip()
    return s[4:] if s.startswith("the ") else s


def name_index(places: list) -> dict:
    index = {}
    for p in places:
        index.setdefault(norm(p["name"]), []).append(p["code"])
    return index


def resolve(name: str, index: dict, aliases: dict) -> list:
    key = norm(name)
    if key in aliases:
        return aliases[key]
    return index.get(key, [])


# Auto-mapping of a feed name that is in neither the alias table nor places.json. A wrong mapping would
# publish another country's advisory, while a skipped row only shows "No data", so this is deliberately
# narrow: one place within FUZZY_MIN of the name, nothing else within FUZZY_MARGIN of it, and none of the
# words that tell sibling territories apart (Guinea / Papua New Guinea, Sudan / South Sudan, Congo / the
# Democratic Republic of the Congo, Samoa / American Samoa, Dominica / the Dominican Republic) among the
# words on which the two names differ. The 0.92 floor is measured, not picked: the closest two real
# places in places.json score 0.897 (Falkland Islands / Aland Islands; Niger / Nigeria only 0.833), so two
# different places never reach it, while for names of 12 or more letters it still admits one letter of typo.
FUZZY_MIN = 0.92
FUZZY_MARGIN = 0.05
FUZZY_MIN_LEN = 10
FUZZY_FILLER = {"the", "of", "and"}
FUZZY_MARKERS = {"north", "south", "east", "west", "northern", "southern", "eastern", "western", "central",
                 "new", "papua", "equatorial", "american", "democratic", "dem", "republic", "people", "peoples",
                 "guinea", "sudan", "congo", "korea", "samoa", "dominica", "dominican", "niger", "nigeria",
                 "saint", "st", "sint", "british", "french", "dutch", "united", "us", "upper", "lower",
                 "greater", "little", "great", "ii", "iii", "virgin", "u", "s"}  # u, s: "U.S." as a token pair


def _fuzzy_tokens(name: str) -> list:
    return [t for t in norm(name).split() if t not in FUZZY_FILLER]


def fuzzy_resolve(name: str, index: dict):
    """(codes, matched place name) for an unmapped feed name, or ([], None). Only for use when resolve()
    found nothing; see FUZZY_MIN for why it is this strict."""
    mine = _fuzzy_tokens(name)
    text = " ".join(mine)
    if len(text) < FUZZY_MIN_LEN or any(c.isdigit() for c in text):
        return [], None
    scored = sorted(((difflib.SequenceMatcher(None, text, " ".join(_fuzzy_tokens(n))).ratio(), n)
                     for n in index), reverse=True)
    if not scored or scored[0][0] < FUZZY_MIN:
        return [], None
    best, place = scored[0]
    if len(scored) > 1 and scored[1][0] > best - FUZZY_MARGIN:
        return [], None
    if len(index[place]) != 1 or (set(mine) ^ set(_fuzzy_tokens(place))) & FUZZY_MARKERS:
        return [], None
    return index[place], place


def guess_codes(name: str, index: dict, source: str, table: str) -> list:
    """The fuzzy fallback for a name nobody has mapped yet. Every guess is logged: the line is a build
    warning, so the first week holds the data PR for a look and later weeks, the same line being known,
    do not. Adding the name to `table` makes the guess permanent and silences the line. Callers run it
    only for a row that is otherwise valid, so a row skipped anyway logs no guess."""
    codes, place = fuzzy_resolve(name, index)
    if codes:
        warn(f"AUTO-MAPPED {source} name {name!r} to places.json {place!r} ({', '.join(codes)}); "
             f"check it, then add it to {table} to make it permanent")
    return codes


def resolve_or_guess(name: str, index: dict, aliases: dict, source: str, table: str) -> list:
    """resolve(), then guess_codes() when nothing matched."""
    return resolve(name, index, aliases) or guess_codes(name, index, source, table)


def iso_date(ts: str) -> str:
    m = re.match(r"\d{4}-\d{2}-\d{2}", ts) if isinstance(ts, str) else None
    if not m:
        raise BadDate(f"no ISO date in {ts!r}")
    return m.group(0)


def merge(out: dict, code: str, entry: dict) -> None:
    """Two feed entries for one ISO code (Gaza and the West Bank are both Palestine): keep the more
    cautious one, so a calm page cannot hide a warning one."""
    old = out.get(code)
    if old is None or entry["stance"] > old["stance"]:
        out[code] = entry
    elif entry["stance"] == old["stance"] and entry.get("notes") and not old.get("notes"):
        # Equal stance: the sibling that carries notes wins, so the country does not lose its reason because
        # the other feed entry came first. The notes may describe only one area of the code (Gaza, not the West
        # Bank for Palestine); that is acceptable, since the stance is the same and the note is still FCDO's/AA's own.
        out[code] = entry


# --- US ---------------------------------------------------------------------------------------

def us_stance(level: int) -> int:
    return {1: 0, 2: 1, 3: 2, 4: 3}[level]


US_TAG_MAX_CHARS = 60
US_SINGLE_TAGS = {"crime", "terrorism", "unrest", "civil unrest", "kidnapping", "armed conflict", "health",
                  "health risks", "landmines", "natural disasters", "hostage taking"}


def us_tags(summary: str) -> list:
    """The risk indicators, from the 'due to ...' clause of the summary's first paragraph. Optional
    decoration: anything that does not parse cleanly is dropped rather than guessed at. Split on
    commas only ('crime and kidnapping' stays one tag: splitting on 'and' cut 'health care and ...'
    apart), with 'U.S.' protected from the full-stop cut, and 'and'/'or'/'the' dropped at the start of a
    piece ('..., and kidnapping', '..., or landmines')."""
    m = re.search(r"<p>(.*?)</p>", summary or "", re.S)
    if not m:
        return []
    text = html.unescape(re.sub(r"<[^>]+>", "", m.group(1))).replace("\xa0", " ").replace("\u202f", " ")
    text = re.sub(r"\bU\.S\.", "US", text)
    m = re.search(r"\bdue to\s+([^.]*)", text, re.I)
    if not m:
        return []
    tags = []
    for part in m.group(1).split(","):
        t = re.sub(r"\s+", " ", part.strip().lower())
        t = re.sub(r"^(?:(?:and|or|the)\s+)+", "", t)
        t = re.sub(r"^(?:(?:the\s+)?(?:risk|threat|potential)s?\s+(?:of|for)\s+|risks\s+to\s+)", "", t)
        # 'crime and kidnapping' is two indicators, but 'gay and lesbian individuals' is one phrase:
        # only a pair of indicators the feed uses on their own is split.
        pieces = re.split(r"\s+(?:and|or)\s+", t)
        if not (len(pieces) > 1 and all(x in US_SINGLE_TAGS for x in pieces)):
            pieces = [t]
        for x in pieces:
            if 0 < len(x) <= US_TAG_MAX_CHARS and x not in tags:
                tags.append(x)
    return tags


# --- regional advice as notes (US, UK) --------------------------------------------------------
# Both governments rate the country as a whole and then name the regions in prose ("Do Not Travel to
# the Valley of the Apurimac ..."). Those sentences are carried verbatim as `notes`, exactly like the
# German ones, so that a Level 2 or 3 row says where. The stance mapping is not touched.
_US_REGION = re.compile(r"^(?:Do not travel|Reconsider travel)\s+(?:to|in)\b", re.I)


def us_notes(summary: str, country: str) -> list:
    """Summary sentences that name a region to avoid. The first sentence is the country-wide headline
    and is skipped, as is anything that is the whole country ('... for any reason', 'to <country>
    due to ...'), which the label already says. A feed summary can be cut short (Mexico's is, so its
    'Do Not Travel to' list is not in it); what is not there is not invented."""
    cname = re.escape(country.strip())
    units = de_units(summary, english=True)[1:]
    notes = []
    for u in _redundant([u for u in units if _US_REGION.search(u.text) and not u.text.rstrip().endswith(":")]):
        if re.search(r"for any reason", u.text, re.I) \
                or re.match(r"^(?:Do not travel|Reconsider travel)\s+(?:to|in)\s+" + cname + r"\b\s*(?:due|[.,])", u.text, re.I):
            continue
        note = trim_note(u.text, drop_for=f"US {country.strip()}")
        if note is not None:
            notes.append(note)
    return notes[:DE_MAX_NOTES]


# FCDO's newer template opens the section with "You should not travel to X." (no "advises against" in it,
# which is why no note was found) and then says why; some pages skip the label sentence and start with the
# reason ("This is due to ...", "Cuba is experiencing ..."). Both 'all travel' and 'all but essential travel'
# sections are covered: Cuba and North Korea are the latter, and their first sentence is a plain reason.
_UK_LABEL = re.compile(r"^(?:You should not travel\b|Do not travel\b|You should avoid (?:all )?travel\b)", re.I)
_UK_POINTER = re.compile(r"^(?:See|Read|Find out more|Check|For more)\b", re.I)
# Not FCDO's reason, so passed over: calls to action, conditionals and anything addressed to the reader
# ('should', 'must'; 'If your ...', 'Anyone ...', 'British nationals ...'). A sentence led by a pronoun with no
# antecedent in it ('This is affecting ...', 'It remains ...', 'They have ...') is passed over too: alone it
# says nothing, or says the wrong thing. The one exception is 'This is due to ...' as the section's very first
# sentence: its antecedent is the section's own label, which is then carried with it, whole.
_UK_CALL = re.compile(r"^(?:If|Anyone|British (?:nationals|citizens|visitors)|Check|Read|See|For more|Find out|Make sure)\b"
                      r"|\b(?:should|must)\b", re.I)
_UK_PRONOUN = re.compile(r"^(?:This|These|It|They|Such|That|Those|He|She)\b", re.I)
_UK_DUE_TO = re.compile(r"^This is due to\b")


_UK_WHOLE_COUNTRY = re.compile(
    r"^FCDO advises against all (?:but essential )?travel to (?!.*\b(?:areas?|parts?|regions?|rest|near|within|border|"
    r"provinces?|districts?|governorates?|states?|zones?|except|excluding|other than|certain|some|parts)\b)\S")


def _uk_reason(units: list, heading: str = "") -> "str | None":
    """FCDO's stated reason for an 'advises against' section, whole: the first sentence of the section's first two
    units that is neither a label ('You should not travel to X.'), a pointer ('See Safety and security.'), a call to
    action or conditional, a pronoun-led sentence, nor a colon lead-in to a list (found before the list items are
    merged into it). Every sentence of those two units is walked, so a label that shares its unit with the reason
    does not hide it. 'This is due to ...' as the first sentence after the label (or at the top of the section, where
    the heading is the label) is carried together with that label, so its 'This' has its antecedent. Further down a
    section drifts into unrelated detail, so nothing is taken from there."""
    label = None  # the label sentence, or the heading, that stands right before the sentence being looked at
    first = True
    for u in units[:2]:
        if u.lead_in:
            label = None
            first = False
            continue
        for sent in _split_sentences(u.text):
            if _UK_LABEL.search(sent):
                label, first = sent, True
                continue
            at_top, first = first, False
            if sent.rstrip().endswith(":") or _UK_POINTER.search(sent) or _UK_CALL.search(sent):
                continue
            if _UK_PRONOUN.search(sent):
                if at_top and _UK_DUE_TO.search(sent) and (label or heading):
                    return f"{label or heading.rstrip('.') + '.'} {sent}"
                continue
            return sent
    return None


def _uk_area_notes(body: str, name: str) -> list:
    """Thailand-style pages: 'Areas where FCDO advises against travel' is an empty heading and the areas sit
    under the h2 headings after it, each opening with 'FCDO advises against ...'. Only those first sentences
    are taken, and only when the area heading itself had nothing."""
    chunks = re.split(r"(?=<h2\b)", body)
    out, armed = [], False
    for chunk in chunks:
        m = re.match(r"<h2[^>]*>(.*?)</h2>", chunk, re.S)
        if not m:
            continue
        heading = re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", m.group(1)))).strip()
        units = de_units(chunk[m.end():], english=True)
        if re.match(r"^Areas where FCDO advises against\b", heading):
            armed = not units  # the areas follow as h2 sections only when this one is empty
            continue
        if not armed:
            continue
        if not units or not re.match(r"^(?:The )?FCDO (?:also )?advises against\b", units[0].text):
            armed = False  # the run of area sections has ended
            continue
        note = trim_note(_split_sentences(units[0].text)[0], drop_for=f"UK {name}")
        if note is not None:
            out.append(note)
    return out


def uk_notes(page: dict, name: str = "?") -> list:
    """The first sentence under each 'Areas where FCDO advises against ...' heading of the warnings
    part (and under 'FCDO advises against all travel to X'), which says where. Headings vary in
    spacing (non-breaking spaces), so they are compared with whitespace collapsed."""
    parts = (page.get("details") or {}).get("parts") or []
    body = parts[0].get("body") if parts and isinstance(parts[0], dict) else None
    if not isinstance(body, str):
        return []
    notes = []
    chunks = re.split(r"(?=<h2\b)", body)
    for chunk in chunks:
        m = re.match(r"<h2[^>]*>(.*?)</h2>", chunk, re.S)
        if not m:
            continue
        heading = re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", m.group(1)))).strip()
        if not re.search(r"\bFCDO advises against\b", heading.replace("\u202f", " ")):
            continue
        units = de_units(chunk[m.end():], english=True)
        found = False
        for u in units:
            if re.search(r"\b(?:FCDO )?advises against\b", u.text) and not u.text.rstrip().endswith(":"):
                text = _split_sentences(u.text)[0]
                note = trim_note(text, drop_for=f"UK {name}")
                if note is not None:
                    notes.append(note)
                found = True
                break
        if not found and _UK_WHOLE_COUNTRY.search(heading):
            # only a heading that names the whole country ('FCDO advises against all travel to X'); an 'Areas where
            # ...' list, 'all travel to areas near the border' or 'all but essential travel to the rest of X' has
            # only part of the country to offer, and its reason would be shown as the country's
            reason = _uk_reason(units, heading)
            if reason:
                note = trim_note(reason, drop_for=f"UK {name}")
                if note is not None:
                    notes.append(note)
    notes += _uk_area_notes(body, name)
    seen, out = set(), []
    for n in notes:
        if _key(n) not in seen:
            seen.add(_key(n))
            out.append(n)
    return out[:DE_MAX_NOTES]


# --- full text --------------------------------------------------------------------------------
# Each entry may carry `text`: the source's own advisory text, whole, as a list of strings (a paragraph each;
# "# " starts a heading line, "\u2022 " a list item). It is not selected or judged: the skip rules above apply to
# `notes` only. Whole sections only, never cut inside a section (the AA's terms forbid showing it incomplete);
# the per-entry cap is a safety bound, far above the largest page seen (DE 27k chars before `Reiseinfos`).
MAX_TEXT_CHARS = 60_000
DE_TEXT_END = "Reiseinfos"  # the DE page's heading where the travel-info part (entry, health, FAQ) begins
# UK part 0 ends in boilerplate sections; each is dropped by heading, with its body up to the next heading.
UK_BOILERPLATE_HEADINGS = {"before you travel", "travel insurance", "about fcdo travel advice", "get travel advice updates"}
_UK_INSURANCE_LINE = re.compile(
    r"^Your travel insurance could be invalidated if you travel against (?:advice from the .{0,60}?\(FCDO\)|FCDO advice)\.\s*")


# Han, kana, Hangul and fullwidth forms: the app's fonts carry Latin, Cyrillic and Greek only, so a Chinese word in a
# US page ("identity card (身份证 shenfenzheng)") would draw as an empty box, and CI's font check rejects it.
# The page prints the romanisation next to it, so dropping the script loses no word the reader could have read.
_NO_GLYPH = re.compile("[\u2e80-\u9fff\uac00-\ud7af\uf900-\ufaff\uff00-\uffef]+")


def drop_unrenderable(t: str) -> str:
    out = _NO_GLYPH.sub("", t)
    out = re.sub(r"\(\s*\)", "", out)       # "(" + script + ")" left empty
    out = re.sub(r"\(\s+", "(", out)        # "( shenfenzheng)" -> "(shenfenzheng)"
    return re.sub(r"\s{2,}", " ", out).strip()


def text_lines(blocks: list) -> list:
    lines = []
    for k, t in blocks:
        t = drop_unrenderable(t)
        if t:
            lines.append(f"# {t}" if k == "h" else f"\u2022 {t}" if k == "li" else t)
    return lines


def capped_text(lines: list, who: str):
    """The lines as the entry's `text`, or None when there are none or they pass MAX_TEXT_CHARS (said, never
    an error: the entry keeps stance and label)."""
    n = sum(len(x) for x in lines)
    if n > MAX_TEXT_CHARS:
        warn(f"{who}: text left out, {n} characters is over the {MAX_TEXT_CHARS} limit")
        return None
    return lines or None


# The US pages mark a section title as a paragraph that opens with a bold run ended by a line break, either inside
# the bold ("<b>Title<br></b>") or right after it ("<b>Title</b><br>"). A bold run with no break is only emphasis.
_US_TITLE = re.compile(
    r"<p[^>]*>\s*(?:<span[^>]*>\s*)?<b[^>]*>\s*([^<]{3,120}?)\s*(?:<br\s*/?>\s*</b>|</b>\s*(?:</span>\s*)?<br\s*/?>)",
    re.I)


def us_titles(html_text: str) -> str:
    """The page with each such title turned into a heading tag, so _blocks reads it as a heading. A title ending
    in a full stop is a sentence, not a title."""
    def mark(m):
        title = m.group(1)
        return m.group(0) if title.endswith((".", "!", "?")) else f"<p><h3>{title}</h3>"
    return _US_TITLE.sub(mark, html_text)


def us_text(summary, who: str = "US"):
    """The feed summary as lines. It opens 'Do not travel<p>to <b>Niger</b> for any reason ...', a sentence the
    markup breaks in two: a paragraph with no closing punctuation joins a lower-case one that follows."""
    blocks = []
    for kind, t in _blocks(us_titles(summary) if isinstance(summary, str) else ""):
        if blocks and kind == "p" and blocks[-1][0] == "p" and t[:1].islower() and blocks[-1][1][-1] not in ".!?:;":
            blocks[-1] = ("p", blocks[-1][1] + " " + t)
        else:
            blocks.append((kind, t))
    return capped_text(text_lines(blocks), who)


def uk_text(page: dict, who: str = "UK"):
    """The warnings part (part 0) without the insurance line and the boilerplate sections at its end. Embedded
    alerts (a 'US Security Alert' under the warning) are FCDO's own safety text and stay."""
    parts = (page.get("details") or {}).get("parts") or []
    body = parts[0].get("body") if parts and isinstance(parts[0], dict) else None
    if not isinstance(body, str):
        return None
    kept, dropping = [], False
    for kind, t in _blocks(body):
        if kind == "h":
            dropping = t.strip().lower() in UK_BOILERPLATE_HEADINGS
        if dropping:
            continue
        if kind == "p":
            t = _UK_INSURANCE_LINE.sub("", t).strip()
            if not t:
                continue
        kept.append((kind, t))
    while kept and kept[-1][0] == "h":
        kept.pop()  # a heading whose whole section was dropped
    return capped_text(text_lines(kept), who)


def de_text(content, who: str = "DE"):
    """Everything before the `Reiseinfos` heading: the security part, whole sections. A page without that heading
    cannot be scoped, so it carries no text (said)."""
    blocks = _blocks(content or "")
    end = next((i for i, (k, t) in enumerate(blocks) if k == "h" and t.strip() == DE_TEXT_END), None)
    if end is None:
        warn(f"{who}: text left out, no '{DE_TEXT_END}' heading to end the security part at")
        return None
    return capped_text(text_lines(blocks[:end]), who)


def parse_us(feed, index: dict, skipped: list = None) -> dict:
    if not isinstance(feed, list):
        raise BuildError("US feed is not a list")
    rows, dead = {}, set()
    for e in feed:
        if not isinstance(e, dict) or not isinstance(e.get("Title"), str):
            skip(skipped, "US", repr(e)[:60], "entry is not an object with a title")
            continue
        title = e["Title"]
        name, _, label = title.rpartition(" - ")
        name = re.sub(r"\s+Travel Advisory$", "", name)
        m = re.match(r"Level ([1-4])\b", label)
        codes = resolve(name, index, US_ALIASES)  # exact only here; the guess waits until the row is otherwise valid
        link = e.get("Link")
        why = None
        if not m:
            why = f"no 'Level 1-4' rating in {title!r}"
        elif not isinstance(link, str) or not link:
            why = "entry has no Link"
        else:
            try:
                updated = iso_date(e.get("Updated") or e.get("Published"))
            except BadDate as exc:
                why = str(exc)
        if not why and not codes:
            codes = guess_codes(name, index, "US", "US_ALIASES")
            if not codes:
                why = "no ISO mapping, add the name to US_ALIASES"
        if why:
            skip(skipped, "US", name or title, why, codes)
            dead.update(codes)
            continue
        entry = {
            "stance": us_stance(int(m.group(1))),
            "label": label.strip(),
            "updated": updated,
            "url": link,
        }
        tags = us_tags(e.get("Summary", ""))
        if tags:
            entry["tags"] = tags
        try:
            notes = us_notes(e.get("Summary", ""), name)
        except NoteTooLong as exc:  # trim_note drops US notes already; kept in step with DE: notes out, stance stays
            warn(f"US {name}: notes left out, {exc}")
            notes = []
        if notes:
            entry["notes"] = notes
        text = us_text(e.get("Summary"), f"US {name}")
        if text:
            entry["text"] = text
        for c in codes:
            rows.setdefault(c, []).append((re.sub(r"^The\s+", "", name), dict(entry)))
    return {code: merge_us(found) for code, found in rows.items() if code not in dead}


def merge_us(found: list) -> dict:
    """One ISO code, several feed entries (Gaza and the West Bank are both Palestine). The most
    cautious one supplies stance, link, tags and notes, so a calm page cannot hide a warning one. If
    the ratings differ, the label names both, so 'Level 4' is not read as covering the whole territory,
    and the stance is capped at 2 (parts of the country): one part's warning must not count the
    whole country as advised against. The label then names every area, so the text does too: each area's
    text follows its own heading, in the label's order, instead of one area's page standing under a label
    that names two. Areas are added in that order while they fit under MAX_TEXT_CHARS."""
    best = max(found, key=lambda f: f[1]["stance"])  # max keeps the first of equals
    entry = dict(best[1])
    if len({f[1]["label"] for f in found}) > 1:
        ordered = sorted(found, key=lambda f: -f[1]["stance"])
        entry["label"] = "; ".join(f"{n}: {e['label']}" for n, e in ordered)
        entry["stance"] = min(entry["stance"], 2)
        # Every area that has text, even a single one: its heading says which area the page is about. Areas go
        # in while they fit; one that would push the whole over the cap is left out (said), the rest stay.
        entry.pop("text", None)
        lines, size = [], 0
        for n, e in ordered:
            t = e.get("text")
            if not t:
                continue
            section = [f"# {n}", *t]
            if size + sum(len(x) for x in section) > MAX_TEXT_CHARS:
                warn(f"US {n}: text left out, the merged text would pass the {MAX_TEXT_CHARS} limit")
                continue
            lines += section
            size += sum(len(x) for x in section)
        if lines:
            entry["text"] = lines
    entry["updated"] = max(f[1]["updated"] for f in found)
    return entry


# --- UK ---------------------------------------------------------------------------------------

def uk_stance(flags: list) -> int:
    unknown = set(flags) - UK_PARTS - UK_WHOLE
    if unknown:
        raise UnknownFlag(f"unknown FCDO alert_status {sorted(unknown)}")
    if set(flags) & UK_WHOLE:
        return 3
    if set(flags) & UK_PARTS:
        return 2
    return 0


# The UK and DE labels are text this pipeline writes, in English and German whatever the app locale.
# `labelKey` names which of them it is, so the app can show its own translation; `label` stays as the
# fallback for an app that does not know the key. US labels are the source's own and get no key.
UK_LABEL_KEYS = {
    "FCDO has no travel warning for this country": "uk_none",
    "FCDO " + UK_PHRASE["avoid_all_travel_to_whole_country"]: "uk_all_whole",
    "FCDO " + UK_PHRASE["avoid_all_but_essential_travel_to_whole_country"]: "uk_essential_whole",
    "FCDO " + UK_PHRASE["avoid_all_travel_to_parts"]: "uk_all_parts",
    "FCDO " + UK_PHRASE["avoid_all_but_essential_travel_to_parts"]: "uk_essential_parts",
    "FCDO advises against all travel to parts of the country, and all but essential travel to other parts":
        "uk_all_parts_essential_other",
}


def uk_label_key(label: str, slug: str = "?") -> str:
    try:
        return UK_LABEL_KEYS[label]
    except KeyError:  # uk_label gained a text with no key
        raise BuildError(f"UK {slug}: label {label!r} has no labelKey") from None


def uk_label(flags: list) -> str:
    if not flags:
        return "FCDO has no travel warning for this country"
    # The whole-country flag outranks a parts flag in the same list, and "all travel" outranks "all
    # but essential"; the label states the strongest advice and leaves the rest to the linked page.
    order = ["avoid_all_travel_to_whole_country", "avoid_all_but_essential_travel_to_whole_country",
             "avoid_all_travel_to_parts", "avoid_all_but_essential_travel_to_parts"]
    present = [f for f in order if f in flags]
    if uk_stance(flags) == 2 and len(present) == 2:
        return ("FCDO advises against all travel to parts of the country, "
                "and all but essential travel to other parts")
    return "FCDO " + UK_PHRASE[present[0]]


def parse_uk(pages: dict, index: dict, skipped: list = None, dead_codes=(), carry: bool = False) -> dict:
    """pages: slug -> the page payload. dead_codes: codes of pages that could not be read; their row is
    left out even when another page (a parent listing several territories) names them."""
    out, dead = {}, set(dead_codes)
    for slug, page in sorted(pages.items()):
        if not isinstance(page, dict) or not isinstance(page.get("details") or {}, dict):
            # exact only, never a guess: this page is skipped and kills its codes, so a wrong guess would
            # drop another country's row
            codes = resolve(slug.replace("-", " "), index, UK_ALIASES)
            skip(skipped, "UK", slug, "page is not an object with details", codes, carryable=carry)
            dead.update(codes)
            continue
        d = page.get("details") or {}
        name = (d.get("country") or {}).get("name") or page.get("title", slug)
        codes = resolve(name, index, UK_ALIASES)  # exact only here; the guess waits until the row is otherwise valid
        flags = d.get("alert_status")
        why, carryable = None, False
        if not isinstance(flags, list):
            why = "page has no alert_status list"
        else:
            try:
                stance = uk_stance(flags)  # an unknown flag could be a stronger warning: never guess a stance
                updated = iso_date(page.get("public_updated_at") or d.get("updated_at"))
            except (UnknownFlag, BadDate) as exc:
                # the other causes are the page's shape or our tables; a name without a mapping has nothing to carry
                why, carryable = str(exc), isinstance(exc, UnknownFlag) and bool(codes)
        if not why and not codes:
            codes = guess_codes(name, index, "UK", "UK_ALIASES")
            if not codes:
                why = "no ISO mapping, add the name to UK_ALIASES"
        if why:
            skip(skipped, "UK", name, why, codes, carryable=carry and carryable)
            dead.update(codes)
            continue
        entry = {
            "stance": stance,
            "label": uk_label(flags),
            "labelKey": uk_label_key(uk_label(flags), slug),
            "updated": updated,
            "url": "https://www.gov.uk/foreign-travel-advice/" + slug,
        }
        try:
            notes = uk_notes(page, name) if entry["stance"] else []
        except NoteTooLong as exc:  # trim_note drops UK notes already; the stance comes from the flags, not the notes
            warn(f"UK {slug}: notes left out, {exc}")
            notes = []
        if notes:
            entry["notes"] = notes
        text = uk_text(page, f"UK {slug}")
        if text:
            entry["text"] = text
        for c in codes:
            merge(out, c, dict(entry))
    return {c: r for c, r in out.items() if c not in dead}


# --- DE ---------------------------------------------------------------------------------------

# The AA's feed flags only the formal Reisewarnung / Teilreisewarnung. Its second tier, "Von Reisen
# nach X wird (dringend) abgeraten", exists only in the page text (Georgia, Israel and North Korea
# have all flags false and that sentence). The AA's terms forbid showing its information incomplete
# or in a distorting context, so a page that says "abgeraten" must never be labelled "no warning":
# the sentences are carried verbatim as `notes` and the row counts as stance 2.
DE_MAX_NOTES = 3
# The app's own limit per note: MAX_ADVISORY_NOTE_CHARS in Advisory.kt must stay equal to this. A longer
# note is never cut here (left out with a warning, or the German entry withheld) and is dropped, never cut, by the app (the AA's terms forbid showing its
# text incomplete), so the two sides agree on what "too long" means.
DE_NOTE_MAX_CHARS = 1500
# More than this share of countries without a fetched detail page means the detail endpoint is
# broken, not that one country hiccuped.
DE_MAX_MISSING_SHARE = 0.10
DE_MAX_SITUATION_SHARE = 0.5  # share of the DE feed that may be held only for an unmodelled situation flag
DE_MAX_QUARANTINE = 15  # countries whose German entry may be withheld in one build
# A carried-forward German entry keeps its `updated` date (it is copied unchanged), so that date is how
# long ago the country was last judged from a clean page. Past this many days a person must look.
DE_MAX_CARRY_DAYS = 35

DE_LABEL_NONE = "Keine formelle Reisewarnung"
DE_LABEL_ADVISED_AGAINST = "Keine formelle Reisewarnung, aber Reiseabraten (siehe Hinweise)"


# The label of a text-only entry (a withheld country published with the page text and no level, see parse_de).
DE_LABEL_TEXT_ONLY = "German page text only; no level derived"

DE_LABEL_KEYS = {
    DE_LABEL_TEXT_ONLY: "de_text_only",
    DE_LABEL_NONE: "de_none",
    DE_LABEL_ADVISED_AGAINST: "de_advised_against",
    "Teilreisewarnung": "de_partial",
    "Reisewarnung": "de_warning",
}


def de_label(warning: bool, partial: bool, notes: list = ()) -> str:
    if warning:
        return "Reisewarnung"
    if partial:
        return "Teilreisewarnung"
    return DE_LABEL_ADVISED_AGAINST if notes else DE_LABEL_NONE


def de_stance(warning: bool, partial: bool, notes: list = ()) -> int:
    # 3 stays the formal Reisewarnung alone, so the "advise against travel" count is unchanged.
    return 3 if warning else 2 if (partial or notes) else 0


_ANY_TAG = re.compile(r"<[^>]+>")
# <li> and headings get a marker so that block structure survives tag stripping; every other block
# tag (p, br, ul, div ...) is only a line break.
_LINE_BREAK = re.compile(r"<(/?)(li|h[1-6])\b[^>]*>|</?(?:p|br|ul|ol|div|blockquote|tr|table|section)\b[^>]*>", re.I)
_SENTENCE_END = re.compile(r"(?<=[.!?])\s+(?=[A-ZÄÖÜ„\"“(])")
# A full stop that does not end a sentence: abbreviations and ordinal dates ("am 12. November").
_ABBREV = re.compile(r"\b(?:o\.\s?g|z\.\s?B|u\.\s?a|d\.\s?h|u\.\s?U|i\.\s?d\.\s?R|bzw|ca|inkl|ggf|evtl|vgl|Nr)\.", re.I)
_ORDINAL_DATE = re.compile(r"(?<=\d)\.(?=\s+(?:Januar|Februar|März|April|Mai|Juni|Juli|August|September|Oktober|November|Dezember)\b)")
_DOT = "\x00"


def _split_sentences(text: str) -> list:
    text = _ABBREV.sub(lambda m: m.group(0)[:-1] + _DOT, text)
    text = _ORDINAL_DATE.sub(_DOT, text)
    return [s.replace(_DOT, ".").strip() for s in _SENTENCE_END.split(text) if s.strip()]


def _blocks(content: str) -> list:
    """(kind, text) per line of the page: 'li', 'h' (heading) or 'p'. Other tags vanish, entities are
    decoded, whitespace is collapsed; the words are untouched."""
    def mark(m):
        if m.group(2) and not m.group(1):
            return "\n\x01" if m.group(2).lower() == "li" else "\n\x02"
        return "\n"
    text = html.unescape(_ANY_TAG.sub("", _LINE_BREAK.sub(mark, content or ""))).replace("\xa0", " ")
    out = []
    for line in text.split("\n"):
        kind = "li" if line.startswith("\x01") else "h" if line.startswith("\x02") else "p"
        stripped = re.sub(r"\s+", " ", line.lstrip("\x01\x02")).strip()
        if kind == "p" and stripped[:1] in ("-", "•", "–"):
            kind = "li"  # a hyphen list typed inside one paragraph, lines split by <br/>
        stripped = stripped.strip(" -•–\t")
        if stripped:
            out.append((kind, stripped))
    return out


class Unit:
    """One sentence of a page: `text` is the whole sentence, judged, hashed and (if selected) shown."""

    def __init__(self, text: str, context: str = "", heading: str = "", lead_in: bool = False):
        # lead_in: the sentence is a colon lead-in merged with its list items (the merge hides the colon)
        self.text, self.context, self.heading, self.lead_in = text, context, heading, lead_in


def _join_items(items: list, english: bool = False) -> str:
    """German items are fragments of one sentence, so a space joins after punctuation or a conjunction
    and '; ' otherwise. English (UK/US) items are separate clauses: an item that does not already end
    in . ; : gets '; ' in front of the next, always ('all travel to A; all but essential travel to B')."""
    out = ""
    for it in items:
        if english:
            out += (" " if not out or out[-1] in ".;:" else "; ") + it
            continue
        glue = not out or out[-1] in ",;:." or out.rsplit(" ", 1)[-1] in ("und", "sowie", "oder", "bzw.")
        out += (" " if glue else "; ") + it
    return out.strip()


def _list_unit(head: str, items: list, tail: str, context: str, heading: str = "", english: bool = False) -> Unit:
    """'Von Reisen in folgende Regionen wird abgeraten:' + its <li> items, or 'Von Reisen' + items +
    'wird abgeraten.' (Tunisia): one sentence the page only broke up for layout. The items are
    joined with '; ' unless they already end in punctuation. Over the length limit the sentence is
    not shortened: if it is selected as a note, trim_note raises NoteTooLong, which parse_de handles
    (notes left out under a formal flag, else the entry is withheld), naming the country."""
    tail = (" " + tail) if tail else ""
    return Unit(head + " " + _join_items(items, english) + tail, context=context, heading=heading,
                lead_in=head.rstrip().endswith(":"))


def de_units(content: str, english: bool = False) -> list:
    """The page as sentences. A paragraph that stops without a full stop, or ends in a colon, goes on
    in the list items that follow it (and a lower-case paragraph after the list: Tunisia's
    'Von Reisen' / four <li> / 'wird abgeraten.'); headings end a sentence. A list that nothing
    continues is not joined: its items are sentences of their own."""
    units, state = [], {"head": None, "items": [], "tail": [], "ctx": ""}
    last_p = [""]
    heading = [""]

    def flush():
        head, items, tail = state["head"], state["items"], " ".join(state["tail"])
        if head is not None:
            if items and (head.endswith(":") or tail):
                units.append(_list_unit(head, items, tail, last_p[0], heading[0], english))
            else:
                units.append(Unit(head if not tail else head + " " + tail, context=last_p[0], heading=heading[0]))
                for it in items:
                    units.extend(Unit(s, context=last_p[0], heading=heading[0]) for s in _split_sentences(it))
        state.update(head=None, items=[], tail=[])

    for kind, text in _blocks(content):
        if kind == "h":
            flush()
            heading[0] = text
        elif kind == "li":
            if state["head"] is not None and not state["tail"]:
                state["items"].append(text)
            else:
                flush()
                units.extend(Unit(s, context=last_p[0], heading=heading[0]) for s in _split_sentences(text))
        else:
            if state["head"] is not None and text[:1].islower():
                if state["items"]:
                    state["tail"].append(text)
                    if text[-1] in ".!?":
                        flush()
                else:
                    # UK lists whose <li> wraps a <p> arrive here as lower-case paragraphs, not items.
                    state["head"] = _join_items([state["head"], text], True) if english \
                        else state["head"] + " " + text
                    if text[-1] in ".!?":
                        flush()
                continue
            flush()
            sents = _split_sentences(text)
            for s in sents[:-1]:
                units.append(Unit(s, context=last_p[0], heading=heading[0]))
                last_p[0] = s
            if sents:
                if sents[-1][-1] in ".!?":
                    units.append(Unit(sents[-1], context=last_p[0], heading=heading[0]))
                    last_p[0] = sents[-1]
                else:
                    state["head"] = sents[-1]
    flush()
    return units


def de_sentences(content: str) -> list:
    return [u.text for u in de_units(content)]


class NoteTooLong(BuildError):
    pass


def utf16_len(text: str) -> int:
    """Length the app sees: Kotlin's String.length counts UTF-16 units, so a character outside the
    BMP is two, where Python's len() says one."""
    return len(text.encode("utf-16-le")) // 2


def trim_note(sent: str, drop_for=None):
    """A note is carried whole or not at all: the sources' terms forbid showing their text incomplete,
    so over the limit it is never cut. German notes (drop_for None) raise NoteTooLong, which parse_de
    turns into "notes left out" (formal flag) or a withheld entry (no flag), never a failed build. US and UK notes pass drop_for ("US Mexico"): the note is dropped with a warning in the
    build log (returns None), so one long sentence does not stop the weekly build for every source."""
    units = utf16_len(sent)
    if units > DE_NOTE_MAX_CHARS and drop_for is not None:
        warn(f"{drop_for}: note of {units} chars exceeds {DE_NOTE_MAX_CHARS}, dropped: {sent[:80]!r}...")
        return None
    if units > DE_NOTE_MAX_CHARS:
        raise NoteTooLong(f"note of {units} chars exceeds {DE_NOTE_MAX_CHARS}: {sent[:80]!r}...")
    return sent


# The second-tier advice is phrased "Von (nicht notwendigen) Reisen in/nach ... wird (dringend)
# abgeraten" or "Vor Reisen in ... wird gewarnt" (Israel), and a few pages give it as an imperative
# ("Meiden Sie möglichst Reisen in die Provinzen ...": Angola, Turkey, Uzbekistan, Turkmenistan).
# "abgeraten" alone is far too wide: the pages also say it of alcohol in public, night driving,
# drones, currency exchange and rental cars (observed 2026-11-25: 197 hits in 89 countries, most of
# them not about going to a place). So a note must also name a trip (Reise/Reisen, Einzelreisen,
# Individualreisen, Aufenthalte, Besuch). That drops sentence fragments ("wird abgeraten.") too.
# Einreise/Ausreise are not trips: they are about documents. "Reisen auf dem Landweg" is advice
# about the route into the neighbouring country (Dominican Republic -> Haiti).
_ADVICE = re.compile(r"abgeraten|abzuraten|\bgewarnt\b", re.I)
_TRIP = (r"\bReisen?\b|\b[A-ZÄÖÜ]\w*(?<!Ein)(?<!Aus)(?<!Weiter)(?<!Wieder)(?<!Rück)(?<!An)(?<!Durch)(?<!Zu)(?<!Heim)(?<!Mit)(?<!Ab)reisen\b")
_TRAVEL = re.compile(_TRIP + r"|\bAufenthalten?\b|\bBesuch(?:en)?\b")
# An imperative counts for Reisen anywhere, for Aufenthalte only at a border ("Vermeiden Sie
# Aufenthalte in der Sonne / an Stränden / in der Nähe von Wasserläufen" are not about a region).
_IMPERATIVE = re.compile(
    r"\b(?:Vermeiden|Meiden)\s+Sie\s+(?:(?!bei\b|auf\b|während\b|im\b|vor\b)\w+\s+){0,5}?"
    r"(?:(?:" + _TRIP + r")\s+(?:in|nach|durch|zu)\b"
    r"|Aufenthalte\b[^.;]*Grenz"
    r"|Fahrten\b[^.;]*?(?:in die (?:Provinz|Region)|Grenz))")
# The guidance sentences that only refer back to the advice ("Führen Sie unabdingbare Reisen in die
# Regionen, von denen abgeraten wird, nur mit ... durch") are not the advice.
_GUIDANCE = re.compile(r"^(?:Führen|Beachten|Informieren|Berücksichtigen|Erkundigen|Prüfen)\w*\s+Sie\b")
_ROUTE_ONLY = re.compile(r"\bauf dem Landweg\b")
_SEE_ALSO = re.compile(r"[,;]?\s*siehe\b[^.]*\.?$")
# Advice about a category of place, not a place ("Von Reisen in die unmittelbare Nähe militärischer
# Sperrgebiete", Vietnam, true of every country and no reason to mark this one).
_CATEGORY_ONLY = re.compile(r"\bmilitärische\w*\s+Sperrgebiet", re.I)
# "Von Reisen in diese Gebiete wird daher abgeraten" depends on the sentence before it; alone it
# says nothing, and the sentence before it is already a note.
_ORPHAN = re.compile(r"^(?:Diese|Dies|Daher|Deshalb|Darum)\b|\bbetroffenen?\s+Gebiete?\b|\bin diese[nm]?\s+(?:Gebiete|Regionen|Landesteile|Provinzen|Orte|Bereiche|Grenzgebiete)\b|\bwird\s+(?:daher|deshalb)\b", re.I)
_BACKREF = re.compile(r"\bo\.\s?g\.|\boben genannt")


# "nicht mehr abgeraten", "nicht länger dringend abgeraten", "kein Abraten mehr": a sentence that
# withdraws the advice must never become a note that asserts it.
_NEGATED = re.compile(
    r"\b(?:nicht|nie|niemals)\s+(?:(?:mehr|länger|weiter|dringend|ausdrücklich|generell|derzeit|grundsätzlich)\s+)*(?:abgeraten|abzuraten|gewarnt)"
    r"|\bnicht\s+(?:mehr|länger)\b[^.;]*(?:abgeraten|abzuraten|gewarnt)"
    r"|\bkein\w*\b[^.;]{0,60}\b(?:Abraten|abzuraten)",
    re.I,
)


def is_travel_advice(sent: str) -> bool:
    if sent.rstrip().endswith(":"):
        return False  # a bare stub ("Von Reisen in folgende Regionen wird abgeraten:") names nothing
    if _ROUTE_ONLY.search(sent) or _NEGATED.search(sent) or _CATEGORY_ONLY.search(sent):
        return False
    if _ORPHAN.search(sent) or _GUIDANCE.search(sent):
        return False
    if _IMPERATIVE.search(sent):
        return True
    return bool(_ADVICE.search(sent)) and bool(_TRAVEL.search(sent))


# A page may quote advice about another country ("Reisen aus der und in die Russische Föderation" on
# Belarus's page, Israel's sentences on the Palestinian territories'): that would be shown under the
# wrong country. A sentence that names another country and not the page's own is dropped, unless it is
# about a border zone ("Grenzgebiet zu Brasilien" is advice about Paraguay). The formal flag, which is
# per country, still shows, so dropping can only lose a note, never a warning.
_BORDER = re.compile(r"Grenz|grenz", )
_INFLECTION = r"(?:s|n|en|e|er|em|es)?"


def _country_pattern(name: str):
    """The names one feed entry goes by, as one regex that tolerates German inflection ('Israels',
    'Russischen Föderation'). 'Korea, Republik / Nordkorea' style annotations give alternatives."""
    base = name.replace("*", "")
    alts = [re.sub(r"\s*\([^)]*\)", "", base)] + re.findall(r"\(([^)]*)\)", base)
    alts = [a.strip() for part in alts for a in part.split("/") if a.strip()]
    parts = []
    for alt in alts:
        words = [re.escape(w) + _INFLECTION for w in alt.split()]
        parts.append(r"(?<![\w-])" + r"\s+".join(words) + r"(?![\w-])")
    return re.compile("|".join(parts)) if parts else None


def foreign_matcher(own: str, names: dict):
    """names: ISO code -> German country name from the feed. Returns sent -> True when the sentence
    belongs to another country's page."""
    own_re = _country_pattern(names.get(own, ""))
    others = [r for c, n in names.items() if c != own and (r := _country_pattern(n))]

    def is_foreign(sent: str) -> bool:
        if own_re and own_re.search(sent):
            return False
        if _BORDER.search(sent):
            return False
        return any(r.search(sent) for r in others)

    return is_foreign


# Pages of countries with overseas territories or autonomous parts give those their own section
# ("Grönland" on Denmark's page), and advice in such a section is about the territory: "Von
# Individualreisen außerhalb der größeren Städte wird abgeraten" under Grönland says nothing about
# Denmark, and the app never cascades a status to another place. The headings are flat (no nesting
# to read), so this is an explicit list per country, matched against the heading a sentence sits
# under; a section runs until the next heading. Domestic sub-regions (Xinjiang, Oromia, Sinai) are
# deliberately not here: advice about them is advice about the country's own parts. The tripwire
# below still sees these sentences, so a new one has to be reviewed by a human.
TERRITORY_HEADINGS = {
    "DK": r"Grönland|Färöer",
    "FR": r"Neukaledonien|Polynesien|Guayana|Martinique|Guadeloupe|Barthélemy|St\. Martin|Réunion|Mayotte|Überseedép|Überseegebiet",
    "GB": r"Anguilla|Bermuda|Jungferninseln|Kaimaninseln|Montserrat|St\. Helena|Ascension|Tristan|Turks|Falkland|Chagos|Pitcairn|Überseegebiet",
    "NL": r"Karibische Teile",
    "US": r"Samoa|Guam\b|Puerto Rico",
}


def territory_matcher(own: str):
    """Unit -> True when its section heading names a territory of `own` that is not `own` itself."""
    pat = re.compile(TERRITORY_HEADINGS[own]) if own in TERRITORY_HEADINGS else None
    return lambda u: bool(pat and pat.search(u.heading))


def own_matcher(own: str, names: dict):
    own_re = _country_pattern(names.get(own, ""))
    return lambda sent: bool(own_re and own_re.search(sent))


def _key(sent: str) -> str:
    """What two sentences are compared by: the 'siehe Sicherheit' suffix the second copy often has
    is ignored, as are case and punctuation."""
    return re.sub(r"\W+", " ", _SEE_ALSO.sub("", sent)).strip().lower()


def _words(sent: str) -> set:
    return {w for w in _key(sent).split() if len(w) > 2}


def _redundant(units: list) -> list:
    """Drops a sentence whose words are all in a longer one kept before or after it (Morocco says
    'Westsahara sowie Grenzregion mit Algerien' and then each half again). Equal keys keep the first."""
    keep = []
    for i, u in enumerate(units):
        k, w = _key(u.text), _words(u.text)
        covered = False
        for j, v in enumerate(units):
            if i == j:
                continue
            kv, wv = _key(v.text), _words(v.text)
            if k == kv:
                covered = j < i
            elif k in kv or w < wv:
                covered = True
            if covered:
                break
        if not covered:
            keep.append(u)
    return keep


# "... und beachten Sie die Reise- und Sicherheitshinweise für die Demokratische Republik Kongo" (Angola)
# is a pointer to another page, not a statement about another country.
_POINTER = re.compile(r"[,;]?\s*(?:und\s+)?(?:beachten Sie|siehe)\b.*$", re.I)


def de_notes(content: str, is_foreign=None, is_own=None, full_warning: bool = False, is_territory=None) -> list:
    """Up to three distinct sentences advising against travel, verbatim and in page order except that
    a sentence naming the page's own country or saying 'gewarnt' goes first. A sentence that points
    back ('in die o.g. Grenzgebiete') brings the sentence before it along, so the note can be read
    alone."""
    found = []
    for u in de_units(content):
        if not is_travel_advice(u.text) or (is_foreign and is_foreign(_POINTER.sub("", u.text))):
            continue
        if is_territory and is_territory(u):
            continue  # advice about Greenland is not advice about Denmark
        if full_warning and not re.search(r"abgeraten|abzuraten", u.text, re.I):
            continue  # "Vor Reisen nach X wird gewarnt" is the Reisewarnung itself, which the label states
        found.append(u)
    notes = []
    for u in _redundant(found):
        text = u.text
        if _BACKREF.search(text) and u.context and u.context not in text \
                and utf16_len(u.context) + 1 + utf16_len(text) <= DE_NOTE_MAX_CHARS:
            text = u.context + " " + text
        specific = bool(is_own and is_own(u.text)) or bool(re.search(r"\bgewarnt\b", u.text))
        notes.append((0 if specific else 1, trim_note(text)))
    notes.sort(key=lambda n: n[0])  # stable: page order inside a tier
    return [t for _, t in notes[:DE_MAX_NOTES]]


# --- the reason paragraph of a Reisewarnung --------------------------------------------------
# A formal Reisewarnung with no extracted note shows only a headline, so the AA's own first paragraph of
# reasons is carried with it. No human decides this, and nothing is stored: the rule below is stateless and
# is applied again every week. It can be this plain because the headline already says the maximum (Reisewarnung,
# stance 3): a reason paragraph can only explain that, never lower the signal. What has to be refused is text
# that is not a plain reason, and a refusal costs nothing but the explanation (the entry keeps stance 3).
# Shown whole, unaltered, attributed as any AA text is and never cut; over DE_NOTE_MAX_CHARS it is dropped.
# Every sentence must pass every test. Behaviour worth knowing: a warning whose ordinary notes were left out
# as too long (NoteTooLong) gets no reason paragraph: area notes were left out, and a reason shown in their place
# would make the entry look complete (the 'notes left out' warning line holds the data PR); a Teilreisewarnung (partial only) is never looked at, because all 19
# of them carry advice notes (checked 2026-12-16) and a reason would be a second, softer headline.
_SITUATION_HEADING = re.compile(
    r"Kurzinfo|Aktuell|Sicherheit|\bLage\b|Terror|Konflikt|Krieg|Kampf|Gefecht|Auseinandersetz|Gewalt|Unruhe|Anschl|"
    r"Entführ|Krise|Putsch|Ausnahmezustand|Spannung|Angriff|Bedrohung|Kriminalität|Ausschreitung", re.I)
_OTHER_HEADING = re.compile(
    r"Einreise|Ausreise|Visum|Visa|Zoll|Gesundheit|Impf|Fieber|Krankheit|Reisedokument|Pass\b|Währung|Zahlung|"
    r"Kreditkarte|Verkehr|Medizin|Ebola|Cholera|Malaria", re.I)
# Not reasons, so a paragraph that opens with one is passed over when the paragraph is chosen (the first
# sentence only: Somalia's reason mentions 'Botschaften' further in): what to do and how the embassy stands ('Deutsche Staatsangehörige werden aufgefordert, X zu verlassen.', 'Die Deutsche Botschaft ...').
_NOT_A_REASON = re.compile(r"aufgefordert|zur Ausreise|Ausreiseaufforderung|Botschaft|Vertretung|Konsulat|Krisenvorsorge|empfohlen", re.I)


def _is_reason_candidate(kind: str, text: str) -> bool:
    return (kind == "p" and text[-1:] in tuple(".!?") and not _ADVICE.search(_split_sentences(text)[0])
            and not _NOT_A_REASON.search(_split_sentences(text)[0]))


# The stock lead: 'Vor Reisen nach X wird gewarnt.' A paragraph that merely says 'gewarnt' ('Vor Taschendiebstahl
# wird gewarnt') is not the formal warning and must not anchor the search.
_WARNING_LEAD = re.compile(r"^\W*Vor\s+(?:\w+\s+)?Reisen\b[^.]*\bgewarnt\b", re.I)


def de_reason_paragraph(content: str) -> "str | None":
    """The AA's first paragraph of reasons for a formal Reisewarnung, whole and unaltered, or None. The page
    must have the warning lead (a paragraph with 'gewarnt': 'Vor Reisen nach X wird gewarnt.'), else None.
    The paragraph is then, in this order: the first one under a 'Kurzinfo' heading anywhere on the page; the
    first one after the lead inside the lead's own section (to the next heading); the first one under the next
    heading, only if that is named like a situation ('Aktuelles', 'Sicherheitslage', 'Terrorismus', ...) and not
    like Einreise, Visum, Zoll or Gesundheit. A Kurzinfo heading with no usable paragraph under it hands over to
    the next Kurzinfo heading and then to the two searches that follow. A paragraph that is advice ('Von Reisen ... wird abgeraten'), a
    stock call or embassy notice, or a headline without a full stop ('Angriffe der Huthi-Miliz im Roten Meer')
    is not a candidate. Whether the chosen paragraph may be shown is de_reason_refusal's decision."""
    blocks = _blocks(content)
    lead = next((i for i, (k, t) in enumerate(blocks) if k == "p" and _WARNING_LEAD.search(t)), None)
    if lead is None:
        return None

    def first_in(start: int) -> "str | None":
        for kind, text in blocks[start + 1:]:
            if kind == "h":
                return None
            if _is_reason_candidate(kind, text):
                return text
        return None

    for i, (k, t) in enumerate(blocks):  # every Kurzinfo heading in turn: one with nothing usable under it is not the end
        if k == "h" and t.lower() == "kurzinfo":
            para = first_in(i)
            if para is not None:
                return para
    own = first_in(lead)
    if own is not None:
        return own
    nxt = next((i for i in range(lead + 1, len(blocks)) if blocks[i][0] == "h"), None)
    if nxt is None:
        return None
    heading = blocks[nxt][1]
    if _OTHER_HEADING.search(heading) or not _SITUATION_HEADING.search(heading):
        return None
    return first_in(nxt)


_REASON_CONTACT = re.compile(
    r"https?://|www\.|\b[\w-]+(?:\.[\w-]+)*\.(?:de|com|org|net|gov|int|eu|info|ru|ua)\b|[\w.+-]+@[\w-]+"       # URL, e-mail
    r"|\+\d|\b00\d{2}|\b0\d{2,5}[\s/-]?\d{3,}|\bTel(?:efon|\.)?\s*[:.]?\s*[+(\d]|\bFax\b|\bHotline\b"                       # phone
    r"|\b[A-ZÄÖÜ][\wäöüß-]*(?:straße|strasse|str\.|weg|allee|platz|gasse|ring|damm)\s+\d+|\bPostfach\b"      # street address
    r"|\bStreet\b|\bAvenue\b")
# Reassurance and de-escalation. Read off the 18 real paragraphs and the sentences of all 200 AA pages that
# carry such words (2026-12-16): 'Die Lage ist insgesamt ruhig', 'hat sich ... stabilisiert', 'beruhigt',
# 'Waffenstillstand/Waffenruhe', 'aufgehoben', 'Entwarnung'. A paragraph with one is not shown even though it
# could not lower the headline: the AA's wording is then not a plain reason. 'nicht verbessert' (Haiti: 'hat sich
# die Sicherheitslage bisher nicht verbessert') says the opposite, so a negated improvement is allowed.
_REASON_REASSURANCE = re.compile(
    r"\bruhig\w*|\bberuhig\w*|\bentspann\w*|\bEntspannung|\bentschärf\w*|\bEntschärfung|\bstabil\w*|\bStabilisier\w*"
    r"|(?<!nicht )\b(?:sich\s+)?verbesser\w*|\bVerbesserung\b|\bWaffenstillstand|\bWaffenruhe|\bFriedensabkommen|\bFriedensvertrag"
    r"|\bkeine?\w*\s+(?:\w+\s+)?(?:Gefahr|Gefährdung|Risiko|Bedrohung)|\bungefährlich|\bunbedenklich|\bEntwarnung|\bnormalisier\w*"
    r"|\bNormalisierung|\baufgehoben|\bAufhebung|\bgelockert|\bLockerung|\bnachgelassen|\babgeflaut|\bzurückgegangen|\brückläufig"
    r"|\bRückgang|\babgenommen|\babnehm\w*|\bgesunken|\bsink\w*|\bFeuerpause|\bDeeskalation|\bgebessert|\bBesserung"
    r"|\bRückkehr|\bVerhandlung\w*|\bverhandel\w*|\bDialog\b|\bAnnäherung|\bbeendet\b|\bEnde der (?:Kämpfe|Kampfhandlungen|Ausgangssperre|Gewalt)|\bwieder (?:aufgenommen|geöffnet|möglich|freigegeben)"
    r"|\b(?:Risiko|Gefahr|Gefährdung|Wahrscheinlichkeit)\b[^.;]{0,40}\bgering\w*|\bgeringe[sn]?\s+(?:Risiko|Gefahr|Gefährdung)"
    r"|\b(?:gilt|gelten|ist|sind)\s+(?:als\s+|weitgehend\s+|relativ\s+)?sicher\b|\bals sicher\b", re.I)
_REASON_LEAD = re.compile(r"^(?:Vor Reisen\b|Deutsche\w*\s+Staatsangehörige\w*\b)", re.I)
_REASON_ADDRESSEE = re.compile(r"\b(?:Sie|Ihnen|Ihr|Ihre[mnrs]?)\b")
_REASON_POINTER = re.compile(r"\bsiehe\b|\bs\.\s?u\b|\bs\.\s?o\b", re.I)
# What to do, said in any sentence (not only the first, which _NOT_A_REASON judges when the paragraph is chosen):
# an AA reason paragraph that ends 'Reisende sollten das Land umgehend verlassen.' is advice, not a reason.
# 'verlass', 'Ausreis' and 'empfehl' are stems on purpose: a refusal costs only the explanation.
_REASON_DIRECTIVE = re.compile(
    r"aufgefordert|\bAusreis\w*|\bausreis\w*|Krisenvorsorge|\bempfohlen|\bempfehl\w*|\bsollten?\b|\bbitte\b|\brät\b|\braten\b|\bverlass\w*"
    r"|\bAufforderung", re.I)
# The German mission: its opening hours and closure are not a reason. 'Botschaften' (plural, Somalia's Green Zone
# 'in dem sich verschiedene Botschaften befinden') is a place description and passes; the singular and
# 'Deutsche ... Vertretung' do not.
_REASON_MISSION = re.compile(r"\b(?:Botschaft(?!en\b)|Vertretung|Auslandsvertretung|Konsulat|Generalkonsulat)\w*|\bDeutsche\w*\s+(?:\w+\s+)?(?:Botschaften|Vertretungen)", re.I)
# Fail closed, part (a): negation, comparison and recovery are how an AA text says that something is less bad
# than before or somewhere else ('nicht mehr so angespannt', 'im Norden besser', 'wieder in Betrieb', 'Grenzen
# sind offen'). No closed list of reassuring words can anticipate those, so any sentence carrying one of these
# markers refuses the paragraph, even where the sentence is a true reason ('nicht durchgehend gewährleistet').
# 'sicher' in any form ('sicherer'), but not 'Sicherheit...'.
_REASON_MARKER = re.compile(
    r"\bnicht\b|\bkein\w*|\bbesser\w*|\bweniger\b|\bwieder\w*|\boffen\b|\bgeöffnet|\bnormal\w*|\bgering\w*|\bzurück\w*"
    r"|\bsicher(?!heit)\w*|\bausgenommen|\baußer\b|\blediglich", re.I)
# Part (b): at least one sentence must say what the danger is, in words read off the 18 real pages (2026-12-16)
# and the hazard sentences of all 200 AA pages. No hazard word, no reason shown.
_REASON_HAZARD = re.compile(
    r"\bAngriff\w*|\bangegriff\w*|\bangreif\w*|\bAnschl\w*|\banschl\w*|\bKampf\w*|\bKämpf\w*|\bkämpf\w*|\bGefecht\w*|\bKonflikt\w*|\bKrieg\w*|\bBürgerkrieg\w*"
    r"|\bTerror\w*|\bterror\w*|\bEntführ\w*|\bentführ\w*|\bGewalt\w*|\bgewalt\w*|\bUnruhe\w*|\bDrohn\w*|\bRaket\w*|\bBeschuss\w*|\bbeschossen\w*|\bMiliz\w*"
    r"|\bRebell\w*|\bBande\w*|\bGangs?\b|\bFestnahme\w*|\bVerhaftung\w*|\bWillkür\w*|\bwillkür\w*|\bHaft\b|\bGeisel\w*|\bMinen?\b|\bGefährdung\w*"
    r"|\bBedrohung\w*|\bPutsch\w*|\bAusnahmezustand\w*|\bMachtübernahme\w*|\bMacht\s+übernommen|\bbewaffnet\w*|\bAuseinandersetzung\w*"
    r"|\bEskalation\w*|\bPlünder\w*|\bTodesopfer\w*|\bSprengsätz\w*|\bSprengstoff\w*|\bLebensgefahr|\bGefahr\b|\bTaliban\b|\bKriminalität\w*"
    r"|\bÜberfäll\w*|\bRaub\w*|\bFolter\w*|\bAusschreitung\w*|\bMörser\w*|\bBomben?\b|\bBombard\w*", re.I)
# 'wieder' also means 'again and again' ('immer wieder mit Mörsern beschossen', 'jederzeit wieder Kämpfe', 'wiederholte
# Angriffe'), which says more danger, not less. Only these exact phrases are lifted out before the marker search, and
# only when a hazard word follows within three words, so 'jederzeit wieder aufgenommen' or 'immer wieder geöffnet'
# keep their marker and refuse. Every other 'wieder...' ('wieder geöffnet', 'wieder in Betrieb') refuses as before.
_REASON_AGAIN = re.compile(
    r"\b(?:immer wieder|jederzeit wieder|wiederholt(?:e[mnrs]?)?)(?=(?:\s+[\w-]+){0,3}?\s+(?:" + _REASON_HAZARD.pattern + r"))", re.I)


def de_reason_refusal(para: str, warning: bool = True) -> "str | None":
    """Why this paragraph may not be shown as a reason, or None when it may. Checked on every sentence, and it fails
    closed: a paragraph is shown only when no sentence carries a directive, a mission notice, a closed-list
    reassurance cue or a negation / comparison / recovery marker, and at least one names a hazard."""
    if not warning:
        return "not a full Reisewarnung"
    if utf16_len(para) > DE_NOTE_MAX_CHARS:
        return f"over {DE_NOTE_MAX_CHARS} chars"
    if para.rstrip()[-1:] not in tuple(".!?"):
        return "not full sentences (no closing punctuation, a headline)"
    if not re.match(r"[A-ZÄÖÜ\"'„“»«‚‘(]", para.lstrip()):
        return "starts lowercase: a fragment of a split paragraph"
    sents = _split_sentences(para)
    for sent in sents:
        if not re.match(r"[A-ZÄÖÜ0-9\"'„“»«‚‘(]", sent.lstrip()):
            return f"sentence starts lowercase: {sent[:40]!r}"
        if len(sent.split()) < 3 or sent.rstrip()[-1:] not in tuple(".!?"):
            return f"not a full sentence: {sent[:40]!r}"
        if _ADVICE.search(sent):
            return "advice wording (abgeraten/gewarnt)"
        if _REASON_CONTACT.search(sent):
            return "contact detail (URL, e-mail, phone or street address)"
        m = _REASON_DIRECTIVE.search(sent)
        if m:
            return f"directive wording {m.group(0)!r}"
        if _REASON_MISSION.search(sent):
            return "embassy or mission notice"
        m = _REASON_REASSURANCE.search(sent)
        if m:
            return f"reassurance cue {m.group(0)!r}"
        m = _REASON_MARKER.search(_REASON_AGAIN.sub(" ", sent))
        if m:
            return f"negation, comparison or recovery marker {m.group(0)!r}"
        if _REASON_LEAD.search(sent):
            return "stock warning lead"
        if _REASON_ADDRESSEE.search(sent):
            return "addresses the reader"
        if _REASON_POINTER.search(sent):
            return "points to another section the app does not carry"
    if not any(_REASON_HAZARD.search(sent) for sent in sents):
        return "no hazard vocabulary in any sentence"
    return None


def de_reason_notes(code: str, content: str, log: list = None) -> list:
    """[the reason paragraph] when the page has one and every sentence passes de_reason_refusal, else [].
    `log` receives {code, shown, why, text} per judged paragraph. The entry itself is never touched: the formal
    flag decides stance and label, and losing the Reisewarnung to hide a reason would be the wrong trade."""
    para = de_reason_paragraph(content)
    if para is None:
        if log is not None:
            log.append({"code": code, "shown": False, "why": "no reason paragraph found", "text": ""})
        return []
    why = de_reason_refusal(para)
    if log is not None:
        log.append({"code": code, "shown": why is None, "why": why or "", "text": para})
    return [] if why else [para]


# --- the tripwire -----------------------------------------------------------------------------
# A country with no formal flag and no extracted note is stance 0. If its page nevertheless has a
# sentence that looks like travel advice, the extractor has missed a phrasing (that is how Tunisia,
# Turkey and Angola slipped through), and a silent miss shows "no warning" for a country the AA
# advises against. So such a country's German entry is withheld (quarantined; the app shows only the
# sources that are present, so nothing says "no warning") unless someone has looked at that exact
# sentence: tools/advisory/de_reviewed.json maps a country code to {sha256 of the sentence: reason}. A
# reworded sentence has a new hash. If last week's file had a German stance of 1 or more for the country,
# that entry is carried forward instead (the more cautious value). Nobody has to act for the weekly
# build to finish: withheld countries are listed in the build log and the data PR, and the allowlist or
# the extractor can be taught later.
_WIRE_STRONG = re.compile(r"abgeraten|abzuraten|\bgewarnt\b|Lebensgefahr|Sperrzone|Sperrgebiet", re.I)
_WIRE_IMPERATIVE = re.compile(r"\b(?:Vermeiden|Meiden)\s+Sie\b", re.I)
_WIRE_PLACE = re.compile(_TRIP + r"|Aufenthalt|Besuch|Gebiet|Region|Provinz|Grenz|Landesteil|Bundesstaat|Zone\b|Insel|Küste|Distrikt|Bezirk")
REVIEWED = Path(__file__).resolve().parent / "de_reviewed.json"


def sentence_sha(sent: str) -> str:
    return hashlib.sha256(sent.encode("utf-8")).hexdigest()


def load_reviewed(path: Path = REVIEWED) -> dict:
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise BuildError(f"cannot read {path}: {e}")
    if not isinstance(data, dict) or not all(isinstance(v, dict) for v in data.values()):
        raise BuildError(f"{path} must map a country code to an object of sentence hashes")
    return data


# --- the automatic review ---------------------------------------------------------------------
# A deterministic, fail-closed rule layer in front of the human allowlist: a sentence that is clearly
# hazard or hygiene guidance (fires, floods, volcanoes, bird flu, sun, food, night driving) is allowed
# without anyone adding its hash by hand. It must match a hazard rule AND no conflict word AND be
# short; anything else returns None and stays withheld, which is the safe side. The build writes the
# allowed hashes into de_reviewed.json (persist_auto_allowed), so they show up as a diff in the data PR.
_AUTO_MAX_CHARS = 300
_R_NATURAL = ("Natural-hazard guidance (fires, disasters) that applies when an event happens, "
              "not advice against going to a region.")
_R_FLOOD = "Flash-flood caution near rivers and gorges."
_R_VOLCANO = "Volcano guidance around named volcanoes; a safety rule on site, not advice against the trip."
_R_AVIAN = "Avian-influenza hygiene advice (avoid poultry markets), not about travelling to a place."
_R_SUN = "Sun exposure health advice."
_R_FOOD = "Food hygiene, not travel advice."
_R_NIGHT = "Night-driving or after-dark safety tip, not advice against travelling to a region."
_AUTO_RULES = (
    (re.compile(r"Schlucht|Wasserläuf|Bachläuf|Flussläuf|überschwemmungsgefährdet|Hochwasser|Sturzflut|überflutet", re.I),
     _R_FLOOD),
    (re.compile(r"Naturkatastroph|Katastrophengebiet|\bBrände[n]?\b|Waldbr[äa]nd|Buschbr[äa]nd|Unwetter|Erdbeben|Tsunami"
                r"|Zyklon|Hurrikan|Taifun", re.I), _R_NATURAL),
    (re.compile(r"\bVulkan", re.I), _R_VOLCANO),
    (re.compile(r"Geflügel", re.I), _R_AVIAN),
    (re.compile(r"\bin der Sonne\b|Mittagshitze|Sonnenbrand", re.I), _R_SUN),
    (re.compile(r"\bVerzehr\b|Rifffisch|Meeresfrüchte", re.I), _R_FOOD),
    (re.compile(r"Nachtfahrt|nach Einbruch der Dunkelheit|bei Dunkelheit|nächtliche[n]?\s.{0,30}fahrten", re.I), _R_NIGHT),
)
# Any of these means the sentence may be about a conflict, a border, a ban or a real recommendation
# not to go: the rule layer never decides those. Deliberately broad; a miss only costs a human look.
_AUTO_CONFLICT = re.compile(
    r"Kämpf|Kampf|Anschl[aä]g|Terror|Entführ|Geisel|\bMinen?\b|Landmine|Unruhe|bewaffn|Grenz|Konflikt|\bWahl|Wahllokal"
    r"|Demonstr|Protest|Ausschreitung|Krieg|Krise|Rebellen|Milizen|Militär|Armee|Sperrzone|Sperrgebiet|abgeraten|abzuraten"
    r"|gewarnt|Reisewarnung|Reiseverbot|Lebensgefahr|Ausgangssperre|Ausnahmezustand|Notstand|Sicherheitslage|Gewalt"
    r"|Kriminalität|Überfäll|Raub|Banden|Schmuggel|Drogen|Piraten|Einreise|Ausreise|Quarantäne|Epidemie|Ebola"
    r"|nicht (?:unbedingt |zwingend )?(?:notwendig|erforderlich)|reisen?\b"
    # bans, closures and penalties: a rule about what is forbidden is not guidance the rule layer may judge
    r"|verbot|verboten|untersag|gesperrt|Sperrung|Zutritt|betreten|Verhaft|\bHaft|Inhaft|Strafe|strafbar|Festnahme"
    r"|Gefängnis|Bußgeld", re.I)
# "beachten Sie lokale Sperrungen" is the one closure phrase that is harmless on its own (it is the tail of
# the Greek flash-flood sentence); it is blanked before the conflict check so a real closure still blocks.
_AUTO_BENIGN = re.compile(r"beachten Sie (?:die |alle )?lokalen? Sperrungen", re.I)
# Deliberate line: "Meiden Sie <hazard> Gebiete" is guidance for when an event happens, but the same
# imperative aimed at a Region, Provinz, island, coast, or the whole country is advice about where to go.
# Only the imperative's own clause (up to ';') counts, so a later "in der Region" in an explanation does not.
_AUTO_SCOPE = re.compile(
    r"\b(?:Vermeiden|Meiden)\s+Sie\b[^;]*?(?:Region|Provinz|Landesteil|Bundesstaat|Insel|Küste|Distrikt|Bezirk"
    r"|gesamte|ganze[nm]?\s+Land|im ganzen|landesweit)", re.I)


def auto_review(sentence: str) -> "str | None":
    """The reason this German sentence can be allowed without a human, or None (stays withheld)."""
    s = sentence.strip()
    if not s or len(s) > _AUTO_MAX_CHARS:
        return None
    checked = _AUTO_BENIGN.sub(" ", s)
    if _AUTO_CONFLICT.search(checked) or _AUTO_SCOPE.search(checked):
        return None
    # Several rules can match; the first in _AUTO_RULES order wins (flood, natural hazard, volcano, avian
    # flu, sun, food, night driving: most specific first), so the reason is deterministic.
    for rx, reason in _AUTO_RULES:
        if rx.search(s):
            return reason
    return None


def persist_auto_allowed(allowed: list, path: Path = REVIEWED) -> int:
    """Adds {code, sha, sentence, reason} records to de_reviewed.json (same layout, sorted, no trailing
    newline, as the file has always had). An entry already there is left alone, so a second run with the
    same records changes nothing. Returns how many were added."""
    reviewed = load_reviewed(path)
    added = 0
    for r in allowed:
        bucket = reviewed.setdefault(r["code"], {})
        if r["sha"] not in bucket:
            bucket[r["sha"]] = r["reason"]
            added += 1
    if added:
        path.write_text(json.dumps(reviewed, ensure_ascii=False, indent=1, sort_keys=True), encoding="utf-8")
    return added


def sha_tag(r: dict) -> str:
    return f"[{r['sha'][:12]}] " if r.get("sha") else ""


def de_wire_hits(content: str) -> list:
    """Sentences of a page that look like advice about travel to a place."""
    return [u.text for u in de_units(content) if _is_wire_hit(u.text)]


def _is_wire_hit(sent: str) -> bool:
    strong = bool(_WIRE_STRONG.search(sent))
    if not (strong or _WIRE_IMPERATIVE.search(sent)) or not _WIRE_PLACE.search(sent):
        return False
    # A guidance sentence (only that start: a bare "Meiden Sie das betroffene Gebiet." is a real instruction) whose only trigger is the bare imperative ("Informieren
    # Sie sich ... über betroffene Gebiete und meiden Sie diese") is what the extractor rules out
    # on purpose; the net stays wide for everything else, including the same start with "abgeraten".
    return strong or not _GUIDANCE.search(sent)


def detail_content(detail, key: str):
    """The page HTML of one detail payload, or None if the payload is not the expected shape."""
    resp = detail.get("response") if isinstance(detail, dict) else None
    entry = resp.get(str(key)) if isinstance(resp, dict) else None
    content = entry.get("content") if isinstance(entry, dict) else None
    return content if isinstance(content, str) and content.strip() else None


def warn(msg: str) -> None:
    print(f"warning: {msg}", file=sys.stderr)


def de_label_key(label: str, code: str) -> str:
    try:
        return DE_LABEL_KEYS[label]
    except KeyError:  # de_label gained a text with no key
        raise BuildError(f"DE {code}: label {label!r} has no labelKey") from None


def parse_de(feed, valid_codes: set, details: dict = None, reviewed: dict = None, quarantined: list = None,
             previous_de: dict = None, today: datetime.date = None, skipped: list = None,
             auto_allowed: list = None, reason_log: list = None) -> dict:
    """details: node id -> detail payload. A country whose flags are all false and whose page is
    missing cannot be told from one with Reiseabraten, and neither can one whose page has an unexplained
    advice-like sentence: that country is quarantined, its DE entry left out (never 'no warning') or, if
    previous_de (code -> last week's DE entry) has a stance of 1 or more for it, carried forward, and
    the rest is built. More than DE_MAX_MISSING_SHARE of the countries, or more than
    DE_MAX_QUARANTINE, is a changed feed or a broken extractor and raises.
    reviewed: the tripwire's allowlist (see de_reviewed.json); None means nothing is reviewed.
    quarantined: a list that receives {"code", "sha", "sentence"} per withheld sentence, filled before
    the limits are checked so a failed build can still show it.
    auto_allowed: receives {"code", "sha", "sentence", "reason"} per sentence auto_review let through.
    reason_log: receives {"code", "shown", "why", "text"} per Reisewarnung without notes whose reason paragraph was
    judged (see de_reason_refusal); a refused paragraph is not shown and the entry itself is unaffected."""
    resp = feed.get("response") if isinstance(feed, dict) else None
    if not isinstance(resp, dict):
        raise BuildError("DE feed has no 'response' object")
    details = details or {}
    reviewed = reviewed or {}
    out, missing, dead = {}, [], set()
    flagged = set()  # codes with an entry carrying a formal or partial warning
    held_entries = []  # (code, [{code, sha, sentence}]) per feed entry that is withheld; judged per entry
    held_pages = {}  # code -> [(updated date, node key, content)] of its withheld entries, for a text-only entry
    total = 0
    names = {str(e.get("countryCode", "")).upper(): str(e.get("countryName", ""))
             for e in resp.values() if isinstance(e, dict)}
    for key, e in resp.items():
        if not isinstance(e, dict):
            continue  # lastModified, contentList
        code = str(e.get("countryCode", "")).upper()
        if code not in valid_codes:
            skip(skipped, "DE", f"{e.get('countryName', key)} ({code or 'no code'})",
                 "no place with this ISO code in places.json")
            continue
        if not isinstance(e.get("warning"), bool) or not isinstance(e.get("partialWarning"), bool):
            skip(skipped, "DE", code, "the warning flags are not booleans", [code])
            dead.add(code)
            continue
        if not str(key).isdigit():
            skip(skipped, "DE", code, f"non-numeric node id {key!r}", [code])
            dead.add(code)
            continue
        try:
            updated = datetime.datetime.fromtimestamp(int(e["lastModified"]), datetime.timezone.utc)
        except (KeyError, TypeError, ValueError, OverflowError, OSError):
            skip(skipped, "DE", code, f"missing or malformed lastModified {e.get('lastModified')!r}", [code])
            dead.add(code)
            continue
        total += 1  # only entries that pass every shape check count toward the tripwire denominators
        warning, partial = e["warning"], e["partialWarning"]
        if warning or partial:
            flagged.add(code)
        if e.get("situationWarning") is True or e.get("situationPartWarning") is True:
            warn(f"DE {code} has a situation warning flag set; the app does not show it yet")
            situation = True
        else:
            situation = False
        content = detail_content(details.get(str(key)), key)
        notes, here = [], []
        if content is None:
            missing.append(code)
            if not warning and not partial:
                here.append({"code": code, "sha": "",
                             "sentence": "(German page text missing, so 'no warning' cannot be verified)"})
        else:
            left_out = False
            try:
                notes = de_notes(content, foreign_matcher(code, names), own_matcher(code, names), warning,
                                territory_matcher(code))
            except NoteTooLong as exc:
                left_out = True
                # Never cut (the AA's terms). With a formal flag the stance and label come from the flag, so
                # only the over-long notes are left out (and said so); the entry is never softer than the flag.
                # Without a flag the page cannot be judged: withheld and listed like any unreadable sentence,
                # last week's stance carried when it was 1 or more.
                if warning or partial:
                    warn(f"DE {code}: notes left out, {exc}")
                else:
                    here.append({"code": code, "sha": "", "sentence": f"[no hash, nothing to review] German note too long to carry whole: {exc}. "
                                    "Remedy: raise DE_NOTE_MAX_CHARS (and MAX_ADVISORY_NOTE_CHARS in the app) or change the extractor."})
            if warning and not notes and not left_out:
                notes = de_reason_notes(code, content, reason_log)
            if not warning and not partial and not notes and not here:
                is_foreign = foreign_matcher(code, names)
                for sent in de_wire_hits(content):
                    if is_foreign(_POINTER.sub("", sent)):
                        continue  # about another country, as de_notes judges it
                    sha = sentence_sha(sent)
                    if sha in (reviewed.get(code) or {}):
                        continue
                    reason = auto_review(sent)
                    if reason:
                        if auto_allowed is not None and all(a["code"] != code or a["sha"] != sha for a in auto_allowed):
                            auto_allowed.append({"code": code, "sha": sha, "sentence": sent, "reason": reason})
                        continue
                    if all(r["sha"] != sha for r in here):
                        here.append({"code": code, "sha": sha, "sentence": sent})
        if situation and not warning and not partial and not here:
            # Calm label + a flag the app does not model would ship "no warning" over an AA signal: withheld like
            # an unreadable sentence (carry-forward and expiry apply); clears itself when the AA clears the flag.
            here.append({"code": code, "sha": "", "situationOnly": True,
                         "sentence": "[no hash, nothing to review] DE situationWarning/"
                         "situationPartWarning set, not modelled; clears when the AA clears the flag"})
        if here:
            held_entries.append((code, here))
            held_pages.setdefault(code, []).append((updated.date().isoformat(), str(key), content))
            continue  # only this entry; a sibling of the same code may still publish
        entry = {
            "stance": de_stance(warning, partial, notes),
            "label": de_label(warning, partial, notes),
            "labelKey": de_label_key(de_label(warning, partial, notes), code),
            "updated": updated.date().isoformat(),
            "url": DE_LINK + str(key),
        }
        if notes:
            entry["notes"] = notes
        text = de_text(content, f"DE {code}") if content is not None else None
        if text:
            entry["text"] = text
        merge(out, code, entry)
    for c in dead:  # a skipped entry takes its whole code with it: a sibling must not stand in for it
        out.pop(c, None)
    held_entries = [(c, rs) for c, rs in held_entries if c not in dead]
    # A code with a tripped entry stays published only if a sibling entry carries a formal or partial
    # warning; a calm sibling, or one with only an extracted note, must not leave a softer "no warning"
    # or "advised against" standing for the whole code.
    siblings = [(c, rs) for c, rs in held_entries if c in out and c in flagged]
    held_entries = [(c, rs) for c, rs in held_entries if not (c in out and c in flagged)]
    for c, _ in held_entries:
        out.pop(c, None)
    # An unmodelled situation flag is the AA's signal, not an extractor fault: a crisis flagging many countries
    # must not trip the feed-wide stop, so entries held only for it stay out of the tripwire count.
    n_held = len({c for c, rs in held_entries if not all(r.get("situationOnly") for r in rs)})
    seen, records = set(), []
    for code, rs in sorted(held_entries, key=lambda x: x[0]):
        for r in rs:
            if (code, r["sha"] or r["sentence"]) not in seen:  # one sentence on two entries is listed once
                seen.add((code, r["sha"] or r["sentence"]))
                records.append(r)
    # Recorded, not counted: the code still has a German entry from a sibling with a warning flag, but
    # the sentence on the entry that was left out should be visible.
    for code, rs in sorted(siblings, key=lambda x: x[0]):
        for r in rs:
            if (code, r["sha"] or r["sentence"]) not in seen:
                seen.add((code, r["sha"] or r["sentence"]))
                records.append(dict(r, siblingPublished=True))
    if quarantined is not None:
        quarantined.extend(records)
    n_situation = len({c for c, rs in held_entries if all(r.get("situationOnly") for r in rs)})
    if total and n_situation > DE_MAX_SITUATION_SHARE * total:
        raise BuildError(f"{n_situation} of {total} DE feed entries are withheld only for an unmodelled situation "
                         f"flag (limit {DE_MAX_SITUATION_SHARE:.0%}); that looks like a changed feed, not a crisis")
    if total and (n_held > DE_MAX_MISSING_SHARE * total or n_held > DE_MAX_QUARANTINE):
        lines = [f"{r['code']} {sha_tag(r)}{r['sentence'][:200]}" for r in records
                 if not r.get("siblingPublished") and not r.get("situationOnly")]
        raise BuildError(
            f"{n_held} countries of {total} feed entries would have their German entry withheld (limit "
            f"{DE_MAX_MISSING_SHARE:.0%} and {DE_MAX_QUARANTINE}); that looks like a changed feed or a broken "
            "extractor, not a stray sentence:\n  " + "\n  ".join(lines))
    # Last week's German stance of 1 or more is the more cautious value: keep it rather than drop it.
    # The kept entry's `updated` is copied unchanged, so it dates the last clean judgement of the page:
    # the carry may not outlive DE_MAX_CARRY_DAYS, or a stale warning would stand for ever.
    today = today or datetime.datetime.now(datetime.timezone.utc).date()
    carried, ages, expired, overdue = {}, {}, {}, set()
    for code in sorted({c for c, _ in held_entries}):
        prev = (previous_de or {}).get(code)
        if isinstance(prev, dict) and isinstance(prev.get("stance"), int) and prev["stance"] >= 1:
            try:
                age = (today - datetime.date.fromisoformat(prev["updated"])).days
            except (KeyError, TypeError, ValueError):
                age = None
            if (age is None or age > DE_MAX_CARRY_DAYS) and prev["stance"] < 2:
                # The carry has run out for a stance-1 entry: this one entry is dropped, exactly as a withheld
                # entry with nothing to carry is (already out of `out`; the app shows no German entry, never
                # "no warning"), and listed in the sidecar and the build log. One country's reworded sentence
                # must not stop all three sources.
                expired[code] = age
                continue
            if age is None or age > DE_MAX_CARRY_DAYS:
                # Stance 2 or more is a real warning: dropping it would be the softer, wrong error. It is still
                # published, marked overdue so the data PR shouts about it.
                overdue.add(code)
            out[code] = copy.deepcopy(prev)
            # The level is last week's (its page could not be judged), but the text under it must not be: it comes
            # from this week's page, or is left out, so a stale paragraph never reads as the current advisory.
            out[code].pop("text", None)
            for _, _, content in held_pages.get(code, []):
                fresh = de_text(content, f"DE {code}") if content is not None else None
                if fresh:
                    out[code]["text"] = fresh
                    break
            carried[code], ages[code] = prev["stance"], age
    # A withheld country with nothing carried would show "No data". Where the page has text, publish the text with
    # no level instead (stance 0 claims nothing; textOnly says so): the tripwire still never lets "no warning"
    # stand over a sentence the rules cannot judge. A dropped (expired) carry stays dropped: that is a standing
    # warning going missing, which a human must see, not a quiet softening to text. Without text there is no entry.
    text_only = set()
    for code in sorted({c for c, _ in held_entries}):
        if code in out or code in expired:
            continue
        for updated_iso, key, content in held_pages.get(code, []):
            text = de_text(content, f"DE {code}") if content is not None else None
            if text:
                out[code] = {"stance": 0, "textOnly": True, "label": DE_LABEL_TEXT_ONLY,
                             "labelKey": de_label_key(DE_LABEL_TEXT_ONLY, code), "updated": updated_iso,
                             "url": DE_LINK + key, "text": text}
                text_only.add(code)
                break
    for r in records:
        if r["code"] in carried and not r.get("siblingPublished"):
            r["carriedForward"], r["previousStance"], r["ageDays"] = True, carried[r["code"]], ages[r["code"]]
            if r["code"] in overdue:
                r["carryOverdue"] = True
        elif r["code"] in expired and not r.get("siblingPublished"):
            r["carryExpired"] = True
            if expired[r["code"]] is not None:
                r["ageDays"] = expired[r["code"]]
        if r["code"] in text_only and not r.get("siblingPublished"):
            r["textOnlyPublished"] = True
        tail = (f" - kept last week's German stance {r['previousStance']}, "
                f"{'age unknown' if r['ageDays'] is None else str(r['ageDays']) + ' days old'}"
                if r.get("carriedForward") else "")
        if r.get("carryOverdue"):
            age_txt = "age unknown (no readable updated date)" if r.get("ageDays") is None else f"{r['ageDays']} days old"
            tail += f" - OVERDUE, {age_txt}, past the {DE_MAX_CARRY_DAYS}-day carry; review needed"
        if r.get("carryExpired"):
            when = ("last week's German entry has no readable updated date"
                    if r.get("ageDays") is None else f"last week's German entry is {r['ageDays']} days old")
            tail = f" - carry expired ({when}, limit {DE_MAX_CARRY_DAYS}), entry dropped; review needed"
        if r.get("textOnlyPublished"):
            tail += " - text-only entry published (page text, no level)"
        if r.get("siblingPublished"):
            warn(f"DE {r['code']} entry withheld, sibling entry published: {sha_tag(r)}{r['sentence'][:200]}")
        else:
            warn(f"DE {r['code']} withheld, {'no level this week' if r.get('textOnlyPublished') else 'no German entry this week'}: {sha_tag(r)}{r['sentence'][:200]}{tail}")
    if total and len(missing) > DE_MAX_MISSING_SHARE * total:
        raise BuildError(f"DE page text missing for {len(missing)} of {total} countries: " + ", ".join(sorted(missing)))
    return {c: r for c, r in out.items() if c not in dead}


# --- assembly ---------------------------------------------------------------------------------

def assemble(per_source: dict, fetched_at: dict, generated_at: str) -> dict:
    for src, rows in per_source.items():
        if len(rows) < MIN_COUNTRIES[src]:
            raise BuildError(f"{src} yielded only {len(rows)} countries, expected at least {MIN_COUNTRIES[src]}")
    countries = {}
    for src in ("US", "UK", "DE"):
        for code, entry in per_source[src].items():
            countries.setdefault(code, {})[src] = entry
    return {
        "dataFormat": DATA_FORMAT,
        "generatedAt": generated_at,
        "sources": {s: {"label": SOURCES[s], "fetchedAt": fetched_at[s]} for s in ("US", "UK", "DE")},
        "countries": dict(sorted(countries.items())),
    }


def keep_if_unchanged(new: dict, old) -> dict:
    """'Data as of' must only move when an advisory does. If the countries and the source labels
    match the previous file, return the previous file whole: that keeps generatedAt and also
    fetchedAt, which changes on every run and would otherwise make every week look like a change
    (and every publication a new file)."""
    if isinstance(old, dict) and old.get("dataFormat") == new["dataFormat"] \
            and old.get("countries") == new["countries"] \
            and {k: v.get("label") for k, v in (old.get("sources") or {}).items()} \
            == {k: v["label"] for k, v in new["sources"].items()}:
        return old
    return new


DE_DRIFT_LIMIT = 4


def de_advised_count(doc) -> int:
    rows = (doc or {}).get("countries") if isinstance(doc, dict) else None
    if not isinstance(rows, dict):
        return 0
    return sum(1 for c in rows.values() if isinstance(c, dict) and (c.get("DE") or {}).get("stance", 0) >= 2)


def warn_on_drift(new: dict, old) -> None:
    """A page rewrite that makes the extractor miss (or over-match) shows up as many countries moving
    at once. Not an error: the AA does change its advice, and a real week can move a few."""
    if not isinstance(old, dict) or "countries" not in old:
        return
    was, now = de_advised_count(old), de_advised_count(new)
    if abs(now - was) > DE_DRIFT_LIMIT:
        warn(f"DE countries rated 'reconsider' or worse moved from {was} to {now} against the previous file; "
             "check that the page extraction still reads the AA's text")


def load_places() -> tuple:
    places = json.loads(PLACES.read_text(encoding="utf-8"))
    return name_index(places), {p["code"] for p in places}


def check_targets(valid: set) -> None:
    for table in (US_ALIASES, UK_ALIASES):
        for name, codes in table.items():
            for c in codes:
                if c not in valid:
                    raise BuildError(f"alias {name!r} targets {c}, which is not in places.json")


def _host(url):
    try:
        return urllib.parse.urlparse(url).hostname
    except ValueError:
        return None


def check_urls(per_source: dict, skipped: list = None) -> None:
    """The app drops an entry whose link is on another host, so such an entry is skipped here and listed
    (a host change on a whole source empties it and trips the per-source floor and skip budget)."""
    for src, rows in per_source.items():
        for code in sorted(c for c, e in rows.items() if _host(e["url"]) not in URL_HOSTS):
            skip(skipped, src, code, f"link {rows[code]['url']!r} is on a host the app does not allow", [code])
            del rows[code]


def now_iso() -> str:
    return datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def http_get(url: str, tries: int = 4) -> bytes:
    last = None
    for attempt in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": "BeyondBorders-advisory-build (+https://github.com/Riedel-David/Beyond-Borders)"})
            with urllib.request.urlopen(req, timeout=40) as r:
                return r.read()
        except Exception as e:  # noqa: BLE001 - any failure is retried, then reported by URL
            last = e
            time.sleep(2 * (attempt + 1))
    raise BuildError(f"cannot fetch {url}: {last}")


def download(cache: Path) -> None:
    """Fetches every feed into `cache`. Three calls plus one per UK country, four at a time with a
    pause between a worker's requests, which is gentle for ~230 small JSON files."""
    # Start from empty per-country directories: a page that fails to download must be missing, never
    # last week's copy read as this week's.
    for sub in ("uk", "de_detail"):
        shutil.rmtree(cache / sub, ignore_errors=True)
    (cache / "uk").mkdir(parents=True, exist_ok=True)
    (cache / "us.json").write_bytes(http_get(US_URL))
    de_raw = http_get(DE_URL)
    (cache / "de.json").write_bytes(de_raw)
    index_raw = http_get(UK_INDEX_URL)
    (cache / "uk_index.json").write_bytes(index_raw)
    slugs = uk_slugs(json.loads(index_raw))

    def one(slug: str) -> None:
        # One page that stays down is left out; build() skips and lists the country, and the skip budget
        # decides whether that is tolerable.
        try:
            (cache / "uk" / f"{slug}.json").write_bytes(http_get(f"{UK_INDEX_URL}/{slug}"))
        except BuildError as e:
            print(f"warning: {e}", file=sys.stderr)
        time.sleep(0.2)

    with ThreadPoolExecutor(max_workers=4) as ex:
        list(ex.map(one, slugs))

    # The German page text, one call per country, two at a time: that is where the AA's "abgeraten"
    # lives. A country that fails after http_get's retries is left out; parse_de decides whether
    # that is tolerable (it never is for a country with no formal warning).
    (cache / "de_detail").mkdir(exist_ok=True)

    def one_de(key: str) -> None:
        try:
            (cache / "de_detail" / f"{key}.json").write_bytes(http_get(f"{DE_URL}/{key}"))
        except BuildError as e:
            print(f"warning: {e}", file=sys.stderr)
        time.sleep(0.3)

    with ThreadPoolExecutor(max_workers=2) as ex:
        list(ex.map(one_de, de_node_ids(json.loads(de_raw))))


def de_node_ids(feed) -> list:
    resp = feed.get("response") if isinstance(feed, dict) else None
    if not isinstance(resp, dict):
        raise BuildError("DE feed has no 'response' object")
    return [str(k) for k, v in resp.items() if isinstance(v, dict) and str(k).isdigit()]


def uk_slugs(index: dict) -> list:
    try:
        children = index["links"]["children"]
        slugs = [c["details"]["country"]["slug"] for c in children]
    except (KeyError, TypeError) as e:
        raise BuildError(f"FCDO index has an unexpected shape: {e!r}")
    if len(slugs) != len(set(slugs)):
        raise BuildError("FCDO index lists a country twice")
    return slugs


def read_json(path: Path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise BuildError(f"cannot read {path}: {e}")


def build(src: Path, generated_at: str, quarantined: list = None, previous_de: dict = None,
          today: datetime.date = None, skipped: list = None, previous_uk: dict = None,
          auto_allowed: list = None, reviewed_path: Path = REVIEWED, reason_log: list = None) -> dict:
    """auto_allowed: receives what auto_review let through (see parse_de). skipped: receives one {source, name, reason, codes} per row left out (see skip())."""
    if skipped is None:
        skipped = []
    index, valid = load_places()
    check_targets(valid)
    for c in ("us.json", "de.json", "uk_index.json"):
        if not (src / c).is_file():
            raise BuildError(f"{src / c} is missing")
    slugs = uk_slugs(read_json(src / "uk_index.json"))
    pages, dead_uk = {}, set()
    for s in slugs:
        try:
            pages[s] = read_json(src / "uk" / f"{s}.json")
        except BuildError as e:  # a missing or unreadable single page; the index itself failing stays fatal
            codes = resolve(s.replace("-", " "), index, UK_ALIASES)  # norm() makes hyphen and space the same key
            dead_uk.update(codes)
            skip(skipped, "UK", s, str(e) + ("" if codes else " (no country code can be derived from the slug)"), codes,
                 carryable=True)
    de_feed = read_json(src / "de.json")
    details = {}
    for key in de_node_ids(de_feed):
        f = src / "de_detail" / f"{key}.json"
        if f.is_file():
            try:
                details[key] = json.loads(f.read_text(encoding="utf-8"))
            except ValueError:
                pass  # unreadable counts as missing, which parse_de judges
    per_source = {
        "US": parse_us(read_json(src / "us.json"), index, skipped),
        "UK": parse_uk(pages, index, skipped, dead_uk, carry=True),
        "DE": parse_de(de_feed, valid, details, load_reviewed(reviewed_path), quarantined, previous_de, today, skipped,
                    auto_allowed, reason_log),
    }
    carry_uk(per_source, skipped, previous_uk or {}, today or datetime.datetime.now(datetime.timezone.utc).date())
    check_urls(per_source, skipped)
    check_skip_budget(per_source, skipped)
    for rows in per_source.values():
        for code in rows:
            if code not in valid:
                raise BuildError(f"{code} is not in places.json")
    fetched = {
        s: datetime.datetime.fromtimestamp((src / f).stat().st_mtime, datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        for s, f in (("US", "us.json"), ("UK", "uk_index.json"), ("DE", "de.json"))
    }
    return assemble(per_source, fetched, generated_at)


def write_quarantine(path, withheld: list) -> None:
    """The sidecar for the data PR and the failure issue. Best effort: it is a convenience, so a path
    that cannot be written is a warning, never the reason a build fails."""
    if path is None:
        return
    try:
        path.write_text(json.dumps(withheld, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    except OSError as e:
        warn(f"cannot write the withheld list {path}: {e}")


def main(argv=None, today: datetime.date = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--source", type=Path, help="read cached feeds from DIR instead of downloading")
    ap.add_argument("--cache", type=Path, default=DEFAULT_CACHE, help="where downloads are saved")
    ap.add_argument("--out", type=Path, default=DEFAULT_OUT)
    ap.add_argument("--previous", type=Path, help="the file 'unchanged' is judged against (default: --out); "
                    "the weekly job passes the live published copy, which is newer than the bundled one")
    ap.add_argument("--quarantine-out", type=Path, help="write the withheld German sentences here as JSON "
                    "(a list of {code, sha, sentence}) for the data PR and the failure issue; an empty list "
                    "when none. Written on success, and on a failure after some were withheld")
    ap.add_argument("--reviewed", type=Path, default=REVIEWED, help="the tripwire allowlist; sentences the rule layer "
                    "(auto_review) allows are added to it after a successful build")
    args = ap.parse_args(argv)
    withheld, skipped, auto_allowed, reason_log = [], [], [], []
    prev = args.previous or args.out
    old = None
    if prev.is_file():
        try:
            old = json.loads(prev.read_text(encoding="utf-8"))
        except ValueError:
            old = None  # an unreadable previous file is simply replaced, and nothing is carried forward
    rows = old.get("countries") if isinstance(old, dict) else None
    previous_de = {c: r["DE"] for c, r in rows.items() if isinstance(r, dict) and isinstance(r.get("DE"), dict)} \
        if isinstance(rows, dict) else {}
    previous_uk = {c: r["UK"] for c, r in rows.items() if isinstance(r, dict) and isinstance(r.get("UK"), dict)} \
        if isinstance(rows, dict) else {}
    try:
        src = args.source
        if src is None:
            download(args.cache)
            src = args.cache
        doc = build(src, now_iso(), withheld, previous_de, today, skipped, previous_uk, auto_allowed, args.reviewed, reason_log)
        if old is not None:
            warn_on_drift(doc, old)
            doc = keep_if_unchanged(doc, old)
    except BuildError as e:
        print(f"advisory build FAILED, nothing written: {e}", file=sys.stderr)
        if withheld or skipped:  # after the message, so an unwritable path cannot hide the real error
            write_quarantine(args.quarantine_out, withheld + skip_records(skipped))
        return 1
    write_quarantine(args.quarantine_out, withheld + skip_records(skipped))
    if auto_allowed:
        try:
            persist_auto_allowed(auto_allowed, args.reviewed)
        except (OSError, BuildError) as e:
            warn(f"cannot record the automatically allowed sentences in {args.reviewed}: {e}")
        for r in auto_allowed:
            # One line, no control characters, and never a "::" that a CI log could read as a command.
            text = re.sub(r"[\x00-\x1f\x7f]", " ", " ".join(r["sentence"].split())).replace("::", ": :")[:120]
            print(f"auto-allowed DE {r['code']} [{r['sha'][:12]}] {text}", file=sys.stderr)
    for r in reason_log:
        if not r["shown"]:  # not a 'warning:' line: nothing is wrong, the entry keeps its stance without the explanation
            text = re.sub(r"[\x00-\x1f\x7f]", " ", " ".join(r["text"].split())).replace("::", ": :")  # whole, never cut
            print(f"reason-skipped DE {r['code']} <{r['why']}> {text}", file=sys.stderr)
    n_shown = sum(1 for r in reason_log if r["shown"])
    print(f"reason paragraphs: shown {n_shown}, skipped {len(reason_log) - n_shown}")
    args.out.write_text(json.dumps(doc, ensure_ascii=False, separators=(",", ":"), sort_keys=False) + "\n", encoding="utf-8")
    counts = {s: sum(1 for c in doc["countries"].values() if s in c) for s in SOURCES}
    print(f"wrote {args.out}: {len(doc['countries'])} countries, per source {counts}")
    if withheld:
        codes = sorted({r["code"] for r in withheld if not r.get("siblingPublished")})
        texts = sorted({r["code"] for r in withheld if r.get("textOnlyPublished")})
        if codes:
            print("warning: German entries withheld this week (no level; "
                  + (f"text-only entry published for {', '.join(texts)}, " if texts else "")
                  + "no DE entry for the others): " + ", ".join(codes), file=sys.stderr)
    return 0


if __name__ == "__main__":
    sys.exit(main())
