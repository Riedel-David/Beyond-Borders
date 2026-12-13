"""Climate zones: a country's admin-1 units merged into two to four contiguous zones.

The app does not show 77 Thai provinces; it shows North, Central, South. Units are merged
bottom-up (Ward linkage on the twelve monthly temperatures and precipitations, only across a shared
border, so a zone is always one connected piece) until the remaining zones differ by a visible
amount, never more than MAX_ZONES. Everything here is stdlib and deterministic: the same units in,
the same zones out, so a refresh never reshuffles names for no reason.

A zone is: its value (cos-latitude weighted mean of its cells, done by the caller), a compass name
from where its cells sit inside the country, and an outline (the union of its units, simplified)
that the app draws as a mini map. Nothing is hand-kept per country.
"""
import math

MAX_ZONES = 4
MIN_SHARE = 0.10    # a zone with less than this share of the country's land weight is merged away
T_SCALE = 2.0       # degrees C: a monthly difference of this size is one unit of distance
P_SCALE = 3.0       # sqrt(mm): the same for precipitation (sqrt, so wet-season differences do not drown the dry)
D_MIN = 0.75        # zones closer than this (RMS over the year, in units above) are not told apart
BOX = 1000          # outline coordinates are integers in 0..BOX on the longer side
SIMPLIFY = 0.007    # Douglas-Peucker tolerance, as a share of the longer side
NAME_FIT = 0.35     # squared distance, in half-extents, a zone may sit from its compass anchor
MIN_PART = 0.01     # a land part (island, exclave) under this share of the country's area is not drawn or framed
MIN_RING = 0.0004   # an island smaller than this share of the box area is not drawn


# ---- names ---------------------------------------------------------------------------------

# Offset of the zone's centre from the country's centre, in half-extents (x east, y north).
ANCHORS = {"NW": (-1.0, 1.0), "N": (0.0, 0.75), "NE": (1.0, 1.0),
           "W": (-0.75, 0.0), "C": (0.0, 0.0), "E": (0.75, 0.0),
           "SW": (-1.0, -1.0), "S": (0.0, -0.75), "SE": (1.0, -1.0)}
ORDER = ("NW", "N", "NE", "W", "C", "E", "SW", "S", "SE")   # reading order, also the chip order

NAMES = {
    "en": {"N": "North", "S": "South", "E": "East", "W": "West", "C": "Central",
           "NE": "Northeast", "NW": "Northwest", "SE": "Southeast", "SW": "Southwest"},
    "de": {"N": "Norden", "S": "Süden", "E": "Osten", "W": "Westen", "C": "Mitte",
           "NE": "Nordosten", "NW": "Nordwesten", "SE": "Südosten", "SW": "Südwesten"},
    "es": {"N": "Norte", "S": "Sur", "E": "Este", "W": "Oeste", "C": "Centro",
           "NE": "Noreste", "NW": "Noroeste", "SE": "Sureste", "SW": "Suroeste"},
    "fr": {"N": "Nord", "S": "Sud", "E": "Est", "W": "Ouest", "C": "Centre",
           "NE": "Nord-Est", "NW": "Nord-Ouest", "SE": "Sud-Est", "SW": "Sud-Ouest"},
    "pt": {"N": "Norte", "S": "Sul", "E": "Leste", "W": "Oeste", "C": "Centro",
           "NE": "Nordeste", "NW": "Noroeste", "SE": "Sudeste", "SW": "Sudoeste"},
    "ru": {"N": "Север", "S": "Юг", "E": "Восток", "W": "Запад", "C": "Центр",
           "NE": "Северо-восток", "NW": "Северо-запад", "SE": "Юго-восток", "SW": "Юго-запад"},
    "uk": {"N": "Північ", "S": "Південь", "E": "Схід", "W": "Захід", "C": "Центр",
           "NE": "Північний схід", "NW": "Північний захід", "SE": "Південний схід", "SW": "Південний захід"},
}


def assign_names(offsets, weights):
    """Unique compass labels for zone offsets [(x, y)]: the assignment with the least total distance,
    each zone's distance counting by its weight so the big zone gets the label that suits it and a
    small one makes do. Returns (labels, the worst squared distance to an anchor).

    Picking the nearest label per zone can give two zones the same one; trying every distinct
    assignment (at most 9P4) cannot, and it is the same answer when nothing collides.
    """
    best, best_cost = None, None

    def go(i, used, cost, chosen):
        nonlocal best, best_cost
        if best_cost is not None and cost >= best_cost:
            return
        if i == len(offsets):
            best, best_cost = list(chosen), cost
            return
        for lab in ORDER:
            if lab in used:
                continue
            ax, ay = ANCHORS[lab]
            d = (offsets[i][0] - ax) ** 2 + (offsets[i][1] - ay) ** 2
            used.add(lab)
            chosen.append(lab)
            go(i + 1, used, cost + d * weights[i], chosen)
            chosen.pop()
            used.discard(lab)

    go(0, set(), 0.0, [])
    worst = max(((o[0] - ANCHORS[b][0]) ** 2 + (o[1] - ANCHORS[b][1]) ** 2) for o, b in zip(offsets, best))
    return best, worst


# ---- adjacency ------------------------------------------------------------------------------

def _key(pt):
    return (round(pt[0], 5), round(pt[1], 5))


def adjacency(units):
    """{i: set of j}: units that share at least two boundary vertices; islands and exclaves are
    joined to the nearest unit by label point, so the graph is always one piece."""
    owners = {}
    for i, u in enumerate(units):
        for poly in u["polys"]:
            for ring in poly:
                for pt in ring:
                    owners.setdefault(_key(pt), set()).add(i)
    shared = {}
    for s in owners.values():
        if len(s) > 1:
            s = sorted(s)
            for a in range(len(s)):
                for b in range(a + 1, len(s)):
                    shared[(s[a], s[b])] = shared.get((s[a], s[b]), 0) + 1
    adj = {i: set() for i in range(len(units))}
    for (a, b), n in shared.items():
        if n >= 2:
            adj[a].add(b)
            adj[b].add(a)
    while True:
        comp = _components(adj)
        if len(comp) < 2:
            return adj
        main = comp[0]
        best = None
        for other in comp[1:]:
            for a in main:
                for b in other:
                    d = _dist(units[a]["label"], units[b]["label"])
                    if best is None or d < best[0]:
                        best = (d, a, b)
        adj[best[1]].add(best[2])
        adj[best[2]].add(best[1])


def _dist(p, q):
    return math.hypot((p[0] - q[0]) * math.cos(math.radians((p[1] + q[1]) / 2)), p[1] - q[1])


def _components(adj):
    seen, out = set(), []
    for s in sorted(adj):
        if s in seen:
            continue
        comp, stack = [], [s]
        seen.add(s)
        while stack:
            x = stack.pop()
            comp.append(x)
            for y in adj[x]:
                if y not in seen:
                    seen.add(y)
                    stack.append(y)
        out.append(sorted(comp))
    out.sort(key=lambda c: (-len(c), c[0]))
    return out


# ---- clustering ----------------------------------------------------------------------------

def _vec(t, p):
    """12 temperatures (0.1 C) and 12 precipitations (mm) as one scaled vector."""
    return [v / 10.0 / T_SCALE for v in t] + [math.sqrt(max(v, 0.0)) / P_SCALE for v in p]


def _d2(a, b):
    return sum((x - y) ** 2 for x, y in zip(a, b)) / 12.0


def cluster(units, adj, max_zones=MAX_ZONES):
    """Groups of unit indices. units: [{"w": weight, "t": [12], "p": [12]}], adj from adjacency()."""
    cl = {}
    for i, u in enumerate(units):
        v = _vec(u["t"], u["p"])
        cl[i] = {"w": u["w"], "v": v, "m": [i], "n": set(adj[i])}
    total = sum(c["w"] for c in cl.values())

    def merge(a, b):
        ca, cb = cl[a], cl.pop(b)
        w = ca["w"] + cb["w"]
        ca["v"] = [(x * ca["w"] + y * cb["w"]) / w for x, y in zip(ca["v"], cb["v"])]
        ca["w"], ca["m"] = w, ca["m"] + cb["m"]
        ca["n"] = (ca["n"] | cb["n"]) - {a, b}
        for k in cb["n"]:
            if k != a:
                cl[k]["n"].discard(b)
                cl[k]["n"].add(a)
        cl[a]["n"].discard(a)

    def pairs():
        for a in sorted(cl):
            for b in sorted(cl[a]["n"]):
                if a < b:
                    d2 = _d2(cl[a]["v"], cl[b]["v"])
                    ward = cl[a]["w"] * cl[b]["w"] / (cl[a]["w"] + cl[b]["w"]) * d2
                    yield ward, d2, a, b

    while len(cl) > 1:
        ps = list(pairs())
        if not ps:
            break
        close = [p for p in ps if p[1] < D_MIN ** 2]
        tiny = [a for a in sorted(cl) if len(cl) > 2 and cl[a]["w"] < MIN_SHARE * total and cl[a]["n"]]
        if close:
            _, _, a, b = min(close)
        elif len(cl) > max_zones:
            _, _, a, b = min(ps)
        elif tiny:
            s = min(tiny, key=lambda x: (cl[x]["w"], x))
            # the smallest zone joins the neighbour it resembles most
            _, a, b = min((d2, min(x, y), max(x, y)) for _, d2, x, y in ps if s in (x, y))
        else:
            break
        merge(a, b)
    return [sorted(c["m"]) for _, c in sorted(cl.items())]


# ---- outlines ------------------------------------------------------------------------------

def _area(ring):
    return sum(ring[k][0] * ring[(k + 1) % len(ring)][1] - ring[(k + 1) % len(ring)][0] * ring[k][1]
               for k in range(len(ring))) / 2.0


def union_rings(units, members):
    """Rings of the union of the units: every ring edge is kept unless a unit of the zone has the
    same edge the other way round (a shared border), then the leftovers are chained."""
    edges = {}
    for i in members:
        for poly in units[i]["draw"]:
            for k, ring in enumerate(poly):
                pts = [_key(p) for p in ring]
                if pts[0] == pts[-1]:
                    pts = pts[:-1]
                if len(pts) < 3:
                    continue
                # outer rings counter-clockwise, holes clockwise, whatever the file says
                ccw = _area(pts) > 0
                if ccw != (k == 0):
                    pts.reverse()
                for a in range(len(pts)):
                    e = (pts[a], pts[(a + 1) % len(pts)])
                    if e[0] != e[1]:
                        edges[e] = edges.get(e, 0) + 1
    live = {}
    for (a, b), n in sorted(edges.items()):
        if (b, a) in edges:
            continue
        live.setdefault(a, []).append(b)
    rings = []
    for start in sorted(live):
        while live.get(start):
            ring, cur, closed = [start], start, False
            while live.get(cur):
                nxt = live[cur].pop(0)
                if nxt == start:
                    closed = True
                    break
                ring.append(nxt)
                cur = nxt
            # A chain that ran out of edges before getting home is a gap in the data, not a
            # shape: drawing it would add a straight closing edge that is not on the map.
            if closed and len(ring) >= 3:
                rings.append(ring)
    return rings


def simplify_ring(ring, tol):
    """Douglas-Peucker on a closed ring (cut at the point farthest from the first)."""
    if len(ring) < 4:
        return ring
    far = max(range(len(ring)), key=lambda k: (ring[k][0] - ring[0][0]) ** 2 + (ring[k][1] - ring[0][1]) ** 2)
    a = _dp(ring[0:far + 1], tol)
    b = _dp(ring[far:] + [ring[0]], tol)
    return a[:-1] + b[:-1]


def _dp(pts, tol):
    if len(pts) < 3:
        return pts
    (x1, y1), (x2, y2) = pts[0], pts[-1]
    dx, dy = x2 - x1, y2 - y1
    norm = math.hypot(dx, dy)
    best, bi = -1.0, 0
    for k in range(1, len(pts) - 1):
        x, y = pts[k]
        d = abs(dy * (x - x1) - dx * (y - y1)) / norm if norm else math.hypot(x - x1, y - y1)
        if d > best:
            best, bi = d, k
    if best <= tol:
        return [pts[0], pts[-1]]
    return _dp(pts[:bi + 1], tol)[:-1] + _dp(pts[bi:], tol)


def significant_parts(units):
    """Sets u["draw"]: the polygons worth drawing. Scattered islands (Hawaii, Easter Island, the
    Faroes) would stretch the mini map until the country was a speck, so parts under MIN_PART of
    the country's land area go; a unit that would be left with nothing keeps its largest part."""
    def size(poly):
        mid = sum(p[1] for p in poly[0]) / len(poly[0])
        return abs(_area(poly[0])) * math.cos(math.radians(mid))
    total = sum(size(poly) for u in units for poly in u["polys"]) or 1.0
    for u in units:
        keep = [poly for poly in u["polys"] if size(poly) >= MIN_PART * total]
        u["draw"] = keep or [max(u["polys"], key=size)]


def frame(units):
    """How to put the country's coordinates into the box: (shift east?, min x, max y, scale, w, h).
    x is longitude times cos(mid latitude); a country that straddles the antimeridian is shifted."""
    lons = [p[0] for u in units for poly in u["draw"] for ring in poly for p in ring]
    lats = [p[1] for u in units for poly in u["draw"] for ring in poly for p in ring]
    shift = min(lons) < -150 and max(lons) > 150
    if shift:
        lons = [x + 360 if x < 0 else x for x in lons]
    k = math.cos(math.radians((min(lats) + max(lats)) / 2))
    x0, y1 = min(lons) * k, max(lats)
    w, h = (max(lons) - min(lons)) * k, max(lats) - min(lats)
    scale = BOX / max(w, h)
    return {"shift": shift, "k": k, "x0": x0, "y1": y1, "scale": scale,
            "w": int(round(w * scale)), "h": int(round(h * scale))}


def project(pt, fr):
    x = pt[0] + 360 if fr["shift"] and pt[0] < 0 else pt[0]
    return ((x * fr["k"] - fr["x0"]) * fr["scale"], (fr["y1"] - pt[1]) * fr["scale"])


def outline(units, members, fr):
    """The zone's rings as flat integer lists [x0, y0, x1, y1, ...] in box coordinates."""
    rings = []
    for ring in union_rings(units, members):
        pr = [project(p, fr) for p in ring]
        rings.append(simplify_ring(pr, SIMPLIFY * BOX))
    rings = [r for r in rings if len(r) >= 3]
    big = [r for r in rings if abs(_area(r)) >= MIN_RING * BOX * BOX]
    if not big and rings:
        big = [max(rings, key=lambda r: abs(_area(r)))]
    out = []
    for r in big:
        flat, last = [], None
        for x, y in r:
            q = (int(round(x)), int(round(y)))
            if q != last:
                flat += [q[0], q[1]]
                last = q
        if len(flat) >= 6:
            out.append(flat)
    return out


def centre_offsets(groups, cell_xy, fallback_xy):
    """Each group's centre as an offset from the country's, in half-extents, clamped to +-1.

    The country's middle and extent are those of the middle 80 percent of its cells on each axis,
    so one far-flung region (Alaska) does not make every other zone "central". One scale for both
    axes: in a long thin country (Chile, Vietnam) the short axis stays short, so the zones are
    North / Central / South, not West / Central / East. cell_xy(i) -> [(x, y)] of the unit's own
    cells, x east and y north; fallback_xy(i) -> one point, for a zone made only of units with
    no cell of their own.
    """
    pts = [[p for i in g for p in cell_xy(i)] or [fallback_xy(i) for i in g] for g in groups]
    allp = [p for ps in pts for p in ps]

    def span(vals):
        v = sorted(vals)
        return v[int(0.1 * (len(v) - 1))], v[int(math.ceil(0.9 * (len(v) - 1)))]
    x0, x1 = span([p[0] for p in allp])
    y0, y1 = span([p[1] for p in allp])
    h = max((x1 - x0) / 2, (y1 - y0) / 2, 1e-9)
    cx, cy = (x0 + x1) / 2, (y0 + y1) / 2

    def clamp(v):
        return max(-1.0, min(1.0, v))
    return [(clamp((sum(p[0] for p in ps) / len(ps) - cx) / h), clamp((sum(p[1] for p in ps) / len(ps) - cy) / h))
            for ps in pts]
