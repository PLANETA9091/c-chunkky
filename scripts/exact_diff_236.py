#!/usr/bin/env python3
"""cont-236 pre-check 2: exact block-level diff + block-class census.

Decodes bit-packed block data and reports exact differing voxel counts,
grouped by block identity transitions.
"""
import sys
import zlib
import io
from collections import Counter
import nbtlib

ROOT = "/home/z/my-project/pair236"
X0, Z0, X1, Z1 = 3000, 3000, 3011, 3011

_region_cache = {}


def load_region(path):
    if path in _region_cache:
        return _region_cache[path]
    out = {}
    try:
        raw = open(path, "rb").read()
    except FileNotFoundError:
        _region_cache[path] = out
        return out
    if len(raw) < 8192:
        _region_cache[path] = out
        return out
    for i in range(1024):
        b = raw[i * 4 : i * 4 + 4]
        off = (b[0] << 16) | (b[1] << 8) | b[2]
        if off == 0 or b[3] == 0:
            continue
        start = off * 4096
        if start + 5 > len(raw):
            continue
        ln = int.from_bytes(raw[start : start + 4], "big")
        comp = raw[start + 4]
        body = raw[start + 5 : start + 4 + ln]
        try:
            body = zlib.decompress(body) if comp == 2 else body
            f = nbtlib.File.parse(io.BytesIO(body), byteorder="big")
            out[(i % 32, i // 32)] = f
        except Exception:
            continue
    _region_cache[path] = out
    return out


def pack_ids(pal, data):
    """Decode bit-packed data into list of 4096 palette indices."""
    n = len(pal)
    if n <= 1:
        return [0] * 4096
    bits = max(4, (n - 1).bit_length())
    idx = []
    lb = bits * 4  # values per long
    mask = (1 << bits) - 1
    for v in data:
        v = v & 0xFFFFFFFFFFFFFFFF
        for j in range(lb):
            if len(idx) >= 4096:
                break
            idx.append((v >> (j * bits)) & mask)
    return idx


def load_chunk(region_dir, cx, cz):
    rx, rz = cx >> 5, cz >> 5
    reg = load_region(f"{region_dir}/r.{rx}.{rz}.mca")
    f = reg.get((cx & 31, cz & 31))
    if f is None:
        return None
    out = {}
    for s in f.get("sections", []):
        y = int(s.get("Y", 0))
        bs = s.get("block_states")
        if bs is None:
            out[y] = ("<none>", None, None)
            continue
        pal = [str(x) for x in bs.get("palette", [])]
        data = bs.get("data")
        if data is not None:
            data = [int(x) for x in data]
        ids = pack_ids(pal, data) if data is not None else None
        out[y] = ("|".join(pal), data, ids if ids else [0] * 4096)
    return out


def main():
    a, b = sys.argv[1], sys.argv[2]
    root = sys.argv[3] if len(sys.argv) > 3 else ROOT
    A, B = f"{root}/{a}/region", f"{root}/{b}/region"
    total = 0
    trans = Counter()
    secs = 0
    chunks = 0
    for cx in range(X0, X1 + 1):
        for cz in range(Z0, Z1 + 1):
            ca = load_chunk(A, cx, cz)
            cb = load_chunk(B, cx, cz)
            if ca is None or cb is None:
                continue
            cd = 0
            for y, (pa, da, ia) in ca.items():
                pb, db, ib = cb.get(y, ("<none>", None, None))
                if pa == pb:
                    if ia is not None and ib is not None and da == db:
                        continue
                    if da is None and db is None:
                        continue
                    if ia is None or ib is None:
                        cd += 4096
                        continue
                    d = sum(1 for x, z in zip(ia, ib) if x != z)
                    if d:
                        secs += 1
                        cd += d
                        for x, z in zip(ia, ib):
                            if x != z:
                                sa = pa.split("|")[x] if x < len(pa.split("|")) else "?"
                                sb = pb.split("|")[z] if z < len(pb.split("|")) else "?"
                                trans[f"{sa} -> {sb}"] += 1
                else:
                    secs += 1
                    la, lb2 = pa.split("|"), pb.split("|")
                    sa, sb2 = set(la), set(lb2)
                    only_a = sa - sb2
                    only_b = sb2 - sa
                    trans[f"pal+: {sorted(only_a)[:2]} vs {sorted(only_b)[:2]}"] += 1
                    cd += 4096
            if cd:
                chunks += 1
                total += cd
    print(f"{a} vs {b}: exact_block_diffs={total} diff_sections={secs} diff_chunks={chunks}")
    for k, v in trans.most_common(25):
        print(f"   {v:6d}  {k}")


if __name__ == "__main__":
    main()
