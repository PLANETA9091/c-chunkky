#!/usr/bin/env python3
"""cont-186: chunk-level block diff between two world region dumps.

Reads r.<x>.<z>.mca from two region dirs, decodes the block palette+packed
data for the given chunk range, and reports per-chunk diff counts plus the
first divergent positions (x,y,z, blockA, blockB).

Usage: python3 scripts/region_diff.py <dirA> <dirB> <cx0> <cz0> <cx1> <cz1> [max_chunks]
"""
import struct, sys, zlib, io, os
from pathlib import Path
from nbtlib import File
from nbtlib.tag import Compound, List as NList, IntArray, LongArray

MINY = -64
H = 384
SECTIONS = 24  # 384/16


def read_region(path, cx, cz):
    """Return the chunk NBT bytes for (cx,cz) from the region file, or None."""
    rx, rz = cx >> 5, cz >> 5
    f = path / f"r.{rx}.{rz}.mca"
    if not f.exists():
        return None
    with open(f, "rb") as fh:
        data = fh.read()
    i = ((cx & 31) + (cz & 31) * 32) * 4
    off = (data[i] << 16) | (data[i + 1] << 8) | data[i + 2]
    cnt = data[i + 3]
    if off == 0 or cnt == 0:
        return None
    boff = off * 4096
    ln = struct.unpack_from(">I", data, boff)[0]
    comp = data[boff + 4]
    payload = data[boff + 5 : boff + 4 + ln]
    if comp == 2:
        payload = zlib.decompress(payload)
    elif comp == 1:
        import gzip
        payload = gzip.decompress(payload)
    return payload


def unpack_states(packed, n, bits):
    """Decode the 1.16+ packed long array (no spanning entries)."""
    out = [0] * n
    per = 64 // bits
    for li, lv in enumerate(packed):
        lv &= (1 << 64) - 1
        base = li * per
        if base >= n:
            break
        for k in range(per):
            idx = base + k
            if idx >= n:
                break
            out[idx] = (lv >> (k * bits)) & ((1 << bits) - 1)
    return out


def chunk_blocks(nbt_bytes):
    """Return dict (x,y,z)->block name for one chunk, plus the palette name map."""
    root = File.parse(io.BytesIO(nbt_bytes))
    tag = root
    if "" in tag:
        tag = tag[""]
    sections = tag["sections"]
    blocks = {}
    for sec in sections:
        y = int(sec["Y"])
        bs = sec.get("block_states")
        if bs is None:
            continue
        pal = []
        for p in bs["palette"]:
            # Paper 26.3 saves either flat strings or {Name, Properties} — and
            # nbtlib may wrap either; normalize both.
            tp = type(p).__name__
            if tp == "String" or isinstance(p, str):
                pal.append(str(p))
                continue
            try:
                nm = str(p["Name"])
                props = p.get("Properties")
                if props is not None and len(props):
                    parts = ",".join(f"{k}={props[k]}" for k in sorted(props.keys()))
                    nm += f"[{parts}]"
                pal.append(nm)
            except Exception:
                # unknown form: use the raw repr but mark it so diffs are visible
                pal.append("RAW:" + repr(p))
        data = bs.get("data")
        if data is None:
            fill = pal[0] if pal else "air"
            for yy in range(16):
                for zz in range(16):
                    for xx in range(16):
                        blocks[(xx, y * 16 + yy, zz)] = fill
            continue
        packed = [int(v) for v in data]
        bits = max(4, (len(pal) - 1).bit_length())
        idx = unpack_states(packed, 4096, bits)
        for yy in range(16):
            for zz in range(16):
                for xx in range(16):
                    si = yy * 256 + zz * 16 + xx
                    blocks[(xx, y * 16 + yy, zz)] = pal[idx[si]]
    return blocks


def main():
    dirA, dirB, cx0, cz0, cx1, cz1 = sys.argv[1], sys.argv[2], *map(int, sys.argv[3:7])
    max_chunks = int(sys.argv[7]) if len(sys.argv) > 7 else 12
    aP, bP = Path(dirA), Path(dirB)
    coords = [(cx, cz) for cz in range(cz0, cz1 + 1) for cx in range(cx0, cx1 + 1)][:max_chunks]
    total_diff = 0
    for cx, cz in coords:
        a = read_region(aP, cx, cz)
        b = read_region(bP, cx, cz)
        if a is None or b is None:
            print(f"chunk {cx},{cz}: MISSING ({'A' if a is None else ''}{'B' if b is None else ''})")
            continue
        ba = chunk_blocks(a)
        bb = chunk_blocks(b)
        diffs = []
        for pos in ba:
            va, vb = ba[pos], bb.get(pos, "<missing>")
            if va != vb:
                diffs.append((pos, va, vb))
        status = "OK " if not diffs else f"DIFF n={len(diffs)}"
        print(f"chunk {cx},{cz}: {status} ({len(ba)} blocks)")
        for (x, y, z), va, vb in diffs[:4]:
            print(f"   first: ({x},{y},{z}) A={va} B={vb}")
        total_diff += len(diffs)
    print(f"TOTAL diffs: {total_diff}")


if __name__ == "__main__":
    main()
