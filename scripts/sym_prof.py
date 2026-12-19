#!/usr/bin/env python3
"""Symbolize crus-prof RIP samples against the relfast .so (cont-213 re-profile)."""
import re
import subprocess
import sys
from collections import Counter

SO = "/home/z/my-project/c-faster/native/target/relfast/libcrussty_chunkgen.so"
SAMPLES = sys.argv[1] if len(sys.argv) > 1 else "/home/z/my-project/c-faster/bench/cprof_wt4.samples"
TOP = int(sys.argv[2]) if len(sys.argv) > 2 else 45

lo = hi = None
rips = []
with open(SAMPLES) as f:
    for line in f:
        line = line.strip()
        if line.startswith("#"):
            m = re.search(r"so_range=([0-9a-f]+)-([0-9a-f]+)", line)
            if m:
                lo, hi = int(m.group(1), 16), int(m.group(2), 16)
        elif re.fullmatch(r"[0-9a-f]+", line):
            rips.append(int(line, 16))

print(f"so_range={lo:x}-{hi:x} samples={len(rips)}")
# RIP -> offset in the mapped image. The mapped segment starts at the .so's
# first LOAD (vaddr 0 usually for PIE-ish .so), so file offset ≈ rip - lo is
# NOT exact when the first mapped segment has vaddr != 0; resolve via nm
# addresses instead (nm gives vaddr = file vaddr; the map lo corresponds to
# vaddr 0 segment base).
out = subprocess.run(["nm", "-C", "--defined-only", SO], capture_output=True, text=True)
syms = []
for ln in out.stdout.splitlines():
    parts = ln.split(" ", 2)
    if len(parts) == 3 and parts[0].strip():
        try:
            syms.append((int(parts[0], 16), parts[2]))
        except ValueError:
            pass
syms.sort()

def resolve(rip):
    off = rip - lo
    # binary search for the greatest symbol <= off
    a, b = 0, len(syms)
    while a < b:
        m = (a + b) // 2
        if syms[m][0] <= off:
            a = m + 1
        else:
            b = m
    if a == 0:
        return f"<+{off:x}>"
    addr, name = syms[a - 1]
    return f"{name}+{off - addr:x}"

c = Counter(resolve(r) for r in rips)
total = len(rips)
print(f"total={total} (window ~3.35s → 1 sample ≈ 0.185 ms)")
for name, n in c.most_common(TOP):
    print(f"{n:6d} {n / total * 100:5.1f}%  {name}")
