"""What changed between two advisory.json files, for the weekly data pull request.

  data_pr.py changed OLD NEW        prints "true" or "false"
  data_pr.py withheld FILE          prints the withheld German entries from FILE, one line each, nothing if none
  data_pr.py skipped FILE           prints the advisory rows the build skipped (one line each, nothing if none)
  data_pr.py withheld-codes FILE    prints the withheld country codes, comma-separated, siblings left out
  data_pr.py withheld-notice FILE   prints one line per country that has no German advice at all this week
  data_pr.py body OLD NEW [--limit N] [--quarantine FILE]
                                    prints the changed countries, one line each, and the German
                                    entries the build withheld (FILE: build_advisory --quarantine-out)

"Changed" means anything but the fields that move on every build: the top-level generatedAt and
each source's fetchedAt (build_advisory.keep_if_unchanged leaves both alone only when nothing else
moved, so a rebuild that found no advisory change still differs from main in those two). A source's
label counts. A missing or unreadable OLD (nothing on main yet) counts as changed; an unreadable NEW
is an error, because the build has already refused to write a bad file.

Standard library only; run with python3 -I.
"""
import argparse
import json
import sys
from pathlib import Path

VOLATILE_SOURCE_KEYS = ("fetchedAt",)
DEFAULT_LIMIT = 40
MAX_FIELD = 80
WITHHELD_UNAVAILABLE = "withheld list unavailable: check the job log"


def load(path):
    """The parsed document, or None when the file is absent or not a JSON object."""
    try:
        doc = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    return doc if isinstance(doc, dict) else None


def comparable(doc):
    """The document without generatedAt and the sources' fetchedAt."""
    out = {k: v for k, v in doc.items() if k != "generatedAt"}
    sources = out.get("sources")
    if isinstance(sources, dict):
        out["sources"] = {
            k: ({a: b for a, b in v.items() if a not in VOLATILE_SOURCE_KEYS} if isinstance(v, dict) else v)
            for k, v in sources.items()
        }
    return out


def changed(old, new) -> bool:
    return old is None or comparable(old) != comparable(new)


def short(text, cap=MAX_FIELD) -> str:
    s = str(text).replace("\n", " ").replace("`", "'")
    return s if len(s) <= cap else s[:cap - 3] + "..."


def describe(entry) -> str:
    return f"{entry.get('stance', '?')} {short(entry.get('label', ''))}"


def _core(entry):
    """The entry without its full `text`, which changes whenever a source rewrites a page and is not a rating."""
    return {k: v for k, v in entry.items() if k != "text"} if isinstance(entry, dict) else entry


def text_only_changes(old, new) -> int:
    """(country, source) entries whose only difference is `text` (added, removed or reworded). They are not counted
    as changes: the first publication adds text to every entry, and a quiet week rewrites dozens of pages, neither
    of which is the unusual week the data PR hold and the content gate exist to stop."""
    old_c = (old or {}).get("countries") or {}
    new_c = new.get("countries") or {}
    n = 0
    for code in set(old_c) & set(new_c):
        for src in set(old_c[code]) & set(new_c[code]):
            o, e = old_c[code][src], new_c[code][src]
            if o != e and _core(o) == _core(e):
                n += 1
    return n


def change_lines(old, new):
    """One line per changed (country, source), sorted by country then source, then source labels. An entry whose
    only change is its `text` has no line (see text_only_changes)."""
    lines = []
    old_c = (old or {}).get("countries") or {}
    new_c = new.get("countries") or {}
    for code in sorted(set(old_c) | set(new_c)):
        o_row, n_row = old_c.get(code) or {}, new_c.get(code) or {}
        for src in sorted(set(o_row) | set(n_row)):
            o, n = o_row.get(src), n_row.get(src)
            if o == n or (o is not None and n is not None and _core(o) == _core(n)):
                continue
            if o is None:
                lines.append(f"{code} {src}: added: {describe(n)}")
            elif n is None:
                lines.append(f"{code} {src}: removed (was {describe(o)})")
            elif (o.get("stance"), o.get("label")) != (n.get("stance"), n.get("label")):
                lines.append(f"{code} {src}: {describe(o)} -> {describe(n)}")
            else:
                keys = sorted(k for k in set(o) | set(n) if o.get(k) != n.get(k))
                lines.append(f"{code} {src}: same stance and label, changed {', '.join(keys)}")
    old_s = (old or {}).get("sources") or {}
    for src, v in sorted((new.get("sources") or {}).items()):
        o_label = (old_s.get(src) or {}).get("label") if isinstance(old_s.get(src), dict) else None
        n_label = v.get("label") if isinstance(v, dict) else None
        if o_label != n_label:
            lines.append(f"source {src}: label {short(o_label)} -> {short(n_label)}")
    return lines


def withheld_lines(entries, limit=DEFAULT_LIMIT):
    """'CODE [sha12] sentence' per withheld German sentence (no brackets when there is no hash; a
    suffix when a sibling entry of the code still published, or last week's stance and its age when it
    was carried forward), capped like the changes list. An unreadable list (load_withheld's marker) is
    one line saying so; any other non-list gives []."""
    if entries == WITHHELD_UNAVAILABLE:
        return [WITHHELD_UNAVAILABLE]
    if not isinstance(entries, list):
        return []
    lines = []
    for r in entries:
        if isinstance(r, dict) and isinstance(r.get("code"), str) and not r.get("skipped"):
            sha = str(r.get("sha", ""))[:12]
            tag = f"[{sha}] " if sha else ""
            note = " (sibling entry published)" if r.get("siblingPublished") else ""
            if r.get("carryExpired"):
                note = " \u2014 GERMAN ENTRY DROPPED, carry expired" + (
                    f" (last entry {short(str(r['ageDays']))} days old)" if r.get("ageDays") is not None else "")
            if r.get("textOnlyPublished"):
                note = " \u2014 published as a text-only German entry (page text, no level)"
            if r.get("carriedForward"):
                age = r.get("ageDays")
                note = (f" \u2014 kept last week's German stance {short(str(r.get('previousStance', '')))}"
                        + (f", {short(str(age))} days old" if age is not None else "")
                        + (" \u2014 OVERDUE, past the carry limit" if r.get("carryOverdue") else ""))
            lines.append(f"{short(r['code'])} {tag}{short(r.get('sentence', ''), 200)}{note}")
    if len(lines) > limit:
        lines = lines[:limit] + [f"... and {len(lines) - limit} more"]
    return lines


def skipped_lines(entries, limit=DEFAULT_LIMIT):
    """'SOURCE name: reason' per advisory row the build skipped (records with skipped=True in the sidecar)."""
    if entries == WITHHELD_UNAVAILABLE:
        return [WITHHELD_UNAVAILABLE]
    if not isinstance(entries, list):
        return []
    lines = [f"{short(r.get('source', '?'))} {short(r['code'])}: {short(r.get('sentence', ''), 200)}"
             for r in entries if isinstance(r, dict) and r.get("skipped") and isinstance(r.get("code"), str)]
    if len(lines) > limit:
        lines = lines[:limit] + [f"... and {len(lines) - limit} more"]
    return lines


def withheld_notice(entries):
    """Loud lines, most urgent first: an OVERDUE carry (a stance 2+ German entry still published past the carry
    limit), then one per country shown with no German advice at all (withheld and not carried forward), then
    one per entry dropped because its stance-1 carry expired. A code gets exactly one of the last two.
    Carried-forward and sibling-published countries still show German advice."""
    if not isinstance(entries, list):
        return []
    recs = [r for r in entries if isinstance(r, dict) and isinstance(r.get("code"), str) and not r.get("skipped")]
    overdue = {}
    for r in recs:
        if r.get("carryOverdue"):
            overdue[r["code"]] = r
    out = []
    for c in sorted(overdue):
        r = overdue[c]
        age = r.get("ageDays")
        out.append(f"OVERDUE GERMAN CARRY (stance {short(str(r.get('previousStance', '?')))}, "
                   f"{short(str(age)) if age is not None else 'unknown'} days old) for {short(c)}: needs a person to review.")
    expired = {r["code"] for r in recs if r.get("carryExpired") and not r.get("siblingPublished")}
    nothing = {}
    for r in recs:
        if (not r.get("siblingPublished") and not r.get("carriedForward") and r["code"] not in expired):
            nothing.setdefault(r["code"], []).append(r)
    for c in sorted(nothing):
        if all(r.get("situationOnly") for r in nothing[c]):
            out.append(f"NO GERMAN ADVICE IS SHOWN for {short(c)}: withheld because the AA situation flag is set "
                       "and not modelled; clears itself when the AA clears it.")
        else:
            out.append(f"NO GERMAN ADVICE IS SHOWN for {short(c)} until the withheld sentence is reviewed.")
    out += [f"GERMAN ENTRY DROPPED, carry expired, for {short(c)}: needs a person to review." for c in sorted(expired)]
    return out


def withheld_codes(entries):
    """Sorted country codes whose German entry is withheld (not the sibling-published ones)."""
    if not isinstance(entries, list):
        return []
    return sorted({r["code"] for r in entries if isinstance(r, dict) and isinstance(r.get("code"), str)
                   and not r.get("siblingPublished") and not r.get("skipped")})


def load_withheld(path):
    """The list the build wrote. Unreadable or malformed is said on stderr and gives WITHHELD_UNAVAILABLE,
    which body() and withheld_lines() print as a visible line: a PR with no withheld section would
    otherwise look like 'none withheld'."""
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        print(f"warning: cannot read the withheld list {path}: {e}", file=sys.stderr)
        return WITHHELD_UNAVAILABLE
    if not isinstance(data, list):
        print(f"warning: the withheld list {path} is not a JSON list", file=sys.stderr)
        return WITHHELD_UNAVAILABLE
    return data


def body(old, new, limit=DEFAULT_LIMIT, withheld=None) -> str:
    lines = change_lines(old, new)
    shown = lines[:limit]
    notice = withheld_notice(withheld)
    out = [*notice, *([""] if notice else [])]
    out += [f"{len(lines)} change(s), as stance and label (0 = no advisory, 3 = advised against):", ""]
    out += shown
    if len(lines) > limit:
        out.append(f"... and {len(lines) - limit} more")
    texts = text_only_changes(old, new)
    if texts:
        out += ["", f"The advisory text of {texts} entr{'y' if texts == 1 else 'ies'} changed with no change of stance or label "
                "(not counted above)."]
    held = withheld_lines(withheld, limit)
    if held == [WITHHELD_UNAVAILABLE]:
        out += ["", WITHHELD_UNAVAILABLE]
    elif held:
        out += ["", "German entries withheld this week (no German entry is shown for these countries until "
                "the sentence is reviewed in tools/advisory/de_reviewed.json; a [no hash] entry has no sentence to review: "
                "raise DE_NOTE_MAX_CHARS or change the extractor):", *held]
    skipped = skipped_lines(withheld, limit)
    if skipped:
        out += ["", "Advisory rows SKIPPED or CARRIED this week (a skipped row was left out of the file, so the app shows "
                "'No data' for that source and country, even where last week had a rating; a CARRIED row is last "
                "week's row kept unchanged and NOT refreshed; fix the cause upstream or in the alias tables):", *skipped]
    return "\n".join(out)


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("command", choices=("changed", "body", "withheld", "skipped", "withheld-codes", "withheld-notice"))
    ap.add_argument("old")
    ap.add_argument("new", nargs="?")
    ap.add_argument("--limit", type=int, default=DEFAULT_LIMIT)
    ap.add_argument("--quarantine", help="the build's --quarantine-out file")
    args = ap.parse_args(argv)
    if args.command == "withheld-codes":
        print(",".join(withheld_codes(load_withheld(args.old))))
        return 0
    if args.command == "withheld-notice":
        print("\n".join(withheld_notice(load_withheld(args.old))))
        return 0
    if args.command == "skipped":
        print("\n".join(skipped_lines(load_withheld(args.old), args.limit)))
        return 0
    if args.command == "withheld":
        print("\n".join(withheld_lines(load_withheld(args.old), args.limit)))
        return 0
    if args.new is None:
        ap.error("NEW is required")
    new = load(args.new)
    if new is None:
        print(f"{args.new} is missing or not a JSON object", file=sys.stderr)
        return 2
    old = load(args.old)
    if args.command == "changed":
        print("true" if changed(old, new) else "false")
    else:
        print(body(old, new, args.limit, load_withheld(args.quarantine) if args.quarantine else None))
    return 0


if __name__ == "__main__":
    sys.exit(main())
