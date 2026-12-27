#!/bin/bash
# cont-236 runner: boot server, prewarm, cover-stage, window pass, save.
# Usage: run236.sh <tag> [passes]
# Region output -> /home/z/my-project/pair236/<tag>/region
set -u
TAG="${1:-FROZEN1}"
PASSES="${2:-4}"
SRV=/home/z/my-project/server263
OUT=/home/z/my-project/pair236/$TAG
LOG=/home/z/my-project/logs/run236_$TAG.log
JDK=/home/z/my-project/tools/jdk25/bin/java
rm -rf "$OUT"; mkdir -p "$OUT" /home/z/my-project/logs
cd "$SRV"

export CRUS_COVER_STAGE=2
export CRUS_NATIVE_DECO=1
export CRUS_NATIVE_ORE=1
export CRUS_LIGHT_DIVERT=1
export CRUS_NOISE_TAKEOVER=1
#export CRUS_DECO_FROZEN_DIAG=1
export CRUS_SERVE_STASH_DIAG=1
#export CRUS_DECO_LANES=4
rm -f console.in run236_$TAG.out
# fresh world each run (harness protocol): keep datapacks only
rm -f world/level.dat world/level.dat_old world/session.lock
rm -rf world/region world/entities world/poi world/dimensions world/data
mkfifo console.in
# keep fifo writer open for the whole session
tail -f /dev/null > console.in &
KEEP=$!

"$JDK" --add-opens java.base/java.net=ALL-UNNAMED --add-opens java.base/java.lang=ALL-UNNAMED -Xms1536M -Xmx1536M -javaagent:/home/z/my-project/build237/serveagent.jar -jar paper.jar nogui < console.in > run236_$TAG.out 2>&1 &
SPID=$!
echo "server pid $SPID, booting..."

# wait boot done
for i in $(seq 1 120); do
  if grep -q 'Done (' run236_$TAG.out 2>/dev/null; then break; fi
  sleep 1
done
grep -q 'Done (' run236_$TAG.out || { echo "BOOT FAILED"; tail -20 run236_$TAG.out; kill $KEEP 2>/dev/null; exit 1; }
echo "--- boot done after ${i}s ---"

cexec() { echo "$1" > console.in; }

# drain
sleep 5
cexec "crusgenstats reset"
sleep 1
echo "--- prewarm ---"
cexec "crusprewarm 2999 2999 14 90000"
# wait prewarm drain: poll 30s idle
sleep 40
echo "--- JIT settle ---"
sleep 8
echo "--- cover-stage ---"
cexec "cruscover 3000 3000 11"
sleep 15
echo "--- window arm ---"
cexec "crusgenstats window 3000 3000 11"
sleep 2

P=1
while [ $P -le $PASSES ]; do
  echo "--- window pass $P/$PASSES ---"
  cexec "crussyncwaves2 3000 3000 11"
  # wait for wave completion line
  for i in $(seq 1 60); do
    if [ $(grep -c 'waves2\] world rect' run236_$TAG.out) -ge $P ]; then break; fi
    sleep 1
  done
  sleep 10
  P=$((P+1))
done

echo "--- stats ---"
cexec "crusgenstats"
echo "--- save flush ---"
cexec "save-all"
sleep 8
cexec "crusgenstats"
sleep 2
echo "stop" > console.in
for i in $(seq 1 60); do
  if ! kill -0 $SPID 2>/dev/null; then break; fi
  sleep 1
done
kill -0 $SPID 2>/dev/null && kill -9 $SPID
kill $KEEP 2>/dev/null

# collect region files
mkdir -p "$OUT/region"
cp -a world/dimensions/minecraft/overworld/region/*.mca "$OUT/region/" 2>/dev/null || cp -a world/region/*.mca "$OUT/region/" 2>/dev/null || echo "no region files!"
grep -E "window wall|window arm metric|honest window|native deco stage|frozen236|survive-hist|waves2.*wall=" run236_$TAG.out > "$LOG" 2>/dev/null
grep -E "window wall|window arm metric|honest window|native deco stage|frozen236|waves2.*wall=" run236_$TAG.out | tail -30
echo "--- run $TAG complete ---"
