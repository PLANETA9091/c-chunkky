#!/usr/bin/env bash
# cont-232 window-scope schedstat re-measure (canon so 0187bd4e + jar 82868770).
# cont-217 instrument updated to the cont-231 canon regime:
#   - WN=23 (576-chunk window, bench_pair_231 scope), PUMP=2 (cont-224 canon),
#     gen8.aot, TSL=1, PW=1 prewarm, CV=1 cover-stage, XPOOL=4 DL=4 NT=1 BB=1
#     PK263=1 PKFT=1 FT263=1 DM=1600 — the exact PLAIN bench env.
#   - /proc schedstat (CONFIG_SCHEDSTATS) = the TRUE on-cpu / wait-runnable
#     decomposition per thread. schedstat counts ONLY on_cpu + wait_runnable;
#     sleep/idle (the "air") = window wall - on_cpu - wait_runnable.
#   - NEW: 10Hz per-thread sampler (nice'd, python) during the measured
#     window -> timeline buckets for phase attribution (ramp/FEATURES/tail).
# Outputs bench/schedstat232_{before,after}.txt + schedstat232_timeline.txt.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV=/home/z/my-project/server263
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"
SO_DIR="${SO_DIR:-/home/z/my-project/so231_cut}"
WN="${WN:-23}"
TAG="${TAG:-232}"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
sed -i 's/^level-name=.*/level-name=world/' server.properties
sed -i 's/^generate-structures=.*/generate-structures=false/' server.properties
sed -i 's/^\(\s*\)timeout-time:.*/\1timeout-time: 0/' spigot.yml
grep -q "generator: CrusstyGen" bukkit.yml 2>/dev/null || printf '\nworlds:\n  world:\n    generator: CrusstyGen\n' >> bukkit.yml
WT="${CRUS_WORKER_THREADS:-2}"
PGEN_YML=config/paper-global.yml
[ -f "$PGEN_YML" ] && sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT}/" "$PGEN_YML"
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
: > run.out
JVM_FLAGS_ADD="${JVM_FLAGS_ADD:--XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot}"
# canon bench env (bench_pair_231 legs): PUMP=2, WN=23, XPOOL=4, DL=4, NT=1,
# BB=1, PK263=1, PKFT=1, FT263=1, DM=1600, PLAIN (no java levers, no NCSKIP).
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=0 CRUS_LIGHT_DIVERT=1 CRUS_DIRECT=1 \
CRUS_PREWARM_ONLY=1 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 \
CRUS_DECO_CACHE=0 CRUS_PACK263=1 CRUS_PACK263_FT_BATCH=1 CRUS_FILL_THREADS_263=1 \
CRUS_NOISE_TAKEOVER=1 CRUS_BEARD_BLOCK=1 \
CRUS_WAVES_PUMP=2 CRUS_DIRECT_MAX=1600 CRUS_DECO_LANES=4 CRUS_CTX_POOL=4 \
CRUS_PROV_RESOLVE=2 CRUS_DECO_TAIL_DIAG=1 \
  setsid "$JAVA" -Xms2G -Xmx2G ${JVM_FLAGS_ADD:-} -Djava.library.path="$SO_DIR" \
    -jar paper.jar nogui < run.in > run.out 2>&1 &
echo $! > server.pid
PID=$(cat server.pid)

DONE=0
for i in $(seq 1 240); do
  grep -qE "Done \([0-9]+\.[0-9]+s\)" run.out 2>/dev/null && { DONE=1; break; }
  kill -0 "$PID" 2>/dev/null || { echo "SERVER DIED"; tail -20 run.out; exit 1; }
  sleep 1
done
echo "--- boot Done=$DONE after ${i}s ---"
$RCON "save-off" >/dev/null

chunk_count() { $RCON crusgenstats 2>/dev/null | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2; }

# warm pass (WARM_ARM=2 canon: same-path warmup via crussyncwaves2, far rect)
WX1=$((W0X - 500)); WZ1=$((W0Z - 500))
$RCON "crussyncwaves2 $WX1 $WZ1 $WN" >/dev/null
for i in $(seq 1 600); do grep -aq "waves2] world rect\[" run.out && break; sleep 0.3; done
for i in $(seq 1 300); do
  c=$(chunk_count); [ -n "$c" ] && [ "$c" -ge $(( (WN + 1) * (WN + 1) - 12 )) ] 2>/dev/null && break
  sleep 0.3
done
$RCON "forceload remove all" >/dev/null
sleep 3

# canon prewarm (PW=1): bulk precompute the measured rect + ring1
$RCON "crusprewarm $W0X $W0Z $WN 30000" >/dev/null
PWSTABLE=0
for i in $(seq 1 240); do
  s=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
  q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2)
  b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
  if [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ]; then
    PWSTABLE=$((PWSTABLE + 1)); [ "$PWSTABLE" -ge 6 ] && break
  else
    PWSTABLE=0
  fi
  sleep 0.5
done
want=$(( (WN + 3) * (WN + 3) ))
for i in $(seq 1 60); do
  s=$($RCON "crusprewarmstat" 2>/dev/null)
  cache=$(echo "$s" | grep -o "cache=[0-9]*" | head -1 | cut -d= -f2)
  [ -n "$cache" ] && [ "$cache" -ge "$want" ] 2>/dev/null && break
  sleep 0.5
done
echo "--- prewarm cache=$cache (want $want) ---"
sleep 10

# cover-stage the margins (CV=1 async + pyramid drain)
$RCON "cruscover $W0X $W0Z $WN" >/dev/null
for i in $(seq 1 120); do grep -aq "cover-stage] staged prio" run.out && break; sleep 0.5; done
STABLE=0; LAST=$(chunk_count); MINLEAD=16
for i in $(seq 1 $(( 30 * 4 ))); do
  sleep 0.5
  c=$(chunk_count)
  if [ -n "$c" ] && [ "$c" = "$LAST" ]; then
    STABLE=$((STABLE + 1))
    if [ "$STABLE" -ge 8 ] && [ "$i" -ge "$MINLEAD" ]; then break; fi
  else
    STABLE=0; LAST=$c
  fi
done
sleep 5
echo "--- staged+settled (count=$LAST) ---"

# --- 10Hz sampler (nice'd python): per-thread schedstat timeline ---
# cont-232 fix: start the sampler BEFORE the pyramid/C2 drains (python startup
# ~1.1s previously swallowed the TERRAIN wave); line 1 stamps the sampler's
# start wall-clock, the arm instant goes to *_arm.txt for alignment.
SAMPLER_OUT=$REPO/bench/schedstat${TAG}_timeline.txt
: > "$SAMPLER_OUT"
echo "--- sampler armed (drains run under it; 10Hz nice'd) ---"
nice -n 19 python3 - "$PID" "$SAMPLER_OUT" <<'PYEOF' &
import sys, time
pid, out = sys.argv[1], sys.argv[2]
fh = open(out, "w", buffering=1)
fh.write(f"# start_wall_ns={time.time_ns()}\n")
t0 = time.time()
while True:
    try:
        tasks = []
        base = f"/proc/{pid}/task"
        for tid in __import__("os").listdir(base):
            try:
                with open(f"{base}/{tid}/comm") as f: name = f.read().strip()
                if not (name.startswith("Paper Common Wo") or name == "Server thread" or name.startswith("C2 CompilerThre") or name.startswith("GC Thread")):
                    continue
                with open(f"{base}/{tid}/schedstat") as f: ss = f.read().split()
                tasks.append((name, tid, ss[0], ss[1]))
            except Exception:
                pass
        fh.write(f"{(time.time()-t0)*1000:.0f}ms " + " ".join(f"{n[:12]}:{tid}:{c}:{w}" for n, tid, c, w in tasks) + "\n")
    except Exception:
        pass
    time.sleep(0.1)
PYEOF
SAMPLER_PID=$!

# cont-194/195 canon: the staging pyramid must FULLY drain before the arm —
# the stability break fires on LOW-prio wave PACING (count freezes between
# dispatch waves); the bench legs sleep PYRDRAIN=120s explicitly.
PYRDRAIN="${PYRDRAIN:-120}"
echo "--- staging pyramid drain: ${PYRDRAIN}s (chunk_count plateaued at $LAST) ---"
sleep "$PYRDRAIN"
echo "--- pyramid drain done (count=$(chunk_count)) ---"

# cont-188 canon C2-DRAIN: the warmup/staging burst queues a C2 backlog that
# churns ON the measured volley; poll C2 threads' CPU until 1.5s delta < 0.05s.
C2DRAIN_MAX="${C2DRAIN_MAX:-20}"
c2cpu() {
  python3 - "$PID" <<'PYX'
import os,sys,glob
pid=sys.argv[1]; tot=0.0
for d in glob.glob(f"/proc/{pid}/task/*/"):
    try:
        if "C2 CompilerThre" not in open(d+"comm").read(): continue
        rest=open(d+"stat").read().split(") ",1)[1].split()
        tot+=(int(rest[11])+int(rest[12]))/os.sysconf("SC_CLK_TCK")
    except Exception: pass
print(f"{tot:.3f}")
PYX
}
A=$(c2cpu); DRAINED=0
for i in $(seq 1 "$C2DRAIN_MAX"); do
  sleep 1.5
  B=$(c2cpu)
  IDLE=$(python3 -c "print(1 if ($B - $A) < 0.05 else 0)")
  if [ "$IDLE" = "1" ]; then DRAINED=1; break; fi
  A=$B
done
echo "--- C2 drain: idle=$DRAINED after $i polls (cpu $A -> $B) ---"
echo "--- pre-window snapshot ---"

snapshot() {
  for t in /proc/$PID/task/*; do
    name=$(cat "$t/comm" 2>/dev/null)
    case "$name" in
      "Paper Common Wo"*|"Server thread"*|"WorkerMain"*|"G1 "*|"GC Thread"*|"VM Thread"|"C1 CompilerThre"|"C2 CompilerThre"|"Paper I/O"*)
        tid=$(basename "$t")
        ss=$(cat "$t/schedstat" 2>/dev/null)
        echo "$name|$tid|$ss"
      ;;
    esac
  done
}
snapshot > $REPO/bench/schedstat${TAG}_before.txt

T0=$(date +%s.%N)
echo "arm_wall_ns=$(date +%s%N)" > $REPO/bench/schedstat${TAG}_arm.txt
$RCON "crussyncwaves2 $W0X $W0Z $WN" >/dev/null
# tight poll: the measured rect's waves2 summary (FULL-complete marker)
for i in $(seq 1 2400); do
  grep -aq "waves2] world rect\[$W0X.*waves=\[TERRAIN" run.out && break
  sleep 0.02
done
T1=$(date +%s.%N)
kill $SAMPLER_PID 2>/dev/null
echo "--- window arm->summary: $(python3 -c "print(f'{$T1-$T0:.3f}s')") ---"
snapshot > $REPO/bench/schedstat${TAG}_after.txt

python3 - $REPO/bench/schedstat${TAG}_before.txt $REPO/bench/schedstat${TAG}_after.txt <<'EOF'
import sys
def load(p):
    d = {}
    for ln in open(p):
        parts = ln.strip().split('|')
        if len(parts) != 3: continue
        name, tid, ss = parts
        v = ss.split() + ['0','0','0']
        d[(name, tid)] = tuple(int(x) for x in v[:3])
    return d
b = load(sys.argv[1]); a = load(sys.argv[2])
print(f"{'thread':30s} {'on_cpu_s':>9s} {'wait_runn_s':>11s} {'slices':>7s}  wait-share")
agg = {}
for (name, tid), (cpu, wait, sl) in a.items():
    pc, pw, psl = b.get((name, tid), (0, 0, 0))
    dc, dw, dsl = cpu - pc, wait - pw, sl - psl
    k = name
    e = agg.setdefault(k, [0, 0, 0])
    e[0] += dc; e[1] += dw; e[2] += dsl
tc = tw = 0
for name, (dc, dw, dsl) in sorted(agg.items(), key=lambda kv: -kv[1][0]):
    tot = dc + dw
    if tot > 1e6:
        print(f"{name[:30]:30s} {dc/1e9:9.3f} {dw/1e9:11.3f} {dsl:7d}  {dw/tot:6.1%}")
    tc += dc; tw += dw
print(f"TOTAL on_cpu={tc/1e9:.3f}s wait_runnable={tw/1e9:.3f}s  wait-share {tw/max(tc+tw,1):.1%}")
EOF

$RCON "save-on" >/dev/null
$RCON "save-all" >/dev/null
sleep 3
kill -9 "$PID" 2>/dev/null
echo "--- done ---"
