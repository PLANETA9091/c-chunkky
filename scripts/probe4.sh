#!/usr/bin/env bash
# cont-168 probe 4: virgin boot -> direct crusschedarm volley on far rect.
# Answers WHO generates: the schedarm chains (holders created + tasks run)
# or something else. Watch chunks=, holder states, SCHED_DONE, FULL wall.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV=/home/z/my-project/server263
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
sed -i 's/^\(\s*\)timeout-time:.*/\1timeout-time: 0/' spigot.yml
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
PGEN_YML=config/paper-global.yml
[ -f "$PGEN_YML" ] && sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: 8/" "$PGEN_YML"
rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 & echo $! > fifo.pid
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=1 CRUS_LIGHT_DIVERT=1 \
CRUS_PREWARM_ONLY=1 CRUS_DIRECT=0 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 CRUS_DECO_CACHE=0 \
  setsid "$JAVA" -Xms2G -Xmx2G -Ddisable.watchdog=true -Djava.library.path="$REPO/native/target/release" \
    -jar "$SRV/paper.jar" nogui < run.in > run.out 2>&1 &
echo $! > server.pid
for i in $(seq 1 240); do
  grep -q "Done (" run.out 2>/dev/null && break
  kill -0 "$(cat server.pid)" 2>/dev/null || { echo "SERVER DIED"; tail -10 run.out; exit 1; }
  sleep 1
done
echo "--- boot Done after ${i}s ---"
echo "pre-arm holder: $($RCON 'crusholderstat 3010 3010' 2>/dev/null)"
$RCON "crusgenstats reset" >/dev/null
$RCON "crusgenstats window 3000 3000 23" >/dev/null
T0=$(date +%s)
$RCON "crusschedarm 3000 3000 23" >/dev/null
echo "--- volley armed ---"
for i in $(seq 1 20); do
  sleep 2
  C=$($RCON "crusgenstats" 2>/dev/null | grep -o "chunks=[0-9]*" | head -1)
  W=$($RCON "crusgenstats wincount" 2>/dev/null | grep -o "window_inside=[0-9]*")
  echo "t=$(( $(date +%s) - T0 ))s $C $W"
  if [ $((i % 3)) = 0 ]; then
    echo "  holder 3010,3010: $($RCON 'crusholderstat 3010 3010' 2>/dev/null)"
    echo "  holder 2999,3000: $($RCON 'crusholderstat 2999 3000' 2>/dev/null)"
  fi
  W=$(echo "$W" | grep -o "[0-9]*")
  [ -n "$W" ] && [ "$W" -ge 576 ] && { echo "--- wincount complete ---"; break; }
done
echo "schedarmstat: $($RCON 'crusschedarmstat' 2>/dev/null)"
grep -a "FULL wall\|schedarm" run.out | head -3
$RCON stop >/dev/null 2>&1 || true
for i in $(seq 1 90); do pgrep -f "paper.jar nogui" >/dev/null 2>&1 || break; sleep 1; done
sleep 2
kill -9 -"$(cat server.pid)" 2>/dev/null; pkill -9 -f "paper.jar nogui" 2>/dev/null
echo "--- probe4 complete ---"
