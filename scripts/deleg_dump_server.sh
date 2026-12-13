#!/usr/bin/env bash
# deleg_dump_server.sh — boot paper + CrusstyGen, run /crusdelegdump, capture, stop.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV=/home/z/my-project/server263
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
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
( sleep 1800 > run.in ) >/dev/null 2>&1 &
: > "$SRV/run_leg.log"
SO_DIR="$REPO/native/target/release"
JVM_FLAGS_ADD="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot -XX:TieredStopAtLevel=1"
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_NATIVE_NOISE=1 CRUS_DIRECT=1 CRUS_PREWARM_ONLY=1 \
  setsid "$JAVA" -Xms2G -Xmx2G ${JVM_FLAGS_ADD:-} -Djava.library.path="$SO_DIR" \
    -jar paper.jar nogui < run.in > run.out 2>&1 &
echo $! > /tmp/dd_server.pid
# wait boot
DONE=0
for i in $(seq 1 240); do
  grep -aq "Done (" run.out && { DONE=1; break; }
  sleep 1
done
[ "$DONE" = "1" ] || { echo "BOOT FAILED"; tail -20 run.out; exit 1; }
echo "boot done after ~${i}s"
sleep 3
echo "=== crusdelegdump ==="
$RCON "crusdelegdump" 2>&1 | head -5
sleep 2
grep -a "deleg" run.out | tail -60
$RCON "stop" >/dev/null 2>&1
sleep 3
pkill -9 -f "paper.jar nogui" 2>/dev/null
echo "=== capture end ==="
