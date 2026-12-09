#!/usr/bin/env bash
# The build's warnings and the withheld German entries, put where a person looks (job summary and an
# annotation). Shared by both jobs of advisory-refresh.yml so the filter lives once. Never fails.
#   show_build_notes.sh BUILD_LOG QUARANTINE_JSON
LOG="$1"
F="$2"
SUMMARY="${GITHUB_STEP_SUMMARY:-/dev/null}"
HERE="$(cd "$(dirname "$0")" && pwd)"

# The withheld entries are reported below; echoed page text loses its backticks.
# SKIPPED lines are reported from the sidecar below, so they are dropped here only when it exists.
DROP='^warning: (DE .* withheld|German entries withheld)'
# Only when the sidecar is a readable list: otherwise the log lines are the only record and stay.
if [ -f "$F" ] && python3 -I -c 'import json,sys; assert isinstance(json.load(open(sys.argv[1])), list)' "$F" 2>/dev/null; then
  DROP='^warning: (DE .* withheld|German entries withheld|SKIPPED|CARRIED)'
fi
W="$(grep '^warning:' "$LOG" 2>/dev/null | grep -vE "$DROP" | tr -d '`' | cut -c1-400 || true)"
if [ -n "$W" ]; then
  { echo "### Advisory build warnings"; echo '```'; echo "$W"; echo '```'; } >> "$SUMMARY"
fi

[ -f "$F" ] || exit 0
SK="$(python3 -I "$HERE/data_pr.py" skipped "$F" --limit 100000)"
if [ -n "$SK" ]; then
  { echo "### Advisory rows SKIPPED or CARRIED this week"; echo "A skipped row was left out of the file, so the app shows 'No data' for that source and country (even where last week had a rating). A CARRIED row is last week's row, kept unchanged and not refreshed."; echo '```'; echo "$SK"; echo '```'; } >> "$SUMMARY"
  echo "::warning::Advisory rows skipped or carried this week: $(echo "$SK" | grep -vc '^\.\.\. and ') (see the job summary)"
fi
LINES="$(python3 -I "$HERE/data_pr.py" withheld "$F")"
if [ -n "$LINES" ]; then
  NOTICE="$(python3 -I "$HERE/data_pr.py" withheld-notice "$F")"
  { echo "### German advisory entries withheld this week"; [ -n "$NOTICE" ] && { echo "$NOTICE" | sed 's/$/  /'; }; echo '```'; echo "$LINES"; echo '```'; } >> "$SUMMARY"
  CODES="$(python3 -I "$HERE/data_pr.py" withheld-codes "$F")"
  if [ -n "$CODES" ]; then
    echo "::warning::German advisory entries withheld this week: $CODES"
  fi
fi
exit 0
