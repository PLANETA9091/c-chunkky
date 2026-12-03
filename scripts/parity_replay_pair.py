#!/usr/bin/env python3
"""cont-165 deco-replay parity pair: WR=0 (live deco) vs WR=1 (replay) regions.
Compares every window chunk's full block section data (palette+counts) between
two region dirs. Strict match = identical palette entries AND identical counts
per section. Reports match % over the 12x12 window.
Usage: parity_replay_pair.py <dir_live> <dir_replay> [w0x] [w0z] [wn]
"""
import sys, zlib, struct, hashlib
from pathlib import Path

def read_nbt(data):
    pos = 0
    def u1():
        nonlocal pos
        v = data[pos]; pos += 1; return v
    def read_named():
        nonlocal pos
        t = data[pos]; pos += 1
        ln = struct.unpack_from(">H", data, pos)[0]; pos += 2
        name = data[pos:pos+ln].decode("utf-8", "replace"); pos += ln
        return t, name, read_payload(t)
    def read_payload(t):
        nonlocal pos
        if t == 1: v = data[pos]; pos += 1; return v
        if t == 2: v = struct.unpack_from(">h", data, pos)[0]; pos += 2; return v
        if t == 3: v = struct.unpack_from(">i", data, pos)[0]; pos += 4; return v
        if t == 4: v = struct.unpack_from(">q", data, pos)[0]; pos += 8; return v
        if t == 5: v = struct.unpack_from(">f", data, pos)[0]; pos += 4; return v
        if t == 6: v = struct.unpack_from(">d", data, pos)[0]; pos += 8; return v
        if t == 7:
            ln = struct.unpack_from(">i", data, pos)[0]; pos += 4
            v = data[pos:pos+ln]; pos += ln; return v
        if t == 8:
            ln = struct.unpack_from(">H", data, pos)[0]; pos += 2
            v = data[pos:pos+ln].decode("utf-8", "replace"); pos += ln; return v
        if t == 9:
            it = data[pos]; pos += 1
            ln = struct.unpack_from(">i", data, pos)[0]; pos += 4
            return [read_payload(it) for _ in range(ln)]
        if t == 10:
            out = {}
            while True:
                t2 = data[pos]
                if t2 == 0:
                    pos += 1; return out
                _, name, val = read_named()
                out[name] = val
        if t == 11:
            ln = struct.unpack_from(">i", data, pos)[0]; pos += 4
            return list(struct.unpack_from(f">{ln}i", data, pos))
        if t == 12:
            ln = struct.unpack_from(">i", data, pos)[0]; pos += 4
            v = list(struct.unpack_from(f">{ln}q", data, pos)); pos += 8 * ln
            return v
        raise ValueError(f"tag {t}")
    while pos < len(data):
        t = data[pos]; pos += 1
        if t == 0: return None
        ln = struct.unpack_from(">H", data, pos)[0]; pos += 2
        name = data[pos:pos+ln].decode(); pos += ln
        return read_payload(t)

def chunk_payload(path, cx, cz):
    """Return the decompressed chunk NBT bytes from the region file, or None."""
    rx, rz = cx >> 5, cz >> 5
    f = path / f"r.{rx}.{rz}.mca"
    if not f.exists():
        return None
    data = f.read_bytes()
    li = ((cz & 31) * 32 + (cx & 31)) * 4
    if li + 4 > len(data):
        return None
    off = struct.unpack_from(">I", b"\x00" + data[li:li+3])[0]
    cnt = data[li+3]
    if off == 0 or cnt == 0:
        return None
    start = off * 4096
    ln = struct.unpack_from(">I", data[start:start+4])[0]
    comp = data[start+4]
    payload = data[start+5:start+4+ln]
    if comp == 1:
        payload = zlib.decompress(payload)
    elif comp == 2:
        import zlib as z
        payload = z.decompress(payload)
    return payload

def unpack_indices(data, entries, total):
    bits = max(4, (entries - 1).bit_length()) if entries > 1 else 4
    per_long = 64 // bits
    vals = []
    longs = data if isinstance(data, list) else struct.unpack(f">{len(data)//8}q", data[:len(data)//8*8])
    for L in longs:
        for i in range(per_long):
            vals.append((L >> (i * bits)) & ((1 << bits) - 1))
            if len(vals) >= total:
                return vals
    return vals

def block_signature(payload):
    """Hash over each section's (palette list, unpacked index sequence).
    Palette entries may be plain strings (26.3) or legacy {Name, Properties}."""
    if payload is None:
        return None
    root = read_nbt(payload)
    if root is None or "sections" not in root:
        return None
    h = hashlib.sha256()
    seen = 0
    for s in root.get("sections", []) or []:
        if not isinstance(s, dict):
            continue
        bs = s.get("block_states")
        if not isinstance(bs, dict):
            continue
        yi = s.get("Y")
        pal = bs.get("palette") or []
        names = []
        for e in pal:
            if isinstance(e, dict):
                nm = e.get("Name", "?")
                props = e.get("Properties")
                if props:
                    nm += "[" + ",".join(f"{k}={v}" for k, v in sorted(props.items())) + "]"
                names.append(nm)
            else:
                names.append(str(e))
        data = bs.get("data")
        if data:
            idx = unpack_indices(data, max(2, len(names)), 4096)
            idxh = hashlib.sha256(bytes(idx)).hexdigest()[:16]
        else:
            idxh = "uniform"
        h.update(f"{yi}:{';'.join(sorted(names))}:{idxh};".encode())
        seen += 1
    if seen == 0:
        return None
    return h.hexdigest()

def main():
    live, replay = Path(sys.argv[1]), Path(sys.argv[2])
    w0x, w0z = int(sys.argv[3]) if len(sys.argv) > 3 else 3000, int(sys.argv[4]) if len(sys.argv) > 4 else 3000
    wn = int(sys.argv[5]) if len(sys.argv) > 5 else 11
    n = wn + 1
    match = mismatch = missing = 0
    mismatches = []
    for dx in range(n):
        for dz in range(n):
            cx, cz = w0x + dx, w0z + dz
            a = block_signature(chunk_payload(live, cx, cz))
            b = block_signature(chunk_payload(replay, cx, cz))
            if a is None or b is None:
                missing += 1
                mismatches.append((cx, cz, "MISSING"))
                continue
            if a == b:
                match += 1
            else:
                mismatch += 1
                mismatches.append((cx, cz, "DIFF"))
    tot = match + mismatch
    pct = 100.0 * match / tot if tot else 0.0
    print(f"chunks: match={match} diff={mismatch} missing={missing} -> {pct:.2f}% match")
    for m in mismatches[:12]:
        print("  ", m)

if __name__ == "__main__":
    main()
