#!/usr/bin/env bash
# cont-179 probe: WHY is the FEATURES wave ~serial (lane-work 12.4s vs wave 11.7s)?
# Boot the honest-window server, arm the burst window, take jstacks mid-FEATURES
# and count concurrent deco workers + what the extra threads are doing.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV=/home/z/my-project/server263
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
SO_DIR=/home/z/my-project/c-faster/native/target/relfast
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
OUT=/home/z/my-project/scripts/logs/probe179
mkdir -p "$OUT"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
sed -i 's/^level-name=.*/level-name=world/' server.properties
sed -i 's/^\(\s*\)timeout-time:.*/\1timeout-time: 0/' spigot.yml
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
: > run.out
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=6 CRUS_DECO_SHARED_POOL=1 CRUS_LIGHT_DIVERT=1 \
CRUS_DIRECT=0 CRUS_PREWARM_ONLY=1 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 \
  setsid "$JAVA" -Xms2G -Xmx2G -Djava.library.path="$SO_DIR" \
    -jar "$SRV/paper.jar" nogui < run.in > run.out 2>&1 &
echo $! > server.pid
DONE=0
for i in $(seq 1 240); do
  grep -q "Done (" run.out 2>/dev/null && { DONE=1; break; }
  sleep 1
done
echo "boot Done=$DONE after ${i}s"
[ "$DONE" = "1" ] || { tail -30 run.out; exit 1; }
sleep 3
# arm the honest-window stats (same as the harness) then the burst window
$RCON "crusgenstats reset" >/dev/null
$RCON "crusgenstats window 3000 3000 23" >/dev/null
$RCON "crussyncwaves2 3000 3000 23" >/dev/null
T0=$(date +%s.%N)
# jstacks at ~5/8/11s (mid-FEATURES on this box: TERRAIN ~3.8s, FEATURES ends ~11.7s)
for t in 5 8 11; do
  now=$(date +%s.%N)
  wait=$(python3 -c "print(max(0, $t - ($now - $T0)))")
  sleep "$wait"
  PID=$(cat server.pid)
  /home/z/my-project/tools/jdk-25.0.5.1+2/bin/jstack "$PID" > "$OUT/js_$t.txt" 2>&1 || true
  echo "jstack at t=$t captured: $(wc -l < "$OUT/js_$t.txt" 2>/dev/null) lines"
done
# let the wave finish (poll for the [waves2] result line — jstack pauses slow the wave)
for i in $(seq 1 120); do
  grep -q "waves2\] world rect\[" run.out && break
  sleep 2
done
sleep 8
grep -ao "waves2\] world rect\[.*" run.out | tail -1 | cut -c1-200 > "$OUT/waves.txt" || true
grep -a "batch-kind" run.out | tail -1 | cut -c1-260 >> "$OUT/waves.txt" || true
# cont-179: struct-split + deco stats snapshot (WT from env, default 2);
# RCON_DRAIN=3 — the giant crusgenstats line takes >0.3s to assemble post-wave
RCON_DRAIN=3 $RCON crusgenstats > "$OUT/stats.txt" 2>/dev/null || true
grep -ao "struct-split\][^]]*]" "$OUT/stats.txt" >> "$OUT/waves.txt" 2>/dev/null || true
grep -ao "native deco stage[^|]*" "$OUT/stats.txt" | head -1 | cut -c1-300 >> "$OUT/waves.txt" 2>/dev/null || true
pkill -9 -f "paper.jar nogui" 2>/dev/null
echo "--- probe done; logs in $OUT ---"
