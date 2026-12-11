#!/usr/bin/env python3
"""Build app/src/main/assets/climate.json: typical monthly climate per country.

Source: CRU-CY v4.10 (Climatic Research Unit, University of East Anglia), the country-average
files derived from CRU TS. For each place the build takes the 1991-2020 mean of every calendar
month of mean temperature (tmp) and precipitation (pre). ODbL/DbCL: see ATTRIBUTION.txt.

    python3 -I tools/climate/build_climate.py            # download, check, write
    python3 -I tools/climate/build_climate.py --out X    # write somewhere else

Fails closed, like tools/visa/build_visa.py and tools/advisory/build_advisory.py: if a download,
the name mapping or any sanity check fails, nothing is written and the exit code is non-zero, so
the file on disk is always either the previous good one or a new good one. Python stdlib only.

Each country is also checked against the CRU TS grid CRU-CY is averaged from: the cos(latitude)-
weighted mean of the grid cells inside the country's Natural Earth admin-1 union (the method of
climate_regions.json, shared in climate_grid.py). A country whose CRU-CY figure differs from that
by more than 2.0 C in annual mean temperature, or by more than max(25%, 60 mm) in annual
precipitation, is dropped and reported: the app shows nothing for it rather than a figure that
contradicts the grid (Nepal: 9.9 C against 15.0 C). The grid download is shared with
build_regions.py through --cache-dir (the workflow passes one), so it is fetched once.

Territories CRU has no file for stay absent from the output. Nothing is borrowed from a
neighbour or invented; the app must show no climate section for them.
"""
import argparse
import datetime
import json
import os
import re
import sys
import tempfile

# python3 -I leaves this script's own directory off sys.path; the shared module sits beside it.
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import climate_grid as cg  # noqa: E402
from climate_grid import BuildError, ROOT_URL  # noqa: E402

USER_AGENT = "BeyondBorders-climate-build (+https://github.com/Riedel-David/Beyond-Borders)"
FIRST_YEAR, LAST_YEAR = 1991, 2020  # WMO normals period; 30 complete years
SCHEMA = 1
LICENCE_URI = {"ODbL": "https://opendatacommons.org/licenses/odbl/1-0/",
               "DbCL": "https://opendatacommons.org/licenses/dbcl/1-0/"}
MONTHS = ("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP", "OCT", "NOV", "DEC")

# A country mean says little when the country spans very different climates (r3 audit: USA,
# Russia, Australia, Brazil rainfall). Flag such places so the app can say "varies by region".
# The cut-off is deliberately simple and derived only from places.json: 1.0 million km2 (about
# 22 places, the size at which the audit found the national mean misleading, and the size the
# weather spike proposed) or a north-south extent of 25 degrees of latitude, which catches the
# long thin ones (Chile: Atacama to Tierra del Fuego) that area misses.
REGION_VARIES_AREA_KM2 = 1_000_000
REGION_VARIES_LAT_SPAN = 25.0

# CRU file name (as in the directory listing) -> ISO code in places.json. Only entries that ARE
# the place; a CRU island group that is merely part of a territory is not used.
NAME_TO_CODE = {
    "Afghanistan": "AF", "Albania": "AL", "Algeria": "DZ", "Andorra": "AD", "Angola": "AO",
    "Anguilla": "AI", "Antigua_and_Barbuda": "AG", "Argentina": "AR", "Armenia": "AM",
    "Australia": "AU", "Austria": "AT", "Azerbaijan": "AZ", "Bahamas": "BS", "Bahrain": "BH",
    "Bangladesh": "BD", "Barbados": "BB", "Belarus": "BY", "Belgium": "BE", "Belize": "BZ",
    "Benin": "BJ", "Bermuda": "BM", "Bhutan": "BT", "Bolivia": "BO", "Bosnia-Herzegovinia": "BA",
    "Botswana": "BW", "Brazil": "BR", "Brunei": "BN", "Bulgaria": "BG", "Burkina_Faso": "BF",
    "Burundi": "BI", "Cambodia": "KH", "Cameroon": "CM", "Canada": "CA", "Cape_Verde_Isl": "CV",
    "Central_African_Rep": "CF", "Chad": "TD", "Chile": "CL", "China": "CN",
    "Christmas_Isl": "CX", "Cocos_Isl": "CC", "Colombia": "CO", "Comoros": "KM", "Congo": "CG",
    "Cook_Isl": "CK", "Costa_Rica": "CR", "Croatia": "HR", "Cuba": "CU", "Curacao_Isl": "CW",
    "Cyprus": "CY", "Czech_Republic": "CZ", "Denmark": "DK", "Djibouti": "DJ", "Dominica": "DM",
    "Dominican_Republic": "DO", "DR_Congo": "CD", "East_Timor": "TL", "Ecuador": "EC",
    "Egypt": "EG", "El_Salvador": "SV", "Equatorial_Guinea": "GQ", "Eritrea": "ER",
    "Estonia": "EE", "Ethiopia": "ET", "Faeroes": "FO", "Falkland_Isl": "FK", "Fiji": "FJ",
    "Finland": "FI", "France": "FR", "French_Guiana": "GF", "Gabon": "GA", "Gambia": "GM",
    "Georgia": "GE", "Germany": "DE", "Ghana": "GH", "Gibraltar": "GI", "Grand_Cayman": "KY",
    "Greece": "GR", "Greenland": "GL", "Grenada": "GD", "Guadeloupe": "GP", "Guatemala": "GT",
    "Guinea": "GN", "Guinea-Bissau": "GW", "Guyana": "GY", "Haiti": "HT", "Heard_Isl": "HM",
    "Honduras": "HN", "Hong_Kong": "HK", "Hungary": "HU", "Iceland": "IS", "India": "IN",
    "Indonesia": "ID", "Iran": "IR", "Iraq": "IQ", "Ireland": "IE", "Isl_Wallis": "WF",
    "Israel": "IL", "Italy": "IT", "Ivory_Coast": "CI", "Jamaica": "JM", "Japan": "JP",
    "Jordan": "JO", "Kazakhstan": "KZ", "Kenya": "KE", "Kiribati": "KI", "Kosovo": "XK",
    "Kuwait": "KW", "Kyrgyzstan": "KG", "Laos": "LA", "Latvia": "LV", "Lebanon": "LB",
    "Lesotho": "LS", "Liberia": "LR", "Libya": "LY", "Liechtenstein": "LI", "Lithuania": "LT",
    "Luxembourg": "LU", "Macau": "MO", "Macedonia": "MK", "Madagascar": "MG", "Malawi": "MW",
    "Malaysia": "MY", "Maldives": "MV", "Mali": "ML", "Malta": "MT", "Marshall_Isl": "MH",
    "Martinique": "MQ", "Mauritania": "MR", "Mauritius": "MU", "Mexico": "MX", "Moldova": "MD",
    "Monaco": "MC", "Mongolia": "MN", "Montenegro": "ME", "Montserrat": "MS", "Morocco": "MA",
    "Mozambique": "MZ", "Myanmar": "MM", "Namibia": "NA", "Nauru": "NR", "Nepal": "NP",
    "Netherlands": "NL", "New_Caledonia": "NC", "New_Zealand": "NZ", "Nicaragua": "NI",
    "Niger": "NE", "Nigeria": "NG", "Niue": "NU", "Norfolk_Isl": "NF", "North_Korea": "KP",
    "Northern_Marianas": "MP", "Norway": "NO", "Oman": "OM", "Pakistan": "PK", "Palau_Isl": "PW",
    "Panama": "PA", "Papua_New_Guinea": "PG", "Paraguay": "PY", "Peru": "PE", "Philippines": "PH",
    "Poland": "PL", "Portugal": "PT", "Puerto_Rica": "PR", "Qatar": "QA", "Reunion": "RE",
    "Romania": "RO", "Russia": "RU", "Rwanda": "RW", "Samoa": "WS", "San_Marino": "SM",
    "Sao_Tome_+_Principe": "ST", "Saudi_Arabia": "SA", "Senegal": "SN", "Serbia": "RS",
    "Seychelles": "SC", "Sierra_Leone": "SL", "Singapore": "SG", "Slovakia": "SK",
    "Slovenia": "SI", "Solomon_Isl": "SB", "Somalia": "SO", "South_Africa": "ZA",
    "South_Georgia": "GS", "South_Korea": "KR", "South_Sudan": "SS", "Spain": "ES",
    "Sri_Lanka": "LK", "St_Helena": "SH", "St_Kitts_and_Nevis": "KN", "St_Lucia": "LC",
    "St_Vincent": "VC", "Sudan": "SD", "Suriname": "SR", "Svalbard": "SJ", "Swaziland": "SZ",
    "Sweden": "SE", "Switzerland": "CH", "Syria": "SY", "Tajikistan": "TJ", "Tanzania": "TZ",
    "Thailand": "TH", "Togo": "TG", "Tokelau_Isl": "TK", "Tonga": "TO",
    "Trinidad_and_Tobago": "TT", "Tunisia": "TN", "Turkey": "TR", "Turkmenistan": "TM",
    "Tuvalu": "TV", "Uganda": "UG", "Ukraine": "UA", "United_Arab_Emirates": "AE",
    "United_Kingdom": "GB", "Uruguay": "UY", "USA": "US", "Uzbekistan": "UZ", "Vanatu": "VU",
    "Venezuela": "VE", "Vietnam": "VN", "Western_Sahara": "EH", "Yemen": "YE", "Zambia": "ZM",
    "Zimbabwe": "ZW",
}

# CRU entries deliberately not used, with the reason. Anything in the listing that is neither
# here nor above is reported as unmapped (a warning: a new CRU entry must not stop the refresh,
# but it must be seen). Subnational island groups are not the territory they sit in, and a
# stand-in would be invented data.
NOT_USED = {
    "all": "global land average, not a country",
    "Guadalupe": "Mexican island, not Guadeloupe",
    "Virgin_Isl": "ambiguous between the British and the US Virgin Islands",
    "St_Croix": "one island of the US Virgin Islands",
    "Jan_Mayen": "covered by Svalbard for SJ; the two differ strongly",
    "Chuuk_State": "one of four Micronesian states; no composite is invented",
    "Pohnpei_and_Kosrae": "two of four Micronesian states; no composite is invented",
    "Yap_State": "one of four Micronesian states; no composite is invented",
    "Tuamotu": "part of French Polynesia, no composite is invented",
    "Society_Isl": "part of French Polynesia, no composite is invented",
    "Marquesas": "part of French Polynesia, no composite is invented",
    "Tubuai_Isl": "part of French Polynesia, no composite is invented",
    "Ascension": "dependency of Saint Helena; St_Helena is used",
    "Tristan_da_Cunha": "dependency of Saint Helena; St_Helena is used",
    "Hawaii": "a US state, not a place in places.json",
}
# Subnational remainder (islands, archipelagos belonging to a country already mapped).
_SUBNATIONAL = (
    "Actaeon_Group Aldabra_Isl Aleutians Amsterdam_Isl Andaman_Isl Antipodes_Isl Auckland_Isl "
    "Azores Banaba Bassas_da_India Bioko Bonin_Isl Campbell_Isl Canary_Isl Chagos_Archipelago "
    "Crozet_Isl Ducie_Isl Easter_Isl Fernando_de_Noronha Franz_Joseph_Land Galapagos_Isl "
    "Gough_Isl Henderson_Isl Isl_da_Trindade Isl_de_Horn Isl_de_la_Bahia Isl_de_Providencia "
    "Isl_de_San_Andres Isl_Glorieuses Juan_Fernandez_Isl Kara_Sea_Isl Kerguelen_Isl "
    "Komandorskiye_Isl Kuril_Isl Laccadive_Isl La_Tortuga_Isl Lau_Group Line_Isl Lord_Howe_Isl "
    "Macquarie_Isl Madeira New_Siberian_Isl Nicobar_Isl Novaya_Zemlya Paracel_Isl Phoenix_Isl "
    "Prince_Edward_Isl Rodrigues_Isl Ryukyu_Isl Severnaya_Zemlya Socotra Swan_Isl Tromelin_Isl "
    "Wrangel_Isl"
).split()
for _n in _SUBNATIONAL:
    NOT_USED[_n] = "island or group inside another country, not a place of its own"

# Places in places.json with no CRU file, known and accepted. A place that is neither mapped nor
# listed here fails the build (a new place was added and nobody decided about it); a place listed
# here that now has data is simply mapped on the next edit of NAME_TO_CODE.
ABSENT_PLACES = {
    "AS": "American Samoa", "AQ": "Antarctica", "AW": "Aruba", "BV": "Bouvet Island",
    "IO": "British Indian Ocean Territory", "VG": "British Virgin Islands",
    "BQ": "Caribbean Netherlands", "TF": "French Southern Territories", "GU": "Guam",
    "GG": "Guernsey", "IM": "Isle of Man", "JE": "Jersey", "YT": "Mayotte",
    "FM": "Micronesia", "XN": "Northern Cyprus", "PS": "Palestine", "PN": "Pitcairn Islands",
    "PF": "French Polynesia", "PM": "Saint Pierre and Miquelon", "BL": "Saint Barthelemy",
    "MF": "Saint Martin", "SX": "Sint Maarten", "XS": "Somaliland", "TW": "Taiwan",
    "TC": "Turks and Caicos Islands", "UM": "US Minor Outlying Islands",
    "VI": "US Virgin Islands", "VA": "Vatican City", "AX": "Aland Islands",
}

# Spot checks from the r3 audit (values computed independently from the same files). Wide
# bands: they catch a column shift, a unit change or a wrong window, not drift.
# (code, variable, month index 0-11 or None for the annual mean/sum, low, high)
SPOT_CHECKS = (
    ("TH", "t", None, 26.0, 28.5), ("TH", "p", None, 1450, 1900),
    ("TH", "t", 6, 26.5, 29.0), ("TH", "p", 7, 150, 400), ("TH", "p", 0, 0, 60),
    ("NO", "t", 0, -8.0, -2.0), ("NO", "t", 6, 10.0, 14.5), ("NO", "p", None, 900, 1500),
    ("MA", "t", 0, 8.0, 12.5), ("MA", "t", 7, 24.0, 28.5), ("MA", "p", None, 250, 420),
    ("MA", "p", 6, 0, 15),
)
TEMP_RANGE = (-60.0, 45.0)    # country-level monthly mean, degrees C
PRECIP_RANGE = (0.0, 1500.0)  # country-level monthly mean, mm
MIN_PLACES = 200              # 223 of 252 today; far fewer means a broken download, not a change
# The grid check. More than MAX_DROPPED disagreeing countries means the join or the grid is
# broken, not CRU-CY (two today, Nepal and Bhutan); a REQUIRED country can never be dropped;
# fewer than MIN_CHECKED checked countries (186 today) means the check did not really run.
MAX_DROPPED = 6
MIN_CHECKED = 150
MIN_COVERAGE = 0.85      # share of land cells that must land in some admin-1 unit
MIN_UNITS = 3000         # 4577 named admin-1 units today; fewer means a wrong or truncated file
REQUIRED = ("TH", "VN", "CL", "US", "RU", "BR", "AU", "IN", "CN", "ID", "MX", "CA", "ZA", "KE", "MY",
            "DE", "FR", "GB", "JP", "NO", "MA")


def _links(html):
    return re.findall(r'href="([^"#?]+)"', html)


def discover(fetch):
    """The newest cru_ts_X.YY directory, and the crucy.* directory inside it.

    Both names are scraped: the crucy directory carries a build timestamp, so it cannot be
    guessed. Returns (version, crucy_dir_name, base_url_of_countries).
    """
    root = fetch(ROOT_URL)
    versions = set()
    for h in _links(root):
        m = re.search(r"(?:^|/)cru_ts_(\d+)\.(\d+)/?$", h)
        if m:
            versions.add((int(m.group(1)), int(m.group(2))))
    if not versions:
        raise BuildError("no cru_ts_* directory in " + ROOT_URL)
    major, minor = max(versions)
    ts_url = f"{ROOT_URL}cru_ts_{major}.{minor:02d}/"
    listing = fetch(ts_url)
    pat = re.compile(rf"(?:^|/)(crucy\.(\d{{10}})\.v{major}\.{minor:02d})/?$")
    found = sorted({(m.group(2), m.group(1)) for h in _links(listing) if (m := pat.search(h))})
    if not found:
        raise BuildError(f"no crucy.* directory for v{major}.{minor:02d} in {ts_url}")
    stamp, crucy = found[-1]
    return f"{major}.{minor:02d}", stamp, f"{ts_url}{crucy}/countries/"


def stamp_to_date(stamp):
    """crucy.YYMMDDhhmm... -> the day CRU built the files (deterministic 'as of')."""
    try:
        return datetime.date(2000 + int(stamp[0:2]), int(stamp[2:4]), int(stamp[4:6])).isoformat()
    except ValueError:
        raise BuildError(f"cannot read a date from the directory stamp {stamp!r}")


def parse_per(text, var_label, name):
    """One CRU-CY .per file -> {year: [12 floats]}. Strict about layout; -999 is an error."""
    lines = text.splitlines()
    if len(lines) < 5 or not lines[1].startswith("Country ="):
        raise BuildError(f"{name}: unexpected header")
    if var_label not in lines[1]:
        raise BuildError(f"{name}: expected parameter {var_label!r}, header says {lines[1].strip()!r}")
    if "missing value = -999" not in lines[2]:
        raise BuildError(f"{name}: unexpected missing-value marker")
    cols = lines[3].split()
    if cols[:13] != ["YEAR", *MONTHS]:
        raise BuildError(f"{name}: unexpected column header")
    years = {}
    for ln in lines[4:]:
        parts = ln.split()
        if not parts:
            continue
        if len(parts) != 18:
            raise BuildError(f"{name}: row with {len(parts)} columns: {ln[:60]!r}")
        try:
            year = int(parts[0])
            vals = [float(x) for x in parts[1:13]]
        except ValueError:
            raise BuildError(f"{name}: unreadable row {ln[:60]!r}")
        years[year] = vals
    return years


def normals(years, name):
    """1991-2020 mean of each calendar month. Needs all 30 years and no missing value."""
    rows = []
    for y in range(FIRST_YEAR, LAST_YEAR + 1):
        if y not in years:
            raise BuildError(f"{name}: year {y} missing")
        if any(v <= -990 for v in years[y]):
            raise BuildError(f"{name}: missing value in {y}")
        rows.append(years[y])
    return [sum(r[m] for r in rows) / len(rows) for m in range(12)]


def region_varies(place):
    area = place.get("areaKm2") or 0
    bbox = place.get("bbox")
    span = (bbox[3] - bbox[1]) if bbox and len(bbox) == 4 else 0.0
    return area >= REGION_VARIES_AREA_KM2 or span >= REGION_VARIES_LAT_SPAN


def check_mapping(places, listed):
    """Returns (code->cru name, absent codes, unmapped CRU names, notes). Raises on a gap."""
    codes = [p["code"] for p in places]
    if len(set(codes)) != len(codes):
        raise BuildError("places.json has duplicate codes")
    known = set(codes)
    bad_targets = sorted(c for c in NAME_TO_CODE.values() if c not in known)
    if bad_targets:
        raise BuildError(f"name map points at codes not in places.json: {bad_targets}")
    dup = sorted({c for c in NAME_TO_CODE.values() if list(NAME_TO_CODE.values()).count(c) > 1})
    if dup:
        raise BuildError(f"two CRU names map to one code: {dup}")
    gone = sorted(n for n in NAME_TO_CODE if n not in listed)
    if gone:
        raise BuildError(f"mapped CRU names missing from the download (renamed or dropped?): {gone}")
    by_code = {c: n for n, c in NAME_TO_CODE.items()}
    absent = sorted(c for c in codes if c not in by_code)
    undecided = [c for c in absent if c not in ABSENT_PLACES]
    if undecided:
        raise BuildError(f"places with no CRU mapping and no decision in ABSENT_PLACES: {undecided}")
    unmapped = sorted(n for n in listed if n not in NAME_TO_CODE and n not in NOT_USED)
    return by_code, absent, unmapped


def _spot(out, code, var, month, lo, hi):
    row = out.get(code)
    if row is None:
        raise BuildError(f"spot check: {code} has no data")
    series = row[var]
    if month is None:
        v = sum(series) / 120.0 if var == "t" else float(sum(series))  # tenths vs whole mm
    else:
        v = series[month] / 10.0 if var == "t" else float(series[month])
    if not lo <= v <= hi:
        raise BuildError(f"spot check failed: {code} {var} month={month}: {v:.1f} outside {lo}..{hi}")


def sanity(out, spot_checks):
    if len(out) < MIN_PLACES:
        raise BuildError(f"only {len(out)} places have data (need {MIN_PLACES})")
    for code, row in out.items():
        if len(row["t"]) != 12 or len(row["p"]) != 12:
            raise BuildError(f"{code}: not 12 months")
        if not all(TEMP_RANGE[0] <= v / 10 <= TEMP_RANGE[1] for v in row["t"]):
            raise BuildError(f"{code}: temperature outside {TEMP_RANGE}: {row['t']}")
        if not all(PRECIP_RANGE[0] <= v <= PRECIP_RANGE[1] for v in row["p"]):
            raise BuildError(f"{code}: precipitation outside {PRECIP_RANGE}: {row['p']}")
        if sum(row["p"]) == 0 and sum(row["t"]) == 0:
            raise BuildError(f"{code}: all zeros")
    for chk in spot_checks:
        _spot(out, *chk)


def grid_check(out, grid):
    """Drop the countries whose CRU-CY figure contradicts the grid. Returns (dropped, unchecked).

    grid: {code: {"t": annual C, "p": annual mm, "cells": n}} from climate_grid.country_grid_means.
    dropped: {code: (CRU-CY C, CRU-CY mm, grid C, grid mm, cells, reason)}. A country with no grid
    cell inside its borders (a small island) cannot be compared and is kept, listed as unchecked.
    """
    dropped, unchecked, checked = {}, [], 0
    for code in sorted(out):
        g = grid.get(code)
        if g is None:
            unchecked.append(code)
            continue
        checked += 1
        ct, cp = sum(out[code]["t"]) / 120.0, float(sum(out[code]["p"]))
        why = cg.disagreement(g["t"], g["p"], ct, cp)
        if why:
            dropped[code] = (ct, cp, g["t"], g["p"], g["cells"], why)
    if checked < MIN_CHECKED:
        raise BuildError(f"the grid check ran on only {checked} countries (need {MIN_CHECKED}): "
                         "the grid or the polygon join is broken")
    must = sorted(c for c in dropped if c in REQUIRED)
    if must:
        raise BuildError("required countries disagree with the grid, not dropping them: "
                         + "; ".join(f"{c}: {dropped[c][5]}" for c in must))
    if len(dropped) > MAX_DROPPED:
        raise BuildError(f"{len(dropped)} countries disagree with the grid (more than {MAX_DROPPED}: "
                         "a broken join, not CRU-CY): " + " ".join(sorted(dropped)))
    return dropped, unchecked


def build(places, grid, fetch, spot_checks=SPOT_CHECKS, log=print):
    """Returns (document dict, report lines). Raises BuildError; never writes anything.

    grid: the country means from the CRU TS grid (see grid_check); a build without it cannot run.
    """
    version, stamp, base = discover(fetch)
    as_of = stamp_to_date(stamp)
    listing = {}
    htmls = {}
    for var in ("tmp", "pre"):
        html = htmls[var] = fetch(f"{base}{var}/")
        pat = re.compile(rf"(?:^|/)crucy\.v{re.escape(version)}\.1901\.\d{{4}}\.(.+)\.{var}\.per$")
        names = {m.group(1) for h in _links(html) if (m := pat.search(h))}
        listing[var] = names
    if listing["tmp"] != listing["pre"]:
        diff = sorted(listing["tmp"] ^ listing["pre"])
        raise BuildError(f"tmp and pre list different countries: {diff[:10]}")
    listed = listing["tmp"]
    by_code, absent, unmapped = check_mapping(places, listed)

    # The end year in the file name (1901.2025) is the file's own; read it from the listing.
    yr = re.search(r"crucy\.v[\d.]+\.1901\.(\d{4})\.", htmls["tmp"])
    if not yr or int(yr.group(1)) < LAST_YEAR:
        raise BuildError("the CRU files end before 2020")
    end = yr.group(1)

    by_place = {p["code"]: p for p in places}
    out = {}
    for code in sorted(by_code):
        name = by_code[code]
        series = {}
        for var, label in (("tmp", "Mean Temperature"), ("pre", "Precipitation")):
            text = fetch(f"{base}{var}/crucy.v{version}.1901.{end}.{name}.{var}.per")
            series[var] = normals(parse_per(text, label, f"{name}.{var}"), f"{name}.{var}")
        row = {
            "t": [int(round(v * 10)) for v in series["tmp"]],
            "p": [int(round(v)) for v in series["pre"]],
        }
        if region_varies(by_place[code]):
            row["regionVaries"] = True
        out[code] = row
    sanity(out, spot_checks)
    dropped, unchecked = grid_check(out, grid)
    for code in dropped:
        del out[code]
    if len(out) < MIN_PLACES:
        raise BuildError(f"only {len(out)} places left after the grid check (need {MIN_PLACES})")

    doc = {
        "schema": SCHEMA,
        "asOf": as_of,
        "source": {
            "name": "CRU-CY",
            "version": version,
            "url": base.rsplit("countries/", 1)[0],
            "period": f"{FIRST_YEAR}-{LAST_YEAR}",
            "variables": {"t": "mean temperature, tenths of a degree Celsius, January to December",
                          "p": "precipitation, millimetres per month, January to December"},
        },
        "attribution": "Climatic Research Unit, University of East Anglia. This file is a derivative "
                       "database of CRU data made available under the Open Database License 1.0; "
                       "share-alike applies to the database and to any derivative database.",
        "licence": "Open Database License (database), Database Contents License (contents)",
        "licenceUri": dict(LICENCE_URI),
        "citation": "Harris, I., Osborn, T.J., Jones, P., Lister, D. (2020) Version 4 of the CRU TS "
                    "monthly high-resolution gridded multivariate climate dataset. Sci Data 7, 109.",
        "places": out,
    }
    report = [
        f"CRU-CY v{version} (built {as_of}), normals {FIRST_YEAR}-{LAST_YEAR}",
        f"places with data: {len(out)} of {len(places)} ({len(dropped)} dropped by the grid check)",
        f"places without data (accepted): {len(absent)}: {' '.join(absent)}",
        f"regionVaries: {sum(1 for r in out.values() if r.get('regionVaries'))}: "
        + " ".join(sorted(c for c, r in out.items() if r.get("regionVaries"))),
    ]
    report.append(f"grid check: {len(grid)} countries with grid cells, "
                  f"{len(out) + len(dropped) - len(unchecked)} compared, {len(unchecked)} without a cell "
                  f"inside their borders (kept, unchecked): {' '.join(unchecked)}")
    for code, (ct, cp, gt, gp, n, why) in sorted(dropped.items()):
        report.append(f"WARNING dropped: disagrees with the grid: {code} CRU-CY {ct:.1f} C / {cp:.0f} mm, "
                      f"grid {gt:.1f} C / {gp:.0f} mm ({n} cells)")
    if unmapped:
        report.append(f"WARNING CRU entries neither mapped nor listed as unused ({len(unmapped)}): "
                      + " ".join(unmapped))
    return doc, report


def serialise(doc):
    return json.dumps(doc, ensure_ascii=False, sort_keys=True, separators=(",", ":")) + "\n"


def write_atomic(path, text):
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)
    os.replace(tmp, path)


def grid_means(places, geo, land, readers):
    """Country means over the grid cells inside each country's admin-1 union (see climate_grid)."""
    regions, _ = cg.load_regions(geo, {p["code"] for p in places})
    if len(regions) < MIN_UNITS:
        raise BuildError(f"only {len(regions)} admin-1 units (need {MIN_UNITS}): wrong or truncated file")
    members, nearest, acc_t, acc_p, owner = cg.compute(regions, land, readers)
    covered = sum(1 for c in land if c in owner) / len(land)
    if covered < MIN_COVERAGE:
        raise BuildError(f"only {covered:.0%} of land cells fall inside a region (need {MIN_COVERAGE:.0%})")
    return cg.country_grid_means(regions, members, nearest, acc_t, acc_p)


def main(argv=None):
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.normpath(os.path.join(here, "..", ".."))
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--out", default=os.path.join(root, "app/src/main/assets/climate.json"))
    ap.add_argument("--places", default=os.path.join(root, "app/src/main/assets/places.json"))
    ap.add_argument("--cache-dir", help="keep every download here (shared with build_regions.py, "
                    "which then does not download the grid again); a directory that already holds "
                    "them replays the whole build offline")
    args = ap.parse_args(argv)
    tmp = None
    try:
        if not args.cache_dir:
            tmp = tempfile.TemporaryDirectory()
        cache = cg.Cache(args.cache_dir or tmp.name, USER_AGENT)
        with open(args.places, encoding="utf-8") as f:
            places = json.load(f)
        # The grid check first: if the grid is unavailable the build fails before anything else.
        gversion, _, gbase = cg.discover(cache.text)
        land, readers = cg.grid_readers(gbase, gversion, None, cache)
        geo = json.loads(cache.text(cg.NE_URL))
        grid = grid_means(places, geo, land, readers)
        doc, report = build(places, grid, cache.text)
        if doc["source"]["version"] != gversion:
            raise BuildError(f"CRU-CY is v{doc['source']['version']} but the grid is v{gversion}")
        text = serialise(doc)
    except (BuildError, OSError, ValueError, KeyError, EOFError) as e:
        print(f"climate build FAILED, nothing written: {e}", file=sys.stderr)
        return 1
    finally:
        if tmp:
            tmp.cleanup()
    for line in report:
        print(line)
    write_atomic(args.out, text)
    print(f"wrote {args.out} ({len(text.encode('utf-8'))} bytes)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
