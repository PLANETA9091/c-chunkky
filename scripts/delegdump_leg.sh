#!/usr/bin/env bash
# delegdump_leg.sh — boot the server with the pack ctx, dump the LIVE resolved
# placed-feature configs (crusdelegdump), then stop. No window, no bench.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SRV="$REPO/server263"
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"

bash harness/server263_down.sh >/dev/null 2>&1 || true
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i 's/^rcon\.port=.*/rcon.port=25576/' "$SRV/server.properties" 2>/dev/null
# the server dir under test = repo/server263 (SRV_DIR family)
cd "$SRV"
if [ ! -f paper.jar ]; then echo "no paper.jar"; exit 1; fi
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
rm -f run.in; mkfifo run.in
( sleep 7200 > run.in ) >/dev/null 2>&1 &
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=0 CRUS_FILL_THREADS=1 CRUS_DIRECT=0 \
  setsid "$JAVA_HOME/bin/java" -Xms2G -Xmx2G -Djava.library.path="$REPO/native/target/relfast" \
  -jar paper.jar nogui < run.in > run.out 2>&1 &
echo $! > server.pid
for i in $(seq 1 240); do
  grep -q "Done (" run.out 2>/dev/null && break
  kill -0 "$(cat server.pid)" 2>/dev/null || { echo "SERVER DIED"; tail -5 run.out; exit 1; }
  sleep 1
done
echo "--- boot done after ${i}s; dumping ---"
$RCON "crusdelegdump minecraft:patch_grass_forest minecraft:cave_vines" 2>/dev/null | head -40
$RCON stop >/dev/null 2>&1 || true
sleep 5
pkill -9 -f "paper.jar nogui" 2>/dev/null
echo "--- done ---"
