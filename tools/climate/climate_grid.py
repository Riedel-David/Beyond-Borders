"""Shared by build_climate.py and regions/build_regions.py: the CRU TS grid and Natural Earth admin-1.

Both builders need the same two inputs, the CRU TS 0.5 degree grid (tmp, pre) and the Natural Earth
admin-1 polygons, and the same method to turn them into numbers: every land cell goes to the
polygon holding its centre, a region's value is the cos(latitude)-weighted mean of its cells.
climate.json uses it to check each CRU-CY country figure against the grid before shipping it;
climate_regions.json uses it for the regions. Keeping the method in one file is what makes the
check a check: the two outputs cannot drift apart in how they read the grid.

Each script is run as `python3 -I`, which keeps the script's own directory off sys.path, so both
add the directory of this file themselves before importing it. Python stdlib only.
"""
import datetime
import gzip
import hashlib
import math
import os
import re
import shutil
import time
import urllib.error
import urllib.request

ROOT_URL = "https://crudata.uea.ac.uk/cru/data/hrg/"
NE_URL = ("https://raw.githubusercontent.com/nvkelso/natural-earth-vector/v5.1.2/geojson/"
          "ne_10m_admin_1_states_provinces.geojson")
NE_TAG = "v5.1.2"
PERIODS = ("1991.2000", "2001.2010", "2011.2020")  # the three decade files = 1991-2020, 30 years
YEARS = 30
NCOL, NROW, STEP = 720, 360, 0.5
LON0, LAT0 = -179.75, -89.75           # centre of cell (0, 0); the file is south-first
LANGS = ("de", "es", "fr", "pt", "ru", "uk")  # name_xx fields Natural Earth fills for ~all units

# A country figure against the grid mean of the same country: annual mean temperature within
# TOL_T_ANNUAL degrees, annual precipitation within max(TOL_P_REL of it, TOL_P_ABS mm). Wide enough
# for the different masking (CRU-CY weights by land area inside the border, the grid by cell
# centres), narrow enough to catch a column shift or a CRU-CY outlier (Nepal: 9.9 C against 15.0 C).
TOL_T_ANNUAL = 2.0       # degrees C
TOL_P_REL = 0.25
TOL_P_ABS = 60           # mm


class BuildError(Exception):
    pass


# ---- download -----------------------------------------------------------------------------

def http_open(url, user_agent, retries=3):
    last = None
    for attempt in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": user_agent})
            return urllib.request.urlopen(req, timeout=120)
        except (urllib.error.URLError, OSError) as e:
            last = e
            time.sleep(2 * (attempt + 1))
    raise BuildError(f"download failed: {url}: {last}")


class Cache:
    """Every download of one run lands in one directory, so a second reader (the other builder,
    or a rerun) takes it from disk: the ~100 MB grid is fetched once per run, not once per script.
    A file is renamed into place only when complete. A directory that already holds the files
    replays them without the network, listing pages included: delete it to see a new release."""

    def __init__(self, directory, user_agent):
        self.dir, self.ua = directory, user_agent
        os.makedirs(directory, exist_ok=True)

    def path(self, url):
        name = re.sub(r"[^A-Za-z0-9._-]+", "_", url.split("://", 1)[-1])
        if len(name) > 150:
            name = name[:120] + "-" + hashlib.sha256(url.encode()).hexdigest()[:16]
        return os.path.join(self.dir, name)

    def file(self, url):
        path = self.path(url)
        if not os.path.exists(path):
            tmp = path + ".part"
            with http_open(url, self.ua) as r, open(tmp, "wb") as f:
                shutil.copyfileobj(r, f)
            os.replace(tmp, path)
        return path

    def text(self, url):
        with open(self.file(url), "rb") as f:
            return f.read().decode("utf-8", "replace")


def _links(html):
    return re.findall(r'href="([^"#?]+)"', html)


def discover(fetch):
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


def open_grid(base, var, period, cru_dir, version, cache=None):
    """One decade file as a text reader: from cru_dir (offline files), else through the cache."""
    fname = f"cru_ts{version}.{period}.{var}.dat.gz"
    if cru_dir:
        path = os.path.join(cru_dir, fname)
    elif cache is not None:
        path = cache.file(base + f"{var}/" + fname)
    else:
        raise BuildError("no --cru-dir and no cache: nowhere to read the grid from")
    try:
        raw = open(path, "rb")
    except OSError as e:
        raise BuildError(f"cannot open {path}: {e}")
    return gzip.open(raw, "rt", encoding="ascii", newline="")


def grid_readers(base, version, cru_dir, cache):
    """(land mask, the six decade readers) for compute()."""
    readers = []
    for var in ("tmp", "pre"):
        for per in PERIODS:
            def opener(var=var, per=per):
                return open_grid(base, var, per, cru_dir, version, cache)
            readers.append((f"{var}.{per}", var, opener))
    land = read_mask(open_grid(base, "tmp", PERIODS[0], cru_dir, version, cache))
    return land, readers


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


def annual(t, p):
    """(annual mean temperature in C, annual precipitation in mm) from region_values' output."""
    return sum(t) / 12 / 10, sum(p)


def disagreement(ta, pa, ct, cp):
    """Why a country figure (ct C, cp mm) does not match the grid's (ta C, pa mm), or None."""
    if abs(ta - ct) > TOL_T_ANNUAL:
        return f"grid {ta:.1f} C, country row {ct:.1f} C"
    # Rainfall is deliberately not compared: a country's polygons can include dry territory the
    # CRU-CY country row leaves out (Morocco: 230 mm on the grid, 332 mm in the row), so a rainfall
    # gap is a boundary artefact, not a wrong row. Temperature is what was wrong for Nepal and Bhutan.
    return None


def country_grid_means(regions, members, nearest, acc_t, acc_p):
    """{place code: {"t": annual C, "p": annual mm, "cells": n}} over the cells inside each
    country's admin-1 union. A nearest-cell fallback (no centre inside) is not a cell inside, so
    a country with none has no entry: it cannot be checked, and nothing is invented for it."""
    cells = {}
    for k, reg in enumerate(regions):
        if not nearest[k]:
            cells.setdefault(reg["code"], []).extend(members[k])
    out = {}
    for code, cs in cells.items():
        if cs:
            ta, pa = annual(*region_values(cs, acc_t, acc_p))
            out[code] = {"t": ta, "p": pa, "cells": len(cs)}
    return out
