#!/usr/bin/env bash
# Fetches the Auswaertiges Amt travelwarning feed into tools/visa/cache/aa-travelwarning.json for the
# visa build. An AA outage must not stop the build: build_visa.py exits on a MISSING feed (and on one
# with under 150 countries), so an empty stand-in would not help; the fallback is the last good copy,
# which the workflow restores with actions/cache before this runs. A fresh download replaces it only
# if it has the shape the build demands (a 'response' object with >= 150 countryCode entries), so a
# 200 with an error page cannot poison the cache either. With no fresh and no cached copy it fails.
set -u
dest=tools/visa/cache/aa-travelwarning.json
tmp="${RUNNER_TEMP:-${TMPDIR:-/tmp}}/aa-travelwarning.new"
mkdir -p "$(dirname "$dest")"
valid() {
  python3 -I - "$1" <<'PY'
import json, sys
r = json.load(open(sys.argv[1], encoding="utf-8")).get("response")
n = sum(1 for e in r.values() if isinstance(e, dict) and "countryCode" in e) if isinstance(r, dict) else 0
sys.exit(0 if n >= 150 else 1)
PY
}
if curl -fsSL --retry 3 --max-time 120 -o "$tmp" https://www.auswaertiges-amt.de/opendata/travelwarning 2>/dev/null && valid "$tmp" 2>/dev/null; then
  mv "$tmp" "$dest"
  echo "AA feed: fresh copy."
elif [ -s "$dest" ] && valid "$dest" 2>/dev/null; then
  echo "::warning::AA feed unavailable or malformed; building with the last cached copy."
else
  echo "::error::AA feed unavailable or malformed and no cached copy to fall back on."
  exit 1
fi
