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
import json
import os
import sys
import tempfile
import time

# python3 -I leaves this script's own directory off sys.path, and the shared module sits one up.
sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
from climate_grid import (  # noqa: E402
    BuildError, Cache, LANGS, LAT0, LON0, NCOL, NE_TAG, NE_URL, NROW, PERIODS, STEP, ROOT_URL, TOL_P_ABS, TOL_P_REL, TOL_T_ANNUAL, YEARS,
    accumulate, assign_cells, cell_lat, compute, discover, disagreement, grid_readers, load_regions,
    nearest_cell, open_grid, read_mask, region_values, stamp_to_date, annual)

USER_AGENT = "BeyondBorders-climate-regions (+https://github.com/Riedel-David/Beyond-Borders)"
SCHEMA = 1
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
MAX_BYTES = 1_100_000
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
    out, stats, excluded, disagree, no_row = {}, {}, {}, {}, {}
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
            "regions": f"Natural Earth {NE_TAG} ne_10m_admin_1_states_provinces (public domain)",
            "variables": {"t": "mean temperature, tenths of a degree Celsius, January to December",
                          "p": "precipitation, millimetres per month, January to December"},
            "method": "land grid cells (0.5 degree) whose centre lies inside the admin-1 polygon, "
                      "cos(latitude)-weighted mean; flag nearest = no cell centre inside, value of "
                      "the nearest land cell",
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
    for msg in no_row.values():
        report.append(f"WARNING left out, qualifies for regions but has no country row: {msg}")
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
