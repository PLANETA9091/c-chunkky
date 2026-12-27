#!/usr/bin/env python3
"""cont-236 pre-check: block-level region diff across pair236 variants.

Compares stored block palettes+data for the measured rect (3000..3011)^2
between BASE1/BASE2/CUTS/CUTS2/CUTSCI to establish:
  - run-to-run noise floor of the deployed build (BASE1 vs BASE2)
  - determinism of the CUTS family (CUTS vs CUTS2 vs CUTSCI)
  - treatment divergence (BASE vs CUTS*)
"""
import sys
import zlib
import io
import nbtlib

ROOT = "/home/z/my-project/pair236"
X0, Z0, X1, Z1 = 3000, 3000, 3011, 3011

_region_cache = {}


def load_region(path):
    """Parse .mca into {(cx_rel, cz_rel): nbt_root}."""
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
        cnt = b[3]
        if off == 0 or cnt == 0:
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


def load_blocks(region_dir, cx, cz):
    """Return per-section signature: list of (palette, data) or None."""
    rx, rz = cx >> 5, cz >> 5
    path = f"{region_dir}/r.{rx}.{rz}.mca"
    reg = load_region(path)
    f = reg.get((cx & 31, cz & 31))
    if f is None:
        return None
    root = f
    out = []
    for s in root.get("sections", []):
        bl = s.get("block_states")
        if bl is None:
            out.append(("<none>", None))
            continue
        pal = [str(x) for x in bl.get("palette", [])]
        data = bl.get("data")
        if data is not None:
            data = bytes(data)
        out.append(("|".join(pal), data))
    return out


def chunk_diff(a_dir, b_dir, cx, cz):
    """Return number of differing blocks (approx via section-level compare)."""
    ba = load_blocks(a_dir, cx, cz)
    bb = load_blocks(b_dir, cx, cz)
    if ba is None or bb is None:
        return -1
    if len(ba) != len(bb):
        return -2
    n = 0
    for (pa, da), (pb, db) in zip(ba, bb):
        if pa != pb:
            # palette differs: coarse count = 4096 (or via data compare below)
            n += 4096
        elif da is not None and db is not None and da != db:
            n += 4096
    return n


def pair_diff(a, b):
    tot = 0
    chunks = []
    for cx in range(X0, X1 + 1):
        for cz in range(Z0, Z1 + 1):
            d = chunk_diff(f"{ROOT}/{a}/region", f"{ROOT}/{b}/region", cx, cz)
            if d > 0:
                tot += d
                chunks.append((cx, cz, d))
            elif d < 0:
                chunks.append((cx, cz, d))
    chunks.sort(key=lambda t: -t[2])
    print(f"{a} vs {b}: total_section_diff={tot} chunks_with_diff={len(chunks)}")
    for c in chunks[:14]:
        print("   ", c)
    return tot


def main():
    variants = ["BASE1", "BASE2", "CUTS", "CUTS2", "CUTSCI"]
    pairs = [
        ("BASE1", "BASE2"),      # noise floor
        ("CUTS", "CUTS2"),       # CUTS determinism
        ("CUTS2", "CUTSCI"),     # CUTS determinism 2
        ("BASE1", "CUTS"),       # treatment divergence
        ("BASE1", "CUTSCI"),     # treatment divergence (latest)
    ]
    for a, b in pairs:
        pair_diff(a, b)


if __name__ == "__main__":
    main()
