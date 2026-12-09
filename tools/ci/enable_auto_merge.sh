#!/usr/bin/env bash
# Arm auto-merge on a weekly data PR, unless it was held for review.
#   enable_auto_merge.sh BRANCH BODY_FILE HOLD_FILE
# HOLD_FILE holds the reason to hold (tools/ci/auto_merge_hold.py); empty or missing means none.
# Never fails the job: auto-merge is a convenience, and a PR that is not armed just waits for a human.
# Needs GH_TOKEN (and GH_REPO outside a checkout) in the environment.
set -u
BRANCH="$1"; BODY="$2"; HOLD="$3"
REASON=""
[ -f "$HOLD" ] && REASON="$(head -n 1 "$HOLD" | head -c 400 | tr -d '\r`' | sed 's/@/@ /g')"

# main must require test and lint, or --auto merges at once. Fail closed: a lookup that fails (token
# without access to the rules) holds the PR just like one that succeeds and lacks a check.
if [ -z "$REASON" ]; then
  if RULES="$(gh api "repos/${GITHUB_REPOSITORY:-$GH_REPO}/rules/branches/main" --jq '[.[] | select(.type=="required_status_checks") | .parameters.required_status_checks[].context] | .[]' 2>/dev/null)"; then
    printf '%s\n' "$RULES" | grep -qxF test || REASON="required checks missing: main does not require test"
    printf '%s\n' "$RULES" | grep -qxF lint || REASON="required checks missing: main does not require lint"
  else
    REASON="could not read main's branch rules to confirm test and lint are required"
  fi
fi

# Succeeds when the PR is armed OR its state cannot be read: unknown must count as still armed.
armed() {
  local v
  v="$(gh pr view "$BRANCH" --json autoMergeRequest --jq .autoMergeRequest 2>/dev/null)" || return 0
  [ -n "$v" ] && [ "$v" != "null" ]
}

if [ -n "$REASON" ]; then
  echo "::notice::Not auto-merged: $REASON. $BRANCH waits for a human."
  # A same-day re-run may find something unusual after an earlier run armed the PR. Judge by the PR's
  # state, not the exit code ("was not enabled" is harmless); a PR still armed fails the job loudly.
  gh pr merge "$BRANCH" --disable-auto || true
  if armed; then
    gh pr merge "$BRANCH" --disable-auto || true
    if armed; then
      echo "::error::$BRANCH is still armed for auto-merge although it was held ($REASON). Disable it by hand."
      exit 1
    fi
  fi
  [ -n "${GITHUB_STEP_SUMMARY:-}" ] && echo "Not auto-merged: $REASON" >> "$GITHUB_STEP_SUMMARY"
  { cat "$BODY"; echo; echo "Not auto-merged:"; echo '```'; echo "$REASON"; echo '```'; } > "$BODY.held"
  gh pr edit "$BRANCH" --body-file "$BODY.held" \
    || gh pr comment "$BRANCH" --body "Not auto-merged: $REASON" \
    || echo "::warning::Could not add the hold reason to the PR."
elif gh pr merge "$BRANCH" --auto --merge; then
  { cat "$BODY"; echo; echo "Auto-merge is enabled: it merges when test and lint pass."; } > "$BODY.auto"
  gh pr edit "$BRANCH" --body-file "$BODY.auto" || echo "::warning::Auto-merge is on but the PR body could not be updated."
else
  echo "::warning::Could not enable auto-merge on $BRANCH (is Settings > General > Allow auto-merge on?). The PR needs a manual merge."
fi
exit 0
