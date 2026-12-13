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
even-odd fill, the first region in adm1_code order wins on a shared edge). A unit's value is the
cos(latitude)-weighted mean of its cells, per calendar month. A unit that contains no cell
centre (islands, slivers) takes its nearest land cell for its own curve, but weighs next to nothing
when units are merged into zones; nothing is invented. Overseas units that Natural Earth files under their sovereign (Guyane under France) go
to the territory's own place via the HASC prefix, so France keeps only metropolitan regions.

Admin-1 units are an intermediate: the file the app reads holds two to four climate zones per
country, not the units (Thailand's 77 provinces become North / Central / South). Neighbouring units
are merged by similarity of their monthly curves (zones.py), each zone is valued from its own cells,
named by where it lies, and carries a simplified outline for the app's mini map.

Which countries get zones is decided by the data (see spread() and THRESHOLDS below), not a
list. Fails closed like build_climate.py: any download, structure or sanity failure writes
nothing and exits non-zero. Python stdlib only; about 3 minutes on a laptop.

    python3 -I tools/climate/regions/build_regions.py
    python3 -I tools/climate/regions/build_regions.py --cru-dir D --admin1 F   # offline files
"""
import argparse
import json
import os
import math
import sys
import tempfile
import time

# python3 -I leaves this script's own directory off sys.path, and the shared module sits one up.
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import zones as zn  # noqa: E402
from climate_grid import (  # noqa: E402
    BuildError, Cache, LANGS, LAT0, LON0, NCOL, NE_TAG, NE_URL, NROW, PERIODS, STEP, ROOT_URL, TOL_P_ABS, TOL_P_REL, TOL_T_ANNUAL, YEARS,
    accumulate, assign_cells, cell_lat, compute, discover, disagreement, grid_readers, load_regions,
    nearest_cell, open_grid, read_mask, region_values, stamp_to_date, annual)

USER_AGENT = "BeyondBorders-climate-regions (+https://github.com/Riedel-David/Beyond-Borders)"
SCHEMA = 2
LICENCE_URI = {"ODbL": "https://opendatacommons.org/licenses/odbl/1-0/",
               "DbCL": "https://opendatacommons.org/licenses/dbcl/1-0/"}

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
# match CRU-CY's own country figure, within the tolerances in climate_grid (TOL_*).
MAX_DISAGREE = 3         # countries allowed to fail that check (reported, left out); more = broken run
MIN_COVERAGE = 0.85      # share of land cells that must land in some region
MAX_BYTES = 400_000
MIN_UNITS = 3000         # 4577 named admin-1 units today; fewer means a wrong or truncated file
# Countries the feature was asked for; the build fails if the data stops qualifying one of them
# (a broken join or a shifted grid would show up here first). Not what decides inclusion.
REQUIRED = ("TH", "VN", "CL", "US", "RU", "BR", "AU", "IN", "CN", "ID", "MX", "CA", "ZA", "KE", "MY")


# ---- aggregation and the spread measure ---------------------------------------------------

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
    ta, pa = annual(*region_values(cells, acc_t, acc_p))
    ct, cp = sum(country["t"]) / 12 / 10, sum(country["p"])
    why = disagreement(ta, pa, ct, cp)
    if why:
        raise BuildError(f"{code}: regions average {why.replace('grid', 'regions').replace('country row', 'climate.json')}")


def sanity_doc(doc):
    for code, c in doc["countries"].items():
        zs = c["zones"]
        if not 2 <= len(zs) <= zn.MAX_ZONES:
            raise BuildError(f"{code}: {len(zs)} zones")
        ids = [z["id"] for z in zs]
        if len(set(ids)) != len(ids) or ids != sorted(ids, key=zn.ORDER.index):
            raise BuildError(f"{code}: zone ids duplicated or out of order: {ids}")
        w, h = c["box"]
        if not (0 < w <= zn.BOX and 0 < h <= zn.BOX and max(w, h) == zn.BOX):
            raise BuildError(f"{code}: bad box {c['box']}")
        # A zone made only of islets can come out of the simplifier with nothing to draw; the chip
        # still works, but a country that draws nothing at all is a broken join.
        if not any(z["rings"] for z in zs):
            raise BuildError(f"{code}: no zone has an outline")
        for z in zs:
            where = f"{code}/{z['id']}"
            if len(z["t"]) != 12 or len(z["p"]) != 12:
                raise BuildError(f"{where}: not 12 months")
            if not all(-600 <= v <= 450 for v in z["t"]):
                raise BuildError(f"{where}: temperature out of range {z['t']}")
            if not all(0 <= v <= 3000 for v in z["p"]):
                raise BuildError(f"{where}: precipitation out of range {z['p']}")
            if sum(z["p"]) == 0 and sum(z["t"]) == 0:
                raise BuildError(f"{where}: all zeros")
            for ring in z["rings"]:
                if len(ring) < 6 or len(ring) % 2 or not all(0 <= v <= zn.BOX for v in ring):
                    raise BuildError(f"{where}: bad outline ring")


# Zones are worth offering when two of them differ by this much in some month (a traveller can feel
# 3 C, or rain that is 50 mm and 30 percent apart). The unit-level qualifies() above is a statement
# about spread across many units and is too blunt for a handful of averaged zones.
ZONE_DT = 3.0
ZONE_DP_MM = 50
ZONE_DP_REL = 0.3


def zone_gaps(rows):
    """(largest monthly temperature gap in C, largest qualifying monthly rain gap in mm) between any two zones.

    The rain gap counts only months where it is also at least ZONE_DP_REL of the wetter zone's
    figure, so 60 mm against 1500 mm of a monsoon month is not a difference."""
    dt, dp = 0.0, 0
    for a in rows:
        for b in rows:
            for m in range(12):
                dt = max(dt, abs(a["t"][m] - b["t"][m]) / 10.0)
                d = abs(a["p"][m] - b["p"][m])
                top = max(a["p"][m], b["p"][m])
                if top and d >= ZONE_DP_REL * top:
                    dp = max(dp, d)
    return dt, dp


def zones_differ(rows):
    dt, dp = zone_gaps(rows)
    return dt >= ZONE_DT or dp >= ZONE_DP_MM


def make_zones(regs, regions, acc_t, acc_p, gaps=None):
    """{"box": [w, h], "zones": [...]} for one country's units, or None when fewer than two zones remain.

    A zone's value is the cos-latitude weighted mean of the cells of its units (the same weighting as
    a unit's own), not an average of averages. Zones must still qualify() as a set, so a country is
    only offered a choice when the choice changes the answer.
    """
    units = []
    for r in regs:
        reg = regions[r["_k"]]
        units.append({"polys": reg["polys"], "label": reg["label"], "t": r["t"], "p": r["p"],
                      # A unit with no cell of its own (an islet) carries a nearest cell's numbers, not
                      # its own climate: it weighs next to nothing, so it joins a neighbouring zone
                      # and can never be a zone, or pull one's value, by itself.
                      "w": 1e-6 if r["nearest"] else sum(math.cos(math.radians(cell_lat(c))) for c in r["_cells"])})
    adj = zn.adjacency(units)
    zn.significant_parts(units)
    fr = zn.frame(units)

    def inside(x, y):
        return -0.05 * zn.BOX <= x <= 1.05 * zn.BOX and -0.05 * zn.BOX <= y <= 1.05 * zn.BOX

    def cell_xy(i):
        # Cells outside the drawn frame (Hawaii in the US) would move the country's centre.
        out = []
        for c in ([] if regs[i]["nearest"] else regs[i]["_cells"]):
            x, y = zn.project((LON0 + (c % NCOL) * STEP, cell_lat(c)), fr)
            if inside(x, y):
                out.append((x, -y))
        return out

    def fallback_xy(i):
        x, y = zn.project(units[i]["label"], fr)
        return (x, -y)
    # Fewer zones until every one has a compass name that fits where it is: four zones along
    # Chile would need a "West" that is not there, and three are what the country reads as.
    def zone_row(g):
        real = [c for i in g if not regs[i]["nearest"] for c in regs[i]["_cells"]]
        cells = real or [c for i in g for c in regs[i]["_cells"]]
        t, p = region_values(cells, acc_t, acc_p)
        return {"t": [int(round(v)) for v in t], "p": [int(round(v)) for v in p],
                "cells": len(real), "nearest": not real, "units": len(g), "_g": g}

    def merge_alike(groups):
        """Join neighbouring zones that do not differ by the zones_differ() yardstick, the least different first."""
        groups = [list(g) for g in groups]
        while len(groups) > 1:
            rs = [zone_row(g) for g in groups]
            best = None
            for a in range(len(groups)):
                for b in range(a + 1, len(groups)):
                    if any(j in adj[i] for i in groups[a] for j in groups[b]) and not zones_differ([rs[a], rs[b]]):
                        dt, dp = zone_gaps([rs[a], rs[b]])
                        score = (dt / ZONE_DT + dp / ZONE_DP_MM, a, b)
                        best = min(best, score) if best else score
            if not best:
                break
            _, a, b = best
            groups[a] += groups.pop(b)
        return groups

    for k in range(zn.MAX_ZONES, 1, -1):
        groups = merge_alike(zn.cluster(units, adj, k))
        if len(groups) < 2:
            break
        labels, worst = zn.assign_names(zn.centre_offsets(groups, cell_xy, fallback_xy),
                                        [sum(units[i]["w"] for i in g) for g in groups])
        if worst <= zn.NAME_FIT or len(groups) == 2:
            break
    rows = [zone_row(g) for g in groups]
    if gaps is not None:
        gaps[:] = zone_gaps(rows) if len(rows) > 1 else (0.0, 0)
    if len(rows) < 2 or not zones_differ(rows):
        return None

    for row, lab in zip(rows, labels):
        row["id"] = lab
    out = []
    for row in sorted(rows, key=lambda r: zn.ORDER.index(r["id"])):
        lab = row["id"]
        out.append({"id": lab, "name": zn.NAMES["en"][lab],
                    "names": {lg: zn.NAMES[lg][lab] for lg in LANGS},
                    "t": row["t"], "p": row["p"], "units": row["units"],
                    "rings": zn.outline(units, row["_g"], fr)})
    return {"box": [fr["w"], fr["h"]], "zones": out}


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
            "cells": len(members[k]), "nearest": nearest[k], "_cells": members[k], "_k": k})
    out, stats, excluded, disagree, no_row = {}, {}, {}, {}, {}
    zone_gap = {}    # code -> (max temperature gap C, max rain gap mm) between its zones
    collapsed = []   # qualified on their units, but zoning left fewer than two zones that differ
    for code in sorted(by_country):
        regs = by_country[code]
        sp = spread(regs)
        stats[code] = sp
        if not qualifies(sp):
            excluded[code] = sp
            continue
        if code not in climate["places"]:
            # No country row to default to: CRU-CY has no file for it, or build_climate.py dropped
            # it because its figure disagrees with this very grid (Nepal). Regions would have
            # nothing to refine, and the app shows no weather section for the country.
            no_row[code] = f"{code}: no country row in climate.json"
            continue
        try:
            check_against_country(code, [r["_cells"] for r in regs if not r["nearest"]],
                                  acc_t, acc_p, climate["places"][code])
        except BuildError as e:
            # One upstream anomaly (Nepal: CRU-CY 9.9 C, its own grid 15 C) must not stop an
            # unattended refresh, but the country is not shipped either, and a systematic
            # disagreement (several countries, or one we are required to have) fails the run.
            disagree[code] = str(e)
            continue
        gaps = [0.0, 0]
        zs = make_zones(regs, regions, acc_t, acc_p, gaps)
        zone_gap[code] = tuple(gaps)
        if zs is None:
            collapsed.append(code)
            # The units differ, but no two contiguous groups of them differ enough to be worth
            # a picker: the country keeps its single row.
            excluded[code] = sp
            continue
        out[code] = {"default": "country", "spread": {k: sp[k] for k in ("dT", "dP", "dS")}, **zs}
    lost = [c for c in REQUIRED if c not in out and c not in no_row and c not in disagree]
    if lost:
        raise BuildError(f"required countries have no zones (zoning step: units qualified={[c for c in lost if c in collapsed]}, "
                         f"units did not qualify={[c for c in lost if c not in collapsed]}): {lost}")
    gone = [c for c in REQUIRED if c in no_row]
    if gone:
        raise BuildError(f"required countries have no country row in climate.json: {gone}")
    if len(disagree) > MAX_DISAGREE or any(c in disagree for c in REQUIRED):
        raise BuildError("regions disagree with climate.json: " + "; ".join(disagree.values()))
    doc = {
        "schema": SCHEMA,
        "asOf": as_of,
        "source": {
            "name": "CRU TS", "version": version, "url": base_url,
            "period": "1991-2020",
            "regions": f"Natural Earth {NE_TAG} ne_10m_admin_1_states_provinces (public domain), "
                       "the boundaries the zones are merged from and outlined with",
            "variables": {"t": "mean temperature, tenths of a degree Celsius, January to December",
                          "p": "precipitation, millimetres per month, January to December"},
            "method": "land grid cells (0.5 degree) are assigned to the admin-1 polygon holding their "
                      "centre; admin-1 units are merged into climate zones (see zoning) and a zone's value "
                      "is the cos(latitude)-weighted mean of the cells of its units",
        },
        "attribution": "Climatic Research Unit, University of East Anglia. This file is a derivative "
                       "database of CRU TS data made available under the Open Database License 1.0; "
                       "share-alike applies to the database and to any derivative database.",
        "licence": "Open Database License (database), Database Contents License (contents); "
                   "region boundaries Natural Earth, public domain",
        "licenceUri": dict(LICENCE_URI),
        "citation": "Harris, I., Osborn, T.J., Jones, P., Lister, D. (2020) Version 4 of the CRU TS "
                    "monthly high-resolution gridded multivariate climate dataset. Sci Data 7, 109.",
        "default": "Each country keeps its country-level row in climate.json as the default selection; "
                   "zones are an optional refinement for the countries listed here.",
        "zoning": {"method": "admin-1 units merged across shared borders by Ward linkage on the twelve monthly "
                             "temperatures and precipitations, two to four zones, named by compass position; "
                             "a zone's value is the cos(latitude)-weighted mean of its cells",
                   "outline": "union of the zone's units, Douglas-Peucker simplified, integers 0..1000 on the "
                              "longer side, even-odd rings; box = [width, height]"},
        "thresholds": {**THRESHOLDS, "minCells": MIN_CELLS, "minRegions": MIN_REGIONS,
                       "wetFloorMm": WET_FLOOR_MM},
        "countries": out,
    }
    sanity_doc(doc)
    n_reg = sum(len(c["zones"]) for c in out.values())
    report = [
        f"CRU TS v{version} grid (built {as_of}), 1991-2020; Natural Earth {NE_TAG} admin-1",
        f"admin-1 units: {len(regions)}; land cells {len(land)}, inside a region {covered:.1%}",
        f"countries with zones: {len(out)} ({n_reg} zones), excluded after measuring: {len(excluded)}",
        "included (dT C, dP ratio, dS): " + " ".join(
            f"{c}:{stats[c]['dT']}/{stats[c]['dP']}/{stats[c]['dS']}" for c in out),
        "zones per country: " + " ".join(f"{c}:{len(out[c]['zones'])}" for c in out),
    ]
    if collapsed:
        report.append("left out, units qualified but the zones do not differ enough (max dT C/dP mm): "
                      + " ".join(f"{c}:{zone_gap[c][0]:.1f}/{zone_gap[c][1]}" for c in sorted(collapsed)))
    report.append("kept (max zone dT C/dP mm): " + " ".join(f"{c}:{zone_gap[c][0]:.1f}/{zone_gap[c][1]}" for c in out))
    for msg in no_row.values():
        report.append(f"WARNING left out, qualifies for regions but has no country row: {msg}")
    for msg in disagree.values():
        report.append(f"WARNING left out, disagrees with climate.json: {msg}")
    if unknown:
        report.append("WARNING admin-1 units with no matching place (dropped): "
                      + " ".join(f"{k}x{v}" for k, v in sorted(unknown.items())))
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
    ap.add_argument("--cache-dir", help="keep downloads here; a directory build_climate.py already "
                    "filled is reused, one that holds everything replays offline")
    args = ap.parse_args(argv)
    t0 = time.time()
    tmp = None
    try:
        if not args.cache_dir:
            tmp = tempfile.TemporaryDirectory()
        cache = Cache(args.cache_dir or tmp.name, USER_AGENT)
        with open(args.places, encoding="utf-8") as f:
            places = json.load(f)
        with open(args.climate, encoding="utf-8") as f:
            climate = json.load(f)
        if args.cru_dir:
            version, as_of, base = args.version or "4.10", args.as_of, ROOT_URL
            if not as_of:
                raise BuildError("--cru-dir needs --as-of")
        else:
            version, stamp, base = discover(cache.text)
            as_of = stamp_to_date(stamp)
        if args.admin1:
            with open(args.admin1, encoding="utf-8") as f:
                geo = json.load(f)
        else:
            geo = json.loads(cache.text(NE_URL))
        land, readers = grid_readers(base, version, args.cru_dir, cache)
        doc, report = build(places, climate, geo, land, readers, version, as_of, base)
        text = serialise(doc)
        if len(text.encode("utf-8")) > MAX_BYTES:
            raise BuildError(f"output is {len(text)} bytes, over the {MAX_BYTES} cap")
    except (BuildError, OSError, ValueError, KeyError, EOFError) as e:
        print(f"climate regions build FAILED, nothing written: {e}", file=sys.stderr)
        return 1
    finally:
        if tmp:
            tmp.cleanup()
    for line in report:
        print(line)
    write_atomic(args.out, text)
    print(f"wrote {args.out} ({len(text.encode('utf-8'))} bytes) in {time.time() - t0:.0f} s")
    return 0


if __name__ == "__main__":
    sys.exit(main())
