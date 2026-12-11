"""The rules that turn pooled links into at most one entry portal per destination. Pure: no network, no clock.

A link is only a candidate when its host belongs to the destination's own government (suffix patterns such as
.gov.<cc>, .go.<cc>, .gouv.<cc>) or sits on the small allow-list of multi-country schemes below, and when it is
strong evidence (host says visa/eta/arrival, or the FCDO link text names an application) or weak evidence
(immigration-department host, entry word in the path). Hosts are grouped across the sources (FCDO, Wikipedia,
Wikidata P856); a group needs at least one strong member and is published only when two sources agree, or
Wikidata names it, or its host is itself named like a portal (evisa/eta/visa), in which case the host root is used.

Standard library only.
"""
import ipaddress
import re
import unicodedata
from urllib.parse import urlsplit, urlunsplit

MAX_URL = 200
GOV_LABELS = {"gov", "go", "gouv", "gob", "gv", "govt", "gub", "government"}
TLD_OVERRIDE = {"GB": "uk"}
# Words that mark a foreign ministry, embassy, customs or health site: never an entry portal.
NEG = ("mofa", "mfa", "mre", "consul", "mofaic", "embassy", "embassies", "consulate", "embajada", "ambassade", "customs", "health",
       "tourism", "foreign", "exteriores", "diplomatic", "police", "moh", "mohfw", "dfat", "statistics")
SCHENGEN = {"AT", "BE", "BG", "HR", "CZ", "DK", "EE", "FI", "FR", "DE", "GR", "HU", "IS", "IT", "LV", "LI", "LT", "LU",
            "MT", "NL", "NO", "PL", "PT", "RO", "SK", "SI", "ES", "SE", "CH"}
# Multi-country or non-gov-suffix schemes: (host, path prefix, destination codes). Wikidata P856 of the scheme
# items (US ESTA, GB ETA, CA eTA, KR K-ETA, AR) is read at build time and compared; a disagreement is a warning.
SCHEMES = (
    ("esta.cbp.dhs.gov", "", {"US"}),
    ("gov.uk", "/eta", {"GB"}),
    ("canada.ca", "/en/immigration-refugees-citizenship/services/visit-canada/eta", {"CA"}),
    ("k-eta.go.kr", "", {"KR"}),
    ("migraciones.gov.ar", "/ave", {"AR"}),
    ("travel-europe.europa.eu", "/etias", SCHENGEN),
    ("travel-europe.europa.eu", "/en/etias", SCHENGEN),
)


def host_key(host):
    return host[4:] if host.startswith("www.") else host


def normalize_url(raw):
    """https URL without query, fragment or port, or None when it is unusable (ip host, userinfo, too long)."""
    try:
        s = urlsplit(raw.strip())
        host = (s.hostname or "").lower().rstrip(".")
        port = s.port
    except ValueError:
        return None
    if s.scheme not in ("http", "https") or not host or s.username or port not in (None, 80, 443):
        return None
    try:
        ipaddress.ip_address(host.strip("[]"))
        return None
    except ValueError:
        pass
    if "." not in host or not re.fullmatch(r"[a-z0-9.-]+", host):
        return None
    path = s.path or "/"
    url = urlunsplit(("https", host, path, "", ""))
    return url if len(url) <= MAX_URL else None


def is_own_government(host, cc):
    """True for hosts under the destination's own gov suffix: x.gov.<cc>, x.go.<cc>, ..., and .gov for the US."""
    labels = host_key(host).split(".")
    tld = TLD_OVERRIDE.get(cc, cc.lower())
    if cc == "US":
        return labels[-1] == "gov" and len(labels) >= 2
    # A bare suffix such as www.gov.br or gov.uk hosts every department: only SCHEMES may use it.
    return len(labels) >= 3 and labels[-1] == tld and labels[-2] in GOV_LABELS


def scheme_match(url, cc):
    s = urlsplit(url)
    for host, prefix, codes in SCHEMES:
        if cc in codes and host_key(s.hostname) == host and (s.path or "/").startswith(prefix or "/"):
            return True
    return False


def _tokens(text):
    return [t for t in re.split(r"[^a-z0-9]+", text.lower()) if t]


_PORTAL_WORDS = {"visa", "evisa", "eta", "apply", "arrival", "registration", "authorisation", "authorization", "register"}
_PATH_WORDS = {"evisa", "visa", "visas", "eta", "immigration", "arrival", "entry"}


def _host_labels(url):
    return host_key(urlsplit(url).hostname).split(".")


def is_negative(url):
    return any(n in lab for lab in _host_labels(url) for n in NEG)


def is_strong(url):
    """The host itself says visa, eta, arrival, entry, apply or register. Link text and path only rank: a ministry
    page that happens to mention a visa, or an immigration department's homepage, is not where one applies."""
    labels = _host_labels(url)
    return labels[0].startswith("eta") or any(re.search(r"visa|arrival|entry|apply|regist", lab) for lab in labels)


def is_weak(url):
    """Immigration-department host or an entry word in the path: counts towards agreement, never publishes alone."""
    s = urlsplit(url)
    return (any(re.search(r"immigra|migracion|migration", lab) for lab in _host_labels(url))
            or bool(set(_tokens(s.path)) & _PATH_WORDS))


def score(url, text=""):
    """Rank among candidates (higher is better); negative for ministry, embassy, customs and health hosts."""
    if is_negative(url):
        return -1
    labels = _host_labels(url)
    pts = 0
    if re.match(r"(e-?visa|visa|eta)", labels[0]):
        pts += 5
    if any("evisa" in lab or "e-visa" in lab for lab in labels):
        pts += 3
    if any("visa" in lab for lab in labels):
        pts += 2
    if any(re.search(r"immigra|migracion|migration", lab) for lab in labels):
        pts += 1
    if any("arrival" in lab for lab in labels):
        pts += 2
    pts += min(2, len(set(_tokens(urlsplit(url).path)) & _PATH_WORDS))
    pts += min(2, len(set(_tokens(text)) & _PORTAL_WORDS))
    return pts


def portal_named(host):
    """Host that is itself named like a portal: starts evisa/e-visa/visa/eta, or has a label containing evisa."""
    labels = host_key(host).split(".")
    return bool(re.match(r"(e-?visa|visa|eta)", labels[0]) or any("evisa" in lab for lab in labels))


def candidates(cc, links):
    """links: [(source, url, text)] -> candidate dicts: own-government hosts that are strong or weak entry evidence."""
    out = []
    for source, raw, text in links:
        url = normalize_url(raw)
        if url is None:
            continue
        host = urlsplit(url).hostname
        scheme = scheme_match(url, cc)
        if not (is_own_government(host, cc) or scheme) or is_negative(url):
            continue
        strong = scheme or is_strong(url)
        if not (strong or is_weak(url)):
            continue
        out.append({"source": source, "url": url, "host": host_key(host), "score": score(url, text), "strong": strong})
    return out


def select(cc, links):
    """The chosen {url, host, sources} for one destination, or None."""
    groups = {}
    for c in candidates(cc, links):
        groups.setdefault(c["host"], []).append(c)
    found = []
    order = {"fcdo": 0, "wikipedia": 1, "wikidata": 2}
    for host, cs in groups.items():
        srcs = sorted({c["source"] for c in cs}, key=lambda x: order.get(x, 9))
        if not any(c["strong"] for c in cs):
            continue
        if not (len(srcs) >= 2 or "wikidata" in srcs or portal_named(host)):
            continue
        # Wikidata names the scheme's own homepage, so within a group it is the URL; otherwise FCDO first.
        pick = sorted(cs, key=lambda c: (c["source"] != "wikidata", order.get(c["source"], 9), -c["score"],
                                         len(c["url"]), c["url"]))[0]
        url = pick["url"]
        if portal_named(host) and pick["source"] != "wikidata" and not scheme_match(url, cc):
            url = f"https://{urlsplit(url).hostname}/"  # a portal host is the portal: deep links rot and mislead
        found.append((-len(srcs), -max(c["score"] for c in cs), host, {"url": url, "host": host, "sources": srcs}))
    return min(found, key=lambda f: f[:3])[3] if found else None


def fold(name):
    s = unicodedata.normalize("NFKD", name).encode("ascii", "ignore").decode().lower()
    s = re.sub(r"\bthe\b", " ", s.replace("&", " and "))
    return " ".join(re.sub(r"[^a-z0-9]+", " ", s).split())


# FCDO and places.json spell a few countries differently (the folded forms): a rule table of names, not of links.
ALIASES = {"cape verde": "cabo verde", "turkey": "turkiye", "congo": "republic of congo",
           "democratic republic of congo": "dr congo", "federated states of micronesia": "micronesia",
           "pitcairn island": "pitcairn islands"}


def name_variants(name):
    """Folded forms of a country name: whole, without parentheses, the parenthesised part, St = Saint, aliases."""
    out = {fold(name), fold(re.sub(r"\(.*?\)", "", name))}
    out |= {re.sub(r"^st ", "saint ", v) for v in out}
    out |= {ALIASES[v] for v in out if v in ALIASES}
    out.update(fold(m) for m in re.findall(r"\((.*?)\)", name))
    return {v for v in out if v}


def match_names(places, fcdo_countries):
    """{fcdo slug: ISO code} by folded name. places: [{code, name}], fcdo_countries: [(slug, name, synonyms)]."""
    by_name = {}
    for p in places:
        for v in name_variants(p["name"]):
            by_name.setdefault(v, p["code"])
    out = {}
    for slug, name, syns in fcdo_countries:
        for v in list(name_variants(name)) + [fold(s) for s in syns]:
            if v in by_name:
                out[slug] = by_name[v]
                break
    return out
