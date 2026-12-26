#!/usr/bin/env python3
"""cont-235 phase 1c analysis: cross-leg diag timeline diff.

Inputs: pair235b/BASE1.diag.txt, pair235b/CUT.diag.txt (CRUS_SNAP_DIAG streams).
Focus: the deterministic CI=1 treatment blobs (3003,3010), (3011,3011),
(3010,3011) — which deco inputs diverged and when.
"""
import sys

A = "/home/z/my-project/pair235b/BASE1.diag.txt"
B = "/home/z/my-project/pair235b/CUT.diag.txt"

RECT = (3000, 3000, 3011, 3011)


def parse(path):
    stage = arm = None
    pops, runs = [], []
    snaps = {}      # (sx, sy, sz) -> list of (ns, len, h)
    snapr = {}      # (sx, sy0, sz, n) -> list of (ns, len, h)
    for line in open(path):
        p = line.split()
        if len(p) < 3:
            continue
        ns = int(p[0])
        ev = p[1]
        if ev == "stage":
            stage = ns
        elif ev == "arm":
            arm = ns
        elif ev == "pop":
            cx, cz = int(p[2]), int(p[3])
            armed = "armed=true" in line
            skip = "skip=true" in line
            pops.append((ns, cx, cz, armed, skip))
        elif ev == "run":
            runs.append((ns, int(p[2]), int(p[3])))
        elif ev == "snap":
            sx, sy, sz = int(p[2]), int(p[3]), int(p[4])
            kv = dict(x.split("=") for x in p[5:] if "=" in x)
            snaps.setdefault((sx, sy, sz), []).append((ns, int(kv.get("len", -1)), int(kv.get("h", -1))))
        elif ev == "snapr":
            sx, sy, sz, n = int(p[2]), int(p[3]), int(p[4]), int(p[5])
            kv = dict(x.split("=") for x in p[6:] if "=" in x)
            snapr.setdefault((sx, sy, sz, n), []).append((ns, int(kv.get("len", -1)), int(kv.get("h", -1))))
    return dict(stage=stage, arm=arm, pops=pops, runs=runs, snaps=snaps, snapr=snapr)


def inrect(cx, cz):
    return RECT[0] <= cx <= RECT[2] and RECT[1] <= cz <= RECT[3]


a = parse(A)
b = parse(B)

print(f"BASE1: stage={a['stage']} arm={a['arm']} pops={len(a['pops'])} runs={len(a['runs'])}")
print(f"CUT:   stage={b['stage']} arm={b['arm']} pops={len(b['pops'])} runs={len(b['runs'])}")

# 1. run set diff (which chunks ran deco)
ra = {(c[1], c[2]) for c in a["runs"]}
rb = {(c[1], c[2]) for c in b["runs"]}
only_a = sorted(ra - rb)
only_b = sorted(rb - ra)
print(f"runs only in BASE1: {len(only_a)} {only_a[:12]}")
print(f"runs only in CUT:   {len(only_b)} {only_b[:12]}")

# 2. run ORDER for the measured rect (by arm-relative time)
def rect_order(d):
    rs = [r for r in d["runs"] if inrect(r[1], r[2]) and r[0] >= d["arm"]]
    rs.sort()
    return [(r[1], r[2]) for r in rs]

oa, ob = rect_order(a), rect_order(b)
print(f"rect runs: BASE1={len(oa)} CUT={len(ob)}")
mism = [(i, x, y) for i, (x, y) in enumerate(zip(oa, ob)) if x != y]
print(f"order mismatches (first 12): {len(mism)} {mism[:12]}")

# 3. section content divergence: first-fetch hash per section, arm-scoped
def first_hashes(d, key_set):
    out = {}
    for k, lst in d["snaps"].items():
        post = [x for x in lst if x[0] >= d["arm"]]
        if post:
            out[k] = post[0]
    for k, lst in d["snapr"].items():
        post = [x for x in lst if x[0] >= d["arm"]]
        if post:
            out[("r",) + k] = post[0]
    return out

ha = first_hashes(a, None)
hb = first_hashes(b, None)
common = set(ha) & set(hb)
diff = [k for k in common if ha[k][2] != hb[k][2]]
print(f"sections fetched in both (post-arm): {len(common)}  content-diff: {len(diff)}")
# classify diff sections by chunk and secY
from collections import Counter
cnt = Counter((k[0], k[2]) for k in diff if k[0] != "r")
print("diff sections by chunk (top 14):", cnt.most_common(14))
sy = Counter(k[1] for k in diff if k[0] != "r")
print("diff sections by secY:", sy.most_common(10))
rr = [k for k in diff if k[0] == "r"]
print(f"range-group diffs: {len(rr)} sample: {rr[:8]}")

# 4. timing: for the top diff chunks, when did their runs happen vs neighbors
for (cx, cz), n in cnt.most_common(3):
    ta = [r[0] for r in a["runs"] if r[1] == cx and r[2] == cz and r[0] >= a["arm"]]
    tb = [r[0] for r in b["runs"] if r[1] == cx and r[2] == cz and r[0] >= b["arm"]]
    # neighbor run times (8-neighborhood)
    def nb(d, x, z):
        out = []
        for dx in (-1, 0, 1):
            for dz in (-1, 0, 1):
                if dx or dz:
                    t = [r[0] for r in d["runs"] if r[1] == x + dx and r[2] == z + dz and r[0] >= d["arm"]]
                    out.append(((x + dx, z + dz), t[0] - d["arm"] if t else None))
        return out
    print(f"chunk {cx},{cz} (n={n}): run@BASE1={ta[0]-a['arm'] if ta else None} run@CUT={tb[0]-b['arm'] if tb else None}")
    print(f"  BASE1 neighbors: {nb(a, cx, cz)}")
    print(f"  CUT   neighbors: {nb(b, cx, cz)}")
