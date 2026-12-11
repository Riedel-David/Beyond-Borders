#!/usr/bin/env python3
"""Build app/src/main/assets/climate_regions.json: typical monthly climate per sub-national region.

A country mean hides large internal differences (Thailand's two coasts rain in different months;
the US, Russia, Brazil, Australia, Chile span several climates). This builds the same 1991-2020
monthly means as climate.json, but per Natural Earth admin-1 unit, for the countries where the
regions really do differ.

Sources (both public downloads, nothing hand-kept):
  * CRU TS v4.10 gridded 0.5 degree monthly data, ASCII .dat.gz (tmp, pre), 1991-2020: the grid
    that CRU-CY, the source of climate.json, is itself averaged from.
  * Natural Earth 10m admin-1 states and provinces (public domain), pinned to a release tag.

Method: every land grid cell goes to the admin-1 polygon that contains its centre (scan-line
even-odd fill, the first region in adm1_code order wins on a shared edge). A region's value is the
cos(latitude)-weighted mean of its cells, per calendar month. A region that contains no cell
centre (islands, slivers) takes its nearest land cell and is flagged "nearest"; nothing is
invented. Overseas units that Natural Earth files under their sovereign (Guyane under France) go
to the territory's own place via the HASC prefix, so France keeps only metropolitan regions.

Which countries get regions is decided by the data (see spread() and THRESHOLDS below), not a
list. Fails closed like build_climate.py: any download, structure or sanity failure writes
nothing and exits non-zero. Python stdlib only; about 3 minutes on a laptop.

    python3 -I tools/climate/regions/build_regions.py
    python3 -I tools/climate/regions/build_regions.py --cru-dir D --admin1 F   # offline files
"""
import argparse
import datetime
import gzip
import json
import math
import os
import re
import sys
import time
import urllib.error
import urllib.request

ROOT_URL = "https://crudata.uea.ac.uk/cru/data/hrg/"
NE_URL = ("https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/"
          "ne_10m_admin_1_states_provinces.geojson")
NE_TAG = "v5.1.2"
USER_AGENT = "BeyondBorders-climate-regions (+https://github.com/Riedel-David/Beyond-Borders)"
PERIODS = ("1991.2000", "2001.2010", "2011.2020")  # the three decade files = 1991-2020, 30 years
YEARS = 30
SCHEMA = 1
NCOL, NROW, STEP = 720, 360, 0.5
LON0, LAT0 = -179.75, -89.75           # centre of cell (0, 0); the file is south-first
LANGS = ("de", "es", "fr", "pt", "ru", "uk")  # name_xx fields Natural Earth fills for ~all units

# Which countries get regions. A country qualifies when its regions (those that own at least
# MIN_CELLS cell centres, so a sliver or island cannot decide it) differ by at least one of:
#   dT  the largest gap in annual mean temperature between two regions, in degrees C;
#   dP  the largest ratio of annual precipitation between two regions (wettest / driest), over
#       regions above WET_FLOOR_MM so a desert's tiny total cannot inflate the ratio;
#   dS  the largest seasonal distance between two regions' rainfall: half the sum, over the twelve
#       months, of |share of the year's rain in month m in A - the same in B|. 0 means the same
#       calendar, 1 means no rain in common months; 0.25 means a quarter of the year's rain falls
#       in different months. This is the Thai two-coasts case: totals alike, seasons not. Regions
#       above WET_FLOOR_MM only, like dP.
# The cut-offs come from the real run: a 10 C gap is far more than the mountains of a compact
# country give (Germany 1.4, Austria 6.3), a 3x rainfall ratio is the difference between a
# green and a dry region, and dS 0.25 is where Malaysia, France and Japan qualify but Germany
# (0.11) and the Netherlands do not.
THRESHOLDS = {"dT": 10.0, "dP": 3.0, "dS": 0.25}
MIN_CELLS = 3
MIN_REGIONS = 2
WET_FLOOR_MM = 300
# Region values against climate.json: the cell-weighted mean of all of a country's regions must
# match CRU-CY's own country figure. Wide enough for the different masking (CRU-CY weights by
# land area inside the border, this by centres), narrow enough to catch a column shift.
TOL_T_ANNUAL = 2.0       # degrees C, annual mean
TOL_P_REL = 0.25         # of the annual total ...
TOL_P_ABS = 60           # ... or this many mm, whichever is larger
MAX_DISAGREE = 3         # countries allowed to fail that check (reported, left out); more = broken run
MIN_COVERAGE = 0.85      # share of land cells that must land in some region
MAX_BYTES = 1_100_000
MIN_UNITS = 3000         # 4577 named admin-1 units today; fewer means a wrong or truncated file
# Countries the feature was asked for; the build fails if the data stops qualifying one of them
# (a broken join or a shifted grid would show up here first). Not what decides inclusion.
REQUIRED = ("TH", "VN", "CL", "US", "RU", "BR", "AU", "IN", "CN", "ID", "MX", "CA", "ZA", "KE", "MY")


class BuildError(Exception):
    pass


# ---- download -----------------------------------------------------------------------------

def http_open(url, retries=3):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            return urllib.request.urlopen(req, timeout=120)
        except (urllib.error.URLError, OSError) as e:
            last = e
            time.sleep(2 * (attempt + 1))
    raise BuildError(f"download failed: {url}: {last}")


def http_text(url):
    with http_open(url) as r:
        return r.read().decode("utf-8", "replace")


def _links(html):
    return re.findall(r'href="([^"#?]+)"', html)


def discover(fetch=http_text):
    """Newest cru_ts_X.YY, and its gridded cruts.* directory. Returns (version, stamp, base)."""
    root = fetch(ROOT_URL)
    versions = set()
    for h in _links(root):
        m = re.search(r"(?:^|/)cru_ts_(\d+)\.(\d+)/?$", h)
        if m:
            versions.add((int(m.group(1)), int(m.group(2))))
    if not versions:
        raise BuildError("no cru_ts_* directory in " + ROOT_URL)
    major, minor = max(versions)
    version = f"{major}.{minor:02d}"
    ts_url = f"{ROOT_URL}cru_ts_{version}/"
    pat = re.compile(rf"(?:^|/)(cruts\.(\d{{10}})\.v{re.escape(version)})/?$")
    found = sorted({(m.group(2), m.group(1)) for h in _links(fetch(ts_url)) if (m := pat.search(h))})
    if not found:
        raise BuildError(f"no cruts.* directory for v{version} in {ts_url}")
    stamp, name = found[-1]
    return version, stamp, f"{ts_url}{name}/"


def stamp_to_date(stamp):
    try:
        return datetime.date(2000 + int(stamp[0:2]), int(stamp[2:4]), int(stamp[4:6])).isoformat()
    except ValueError:
        raise BuildError(f"cannot read a date from the directory stamp {stamp!r}")


# ---- Natural Earth ------------------------------------------------------------------------

def load_regions(geojson, place_codes):
    """Features -> list of region dicts sorted by adm1_code, plus {unknown iso: count}.

    Each region: id, code (the place it belongs to), name, names, polys (list of polygons, each a
    list of rings of (lon, lat)), label (lon, lat). Units that belong to no place in places.json
    (disputed areas with iso_a2 -1) are counted and dropped.
    """
    regions, unknown = [], {}
    seen = set()
    for f in geojson["features"]:
        p, g = f["properties"], f.get("geometry")
        if not g:
            continue
        rid = p["adm1_code"]
        if rid in seen:
            raise BuildError(f"duplicate adm1_code {rid}")
        seen.add(rid)
        code = p.get("iso_a2")
        hasc = (p.get("code_hasc") or "")[:2]
        # An overseas unit filed under its sovereign: its HASC prefix names the place it is.
        if hasc != code and hasc in place_codes:
            code = hasc
        if code not in place_codes:
            unknown[code] = unknown.get(code, 0) + 1
            continue
        polys = g["coordinates"] if g["type"] == "MultiPolygon" else [g["coordinates"]]
        if g["type"] not in ("Polygon", "MultiPolygon"):
            raise BuildError(f"{rid}: geometry {g['type']}")
        name = p.get("name_en") or p.get("name") or p.get("gn_name") or p.get("woe_name")
        if not name:
            unknown["unnamed " + code] = unknown.get("unnamed " + code, 0) + 1
            continue
        names = {}
        for lg in LANGS:
            v = p.get(f"name_{lg}")
            if v and v != name:
                names[lg] = v
        try:
            label = (float(p["longitude"]), float(p["latitude"]))
        except (KeyError, TypeError, ValueError):
            raise BuildError(f"{rid}: no label point")
        regions.append({"id": rid, "code": code, "name": name, "names": names,
                        "polys": polys, "label": label})
    regions.sort(key=lambda r: r["id"])
    return regions, unknown


def assign_cells(regions, land):
    """Scan-line even-odd fill. land: set of cell ids (row*NCOL+col). Returns {cell: region idx}.

    A cell belongs to the polygon when its centre is inside; edges are half-open in latitude and
    in longitude so a centre exactly on a shared border is claimed once, by the first region.
    """
    owner = {}
    for idx, reg in enumerate(regions):
        for rings in reg["polys"]:
            rows = {}
            for ring in rings:
                n = len(ring)
                for k in range(n - 1 if ring[0] == ring[-1] else n):
                    x1, y1 = ring[k]
                    x2, y2 = ring[(k + 1) % n]
                    if y1 == y2:
                        continue
                    if y1 > y2:
                        x1, y1, x2, y2 = x2, y2, x1, y1
                    j = max(0, math.ceil((y1 - LAT0) / STEP))
                    slope = (x2 - x1) / (y2 - y1)
                    while j < NROW and LAT0 + j * STEP < y2:
                        rows.setdefault(j, []).append(x1 + (LAT0 + j * STEP - y1) * slope)
                        j += 1
            for j, xs in rows.items():
                xs.sort()
                for a in range(0, len(xs) - 1, 2):
                    lo = max(0, math.ceil((xs[a] - LON0) / STEP))
                    hi = min(NCOL - 1, math.ceil((xs[a + 1] - LON0) / STEP) - 1)
                    base = j * NCOL
                    for i in range(lo, hi + 1):
                        c = base + i
                        if c in land:
                            owner.setdefault(c, idx)
    return owner


def nearest_cell(label, land_by_row):
    """Land cell closest to a lon/lat (planar, longitude scaled by cos latitude)."""
    lon, lat = label
    j0 = min(NROW - 1, max(0, int((lat - LAT0) / STEP + 0.5)))
    i0 = int((lon - LON0) / STEP + 0.5) % NCOL
    k = math.cos(math.radians(lat))
    best, bestd = None, None
    radius = 1
    while radius <= NROW:
        for j in range(max(0, j0 - radius), min(NROW, j0 + radius + 1)):
            for i in land_by_row.get(j, ()):
                di = min(abs(i - i0), NCOL - abs(i - i0))
                if di > radius * 2 + 2:
                    continue
                d = ((j - j0) ** 2 + (di * k) ** 2)
                if bestd is None or d < bestd or (d == bestd and j * NCOL + i < best):
                    best, bestd = j * NCOL + i, d
        if best is not None and (bestd ** 0.5) <= radius:
            return best
        radius *= 2
    raise BuildError(f"no land cell anywhere near {label}")


# ---- CRU grid -----------------------------------------------------------------------------

def read_mask(lines):
    """Land mask from the first month of a tmp file: cells that are not -999."""
    land = set()
    for j in range(NROW):
        toks = next(lines).split()
        if len(toks) != NCOL:
            raise BuildError(f"grid row with {len(toks)} columns")
        for i, t in enumerate(toks):
            if t != "-999":
                land.add(j * NCOL + i)
    return land


def accumulate(lines, need_by_row, acc, name):
    """Add one decade file to acc[cell] = [12 sums] (values as stored: tmp in 0.1 C, pre in 0.1 mm).

    120 months x 360 rows of 720 integers, south-first. A -999 in a cell we need is an error.
    """
    n = 0
    for line in lines:
        j = n % NROW
        m = (n // NROW) % 12
        n += 1
        cols = need_by_row.get(j)
        if not cols:
            continue
        toks = line.split()
        if len(toks) != NCOL:
            raise BuildError(f"{name}: row {n} has {len(toks)} columns")
        base = j * NCOL
        for i in cols:
            v = int(toks[i])
            if v <= -990:
                raise BuildError(f"{name}: missing value in a land cell (row {j}, col {i}, line {n})")
            acc[base + i][m] += v
    if n != 120 * NROW:
        raise BuildError(f"{name}: {n} lines, expected {120 * NROW}")


def open_grid(base, var, period, cru_dir, version):
    fname = f"cru_ts{version}.{period}.{var}.dat.gz"
    if cru_dir:
        path = os.path.join(cru_dir, fname)
        try:
            raw = open(path, "rb")
        except OSError as e:
            raise BuildError(f"cannot open {path}: {e}")
    else:
        raw = http_open(base + f"{var}/" + fname)
    return gzip.open(raw, "rt", encoding="ascii", newline="")


# ---- aggregation and the spread measure ---------------------------------------------------

def cell_lat(cell):
    return LAT0 + (cell // NCOL) * STEP


def region_values(cells, acc_t, acc_p):
    """cos(lat)-weighted mean per calendar month: (t in 0.1 C as float, p in mm as float)."""
    wsum = 0.0
    t, p = [0.0] * 12, [0.0] * 12
    for c in cells:
        w = math.cos(math.radians(cell_lat(c)))
        wsum += w
        for m in range(12):
            t[m] += w * acc_t[c][m]
            p[m] += w * acc_p[c][m]
    d = wsum * YEARS
    return [v / d for v in t], [v / d / 10.0 for v in p]


def spread(regs):
    """The country's regional spread: dict of n, dT, dP, dS (see THRESHOLDS).

    regs: [{"t": 12 values in 0.1 C, "p": 12 mm, "cells": n, "nearest": bool}]. Regions below
    MIN_CELLS cell centres (and every nearest-flagged one) are not measured.
    """
    use = [r for r in regs if not r["nearest"] and r["cells"] >= MIN_CELLS]
    out = {"n": len(use), "dT": 0.0, "dP": 1.0, "dS": 0.0}
    if len(use) < MIN_REGIONS:
        return out
    ta = [sum(r["t"]) / 12 / 10 for r in use]
    out["dT"] = round(max(ta) - min(ta), 1)
    wet = [(sum(r["p"]), r) for r in use if sum(r["p"]) >= WET_FLOOR_MM]
    if len(wet) >= 2:
        out["dP"] = round(max(a for a, _ in wet) / min(a for a, _ in wet), 2)
        share = [[x / a for x in r["p"]] for a, r in wet]
        out["dS"] = round(max(0.5 * sum(abs(x - y) for x, y in zip(s, u))
                              for s in share for u in share), 2)
    return out


def qualifies(sp):
    return sp["n"] >= MIN_REGIONS and (
        sp["dT"] >= THRESHOLDS["dT"] or sp["dP"] >= THRESHOLDS["dP"] or sp["dS"] >= THRESHOLDS["dS"])


def check_against_country(code, regs_cells, acc_t, acc_p, country):
    """Cell-weighted mean of all the country's cells against climate.json. Raises on a miss."""
    cells = [c for cs in regs_cells for c in cs]
    t, p = region_values(cells, acc_t, acc_p)
    ta, pa = sum(t) / 12 / 10, sum(p)
    ct, cp = sum(country["t"]) / 12 / 10, sum(country["p"])
    if abs(ta - ct) > TOL_T_ANNUAL:
        raise BuildError(f"{code}: regions average {ta:.1f} C, climate.json {ct:.1f} C")
    if abs(pa - cp) > max(TOL_P_REL * cp, TOL_P_ABS):
        raise BuildError(f"{code}: regions average {pa:.0f} mm, climate.json {cp:.0f} mm")


def sanity_doc(doc):
    for code, c in doc["countries"].items():
        names = [r["name"] for r in c["regions"]]
        if names != sorted(names):
            raise BuildError(f"{code}: regions not sorted by name")
        ids = [r["id"] for r in c["regions"]]
        if len(set(ids)) != len(ids):
            raise BuildError(f"{code}: duplicate region ids")
        for r in c["regions"]:
            if len(r["t"]) != 12 or len(r["p"]) != 12:
                raise BuildError(f"{r['id']}: not 12 months")
            if not all(-600 <= v <= 450 for v in r["t"]):
                raise BuildError(f"{r['id']}: temperature out of range {r['t']}")
            if not all(0 <= v <= 3000 for v in r["p"]):
                raise BuildError(f"{r['id']}: precipitation out of range {r['p']}")
            if sum(r["p"]) == 0 and sum(r["t"]) == 0:
                raise BuildError(f"{r['id']}: all zeros")
    missing = [c for c in REQUIRED if c not in doc["countries"]]
    if missing:
        raise BuildError(f"required countries have no regions (join or grid broken?): {missing}")


# ---- build ----------------------------------------------------------------------------------

def compute(regions, land, readers, log=print):
    """Everything between the parsed inputs and the document body.

    readers: [(name, var, open_lines)], the six decade files. Returns (cells per region idx,
    nearest flags, acc_t, acc_p, owner).
    """
    owner = assign_cells(regions, land)
    members = [[] for _ in regions]
    for c in sorted(owner):
        members[owner[c]].append(c)
    land_by_row = {}
    for c in sorted(land):
        land_by_row.setdefault(c // NCOL, []).append(c % NCOL)
    nearest = [False] * len(regions)
    for k, reg in enumerate(regions):
        if not members[k]:
            members[k] = [nearest_cell(reg["label"], land_by_row)]
            nearest[k] = True
    need = {c for ms in members for c in ms}
    need_by_row = {}
    for c in sorted(need):
        need_by_row.setdefault(c // NCOL, []).append(c % NCOL)
    acc = {"tmp": {c: [0] * 12 for c in need}, "pre": {c: [0] * 12 for c in need}}
    for name, var, opener in readers:
        accumulate(opener(), need_by_row, acc[var], name)
    return members, nearest, acc["tmp"], acc["pre"], owner


def build(places, climate, regions_geo, land, readers, version, as_of, base_url, log=print):
    """Returns (document, report lines). Raises BuildError; never writes anything."""
    place_codes = {p["code"] for p in places}
    regions, unknown = load_regions(regions_geo, place_codes)
    if len(regions) < MIN_UNITS:
        raise BuildError(f"only {len(regions)} admin-1 units (need {MIN_UNITS}): wrong or truncated file")
    members, nearest, acc_t, acc_p, owner = compute(regions, land, readers, log)

    covered = sum(1 for c in land if c in owner) / len(land)
    if covered < MIN_COVERAGE:
        raise BuildError(f"only {covered:.0%} of land cells fall inside a region (need {MIN_COVERAGE:.0%})")

    by_country = {}
    for k, reg in enumerate(regions):
        t, p = region_values(members[k], acc_t, acc_p)
        by_country.setdefault(reg["code"], []).append({
            "id": reg["id"], "name": reg["name"], "names": reg["names"],
            "t": [int(round(v)) for v in t], "p": [int(round(v)) for v in p],
            "cells": len(members[k]), "nearest": nearest[k], "_cells": members[k]})
    out, stats, excluded, disagree = {}, {}, {}, {}
    for code in sorted(by_country):
        regs = by_country[code]
        sp = spread(regs)
        stats[code] = sp
        if not qualifies(sp):
            excluded[code] = sp
            continue
        if code not in climate["places"]:
            raise BuildError(f"{code} qualifies but climate.json has no country row")
        try:
            check_against_country(code, [r["_cells"] for r in regs if not r["nearest"]],
                                  acc_t, acc_p, climate["places"][code])
        except BuildError as e:
            # One upstream anomaly (Nepal: CRU-CY 9.9 C, its own grid 15 C) must not stop an
            # unattended refresh, but the country is not shipped either, and a systematic
            # disagreement (several countries, or one we are required to have) fails the run.
            disagree[code] = str(e)
            continue
        rows = []
        for r in sorted(regs, key=lambda r: (r["name"], r["id"])):
            row = {"id": r["id"], "name": r["name"]}
            if r["names"]:
                row["names"] = r["names"]
            row["t"], row["p"] = r["t"], r["p"]
            if r["nearest"]:
                row["flags"] = ["nearest"]
            rows.append(row)
        out[code] = {"default": "country", "spread": {k: sp[k] for k in ("dT", "dP", "dS")},
                     "regions": rows}
    if len(disagree) > MAX_DISAGREE or any(c in disagree for c in REQUIRED):
        raise BuildError("regions disagree with climate.json: " + "; ".join(disagree.values()))
    doc = {
        "schema": SCHEMA,
        "asOf": as_of,
        "source": {
            "name": "CRU TS", "version": version, "url": base_url,
            "period": "1991-2020",
            "regions": f"Natural Earth {NE_TAG} ne_10m_admin_1_states_provinces (public domain)",
            "variables": {"t": "mean temperature, tenths of a degree Celsius, January to December",
                          "p": "precipitation, millimetres per month, January to December"},
            "method": "land grid cells (0.5 degree) whose centre lies inside the admin-1 polygon, "
                      "cos(latitude)-weighted mean; flag nearest = no cell centre inside, value of "
                      "the nearest land cell",
        },
        "attribution": "Climatic Research Unit, University of East Anglia",
        "licence": "Open Database License (database), Database Contents License (contents); "
                   "region boundaries Natural Earth, public domain",
        "citation": "Harris, I., Osborn, T.J., Jones, P., Lister, D. (2020) Version 4 of the CRU TS "
                    "monthly high-resolution gridded multivariate climate dataset. Sci Data 7, 109.",
        "default": "Each country keeps its country-level row in climate.json as the default selection; "
                   "regions are an optional refinement for the countries listed here.",
        "thresholds": {**THRESHOLDS, "minCells": MIN_CELLS, "minRegions": MIN_REGIONS,
                       "wetFloorMm": WET_FLOOR_MM},
        "countries": out,
    }
    sanity_doc(doc)
    n_reg = sum(len(c["regions"]) for c in out.values())
    report = [
        f"CRU TS v{version} grid (built {as_of}), 1991-2020; Natural Earth {NE_TAG} admin-1",
        f"admin-1 units: {len(regions)}; land cells {len(land)}, inside a region {covered:.1%}",
        f"countries with regions: {len(out)} ({n_reg} regions), excluded after measuring: {len(excluded)}",
        "included (dT C, dP ratio, dS): " + " ".join(
            f"{c}:{stats[c]['dT']}/{stats[c]['dP']}/{stats[c]['dS']}" for c in out),
        f"nearest-cell regions in output: {sum(1 for c in out.values() for r in c['regions'] if 'flags' in r)}",
    ]
    for msg in disagree.values():
        report.append(f"WARNING left out, disagrees with climate.json: {msg}")
    if unknown:
        report.append("WARNING admin-1 units with no matching place (dropped): "
                      + " ".join(f"{k}x{v}" for k, v in sorted(unknown.items())))
    near = [c for c in out if any("flags" in r for r in out[c]["regions"])]
    if near:
        report.append("nearest-flagged regions in: " + " ".join(near))
    return doc, report


def serialise(doc):
    return json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n"


def write_atomic(path, text):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    os.replace(tmp, path)


def main(argv=None):
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.normpath(os.path.join(here, "..", "..", ".."))
    assets = os.path.join(root, "app/src/main/assets")
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", default=os.path.join(assets, "climate_regions.json"))
    ap.add_argument("--places", default=os.path.join(assets, "places.json"))
    ap.add_argument("--climate", default=os.path.join(assets, "climate.json"))
    ap.add_argument("--cru-dir", help="directory with the six cru_ts*.dat.gz files (offline)")
    ap.add_argument("--admin1", help="local ne_10m_admin_1_states_provinces.geojson (offline)")
    ap.add_argument("--version", default=None, help="CRU version for --cru-dir, e.g. 4.10")
    ap.add_argument("--as-of", default=None, help="date for --cru-dir (otherwise from the CRU dir)")
    args = ap.parse_args(argv)
    t0 = time.time()
    try:
        with open(args.places, encoding="utf-8") as f:
            places = json.load(f)
        with open(args.climate, encoding="utf-8") as f:
            climate = json.load(f)
        if args.cru_dir:
            version, as_of, base = args.version or "4.10", args.as_of, ROOT_URL
            if not as_of:
                raise BuildError("--cru-dir needs --as-of")
        else:
            version, stamp, base = discover()
            as_of = stamp_to_date(stamp)
        if args.admin1:
            with open(args.admin1, encoding="utf-8") as f:
                geo = json.load(f)
        else:
            geo = json.loads(http_text(NE_URL))
        readers = []
        for var in ("tmp", "pre"):
            for per in PERIODS:
                def opener(var=var, per=per):
                    return open_grid(base, var, per, args.cru_dir, version)
                readers.append((f"{var}.{per}", var, opener))
        land = read_mask(open_grid(base, "tmp", PERIODS[0], args.cru_dir, version))
        doc, report = build(places, climate, geo, land, readers, version, as_of, base)
        text = serialise(doc)
        if len(text.encode("utf-8")) > MAX_BYTES:
            raise BuildError(f"output is {len(text)} bytes, over the {MAX_BYTES} cap")
    except (BuildError, OSError, ValueError, KeyError, EOFError) as e:
        print(f"climate regions build FAILED, nothing written: {e}", file=sys.stderr)
        return 1
    for line in report:
        print(line)
    write_atomic(args.out, text)
    print(f"wrote {args.out} ({len(text.encode('utf-8'))} bytes) in {time.time() - t0:.0f} s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
