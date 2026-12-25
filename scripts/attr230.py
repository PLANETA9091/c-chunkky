#!/usr/bin/env python3
"""cont-230 attribution v3: GNU addr2line has no inline markers between
queries — resolve ONE address per invocation (743 addrs, ~10s) and key on
the OUTERMOST frame (the real non-inlined caller)."""
import subprocess, collections, re, sys

SAMPLES = sys.argv[1] if len(sys.argv) > 1 else '/tmp/win230.txt'
LIB = sys.argv[2] if len(sys.argv) > 2 else '/home/z/my-project/c-faster/native/target/relfast/libcrussty_chunkgen.so'
BIAS = int(sys.argv[3], 16) if len(sys.argv) > 3 else 0x7f59768e0000

freq = collections.Counter()
for line in open(SAMPLES):
    a = line.strip()
    if a and not a.startswith('#'):
        freq[int(a, 16)] += 1
total = sum(freq.values())
addrs = sorted(set(freq))
print(f'# samples={total} unique={len(addrs)}')

real = {}
for a in addrs:
    out = subprocess.run(
        ['addr2line', '-f', '-i', '-C', '-e', LIB, f'0x{a - BIAS:x}'],
        capture_output=True, text=True).stdout.strip().split('\n')
    # per-address output: pairs innermost..outermost; LAST pair = real frame
    fn, loc = out[-2], out[-1]
    real[a] = (fn, loc)

def key_of(fn, loc):
    if '/c-faster/native/src/' in loc:
        m = re.search(r'/native/src/([^/]+\.rs):(\d+|\?)', loc)
        if m:
            short = re.sub(r'<.*', '', fn)
            short = re.sub(r'^crussty_chunkgen::', '', short).split('::')[-1]
            return f'{short}:{m.group(1)}:{m.group(2)}'
    base = re.sub(r'<.*', '', fn).split('::')[-1]
    return f'(std){base}:{loc.rsplit("/",1)[-1].split(":")[0]}'

groups = collections.Counter()
for a, c in freq.items():
    groups[key_of(*real[a])] += c

print(f'# {"samples":>7}  {"pct":>5}  key')
for k, v in groups.most_common(80):
    print(f'{v:>8}  {100.0*v/total:>4.1f}%  {k}')
