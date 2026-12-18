#!/usr/bin/env python3
"""Content gate of the two OTA publish jobs: judge what is about to go live against what IS live.

    content_gate.py visa     NEW_SITE_DIR BASE_URL LIVE_OUT_DIR [--github-output FILE]
    content_gate.py advisory NEW_ADVISORY_JSON PREVIOUS_ADVISORY_JSON [--github-output FILE]

The data pull requests are held for a human when a week changes too much (tools/ci/auto_merge_hold.py), but the
publish jobs of visa-refresh.yml and advisory-refresh.yml rebuild from upstream on their own and deployed
regardless: a vandalised upstream that flips 300 rows to "visa free" keeps the file size and so passes the size
gate (predeploy_gate.py), reaching every installed app within hours. This gate counts rows against the live files,
with the same limits the PR hold uses (VISA_MAX_CHANGED_ROWS, ADVISORY_MAX_CHANGES, imported from there).

  visa      changed (category, days) rows over all passports, as tools/visa/diff_rows.py counts them. A passport the
            live site does not have yet is not counted (the size gate watches passports that vanish).
  advisory  changed (country, source) entries, as the data PR body counts them (tools/advisory/data_pr.py), and,
            on its own, any entry whose stance fell by MIN_DROP (2) or more levels in one update, or whose row vanished
            while its stance was MIN_DROP or more, and the file growing past OLD_APP_ADVISORY_BYTES (1 MiB, the cap of
            apps up to 0.12.1, which drop a larger manifest entry and stop updating advisories) while the live file is
            not yet past it. The text a source carries is not counted as a change, so only this size check stops the
            first big file from reaching old apps before the release that reads it is on Play. Once the live file is
            over the cap the check is quiet. A country going
            from "do not travel" to "no warning" in a week is what a hijacked or garbled feed looks like; a real
            lifting is stepwise. A RISE is never held: delaying a warning is the worse mistake.

On hold the script prints the reasons, writes `hold=true` and a one-line `reason=` to --github-output, and exits
0; the workflow then publishes the LIVE files again (visa: rebuilds the site from the live passport files with a
fresh generatedAt, which the app's 90-day window needs; advisory: the previous file) instead of the new ones, and
opens an issue. Next week's run judges again against the live files, so an upstream that corrects itself needs
nothing from anyone, and a legitimate large change is released by dispatching the workflow with allow_big_change
(PREDEPLOY_ALLOW_BIG_CHANGE=1 here: the hold is reported as a warning and not applied). The live site not having
the file yet (first publish) is no hold; any other failure to read the live files exits 1 (fail closed: the
previous site stays up).
"""
import hashlib
import importlib.util
import json
import os
import re
import sys
import time
from dataclasses import dataclass, field
from pathlib import Path

TOOLS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(Path(__file__).resolve().parent))


def _load(path: Path, name: str):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


from auto_merge_hold import ADVISORY_MAX_CHANGES, VISA_MAX_CHANGED_ROWS  # noqa: E402

diff_rows = _load(TOOLS / "visa" / "diff_rows.py", "gate_diff_rows")
data_pr = _load(TOOLS / "advisory" / "data_pr.py", "gate_data_pr")
fetch_live = _load(TOOLS / "advisory" / "fetch_live.py", "gate_fetch_live")

MIN_DROP = 2
PASSPORT_FILE_RE = re.compile(r"visa_[a-z]{2}\.json")


@dataclass
class Decision:
    hold: bool = False
    reasons: list = field(default_factory=list)  # why the data is unusual (also when the override lets it through)
    overridden: bool = False
    detail: list = field(default_factory=list)  # a few example lines for the summary

    @property
    def reason(self) -> str:
        return "; ".join(self.reasons)


# The download cap of apps up to 0.12.1 (MAX_ADVISORY_BYTES = 1024 * 1024 in Advisory.kt then).
OLD_APP_ADVISORY_BYTES = 1024 * 1024


def size_reason(old_bytes: int, new_bytes: int):
    """Why the new advisory.json would cut off apps that cap it at OLD_APP_ADVISORY_BYTES, or None. Only the
    crossing counts: a live file that is already over the cap has been judged by whoever released it."""
    if new_bytes > OLD_APP_ADVISORY_BYTES >= old_bytes:
        return (f"advisory.json grows from {old_bytes} to {new_bytes} bytes, over the {OLD_APP_ADVISORY_BYTES} cap "
                "of apps up to 0.12.1 (they would stop getting advisory updates)")
    return None


def decide(count: int, limit: int, what: str, drops: list = (), allow_big: bool = False, detail=(),
           extra=()) -> Decision:
    """Pure: the decision from the counts. [drops] are the multi-level stance falls, one line each; [extra] are
    further reasons to hold."""
    reasons = []
    if count > limit:
        reasons.append(f"{count} changed {what} against the live site (limit {limit})")
    if drops:
        reasons.append(f"{len(drops)} stance fall(s) of {MIN_DROP}+ levels, first: {drops[0]}")
    reasons.extend(extra)
    d = Decision(reasons=reasons, detail=list(detail)[:20] + list(drops)[:20])
    if reasons:
        d.overridden = allow_big
        d.hold = not allow_big
    return d


def visa_changes(live: dict, new: dict):
    """(changed row count, [(passport file, [(code, old, new)])]) from {file name: bytes} on both sides.
    A file the live side lacks is skipped; an unreadable file on either side raises ValueError."""
    sections, total = [], 0
    for name in sorted(new):
        if name not in live:
            continue
        try:
            diffs = diff_rows.diff_rows(diff_rows.rows(json.loads(live[name])), diff_rows.rows(json.loads(new[name])))
        except (ValueError, KeyError, TypeError, AttributeError) as e:
            raise ValueError(f"{name} cannot be compared with the live copy: {e!r}")
        if diffs:
            sections.append((name, diffs))
            total += len(diffs)
    return total, sections


def advisory_changes(old: dict, new: dict):
    """(changed entry count, multi-level stance falls as lines) between two advisory.json documents."""
    try:
        count = len(data_pr.change_lines(old, new))
    except (AttributeError, TypeError) as e:
        raise ValueError(f"an advisory entry is not an object: {e}")
    drops = []
    old_c, new_c = (old.get("countries") or {}), (new.get("countries") or {})
    for code in sorted(old_c):
        for src in sorted(old_c[code]):
            o_e = old_c[code][src]
            n_row = new_c.get(code) or {}
            n_e = n_row.get(src)
            if not isinstance(o_e, dict) or (n_e is not None and not isinstance(n_e, dict)):
                raise ValueError(f"{code} {src}: an advisory entry is not an object")
            o = o_e.get("stance")
            if type(o) is not int:
                continue
            if n_e is None:
                # A skipped or dropped row shows "No data": for a country that was warned about it is the same
                # silence as a fall to 0.
                if o >= MIN_DROP:
                    drops.append(f"{code} {src}: stance {o} -> row gone")
            elif type(n_e.get("stance")) is int and o - n_e["stance"] >= MIN_DROP:
                drops.append(f"{code} {src}: stance {o} -> {n_e['stance']}")
    return count, drops


def fetch_live_visa(base: str, fetch=fetch_live.get, sleep=time.sleep):
    """{file name: bytes} of every live passport file, each checked against the LIVE manifest's sha256 and size. None when the live site has no manifest yet. Raises ValueError for anything else."""
    base = base.rstrip("/")
    try:
        code, raw = fetch_live.fetch_live(f"{base}/manifest.json", None, fetch=fetch, sleep=sleep)
        if code == fetch_live.ABSENT:
            return None
        manifest = json.loads(raw)["passports"]
        out = {}
        for meta in manifest.values():
            name = meta.get("file", "")
            if not PASSPORT_FILE_RE.fullmatch(name):
                raise ValueError(f"the live manifest lists an unexpected file name {name!r}")
            code, body = fetch_live.fetch_live(f"{base}/{name}", f"{base}/manifest.json", fetch=fetch, sleep=sleep)
            if code == fetch_live.ABSENT:
                raise ValueError(f"{name} is listed by the live manifest but not served")
            if len(body) != meta.get("bytes") or hashlib.sha256(body).hexdigest() != meta.get("sha256"):
                raise ValueError(f"{name} does not match the live manifest's size and sha256")
            out[name] = body
        return out
    except (fetch_live.LiveError, KeyError, TypeError, AttributeError) as e:
        raise ValueError(f"the live passport files could not be read: {e}")


def _emit(path, decision: Decision, kind: str) -> None:
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write(f"hold={'true' if decision.hold else 'false'}\n")
            f.write("reason=" + re.sub(r"\s+", " ", f"{kind}: {decision.reason}")[:400].replace("`", "'") + "\n")


def _report(decision: Decision, kind: str) -> None:
    if decision.hold:
        print(f"CONTENT GATE HELD the {kind} publication: {decision.reason}.")
        print("The live files are published again unchanged; the next scheduled run judges again against them.")
    elif decision.overridden:
        print(f"::warning::content gate: {decision.reason}; published anyway (allow_big_change).")
    else:
        print(f"content gate: the {kind} change is within limits.")
    for line in decision.detail:
        print(f"  {line}")


def main(argv) -> int:
    a = list(argv)
    out = None
    if "--github-output" in a:
        i = a.index("--github-output")
        out = a[i + 1] if i + 1 < len(a) else None
        del a[i:i + 2]
    allow = os.environ.get("PREDEPLOY_ALLOW_BIG_CHANGE") == "1"
    try:
        if a[:1] == ["visa"] and len(a) == 4:
            site, live_dir = Path(a[1]), Path(a[3])
            new = {p.name: p.read_bytes() for p in site.glob("visa_*.json")}
            live = fetch_live_visa(a[2])
            if live is None:
                print("content gate: no live manifest yet (first publish); nothing to compare.")
                d = Decision()
            else:
                count, sections = visa_changes(live, new)
                lines = [f"{n.removesuffix('.json')}: {c} {diff_rows.show(o)} -> {diff_rows.show(nw)}"
                         for n, diffs in sections for c, o, nw in diffs]
                d = decide(count, VISA_MAX_CHANGED_ROWS, "visa rows", (), allow, lines)
                live_dir.mkdir(parents=True, exist_ok=True)
                for name, body in live.items():
                    (live_dir / name).write_bytes(body)
            _report(d, "visa")
            _emit(out, d, "visa")
        elif a[:1] == ["advisory"] and len(a) == 3:
            if not Path(a[2]).is_file():
                print("content gate: no live advisory.json yet; nothing to compare.")
                d = Decision()
            else:
                raw_old, raw_new = Path(a[2]).read_bytes(), Path(a[1]).read_bytes()
                old, new = json.loads(raw_old), json.loads(raw_new)
                count, drops = advisory_changes(old, new)
                size = size_reason(len(raw_old), len(raw_new))
                d = decide(count, ADVISORY_MAX_CHANGES, "advisory entries", drops, allow, extra=[size] if size else [])
            _report(d, "advisory")
            _emit(out, d, "advisory")
        else:
            print(__doc__, file=sys.stderr)
            return 2
    except (ValueError, OSError) as e:
        print(f"content gate FAILED, nothing deployed from this run: {e}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
