#!/usr/bin/env python3
"""Fails if an app font lacks a glyph for any character the app can display.

usage: python -I check_font_coverage.py <app/src/main> [font.ttf ...]
Needs fontTools (install into a venv outside the repo). Fonts default to res/font/*.ttf.
Characters come from the values of every res/values*/**/*.xml string and every string
value in assets/**/*.json|geojson (JSON keys are not displayed). Whitespace and control
characters are ignored; the .notdef box is what a missing glyph would draw.
"""
import glob, json, os, re, sys
import xml.etree.ElementTree as ET


def _unescape(s):
    # Android string escapes that can introduce a character: \uXXXX; \n, \t, \' etc. add only ASCII.
    return re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m.group(1), 16)), s)


def displayed(chars):
    return {c for c in chars if c.isprintable() and not c.isspace()} | ({" "} & set(chars))


def xml_chars(path):
    out = set()
    for el in ET.parse(path).getroot().iter():
        for t in (el.text, el.tail, *el.attrib.values()):
            if t:
                out |= set(_unescape(t))
    return out


def json_chars(obj):
    if isinstance(obj, str):
        return set(obj)
    if isinstance(obj, list):
        return set().union(*map(json_chars, obj)) if obj else set()
    if isinstance(obj, dict):
        return set().union(*map(json_chars, obj.values())) if obj else set()
    return set()


def app_chars(main):
    out = set()
    for p in glob.glob(os.path.join(main, "res", "values*", "**", "*.xml"), recursive=True):
        out |= xml_chars(p)
    for ext in ("json", "geojson"):
        for p in glob.glob(os.path.join(main, "assets", "**", "*." + ext), recursive=True):
            with open(p, encoding="utf-8") as f:
                out |= json_chars(json.load(f))
    return displayed(out)


def missing(chars, cmap):
    return sorted(c for c in chars if ord(c) not in cmap)


def main(argv):
    from fontTools.ttLib import TTFont
    root = argv[0]
    fonts = argv[1:] or sorted(glob.glob(os.path.join(root, "res", "font", "*.ttf")))
    chars = app_chars(root)
    bad = False
    for f in fonts:
        gone = missing(chars, TTFont(f).getBestCmap())
        print(f"{os.path.basename(f)}: {len(chars)} distinct characters, {len(gone)} missing"
              + (": " + " ".join(f"U+{ord(c):04X}{c}" for c in gone) if gone else ""))
        bad |= bool(gone)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
