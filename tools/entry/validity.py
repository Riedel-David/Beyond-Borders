"""Minimum passport validity per destination, read from the UK FCDO "Passport validity requirements" text.

Only a strict reading is published: one sentence shape ("... 'expiry date' at least N months|days after the date you
arrive|leave ..."), found under that heading and nowhere else. Two different answers under the heading, or a
validity figure the patterns do not recognise, mean no answer; the app then falls back to its generic warning.
Output per place: {"n": int, "u": "m"|"d", "f": "a"|"l"} (counted from arrival or from departure).
Standard library only.
"""
import re
from html.parser import HTMLParser

HEADING = "passport validity requirements"
WORDS = {"one": 1, "two": 2, "three": 3, "four": 4, "five": 5, "six": 6, "seven": 7, "eight": 8, "nine": 9,
         "ten": 10, "eleven": 11, "twelve": 12}
NUM = r"(\d{1,3}|" + "|".join(WORDS) + r")"
UNIT = r"(months?|days?)"
# "at least 6 months after the date you arrive", "3 months after the day you plan to leave", "... from the date you ..."
RULE = re.compile(
    rf"(?:\bat least |(?<='expiry date') ){NUM} {UNIT} (?:after|from) the (?:date|day) (?:that )?you (arrive|enter|leave|depart|plan to leave|plan to depart)\b",
    re.I)
ANY_PERIOD = re.compile(rf"\b{NUM} {UNIT}\b", re.I)
MAX_N = {"m": 12, "d": 365}


class _Sections(HTMLParser):
    """Plain text under each heading, keyed by the lower-cased heading text."""

    def __init__(self):
        super().__init__()
        self.sections, self._head, self._in_h, self._h_text = {}, None, False, []

    def handle_starttag(self, tag, attrs):
        if tag in ("h1", "h2", "h3", "h4", "h5", "h6"):
            self._in_h, self._h_text = True, []
        elif tag in ("p", "li", "br", "ul", "ol") and self._head is not None:
            self.sections[self._head].append("\n")

    def handle_endtag(self, tag):
        if tag in ("h1", "h2", "h3", "h4", "h5", "h6") and self._in_h:
            self._in_h = False
            self._head = " ".join("".join(self._h_text).split()).lower()
            self.sections.setdefault(self._head, [])

    def handle_data(self, data):
        if self._in_h:
            self._h_text.append(data)
        elif self._head is not None:
            self.sections[self._head].append(data)


def section_text(html):
    """The text under the passport-validity heading (up to the next heading), or None."""
    p = _Sections()
    p.feed(html or "")
    parts = p.sections.get(HEADING)
    if parts is None:
        return None
    return " ".join("".join(parts).replace("\xa0", " ").replace("’", "'").replace("‘", "'").split())


def _num(s):
    s = s.lower()
    return WORDS[s] if s in WORDS else int(s)


def extract(html):
    """{"n", "u", "f"} or None."""
    text = section_text(html)
    if not text:
        return None
    found, spans = set(), []
    for m in RULE.finditer(text):
        n, u = _num(m.group(1)), m.group(2)[0].lower()
        f = "a" if m.group(3).lower() in ("arrive", "enter") else "l"
        if not 1 <= n <= MAX_N[u]:
            return None
        found.add((n, u, f))
        spans.append(m.span())
    if len(found) != 1:
        return None
    # A period the rule did not account for (a second figure, a stay limit) is ambiguity, not data.
    for m in ANY_PERIOD.finditer(text):
        if not any(a <= m.start() < b for a, b in spans):
            return None
    n, u, f = next(iter(found))
    return {"n": n, "u": u, "f": f}
