#!/usr/bin/env bash
# SyncGen 2.0 probe: warm up + drain like the honest window, then run the
# inline (main-thread) full-chain generation on a FRESH 12x12 rect with
# directWarmRect precompute. Logs the [syncgen] per-chunk number.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="${SRV_DIR:-/home/z/my-project/server263}"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"
SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"

cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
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
echo $! > fifo.pid

CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE="${PROF:-1}" CRUS_FILL_THREADS="${FT:-1}" \
CRUS_COVER_STAGE="${CS:-2}" CRUS_DECO_SHARED_POOL="${POOL:-1}" CRUS_LIGHT_DIVERT="${LD:-1}" \
CRUS_DIRECT="${DIRECT:-1}" CRUS_DIRECT_RING="${RING:-1}" CRUS_DIRECT_MAX="${DMAX:-1280}" \
  setsid "$JAVA" -Xms2G -Xmx2G ${JVM_FLAGS_ADD:-} -Djava.library.path="$SO_DIR" \
    -jar "$SRV/paper.jar" nogui < run.in > run.out 2>&1 &
echo $! > server.pid

DONE=0
for i in $(seq 1 240); do
  grep -q "Done (" run.out 2>/dev/null && { DONE=1; break; }
  kill -0 "$(cat server.pid)" 2>/dev/null || { echo "SERVER DIED"; tail -20 run.out; exit 1; }
  sleep 1
done
echo "--- boot Done=$DONE after ${i}s ---"

chunk_count() {
  $RCON crusgenstats 2>/dev/null | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2
}

# warmup window far away (driver ctx spin-up + pool warm)
$RCON "forceload add $(((W0X-500)*16)) $((W0Z*16)) $((((W0X-500)+11)*16+15)) $(((W0Z+11)*16+15))" >/dev/null
for i in $(seq 1 300); do
  c=$(chunk_count); [ -n "$c" ] && [ "$c" -ge 150 ] 2>/dev/null && break; sleep 0.3
done
STABLE=0; LAST=$(chunk_count)
for i in $(seq 1 200); do
  sleep 0.5; c=$(chunk_count)
  if [ -n "$c" ] && [ "$c" = "$LAST" ]; then
    STABLE=$((STABLE+1)); [ "$STABLE" -ge 6 ] && break
  else STABLE=0; LAST=$c; fi
done
echo "--- warmup drained (count=$LAST) ---"
$RCON "forceload remove all" >/dev/null
sleep 3
$RCON "crusgenstats reset" >/dev/null

# THE PROBE: inline generation of the fresh 12x12 at the measured rect
$RCON "crussyncgen $W0X $W0Z 11" >/dev/null
# result lands in the log ([syncgen] line); poll for it
for i in $(seq 1 600); do
  grep -q "\[syncgen\] overworld rect" run.out 2>/dev/null && break
  kill -0 "$(cat server.pid)" 2>/dev/null || { echo "SERVER DIED"; tail -30 run.out; exit 1; }
  sleep 1
done
echo "--- syncgen result ---"
grep "\[syncgen\]" run.out | tail -5
grep "direct warm" run.out | tail -3
$RCON crusgenstats 2>/dev/null | rg -o "honest window.*deco_tail=[0-9]*ms" | head -1
$RCON crusgenstats 2>/dev/null | rg -o "jni_prof\[[^]]*\]" | head -1
echo stop > run.in 2>/dev/null; sleep 5
kill -9 -"$(cat server.pid)" 2>/dev/null
kill -9 "$(cat server.pid)" 2>/dev/null
pkill -9 -f "paper.jar nogui" 2>/dev/null
sleep 1
echo "--- probe complete ---"
