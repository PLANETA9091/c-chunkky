#!/usr/bin/env python3
"""cont-235 diagnosis: compare stored biome palettes BASE1 vs CUT vs BASE2.

The cont-234 CI=1 parity break showed 200 block diffs (ore/deco class) with
features workload identical. Question: did the staged chunks' STORED biome
data diverge, or is the break downstream (deco reads non-stored source)?
"""
import sys
import nbtlib

PAIR = "/tmp/my-project/pair234"
X0, Z0, X1, Z1 = 3000, 3000, 3011, 3011


def load_chunk_biomes(region_dir, cx, cz):
    rx, rz = cx >> 5, cz >> 5
    path = f"{region_dir}/r.{rx}.{rz}.mca"
    try:
        nbt = nbtlib.load(path)
    except FileNotFoundError:
        return None
    key = f"chunk.{cx}.{cz}"
    if key not in nbt:
        return None
    root = nbt[key]
    secs = root.get("sections")
    out = []
    for s in secs:
        bi = s.get("biomes")
        if bi is None:
            out.append(("<none>", 0, "n/a"))
            continue
        pal = [str(x) for x in bi.get("palette", [])]
        data = bi.get("data")
        n = len(pal)
        if n == 1:
            out.append((pal[0], 4096, "full"))
            continue
        out.append(("|".join(pal), n, "data" if data is not None else "nodata"))
    return out


def main():
    a_dir, b_dir, tag_a, tag_b = sys.argv[1], sys.argv[2], sys.argv[3], sys.argv[4]
    n_diff_chunks = 0
    n_diff_secs = 0
    examples = []
    for cx in range(X0, X1 + 1):
        for cz in range(Z0, Z1 + 1):
            ba = load_chunk_biomes(a_dir, cx, cz)
            bb = load_chunk_biomes(b_dir, cx, cz)
            if ba is None or bb is None:
                examples.append((cx, cz, "MISSING-REGION"))
                continue
            if len(ba) != len(bb):
                examples.append((cx, cz, f"SEC-N {len(ba)}vs{len(bb)}"))
                n_diff_chunks += 1
                continue
            diff_here = 0
            for i, (sa, sb) in enumerate(zip(ba, bb)):
                if sa[0] != sb[0]:
                    diff_here += 1
                    if len(examples) < 12:
                        examples.append((cx, cz, f"sec{i}: {sa[0][:60]} -> {sb[0][:60]}"))
            if diff_here:
                n_diff_chunks += 1
                n_diff_secs += diff_here
    print(f"{tag_a} vs {tag_b}: diff chunks={n_diff_chunks} diff sections={n_diff_secs}")
    for e in examples[:12]:
        print("  ", e)


if __name__ == "__main__":
    main()
