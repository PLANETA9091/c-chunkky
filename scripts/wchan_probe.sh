#!/usr/bin/env bash
# boot canon (like schedstat_probe) but run the wchan sampler DURING the window
set -uo pipefail
cd /home/z/my-project/c-faster
# reuse schedstat_probe.sh's boot+prewarm by running it with a hook point:
# instead, inline a copy with the sampler injection.
exec bash -c '
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="$REPO/server263"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X=3000; W0Z=3000; WN=23
SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
sed -i "s/^rcon\.port=.*/rcon.port=25576/" server.properties
sed -i "s/^level-name=.*/level-name=world/" server.properties
sed -i "s/^generate-structures=.*/generate-structures=false/" server.properties
grep -q "generator: CrusstyGen" bukkit.yml 2>/dev/null || printf "\nworlds:\n  world:\n    generator: CrusstyGen\n" >> bukkit.yml
sed -i "s/^\(\s*\)timeout-time:.*/\1timeout-time: 0/" spigot.yml
cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
rm -rf world world_nether world_the_end
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz
sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: 2/" config/paper-global.yml
rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
: > run.out
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE=1 CRUS_FILL_THREADS=1 CRUS_COVER_STAGE=2 CRUS_DECO_SHARED_POOL=0 \
CRUS_LIGHT_DIVERT=1 CRUS_DIRECT=1 CRUS_PREWARM_ONLY=1 CRUS_DIRECT_RING=1 \
CRUS_S1_SUBBATCH=1 CRUS_DECO_CACHE=0 CRUS_PACK263=1 CRUS_PACK263_FT_BATCH=1 \
CRUS_FILL_THREADS_263=1 CRUS_NOISE_TAKEOVER=1 CRUS_BEARD_BLOCK=1 CRUS_WAVES_PUMP=1 \
CRUS_DIRECT_MAX=1600 CRUS_DECO_LANES=4 CRUS_CTX_POOL=4 CRUS_PROV_RESOLVE=2 CRUS_DECO_TAIL_DIAG=1 \
  setsid "$JAVA" -Xms2G -Xmx2G -XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot \
    -Djava.library.path="$SO_DIR" -jar paper.jar nogui < run.in > run.out 2>&1 &
PID=$!
for i in $(seq 1 240); do grep -qE "Done \([0-9]+\.[0-9]+s\)" run.out 2>/dev/null && break; sleep 1; done
$RCON "save-off" >/dev/null
chunk_count() { $RCON crusgenstats 2>/dev/null | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2; }
WX1=$((W0X-500)); WZ1=$((W0Z-500))
$RCON "crussyncwaves2 $WX1 $WZ1 $WN" >/dev/null
for i in $(seq 1 600); do grep -aq "waves2] world rect\[" run.out && break; sleep 0.3; done
for i in $(seq 1 300); do c=$(chunk_count); [ -n "$c" ] && [ "$c" -ge 529 ] 2>/dev/null && break; sleep 0.3; done
$RCON "forceload remove all" >/dev/null; sleep 3
$RCON "crusprewarm $W0X $W0Z $WN 30000" >/dev/null
PS=0
for i in $(seq 1 240); do
  s=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
  q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2); b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
  [ "$q" = "0" ] && [ "$b" = "0" ] && { PS=$((PS+1)); [ "$PS" -ge 6 ] && break; } || PS=0
  sleep 0.5
done
for i in $(seq 1 60); do
  cache=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "cache=[0-9]*" | head -1 | cut -d= -f2)
  [ -n "$cache" ] && [ "$cache" -ge 676 ] 2>/dev/null && break; sleep 0.5
done
sleep 10
$RCON "cruscover $W0X $W0Z $WN" >/dev/null
for i in $(seq 1 120); do grep -aq "cover-stage] staged prio" run.out && break; sleep 0.5; done
STABLE=0; LAST=$(chunk_count)
for i in $(seq 1 120); do
  sleep 0.5; c=$(chunk_count)
  if [ "$c" = "$LAST" ]; then STABLE=$((STABLE+1)); [ "$STABLE" -ge 8 ] && [ "$i" -ge 16 ] && break
  else STABLE=0; LAST=$c; fi
done
sleep 5
echo "--- settled, arming window + wchan sampler ---"
bash $REPO/scripts/wchan_sampler.sh "$PID" 8 "$REPO/bench/wchan_window.txt" &
SAMP=$!
$RCON "crussyncwaves2 $W0X $W0Z $WN" >/dev/null
for i in $(seq 1 2400); do grep -aq "waves2] world rect\[$W0X.*waves=\[TERRAIN" run.out && break; sleep 0.02; done
wait $SAMP 2>/dev/null
echo "--- window done, sampler stopped ---"
$RCON "save-on" >/dev/null; $RCON "save-all" >/dev/null; sleep 3
kill -9 "$PID" 2>/dev/null
echo done
'
