#!/usr/bin/env python3
# cont-232 schedstat timeline analyzer: per-tid on-cpu buckets + wave-phase
# slicing (from the [waves2] summary wave-completion times) + duty
# decomposition (on_cpu vs wait_runnable vs sleep per thread).
import re, sys, collections

tl_file = sys.argv[1] if len(sys.argv) > 1 else 'bench/schedstat232_timeline.txt'
run_out = sys.argv[2] if len(sys.argv) > 2 else '/home/z/my-project/server263/run.out'

# wave completion times from the LAST [waves2] summary line
waves = []
try:
    last = None
    for ln in open(run_out, errors='ignore'):
        if 'waves2] world rect[' in ln and 'waves=[' in ln:
            last = ln
    if last:
        m = re.search(r'waves=\[TERRAIN (\d+)ms \| FEATURES (\d+)ms \| LIGHT (\d+)ms \| FULL (\d+)ms', last)
        if m:
            waves = [int(x) for x in m.groups()]
except FileNotFoundError:
    pass
print(f"wave completions (ms from burst start): TERRAIN={waves[0] if waves else '?'} "
      f"FEATURES={waves[1] if len(waves)>1 else '?'} LIGHT={waves[2] if len(waves)>2 else '?'} FULL={waves[3] if len(waves)>3 else '?'}")

series = []
sampler_start_wall = None
def parse_line(rest):
    # thread names contain spaces ("Paper Common Wo...") — a token without ':'
    # is a name fragment belonging to the next token; merge left-to-right.
    cur = {}
    toks = rest.split()
    i = 0
    while i < len(toks):
        if ':' not in toks[i] and i + 1 < len(toks):
            toks[i + 1] = toks[i] + ' ' + toks[i + 1]
            i += 1
            continue
        parts = toks[i].split(':')
        if len(parts) == 4:
            name, tid, c, w = parts
            cur[int(tid)] = (name, int(c), int(w))
        i += 1
    return cur
for ln in open(tl_file):
    if ln.startswith('# start_wall_ns='):
        sampler_start_wall = int(ln.strip().split('=')[1])
        continue
    m = re.match(r'(\d+)ms (.*)', ln.rstrip())
    if not m:
        continue
    t = int(m.group(1)) / 1000.0
    cur = parse_line(m.group(2))
    if cur:
        series.append((t, cur))

# align the timeline to the ARM instant: wave times are relative to burstStart
arm_wall = None
try:
    for line in open(tl_file.replace('_timeline.txt', '_arm.txt')):
        if line.startswith('arm_wall_ns='):
            arm_wall = int(line.strip().split('=')[1])
except FileNotFoundError:
    pass
if sampler_start_wall and arm_wall:
    shift = (arm_wall - sampler_start_wall) / 1e9
    print(f"timeline aligned to arm: sampler started {shift:+.2f}s relative to arm")
    series = [(t - shift, cur) for t, cur in series if t - shift >= -0.05]

# per-tid on-cpu per 0.1s bucket
agg = collections.defaultdict(list)   # tid -> [cpu_ms per bucket]
names = {}
for i in range(1, len(series)):
    t0, cur0 = series[i - 1]
    t1, cur1 = series[i]
    for tid, (name, c1, w1) in cur1.items():
        c0 = cur0.get(tid, (name, c1, w1))[1]
        agg[tid].append((c1 - c0) / 1e9)
        names[tid] = name

tids_sorted = sorted(agg, key=lambda t: -sum(agg[t]))
print(f"{'t(s)':>6} " + " ".join(f"T{str(t)[-3:]:>7}" for t in tids_sorted))
for i in range(max(len(v) for v in agg.values())):
    row = f"{i*0.1:6.1f} "
    for t in tids_sorted:
        vals = agg[t]
        row += f"{vals[i]*1000:7.0f}" if i < len(vals) else f"{'-':>7}"
    print(row + "  (ms/0.1s)")

wall = series[-1][0] - series[0][0]
tot = {t: sum(v) for t, v in agg.items()}
print(f"\nsampler span={wall:.2f}s")
for t in tids_sorted:
    print(f"  {names[t][:20]:20s} tid-{t}: on_cpu={tot[t]:.3f}s  ({tot[t]/wall:.1%} of one core)")
sum_cpu = sum(tot.values())
print(f"SUM on_cpu={sum_cpu:.2f}s over {wall*2:.2f} available core-s -> duty {sum_cpu/(wall*2):.1%}")

# phase slicing if wave times known and window start ~= sampler t0
if waves and len(waves) == 4:
    bounds = [('ramp->TERRAIN', 0.0, waves[0] / 1000.0),
              ('TERRAIN->FEATURES', waves[0] / 1000.0, waves[1] / 1000.0),
              ('FEATURES->LIGHT', waves[1] / 1000.0, max(waves[2], waves[1]) / 1000.0),
              ('LIGHT->FULL', max(waves[2], waves[1]) / 1000.0, waves[3] / 1000.0)]
    print("\nphase on-cpu (worker tids only):")
    for label, lo, hi in bounds:
        if hi <= lo:
            continue
        i0 = int(lo / 0.1)
        i1 = int(hi / 0.1)
        s = 0.0
        for t in tids_sorted:
            if 'Paper Common' not in names[t]:
                continue
            vals = agg[t]
            s += sum(vals[i0:min(i1, len(vals))])
        span = hi - lo
        print(f"  {label:22s} [{lo:5.2f}-{hi:5.2f}] span={span:4.2f}s workers_on_cpu={s:4.2f}s "
              f"duty_vs_2cores={s/(span*2):5.1%}")
