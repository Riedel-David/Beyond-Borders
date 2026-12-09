#!/usr/bin/env bash
# Fetches the Auswaertiges Amt travelwarning feed into tools/visa/cache/aa-travelwarning.json for the
# visa build. An AA outage must not stop the build: build_visa.py exits on a MISSING feed (and on one
# with under 150 countries), so an empty stand-in would not help; the fallback is the last good copy,
# which the workflow restores with actions/cache before this runs. A fresh download replaces it only
# if it has the shape the build demands (a 'response' object with >= 150 countryCode entries), so a
# 200 with an error page cannot poison the cache either. With no fresh and no cached copy it fails.
set -u
MAX_AGE_DAYS=10  # = check_published.MAX_AGE: one missed weekly run is tolerated, two are not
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
  # A cached copy without a date file (saved before the stamp existed) is of unknown age: the stamp
  # is written with today's date on first sight, so it ages out from now (the stamp sits on the
  # cached path, and the job's end-of-run cache save stores it) rather than being 10 days old forever.
  fetched=$(cat "$stamp" 2>/dev/null || true)
  if ! printf %s "$fetched" | grep -Eq '^[0-9]{4}-[0-9]{2}-[0-9]{2}$'; then date -u +%F > "$stamp"; fetched=$(cat "$stamp"); fi
  age=$(( ( $(date -u +%s) - $(date -u -d "$fetched" +%s 2>/dev/null || date -u -j -f %F "$fetched" +%s) ) / 86400 ))
  if [ "$age" -gt "$MAX_AGE_DAYS" ]; then
    echo "::error::AA feed unavailable and the cached copy is $age days old (limit $MAX_AGE_DAYS)."
    exit 1
  fi
  echo "::warning::AA feed unavailable or malformed; building with the cached copy from $age day(s) ago."
  # Plain line for tools/ci/auto_merge_hold.py, which holds the data PR on "WARNING:" lines of the build log.
  echo "WARNING: AA feed unavailable, built with cached copy $age days old"
else
  echo "::error::AA feed unavailable or malformed and no cached copy to fall back on."
  exit 1
fi
