"""Link check: follow redirects, classify, and fold the outcome into the published entries.

  ok       a 2xx answer after the redirects
  gone     HTTP 404/410, or the name does not resolve (a hard failure)
  unknown  anything else: 403/401/429/5xx (bot walls, JS shells), TLS trouble, timeouts

An unknown never removes a link that was fine before and never publishes a new one. A gone link is kept after
its first failure (failures: 1) and dropped after the second in a row.
Standard library only.
"""
import socket
import ssl
import urllib.error
import urllib.request

from sources import UA

MAX_FAILURES = 2


def check(url, timeout=25):
    req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 (compatible; " + UA.replace(" (+", "; +") + ")",
                                               "Accept": "text/html,*/*;q=0.8"})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            r.read(2048)
            return "ok" if 200 <= r.status < 300 else "unknown"
    except urllib.error.HTTPError as e:
        return "gone" if e.code in (404, 410) else "unknown"
    except urllib.error.URLError as e:
        return "gone" if isinstance(e.reason, socket.gaierror) else "unknown"
    except (socket.timeout, ssl.SSLError, OSError, ValueError):
        return "unknown"


def apply(chosen, previous, results, today):
    """chosen/previous: {ISO: entry}; results: {ISO: ok|gone|unknown}. Returns (entries, notes)."""
    out, notes = {}, []
    for cc, e in sorted(chosen.items()):
        prev = previous.get(cc)
        same = prev if prev and prev.get("url") == e["url"] else None
        res = results.get(cc, "unknown")
        if res == "ok":
            out[cc] = {**e, "checkedAt": today}
        elif res == "unknown":
            if same:
                out[cc] = dict(same)
            else:
                notes.append(f"{cc}: {e['url']} unverifiable (bot wall or timeout) and not published before: left out")
        else:
            fails = (same or {}).get("failures", 0) + 1 if same else 0
            if same and fails < MAX_FAILURES:
                out[cc] = {**same, "failures": fails}
                notes.append(f"{cc}: {e['url']} is gone ({fails} in a row), kept for now")
            else:
                notes.append(f"{cc}: {e['url']} is gone, dropped" if same else f"{cc}: {e['url']} is gone and was never published: left out")
    # A destination whose chosen link vanished from the sources keeps nothing: it is not carried over.
    return out, notes
