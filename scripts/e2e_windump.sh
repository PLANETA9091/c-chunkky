#!/usr/bin/env bash
# Window pipeline probe: boot, warmup, prewarm, arm window, then take
# thread dumps at 1.5s/3s/4.5s into the span. Dumps land in /tmp/windump.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="${SRV_DIR:-/home/z/my-project/server263}"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
JSTACK=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/jstack
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"; WN=11
SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"
rm -rf /tmp/windump && mkdir -p /tmp/windump

cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz

WT="${CRUS_WORKER_THREADS:-2}"
sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT}/" config/paper-global.yml

rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 & echo $! > fifo.pid

CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 \
CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=1 CRUS_LIGHT_DIVERT=1 \
CRUS_DIRECT=1 CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 \
  setsid "$JAVA" -Xms2G -Xmx2G -Djava.library.path="$SO_DIR" \
    -jar "$SRV/paper.jar" nogui < run.in > run.out 2>&1 &
echo $! > server.pid
for i in $(seq 1 240); do grep -q "Done (" run.out 2>/dev/null && break; sleep 1; done
echo "boot done ${i}s"

cc() { $RCON crusgenstats 2>/dev/null | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2; }

$RCON "forceload add $(((W0X-500)*16)) $((W0Z*16)) $((((W0X-500)+11)*16+15)) $(((W0Z+11)*16+15))" >/dev/null
for i in $(seq 1 300); do c=$(cc); [ -n "$c" ] && [ "$c" -ge 150 ] 2>/dev/null && break; sleep 0.3; done
STABLE=0; LAST=$(cc)
for i in $(seq 1 200); do
  sleep 0.5; c=$(cc)
  if [ -n "$c" ] && [ "$c" = "$LAST" ]; then STABLE=$((STABLE+1)); [ "$STABLE" -ge 6 ] && break; else STABLE=0; LAST=$c; fi
done
echo "warmup drained"
$RCON "forceload remove all" >/dev/null
sleep 3
$RCON "crusprewarm $W0X $W0Z $WN 30000" >/dev/null
for i in $(seq 1 240); do
  s=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
  q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2)
  b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
  [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ] && break
  sleep 0.5
done
echo "prewarm done: $($RCON crusprewarmstat 2>/dev/null | tail -1)"
$RCON "crusgenstats reset" >/dev/null
$RCON "crusgenstats window $W0X $W0Z $WN" >/dev/null
JPID=$(pgrep -f "paper.jar nogui" | head -1)
$RCON "forceload add $((W0X*16)) $((W0Z*16)) $(((W0X+WN)*16+15)) $(((W0Z+WN)*16+15))" >/dev/null
date +%s.%N.%N > /tmp/windump/t_arm 2>/dev/null || date +%s.%N > /tmp/windump/t_arm
sleep 1.5; $JSTACK "$JPID" > /tmp/windump/dump1.txt 2>/dev/null
sleep 1.5; $JSTACK "$JPID" > /tmp/windump/dump2.txt 2>/dev/null
sleep 1.5; $JSTACK "$JPID" > /tmp/windump/dump3.txt 2>/dev/null
sleep 1.5; $JSTACK "$JPID" > /tmp/windump/dump4.txt 2>/dev/null
for i in $(seq 1 300); do
  w=$($RCON "crusgenstats wincount" 2>/dev/null | grep -o "window_inside=[0-9]*" | cut -d= -f2)
  [ -n "$w" ] && [ "$w" -ge 144 ] 2>/dev/null && break
  sleep 0.25
done
sleep 3
echo "window done: $($RCON crusgenstats 2>/dev/null | grep -o 'span=[0-9.]*ms ramp=[0-9]*ms e2e=[0-9.]*ms/chunk')"
echo "stop" > run.in 2>/dev/null; sleep 4
kill -9 -"$(cat server.pid)" 2>/dev/null; kill -9 "$(cat server.pid)" 2>/dev/null
pkill -9 -f "paper.jar nogui" 2>/dev/null
echo "DUMPS READY"
