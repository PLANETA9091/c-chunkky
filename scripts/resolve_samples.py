#!/usr/bin/env python3
"""Resolve crus-prof raw RIP samples into a function histogram.

Usage: resolve_samples.py <samples-file> <lib.so> [--top N]
The samples file carries raw RIPs (hex) + a maps snapshot (comments);
the lib base = the lowest mapped address of <lib.so> in the snapshot
(fallback: the '# crus-prof' header so_range lo).
file/vaddr address = rip - bias (PIE with min-vaddr 0 — verified via
readelf: first LOAD vaddr 0).
"""
import subprocess, sys, collections, re

samples, lib = sys.argv[1], sys.argv[2]
top_n = 30
if "--top" in sys.argv:
    top_n = int(sys.argv[sys.argv.index("--top") + 1])

bias = None
for line in open(samples):
    if line.startswith("# crus-prof"):
        m = re.search(r"so_range=([0-9a-f]+)-([0-9a-f]+)", line)
        if m:
            bias = int(m.group(1), 16)
if bias is None:
    # fallback: parse the maps snapshot for the lib's lowest mapping
    for line in open(samples):
        if line.startswith("#") or not line.strip():
            continue
        # raw sample lines are pure hex — stop at the samples marker
        if line.startswith("# --- samples ---"):
            break
    for line in open(samples):
        if "libcrussty_chunkgen.so" in line:
            lo = int(line.split("-")[0], 16)
            bias = lo if bias is None else min(bias, lo)

counts = collections.Counter()
# cont-222 window scope: if the file carries "# crus-prof scope_reset"
# markers, only the samples AFTER the LAST marker belong to the measured
# window (the mark drops boot/prewarm/staging samples from the histogram).
scope_seen = False
for line in open(samples):
    if line.startswith("# crus-prof scope_reset"):
        counts.clear()
        scope_seen = True
    line = line.strip()
    if not line or line.startswith("#"):
        continue
    try:
        rip = int(line, 16)
    except ValueError:
        continue
    counts[rip - bias] += 1

total = sum(counts.values())
print(f"# samples={total} bias={bias:#x} unique_addrs={len(counts)}")

addrs = sorted(counts)
# addr2line batch resolve (chunked to keep the command line sane)
resolved = {}
CH = 2000
for i in range(0, len(addrs), CH):
    chunk = addrs[i:i + CH]
    inp = "\n".join(f"0x{a:x}" for a in chunk)
    out = subprocess.run(
        ["addr2line", "-f", "-C", "-e", lib],
        input=inp, capture_output=True, text=True).stdout
    lines = out.strip().split("\n")
    for j, a in enumerate(chunk):
        if 2 * j + 1 < len(lines):
            resolved[a] = (lines[2 * j], lines[2 * j + 1])

func = collections.Counter()
file_of = {}
for a, c in counts.items():
    fn, loc = resolved.get(a, ("??", "??"))
    if fn in ("??", None) or fn == "":
        fn = f"??({a:#x})"
    func[fn] += c
    file_of.setdefault(fn, loc)

print(f"# {'samples':>7}  {'pct':>5}  function")
for fn, c in func.most_common(top_n):
    print(f"{c:7d}  {100*c/total:4.1f}%  {fn}   [{file_of[fn]}]")
