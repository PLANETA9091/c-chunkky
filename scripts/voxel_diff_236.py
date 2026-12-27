#!/usr/bin/env python3
"""cont-236 pre-check 3: canonical voxel-level region diff.

Resolves every voxel to a canonical 'block[prop=v,...]' string and compares
position-by-position. Immune to palette order and Compound wrapping.
Usage: python3 voxel_diff_236.py A B [root]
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
            if comp == 2:
                body = zlib.decompress(body)
            elif comp == 1:
                import gzip
                body = gzip.decompress(body)
            else:
                continue
            f = nbtlib.File.parse(io.BytesIO(body), byteorder="big")
            out[(i % 32, i // 32)] = f
        except Exception:
            continue
    _region_cache[path] = out
    return out


def state_str(tag):
    if not isinstance(tag, dict) or "id" not in tag and "" not in tag:
        return str(tag)
    bid = str(tag.get("id", tag.get("")))
    props = tag.get("properties")
    if isinstance(props, dict) and len(props):
        parts = ",".join(f"{k}={props[k]}" for k in sorted(props))
        return f"{bid}[{parts}]"
    return bid


def pack_ids(pal, data):
    n = len(pal)
    if n <= 1:
        return None
    bits = max(4, (n - 1).bit_length())
    idx = []
    per_long = 64 // bits
    mask = (1 << bits) - 1
    for v in data:
        v &= 0xFFFFFFFFFFFFFFFF
        for j in range(per_long):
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
            out[y] = None
            continue
        pal_raw = bs.get("palette", [])
        pal = [state_str(x) for x in pal_raw]
        data = bs.get("data")
        if data is not None:
            data = [int(x) & 0xFFFFFFFFFFFFFFFF for x in data]
        if len(pal) == 1:
            vox = [pal[0]] * 4096
        elif data is None:
            vox = None
        else:
            ids = pack_ids(pal, data)
            vox = [pal[i] for i in ids[:4096]]
        out[y] = vox
    return out


def main():
    a, b = sys.argv[1], sys.argv[2]
    root = sys.argv[3] if len(sys.argv) > 3 else ROOT
    A, B = f"{root}/{a}/region", f"{root}/{b}/region"
    total = 0
    trans = Counter()
    positions = []
    diff_chunks = 0
    diff_secs = 0
    for cx in range(X0, X1 + 1):
        for cz in range(Z0, Z1 + 1):
            ca = load_chunk(A, cx, cz)
            cb = load_chunk(B, cx, cz)
            if ca is None or cb is None:
                continue
            cd = 0
            for y, va in ca.items():
                vb = cb.get(y)
                if va is None or vb is None:
                    continue
                d = 0
                for i, (x, z) in enumerate(zip(va, vb)):
                    if x != z:
                        d += 1
                        trans[f"{x} -> {z}"] += 1
                        if len(positions) < 20:
                            yy = y * 16 + (i >> 8)
                            xx = i & 15
                            zz = (i >> 4) & 15
                            positions.append((cx, cz, xx, yy, zz, x, z))
                if d:
                    diff_secs += 1
                    cd += d
            if cd:
                diff_chunks += 1
                total += cd
    print(f"{a} vs {b}: exact_voxel_diffs={total} diff_sections={diff_secs} diff_chunks={diff_chunks}")
    for k, v in trans.most_common(20):
        print(f"   {v:6d}  {k}")
    for p in positions[:10]:
        print("   pos", p)


if __name__ == "__main__":
    main()
