"""Fetching and parsing for the TravelHealthPro country pages. Everything goes through a Fetcher so tests can fake it.

  robots.txt  fetched first; every page URL is checked against it before it is requested
  /countries  the site's own country index: every link to /countries/<slug> is one page (the slugs are named, not
              guessed; the index also links sub-region pages such as Bali or Corsica)
  page        the "Vaccine Recommendations" section: tier headings (h2) and disease headings (accordion h4)
Standard library only.
"""
import hashlib
import re
import time
import urllib.error
import urllib.parse
import urllib.request
import urllib.robotparser
from html.parser import HTMLParser
from pathlib import Path

UA = "open-source-travel-app-data-bot"  # names no person, no email and no repository, on purpose
BASE = "https://travelhealthpro.org.uk"
INDEX = BASE + "/countries"
ROBOTS = BASE + "/robots.txt"
SLUG = re.compile(r"^https://travelhealthpro\.org\.uk/countries/([a-z0-9-]+)/?$")

TIERS = {"Certificate requirements": "req", "Most travellers": "most", "Some travellers": "some",
         "All travellers": "all"}


class FetchError(Exception):
    pass


class Fetcher:
    """Sequential, polite, retrying. `cache` (a directory) makes reruns offline and is how the tests feed fixtures."""

    def __init__(self, cache=None, delay=1.0, sleep=time.sleep):
        self.cache = Path(cache) if cache else None
        self.delay = delay
        self.sleep = sleep
        self.robots = None
        if self.cache:
            self.cache.mkdir(parents=True, exist_ok=True)

    def _path(self, url):
        return self.cache / hashlib.sha1(url.encode()).hexdigest() if self.cache else None

    def load_robots(self):
        """Fail closed: robots.txt that cannot be read (other than a plain 404 = no rules) stops the run."""
        rp = urllib.robotparser.RobotFileParser()
        try:
            raw = self.get(ROBOTS)
            rp.parse(raw.decode("utf-8", "replace").splitlines())
        except FetchError as e:
            if "HTTP 404" not in str(e):
                raise
            rp.parse([])
        self.robots = rp

    def get(self, url, tries=4):
        if not url.startswith("https://"):
            raise FetchError(f"{url}: not https")
        if self.robots is not None and not self.robots.can_fetch(UA, url):
            raise FetchError(f"{url}: disallowed by robots.txt")
        path = self._path(url)
        if path and path.exists():
            return path.read_bytes()
        last = None
        for i in range(tries):
            self.sleep(self.delay if i == 0 else 5 * 2 ** i)
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            try:
                with urllib.request.urlopen(req, timeout=60) as r:
                    if not r.geturl().startswith("https://"):
                        raise FetchError(f"{url}: redirected away from https")
                    data = r.read()
                if path:
                    path.write_bytes(data)
                return data
            except urllib.error.HTTPError as e:
                last = f"HTTP {e.code}"
                if e.code not in (429, 500, 502, 503, 504):
                    break
            except FetchError:
                raise
            except Exception as e:  # noqa: BLE001 - reported below
                last = type(e).__name__
        raise FetchError(f"{url}: {last}")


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


def parse_index(html):
    """{slug: [anchor names]} for every link to /countries/<slug> on the index page."""
    p = _Anchors()
    p.feed(html)
    out = {}
    for href, text in p.links:
        m = SLUG.match(href.strip())
        if m:
            out.setdefault(m.group(1), [])
            if text and text not in out[m.group(1)]:
                out[m.group(1)].append(text)
    return out


def page_url(slug):
    return f"{BASE}/countries/{slug}"


_REGIONAL = re.compile(
    r"\b(parts of|certain (areas|regions|parts|provinces|states|districts|zones)|"
    r"some (areas|regions|parts|provinces|states|districts|zones)|"
    r"(specific|selected|particular) (areas|regions|parts|provinces)|localised)\b", re.I)


_WORLD = re.compile(r"\bparts of the world\b", re.I)


def is_regional(text):
    """The rule: a disease's own text says 'parts of', 'certain/some/specific <areas|regions|parts|provinces|...>' or
    'localised'. Wording only; no judgement about which areas. 'parts of the world' is the generic rabies
    background sentence, not a statement about the country, and is cut first."""
    return bool(_REGIONAL.search(_WORLD.sub(" ", text)))


class _Vaccine(HTMLParser):
    """Walks one page. A tier starts at one of the fixed h2 headings after the 'Vaccine Recommendations' h2 and
    the section ends at the first h2 that is neither one of those nor inside an accordion body (the disease
    texts carry their own h2s, e.g. 'Prevention', and must not end the section)."""

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.depth = 0
        self.bodies = []        # div depths of the open accordion bodies
        self.in_section = False
        self.tier = None
        self.h2 = None          # text pieces while inside a section-level h2
        self.h4 = None
        self.h4_in_section = False
        self.headings = {t: [] for t in TIERS.values()}   # tier -> [heading]
        self.texts = {t: [] for t in TIERS.values()}      # tier -> [text of each heading's body] (or the prose)
        self.seen_tiers = []
        self._cur = None        # index into texts[tier] of the heading whose body is open
        self.ended_by = None

    def _in_body(self):
        return bool(self.bodies)

    def handle_starttag(self, tag, attrs):
        a = dict(attrs)
        if tag == "div":
            self.depth += 1
            if "accordion-body" in (a.get("class") or "").split():
                self.bodies.append(self.depth)
        elif tag == "h2" and not self._in_body():
            self.h2 = []
        elif tag == "h4" and self.in_section and self.tier and not self._in_body() \
                and "accordion-button" in (a.get("class") or "").split():
            self.h4 = []

    def handle_endtag(self, tag):
        if tag == "div":
            if self.bodies and self.bodies[-1] == self.depth:
                self.bodies.pop()
            self.depth -= 1
        elif tag == "h2" and self.h2 is not None:
            text = " ".join("".join(self.h2).split())
            self.h2 = None
            if text == "Vaccine Recommendations":
                self.in_section, self.tier = True, None
            elif self.in_section:
                if text in TIERS:
                    self.tier = TIERS[text]
                    self.seen_tiers.append(self.tier)
                    self.texts[self.tier].append([])   # slot 0 of each tier: its own prose
                    self._cur = len(self.texts[self.tier]) - 1
                else:
                    self.in_section, self.tier = False, None
                    self.ended_by = text
        elif tag == "h4" and self.h4 is not None:
            text = " ".join("".join(self.h4).split())
            self.h4 = None
            if text:
                self.headings[self.tier].append(text)
                self.texts[self.tier].append([])
                self._cur = len(self.texts[self.tier]) - 1

    def handle_data(self, data):
        if self.h2 is not None:
            self.h2.append(data)
        elif self.h4 is not None:
            self.h4.append(data)
        elif self.in_section and self.tier and self._cur is not None:
            self.texts[self.tier][self._cur].append(data)


def parse_page(html):
    """{'tiers': [tier keys seen], 'headings': {tier: [h]}, 'text': {tier: [[body text per heading]]}}.

    The disease headings sit in accordion h4s, not h3s as the audit assumed; 'Certificate requirements' has no
    headings, only prose bullets (its text is kept for the keyword rule in mapping.py)."""
    p = _Vaccine()
    p.feed(html)
    p.close()
    text = {t: [" ".join("".join(x).split()) for x in v] for t, v in p.texts.items()}
    return {"tiers": p.seen_tiers, "headings": p.headings, "text": text, "ended_by": p.ended_by,
            "in_section_at_end": p.in_section}
