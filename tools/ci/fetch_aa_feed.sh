#!/usr/bin/env bash
# Fetches the Auswaertiges Amt travelwarning feed into tools/visa/cache/aa-travelwarning.json for the
# visa build. An AA outage must not stop the build: build_visa.py exits on a MISSING feed (and on one
# with under 150 countries), so an empty stand-in would not help; the fallback is the last good copy,
# which the workflow restores with actions/cache before this runs. A fresh download replaces it only
# if it has the shape the build demands (a 'response' object with >= 150 countryCode entries), so a
# 200 with an error page cannot poison the cache either. With no fresh and no cached copy it fails.
set -u
MAX_AGE_DAYS=28
dest=tools/visa/cache/aa-travelwarning.json
stamp="$dest.fetched"  # UTC date of the last good download; cached together with $dest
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
  date -u +%F > "$stamp"
  echo "AA feed: fresh copy."
elif [ -s "$dest" ] && valid "$dest" 2>/dev/null; then
  # A cached copy without a date file (cache saved before this existed) counts as MAX_AGE_DAYS old:
  # usable now, and the next successful download writes the date. Never the first run's problem,
  # because the first run has no cached copy and needs the download anyway.
  fetched=$(cat "$stamp" 2>/dev/null || true)
  if [ -n "$fetched" ] && age=$(( ( $(date -u +%s) - $(date -u -d "$fetched" +%s 2>/dev/null || date -u -j -f %F "$fetched" +%s) ) / 86400 )); then :; else age=$MAX_AGE_DAYS; fi
  if [ "$age" -gt "$MAX_AGE_DAYS" ]; then
    echo "::error::AA feed unavailable and the cached copy is $age days old (limit $MAX_AGE_DAYS)."
    exit 1
  fi
  echo "::warning::AA feed unavailable or malformed; building with the cached copy from $age day(s) ago."
else
  echo "::error::AA feed unavailable or malformed and no cached copy to fall back on."
  exit 1
fi
