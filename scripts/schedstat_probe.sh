#!/usr/bin/env bash
# cont-217 schedstat probe (canon regime): boot, warm 12x12, drain, release,
# PREWARM the measured rect (canon PW=1), cover-stage, settle — then
# schedstat snapshot -> arm honest window -> tight-poll the waves2 summary ->
# snapshot again. /proc schedstat (CONFIG_SCHEDSTATS) = the TRUE
# on-cpu / wait-runnable decomposition per thread (no ThreadMXBean guessing).
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="$REPO/server263"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"
SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"
WN="${WN:-23}"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
sed -i 's/^level-name=.*/level-name=world/' server.properties
sed -i 's/^generate-structures=.*/generate-structures=false/' server.properties
grep -q "generator: CrusstyGen" bukkit.yml 2>/dev/null || printf '\nworlds:\n  world:\n    generator: CrusstyGen\n' >> bukkit.yml
sed -i 's/^\(\s*\)timeout-time:.*/\1timeout-time: 0/' spigot.yml
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
WT="${CRUS_WORKER_THREADS:-2}"
PGEN_YML=config/paper-global.yml
[ -f "$PGEN_YML" ] && sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT}/" "$PGEN_YML"
rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
: > run.out
JVM_FLAGS_ADD="${JVM_FLAGS_ADD:--XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot}"
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=0 CRUS_LIGHT_DIVERT=1 CRUS_DIRECT=1 \
CRUS_PREWARM_ONLY=1 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 \
CRUS_DECO_CACHE=0 CRUS_PACK263=1 CRUS_PACK263_FT_BATCH=1 CRUS_FILL_THREADS_263=1 \
CRUS_NOISE_TAKEOVER=1 CRUS_BEARD_BLOCK=1 \
CRUS_WAVES_PUMP=1 CRUS_DIRECT_MAX=1600 CRUS_DECO_LANES=4 CRUS_CTX_POOL=4 \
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

# warm pass (canon WARM_ARM=2: same-path warmup via crussyncwaves2)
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
echo "--- staged+settled (count=$LAST), pre-window snapshot ---"

snapshot() {
  for t in /proc/$PID/task/*; do
    name=$(cat "$t/comm" 2>/dev/null)
    case "$name" in
      "Paper Common Wo"*|"Server thread"*|"WorkerMain"*|"G1 "*|"GC Thread"*|"VM Thread"|"C1 CompilerThre"|"Paper I/O"*)
        tid=$(basename "$t")
        ss=$(cat "$t/schedstat" 2>/dev/null)
        echo "$name|$tid|$ss"
      ;;
    esac
  done
}
snapshot > $REPO/bench/schedstat_before.txt

T0=$(date +%s.%N)
$RCON "crussyncwaves2 $W0X $W0Z $WN" >/dev/null
# tight poll: the measured rect's waves2 summary (FULL-complete marker)
for i in $(seq 1 2400); do
  grep -aq "waves2] world rect\[$W0X.*waves=\[TERRAIN" run.out && break
  sleep 0.02
done
T1=$(date +%s.%N)
echo "--- window arm->summary: $(python3 -c "print(f'{$T1-$T0:.3f}s')") ---"
snapshot > $REPO/bench/schedstat_after.txt

python3 - <<'EOF'
def load(p):
    d = {}
    for ln in open(p):
        parts = ln.strip().split('|')
        if len(parts) != 3: continue
        name, tid, ss = parts
        v = ss.split() + ['0','0','0']
        d[(name, tid)] = tuple(int(x) for x in v[:3])
    return d
b = load('/home/z/my-project/c-faster/bench/schedstat_before.txt')
a = load('/home/z/my-project/c-faster/bench/schedstat_after.txt')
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
