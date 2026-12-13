"""Fetching and parsing for the three link sources. Everything goes through a Fetcher so tests can fake it.

  FCDO     gov.uk Content API: one JSON document per country, the "entry-requirements" part holds the links
  Wikipedia  MediaWiki action=parse, prop=externallinks of "Visa policy of <country>"
  Wikidata   SPARQL: the article titles of the visa-policy items, and P856 of the electronic-visa scheme items
Standard library only.
"""
import hashlib
import json
import time
import urllib.error
import urllib.parse
import urllib.request
from html.parser import HTMLParser
from pathlib import Path

UA = "BeyondBorders-entry-build (+https://github.com/Riedel-David/Beyond-Borders)"
FCDO = "https://www.gov.uk/api/content/foreign-travel-advice"
WIKI = "https://en.wikipedia.org/w/api.php"
SPARQL = "https://query.wikidata.org/sparql"
Q_VISA_POLICY = "Q16725895"
Q_EVISA = "Q42029732"


class FetchError(Exception):
    pass


class Fetcher:
    """Sequential, polite, retrying. `cache` (a directory) makes reruns offline and is how the tests feed fixtures."""

    def __init__(self, cache=None, delay=0.3, sleep=time.sleep):
        self.cache = Path(cache) if cache else None
        self.delay = delay
        self.sleep = sleep
        if self.cache:
            self.cache.mkdir(parents=True, exist_ok=True)

    def get(self, url, params=None, accept=None, tries=4):
        if params:
            url += "?" + urllib.parse.urlencode(params)
        path = self.cache / hashlib.sha1(url.encode()).hexdigest() if self.cache else None
        if path and path.exists():
            return path.read_bytes()
        last = None
        for i in range(tries):
            self.sleep(self.delay if i == 0 else 5 * 2 ** i)
            req = urllib.request.Request(url, headers={"User-Agent": UA, **({"Accept": accept} if accept else {})})
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    data = r.read()
                if path:
                    path.write_bytes(data)
                return data
            except urllib.error.HTTPError as e:
                last = f"HTTP {e.code}"
                if e.code not in (429, 500, 502, 503, 504):
                    break
            except Exception as e:  # noqa: BLE001 - reported below
                last = type(e).__name__
        raise FetchError(f"{url}: {last}")


def _json(raw, what):
    try:
        return json.loads(raw)
    except ValueError as e:
        raise FetchError(f"{what}: not JSON ({e})") from None


class _Anchors(HTMLParser):
    def __init__(self):
        super().__init__()
        self.links, self._href, self._text = [], None, []

    def handle_starttag(self, tag, attrs):
        if tag == "a":
            self._href, self._text = dict(attrs).get("href"), []

    def handle_data(self, data):
        if self._href is not None:
            self._text.append(data)

    def handle_endtag(self, tag):
        if tag == "a" and self._href is not None:
            self.links.append((self._href, " ".join("".join(self._text).split())))
            self._href = None


def anchors(html):
    p = _Anchors()
    p.feed(html or "")
    return p.links


def fcdo_index(fetcher):
    """[(slug, name, synonyms)] of every country with travel advice."""
    doc = _json(fetcher.get(FCDO), "FCDO index")
    out = []
    for ch in doc.get("links", {}).get("children", []):
        c = ch.get("details", {}).get("country") or {}
        if c.get("slug"):
            out.append((c["slug"], c.get("name") or c["slug"], c.get("synonyms") or []))
    return out


def fcdo_entry(fetcher, slug):
    """([(url, text)], public_updated_at date 'YYYY-MM-DD' or None) of the entry-requirements part."""
    body, updated = fcdo_entry_body(fetcher, slug)
    return anchors(body), updated


def fcdo_entry_body(fetcher, slug):
    """(HTML of the entry-requirements part, public_updated_at date or None)."""
    doc = _json(fetcher.get(f"{FCDO}/{urllib.parse.quote(slug)}"), f"FCDO {slug}")
    parts = (doc.get("details") or {}).get("parts") or []
    body = next((p.get("body") for p in parts if p.get("slug") == "entry-requirements"), None)
    if body is None:
        raise FetchError(f"FCDO {slug}: no entry-requirements part")
    return body, (doc.get("public_updated_at") or "")[:10] or None


def wiki_links(fetcher, title):
    """External links of an English Wikipedia article (redirects followed); [] when the article does not exist."""
    doc = _json(fetcher.get(WIKI, {"action": "parse", "page": title, "prop": "externallinks", "redirects": "1",
                                   "format": "json", "formatversion": "2"}), f"Wikipedia {title}")
    if "error" in doc:
        if doc["error"].get("code") == "missingtitle":
            return []
        raise FetchError(f"Wikipedia {title}: {doc['error'].get('code')}")
    return list((doc.get("parse") or {}).get("externallinks") or [])


def _sparql(fetcher, query):
    doc = _json(fetcher.get(SPARQL, {"query": query, "format": "json"}, accept="application/sparql-results+json"),
                "Wikidata")
    return [{k: v["value"] for k, v in row.items()} for row in doc["results"]["bindings"]]


def wikidata_titles(fetcher):
    """{ISO: [English Wikipedia titles of its visa-policy items]}"""
    rows = _sparql(fetcher, f"""SELECT DISTINCT ?iso ?title WHERE {{
      ?i wdt:P31 wd:{Q_VISA_POLICY}; wdt:P17 ?c. ?c wdt:P297 ?iso.
      ?a schema:about ?i; schema:isPartOf <https://en.wikipedia.org/>; schema:name ?title. }}""")
    out = {}
    for r in rows:
        out.setdefault(r["iso"], []).append(r["title"])
    return {k: sorted(v) for k, v in out.items()}


def wikidata_schemes(fetcher):
    """{ISO: [P856 URL]} of the electronic-visa scheme items (class Q42029732 and subclasses)."""
    rows = _sparql(fetcher, f"""SELECT DISTINCT ?iso ?site WHERE {{
      ?i wdt:P31/wdt:P279* wd:{Q_EVISA}; wdt:P856 ?site; wdt:P17 ?c. ?c wdt:P297 ?iso. }}""")
    out = {}
    for r in rows:
        out.setdefault(r["iso"], []).append(r["site"])
    return {k: sorted(v) for k, v in out.items()}
