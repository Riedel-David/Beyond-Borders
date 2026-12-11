"""The two explicit tables of the build: site headings to a closed id list, and site pages to place codes.

Nothing here is guessed. A heading that is not in DISEASES is dropped and counted; a page that is neither matched
by folded name nor in PAGE_ALIASES stays unmatched and is reported.
"""
import re
import unicodedata

# Ids that exist in the app's enum (settings/Vaccines.kt, VaccineId) ...
APP_IDS = ("HEPATITIS_A", "HEPATITIS_B", "TYPHOID", "YELLOW_FEVER", "RABIES", "JAPANESE_ENCEPHALITIS",
           "TICK_BORNE_ENCEPHALITIS", "MENINGOCOCCAL", "CHOLERA", "POLIO", "MMR",
           "TETANUS_DIPHTHERIA_PERTUSSIS", "COVID_19", "INFLUENZA")
# ... and ids the site lists often and the enum lacks. The app ignores ids it does not know, so writing them is safe;
# whether they become enum entries is the owner's decision.
PROPOSED_IDS = ("DENGUE", "CHIKUNGUNYA", "TUBERCULOSIS")
OUTPUT_IDS = APP_IDS + PROPOSED_IDS

# Normalised heading (lower case, a trailing "(qualifier)" removed) -> id. Judgement calls, flagged in the report:
#   tetanus  -> TETANUS_DIPHTHERIA_PERTUSSIS: the UK gives tetanus as the combined Td/IPV vaccine (the page says so)
#   measles  -> MMR: measles protection is given as MMR
#   rabies (bat lyssavirus) -> RABIES: it is the same vaccine, the qualifier names the bat strain
DISEASES = (
    ("hepatitis a", "HEPATITIS_A"),
    ("hepatitis b", "HEPATITIS_B"),
    ("typhoid", "TYPHOID"),
    ("yellow fever", "YELLOW_FEVER"),
    ("rabies", "RABIES"),
    ("japanese encephalitis", "JAPANESE_ENCEPHALITIS"),
    ("tick-borne encephalitis", "TICK_BORNE_ENCEPHALITIS"),
    ("meningococcal disease", "MENINGOCOCCAL"),
    ("cholera", "CHOLERA"),
    ("polio", "POLIO"),
    ("measles", "MMR"),
    ("tetanus", "TETANUS_DIPHTHERIA_PERTUSSIS"),
    ("dengue", "DENGUE"),
    ("chikungunya", "CHIKUNGUNYA"),
    ("tuberculosis", "TUBERCULOSIS"),
)

# Disease words in the free prose of 'Certificate requirements' (it has no headings), closed list.
PROSE_KEYWORDS = (
    (re.compile(r"yellow fever", re.I), "YELLOW_FEVER"),
    (re.compile(r"\bpolio", re.I), "POLIO"),
    (re.compile(r"mening", re.I), "MENINGOCOCCAL"),
    (re.compile(r"cholera", re.I), "CHOLERA"),
    (re.compile(r"covid", re.I), "COVID_19"),
)
_REQUIREMENT = re.compile(r"certificate|proof of|required|requirement|stipulate|visa requirement", re.I)
_NEGATED = re.compile(r"\bno\b[^.;]{0,40}\brequirements?\b", re.I)


class MappingError(Exception):
    pass


def check_table():
    """Fail closed on a table that maps one heading to two ids or names an id outside the closed list."""
    seen = {}
    for name, vid in DISEASES:
        if name in seen and seen[name] != vid:
            raise MappingError(f"heading {name!r} maps to {seen[name]} and {vid}")
        seen[name] = vid
        if vid not in OUTPUT_IDS:
            raise MappingError(f"{vid} is not in the closed id list")


_TABLE = dict(DISEASES)
_QUALIFIER = re.compile(r"\s*\([^)]*\)\s*$")


def normalise_heading(h):
    return _QUALIFIER.sub("", " ".join(h.split())).lower()


def map_heading(h):
    """(id, None) or (None, reason)."""
    vid = _TABLE.get(normalise_heading(h))
    return (vid, None) if vid else (None, "not in the disease table")


def ids_in_prose(text):
    """Ids named in a sentence of the certificate section that states a requirement (and does not say there is none)."""
    out = set()
    for sent in re.split(r"(?<=[.;])\s+", text):
        if _REQUIREMENT.search(sent) and not _NEGATED.search(sent):
            out |= {vid for rx, vid in PROSE_KEYWORDS if rx.search(sent)}
    return out


# Pages whose name differs from the app's. An empty list is deliberate: a page that covers several territories
# with different advice (the headings say "Hepatitis A (Guam)") or a sub-region of a country is not one place's page.
PAGE_ALIASES = {
    "cape-verde": ["CV"],
    "democratic-republic-of-the-congo": ["CD"],
    "myanmar-burma": ["MM"],
    "naoero": ["NR"],
    "st-kitts-and-nevis": ["KN"],
    "st-lucia": ["LC"],
    "st-pierre-and-miquelon": ["PM"],
    "st-vincent-and-the-grenadines": ["VC"],
    "turkey": ["TR"],
    "usa": ["US"],
    "hong-kong-china": ["HK"],
    "macao-china": ["MO"],
    "faroe-islands-denmark": ["FO"],
    "christmas-island-australia": ["CX"],
    "svalbard-and-jan-mayen-norway": ["SJ"],
    "aruba--caribbean-islands-netherlands": ["AW"],
    "curaao-caribbean-islands-netherlands": ["CW"],
    "sint-maarten--caribbean-islands-netherlands": ["SX"],
    "guadeloupe--caribbean-islands-france": ["GP"],
    "st-martin--caribbean-islands-france": ["MF"],
    "st-barthlemy-caribbean-islands-france": ["BL"],
    "american-samoa-guam-northern-mariana-islands": [],
    "guam-american-samoa-northern-mariana-islands": [],
    "northern-mariana-islands-american-samoa-guam": [],
    "cook-islands-niue-tokelau": [],
    "niue-cook-islands-tokelau": [],
    "tokelau-cook-islands-niue": [],
    "ascension-st-helena-tristan-da-cunha": [],
    "st-helena-ascension-tristan-da-cunha": [],
}


def fold(s):
    s = unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode().lower()
    s = re.sub(r"[^a-z0-9]+", " ", s).strip()
    return re.sub(r"^the ", "", s)


def match_pages(places, index):
    """({slug: [codes]}, [unmatched slugs]). A code claimed by two pages is an error, not a coin toss."""
    byname = {fold(p["name"]): p["code"] for p in places}
    codes = {p["code"] for p in places}
    out, unmatched, owner = {}, [], {}
    for slug in sorted(index):
        if slug in PAGE_ALIASES:
            hit = [c for c in PAGE_ALIASES[slug] if c in codes]
            if not hit:
                unmatched.append(slug)
                continue
        else:
            names = {fold(n) for n in index[slug]} | {fold(slug.replace("-", " "))}
            hit = sorted({byname[n] for n in names if n in byname})
            if not hit:
                unmatched.append(slug)
                continue
            if len(hit) > 1:
                raise MappingError(f"page {slug} matches several places: {hit}")
        for c in hit:
            if c in owner:
                raise MappingError(f"place {c} is claimed by pages {owner[c]} and {slug}")
            owner[c] = slug
        out[slug] = hit
    return out, unmatched
