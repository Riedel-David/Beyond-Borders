#!/usr/bin/env python3
"""Decide whether a weekly data PR looks unusual enough that it must not arm auto-merge.

    auto_merge_hold.py visa     BODY_FILE BUILD_LOG    prints the reason to hold, nothing when normal
    auto_merge_hold.py advisory BODY_FILE SIDECAR BUILD_LOG   (SIDECAR: build_advisory --quarantine-out)
    ... [--baseline PRS_JSON] [--today YYYY-MM-DD]

A build warning holds the PR only when it is NEW: absent from the warnings recorded in the body of the last
merged data PR of the same kind. PRS_JSON is `gh pr list --state merged --json body,mergedAt` output. The
script appends the warning set to BODY_FILE as a machine-readable block (an HTML comment holding JSON) plus a
readable list, so next week's run can read it back. No baseline, or a baseline without a valid block, holds on
any warning, exactly as before.

A held PR stays open for a human; the live Pages publish does not depend on it. Exit 0 either way.
An input that cannot be read or parsed counts as unusual: a guard that cannot see must not wave through.
"""

import hashlib
import json
import re
import sys
from datetime import date, datetime, timezone
from pathlib import Path

# Past visa data PRs (merged, #50 #56 #74 #79 #101) changed about 22, 38, 3 and 48 rows (#56 states no count); 100 is twice
# the largest, so a normal week passes and a re-categorised region does not.
VISA_MAX_CHANGED_ROWS = 100
# Past advisory PRs (#86, #108) listed 12 and 122 changed (country, source) entries out of roughly 750
# possible; 250 is twice the largest, a third of everything.
ADVISORY_MAX_CHANGES = 250


BLOCK_RE = re.compile(r"<!-- hold-baseline: (\{.*?\}) -->", re.S)
LONG_STANDING_DAYS = 28


def normalise(warning: str) -> str:
    """The warning with only dates and whitespace normalised. Counts are deliberately KEPT: a warning that
    gets much worse (3 rows -> 300) must read as new and hold, and a guard that cannot tell the two apart
    fails open. The price is that a warning with a drifting count holds weekly; that is the fail-closed side."""
    w = re.sub(r"\d{4}-\d{2}-\d{2}", "DATE", warning)
    return re.sub(r"\s+", " ", w).strip()[:600]


def _neutral(text: str) -> str:
    """Upstream-controlled text must not be able to open or close, or forge, the baseline comment."""
    return text.replace("<!--", "<! --").replace("-->", "-- >")


def read_block(body):
    """{normalised warning: first-seen date} from a PR body, or None when absent or malformed."""
    found = BLOCK_RE.findall(body if isinstance(body, str) else "")
    if not found:
        return None
    try:
        d = json.loads(found[-1])  # the last one: ours is appended after everything upstream text can reach
    except ValueError:
        return None
    since = d.get("since") if isinstance(d, dict) else None
    if d.get("v") != 1 or not isinstance(since, dict) or not all(
            isinstance(k, str) and isinstance(v, str) and re.fullmatch(r"\d{4}-\d{2}-\d{2}", v)
            for k, v in since.items()):
        return None
    return since


def baseline_from_prs(prs):
    """The warning baseline of the most recently merged PR in `prs` (parsed `gh pr list` JSON), or None."""
    try:
        done = [p for p in prs if isinstance(p, dict) and p.get("mergedAt")]
        return read_block(max(done, key=lambda p: p["mergedAt"]).get("body")) if done else None
    except (TypeError, ValueError, AttributeError):
        return None


_WITHHELD_LIST = re.compile(r"warning: German entries withheld this week \(no DE entry for these countries\): (.+)")


def _withheld_countries(text):
    m = _WITHHELD_LIST.fullmatch(normalise(text))
    return frozenset(c.strip() for c in m.group(1).split(",")) if m else None


def known_as(warning, base):
    """The baseline key this warning is already known under, or None. Besides an exact match, the build's
    "German entries withheld this week: A, B, C" line is known when its countries are a subset of one the
    last merged week listed: a country dropping out (reviewed, or fixed upstream) is good news, not a new
    warning. A country joining the list is still new."""
    key = normalise(warning)
    if key in base:
        return key
    mine = _withheld_countries(warning)
    if mine:
        for k in base:
            theirs = _withheld_countries(k)
            if theirs and mine <= theirs:
                return k
    return None


def new_warnings(warnings, baseline):
    """Warnings not in last merged week's set. With no readable baseline every warning is new."""
    if baseline is None:
        return list(warnings)
    return [w for w in warnings if known_as(w, baseline) is None]


def warning_report(warnings, baseline, today, records=()):
    """(body text, first-seen map): the readable list and the machine-readable block for this PR.
    `records`: (key, text) pairs for the advisory sidecar, tracked exactly like warnings."""
    base = baseline or {}
    rec_known = known_records([k for k, _ in records], base)
    items = [(normalise(w), w, known_as(w, base)) for w in warnings] + [(k, t, rec_known[k]) for k, t in records]
    since = {k: base.get(src, today) for k, _, src in items}
    lines = []
    for key, w, src in items:
        first = since[key]
        if src is None:
            lines.append(f"- NEW: {_neutral(w[:200])}")
            continue
        try:
            age = (date.fromisoformat(today) - date.fromisoformat(first)).days
        except ValueError:
            age = 0
        tag = f"long-standing, unchanged since {first} ({age // 7} weeks)" if age > LONG_STANDING_DAYS \
            else f"known, unchanged since {first}"
        lines.append(f"- {tag}: {_neutral(w[:200])}")
    text = ""
    if lines:
        text = "\n\nBuild warnings and withheld/skipped records (only NEW ones hold the PR):\n" + "\n".join(lines)
    block = json.dumps({"v": 1, "since": since}, sort_keys=True).replace("-", "\\u002d")  # json.loads restores it unchanged
    return text + f"\n\n<!-- hold-baseline: {block} -->\n", since


def _warning_reason(kind, warnings, baseline):
    new = new_warnings(warnings, baseline)
    if not new:
        return None
    qual = "" if baseline is None else "new "
    return f"the {kind} build printed {len(new)} {qual}warning(s); first: {new[0][:160]}"


def visa_hold(body: str, build_log: str, baseline=None):
    warnings = [l for l in build_log.splitlines() if l.startswith("WARNING:")]
    reason = _warning_reason("visa", warnings, baseline)
    if reason:
        return reason
    m = re.search(r"(\d+) changed row\(s\)\.", body)
    if m is None and "No category or stay changes" not in body:
        return "the changed-row count could not be read from the PR body"
    n = int(m.group(1)) if m else 0
    if n > VISA_MAX_CHANGED_ROWS:
        return f"{n} changed rows (more than {VISA_MAX_CHANGED_ROWS})"
    return None


# build_advisory.py warn() lines the sidecar already reports (skipped, carried, withheld rows). Matched
# by prefix only: a line that merely mentions "withheld" (a dropped-note message) is not one of them.
_COVERED_BY_SIDECAR = re.compile(r"warning: (SKIPPED |CARRIED |DE \S+ (entry )?withheld)")


def advisory_warnings(build_log: str) -> list:
    """The build's 'warning:' lines that are not about a skipped, carried or withheld record (drift,
    a situation flag, notes left out, an overlong note)."""
    return [l for l in build_log.splitlines()
            if l.startswith("warning:") and not _COVERED_BY_SIDECAR.match(l)]


def record_key(r):
    """Identity of a sidecar record: kind, country code (or row name) and sha12 of the sentence. A reworded
    sentence therefore has a new key (known_records decides whether that matters). None for a record that cannot be read (always new)."""
    if not isinstance(r, dict) or not isinstance(r.get("code"), str):
        return None
    if r.get("skipped"):
        kind = f"{'carried' if r.get('carried') else 'skipped'}:{r.get('source', '?')}"
        sha = ""  # the text carries dates and counts; the row's name is its identity
    else:
        kind = "sibling" if r.get("siblingPublished") else "withheld"
        sha = str(r.get("sha") or "")
        if not sha:  # hashless (page text missing, note too long, situationOnly): "~" keeps it out of the loose match
            sha = "~" + hashlib.sha256(str(r.get("sentence", "")).encode()).hexdigest()
    return f"rec|{kind}|{r['code']}|{sha[:12]}"


def record_pairs(sidecar):
    return [(k, f"{k.split('|')[1]} {k.split('|')[2]}: {str(r.get('sentence', ''))[:140]}")
            for r in sidecar if isinstance(r, dict) and (k := record_key(r))]


def _loose_parts(key):
    """(kind, code) of a withheld key that carries a real 12-hex sentence sha, else None. Hashless records
    ("~" prefix, see record_key, or the older keys of those) never take part in the loose match, and
    neither do sibling records: their German entry is published, so a reworded sentence is visible."""
    parts = key.split("|")
    if len(parts) == 4 and parts[0] == "rec" and parts[1] == "withheld" \
            and re.fullmatch(r"[0-9a-f]{12}", parts[3]):
        return parts[1], parts[2]
    return None


def known_records(keys, base):
    """{key: baseline key it is already known under, or None} for this week's record keys. Besides an
    exact match, a withheld record is known when the baseline already withheld that country under a
    different sentence, but only when it REPLACES it: this week's distinct sha-bearing records of that
    kind and country must not outnumber the baseline's, so a second distinct unreviewed sentence still
    holds. The German entry is absent from the shipped data either way, so a reworded sentence changes
    nothing a reviewer could act on; it inherits the earliest first-seen date. Hashless, skipped and
    carried records need an exact match, and withheld and sibling never stand in for each other (the
    entry's publication status changed). A country that was not withheld before is still new."""
    keys = set(keys)
    mine, theirs = {}, {}
    for k in keys:
        g = _loose_parts(k)
        if g:
            mine[g] = mine.get(g, 0) + 1
    for k in base:
        g = _loose_parts(k)
        if g:
            theirs.setdefault(g, []).append(k)
    out = {}
    for k in keys:
        if k in base:
            out[k] = k
            continue
        g = _loose_parts(k)
        same = theirs.get(g, []) if g else []
        out[k] = min(same, key=lambda x: (base[x], x)) if same and mine[g] <= len(same) else None
    return out


def _always_hold(body, sidecar):
    """Reasons no baseline may wave through: an overdue or expired German carry, and any change of a
    withheld country's German entry (a stance change) listed in the PR body."""
    for r in sidecar:
        if not isinstance(r, dict):
            continue
        if r.get("carryOverdue") or r.get("carryExpired"):
            what = "an overdue German carry" if r.get("carryOverdue") else "an expired German carry"
            return f"{what} for {r.get('code')} needs review"
        code = r.get("code")
        if (isinstance(code, str) and not r.get("skipped")
                and re.search(rf"^\s*{re.escape(code)} DE: (?!same stance)", body, re.M)):
            return f"the German stance of withheld {code} changed"
    return None


def advisory_hold(body: str, sidecar, build_log: str = "", baseline=None):
    """sidecar: the parsed quarantine list, or None when unreadable."""
    if not isinstance(sidecar, list):
        return "the build's withheld/skipped list could not be read"
    if baseline is None:
        # No readable baseline: every record holds, with the original message.
        if sidecar:
            carried = sum(1 for r in sidecar if isinstance(r, dict) and (r.get("carried") or r.get("carriedForward")))
            skipped = sum(1 for r in sidecar if isinstance(r, dict) and r.get("skipped") and not r.get("carried"))
            return (f"the build skipped {skipped}, carried {carried} and withheld "
                    f"{len(sidecar) - skipped - carried} (or other) record(s)")
    else:
        always = _always_hold(body, sidecar)
        if always:
            return always
        rec_known = known_records([k for r in sidecar if (k := record_key(r))], baseline)
        new = [r for r in sidecar if rec_known.get(record_key(r) or "") is None]
        if new:
            return (f"the build has {len(new)} new withheld/skipped/carried record(s); first: "
                    f"{(record_key(new[0]) or 'unreadable record')[:160]}")
    reason = _warning_reason("advisory", advisory_warnings(build_log), baseline)
    if reason:
        return reason
    m = re.search(r"(\d+) change\(s\)", body)
    if m is None:
        return "the change count could not be read from the PR body"
    if int(m.group(1)) > ADVISORY_MAX_CHANGES:
        return f"{m.group(1)} changed entries (more than {ADVISORY_MAX_CHANGES})"
    return None


def _read(path):
    try:
        return Path(path).read_text(encoding="utf-8")
    except (OSError, UnicodeDecodeError):
        return None


def _take(a, flag):
    if flag in a:
        i = a.index(flag)
        v = a[i + 1] if i + 1 < len(a) else None
        del a[i:i + 2]
        return v
    return None


def main(argv=None) -> int:
    a = list(sys.argv[1:] if argv is None else argv)
    baseline_path = _take(a, "--baseline")
    today = _take(a, "--today") or datetime.now(timezone.utc).strftime("%Y-%m-%d")
    if a[:1] not in (["visa"], ["advisory"]) or len(a) != (3 if a[0] == "visa" else 4):
        print(__doc__, file=sys.stderr)
        return 2
    body = _read(a[1])
    if body is None:
        print("the PR body file could not be read")
        return 0
    baseline = None
    if baseline_path:
        try:
            baseline = baseline_from_prs(json.loads(_read(baseline_path) or ""))
        except ValueError:
            baseline = None
    if baseline is None:
        print("::notice::No readable warning baseline from the last merged data PR; any warning or record holds.",
              file=sys.stderr)
    log = _read(a[2] if a[0] == "visa" else a[3])
    if a[0] == "visa":
        reason = "the build log could not be read" if log is None else visa_hold(body, log, baseline)
        warnings = [l for l in (log or "").splitlines() if l.startswith("WARNING:")]
    else:
        try:
            sidecar = json.loads(_read(a[2]) or "")
        except ValueError:
            sidecar = None
        reason = "the build log could not be read" if log is None else advisory_hold(body, sidecar, log, baseline)
        warnings = advisory_warnings(log or "")
    if log is not None:
        try:
            recs = record_pairs(sidecar) if a[0] == "advisory" and isinstance(sidecar, list) else ()
            text, _ = warning_report(warnings, baseline, today, recs)
            Path(a[1]).write_text(body.rstrip("\n") + text, encoding="utf-8")
        except OSError:
            pass  # next week then finds no block and holds on any warning: fail closed
    if reason:
        print(_neutral(reason))  # it is appended to the PR body after the block
    return 0


if __name__ == "__main__":
    sys.exit(main())
