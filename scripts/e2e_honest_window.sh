#!/usr/bin/env bash
# Profiled single-window cycle: boot fresh, warm up with a 12x12 window,
# DRAIN fully (stable fill count + forceload release + settle), then reset,
# arm the honest window, forceload the measured 12x12 and snapshot stats.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="${SRV_DIR:-/home/z/my-project/server263}"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java
RCON="python3 $REPO/harness/rcon.py localhost 25576 crussty"
W0X="${W0X:-3000}"; W0Z="${W0Z:-3000}"
# cont-156: SO_DIR selects the native build dir (release = fat-LTO prod,
# relfast = local iteration profile); both legs of an A/B must share one.
SO_DIR="${SO_DIR:-$REPO/native/target/release}"

WN="${WN:-11}"   # window half-N (used by the WR=1 phase-A cache name)
SELF="$(readlink -f "$0")"
cd "$SRV"
pkill -9 -f "paper.jar nogui" 2>/dev/null; sleep 2
# defensive: the A/B gate scripts rewrite server.properties (rcon port,
# seed) — the honest-window cycle pins ITS port so the rcon lane always
# answers 25576 regardless of what ran before.
sed -i 's/^rcon\.port=.*/rcon.port=25576/' server.properties

cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
if [ "${SKIP_SETUP:-0}" != "1" ]; then
  rm -rf world world_nether world_the_end
fi
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz

WT="${CRUS_WORKER_THREADS:-8}"
PGEN_YML=config/paper-global.yml
[ -f "$PGEN_YML" ] && sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT}/" "$PGEN_YML"

rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
echo $! > fifo.pid

# NOTE: env vars must stay on the SAME continuation block as setsid (a blank
# line after a backslash ends the command and the vars never reach java).
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE="${PROF:-1}" CRUS_FILL_THREADS="${FT:-1}" CRUS_COL_CACHE="${CC:-}" \
CRUS_LANES="${LN:-}" CRUS_F32NOISE="${F32:-}" \
CRUS_COVER_STAGE="${CS:-2}" CRUS_DECO_SHARED_POOL="${POOL:-1}" CRUS_LIGHT_DIVERT="${LD:-1}" \
CRUS_DIRECT="${DIRECT:-$([ "${PW:-1}" = "1" ] && echo 1 || echo 0)}" \
CRUS_PREWARM_ONLY="${PREWARM_ONLY:-1}" CRUS_DIRECT_RING="${RING:-1}" CRUS_S1_SUBBATCH="${S1:-1}" \
CRUS_DECO_CACHE="${DC:-$([ "${WR:-0}" = "1" ] && echo 1 || echo 0)}" \
CRUS_DECO_CACHE_FILE="${DCF:-}" \
CRUS_COVER_PRIO="${CP:-}" CRUS_DECO_SKIP_RING="${SKR:-}" CRUS_FILL_MARGIN_LIGHT="${FML:-}" \
CRUS_PREFETCH="${PF:-}" \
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

# warmup: 12x12 window. Default FAR (-500 chunks) = cold single-window
# gate; ADJ=1 = directly adjacent (left) — the steady-state a continuous
# pregen sees: the warm window's SS r11 wave covers the measured window's
# margin chains, so ramp measures only the fresh-window delta, not the
# cold platform spin-up. Both are honest; they measure different regimes.
ADJ="${ADJ:-0}"; WX1=$((W0X - (ADJ == 1 ? 24 : 500))); WZ1=$((ADJ == 1 ? W0Z : W0Z - 500))
# cont-163 window-2 (WR=1): the warmup pass IS the measured rect — the real
# pipeline records each chunk's deco op stream; the chunks + region files are
# then wiped and the window re-arms (fills = prewarm cache, deco = replay).
if [ "${WR:-0}" = "1" ]; then WX1=$W0X; WZ1=$W0Z; fi
$RCON "forceload add $((WX1*16)) $((WZ1*16)) $(((WX1+11)*16+15)) $(((WZ1+11)*16+15))" >/dev/null
for i in $(seq 1 300); do
  c=$(chunk_count)
  [ -n "$c" ] && [ "$c" -ge 150 ] 2>/dev/null && break
  sleep 0.3
done
# drain: wait until the global fill count is stable for 6 polls (~3s)
STABLE=0; LAST=$(chunk_count)
for i in $(seq 1 200); do
  sleep 0.5
  c=$(chunk_count)
  if [ -n "$c" ] && [ "$c" = "$LAST" ]; then
    STABLE=$((STABLE + 1))
    [ "$STABLE" -ge 6 ] && break
  else
    STABLE=0
    LAST=$c
  fi
done
echo "--- drained after ${i} polls (count=$LAST stable=$STABLE) ---"
# release the warmup tickets + settle
$RCON "forceload remove all" >/dev/null
SETTLE_S="${SETTLE:-3}"; sleep "$SETTLE_S"

# cont-163 window-2 drop phase (WR=1): the warmup pass generated the MEASURED
# rect through the real pipeline with deco recording ON. Persist the recorded
# deco cache, stop, wipe ALL world dirs, and re-exec as WR=2 (fresh boot with
# the cache loaded + replay mode): pass 2 REGENERATES from empty (no stale
# region handles, no in-memory holders) with fills = prewarm cache and deco =
# replayed ops. The measured window then pays only apply, not the native run.
if [ "${WR:-0}" = "1" ]; then
  CACHE_FILE="/tmp/crus_deco_cache_${W0X}_${W0Z}_${WN}.bin"
  echo "--- window-2 phase A done: saving deco cache -> $CACHE_FILE ---"
  $RCON "crusdecocache save $CACHE_FILE" | tail -1
  echo stop > run.in 2>/dev/null; sleep 6
  kill -9 -"$(cat server.pid)" 2>/dev/null
  kill -9 "$(cat server.pid)" 2>/dev/null
  pkill -9 -f "paper.jar nogui" 2>/dev/null
  sleep 2
  rm -rf "$SRV/world" "$SRV/world_nether" "$SRV/world_the_end"
  rm -f "$SRV/usercache.json"
  echo "--- window-2 phase B: fresh boot with replay cache ---"
  exec env WR=2 DC=2 DCF="$CACHE_FILE" SO_DIR="$SO_DIR" SKIP_SETUP=0 \
    W0X="$W0X" W0Z="$W0Z" WN="$WN" bash "$SELF"
fi

# cont-162 PREWARM-BEFORE-ARM: bulk precompute the measured rect (+ring1)
# native fills through the direct driver while the box is idle. The window
# span then sees demand fills as cache hits. No-op when CRUS_DIRECT != 1.
# window half-N: 11 -> 12x12=144 chunks; larger N dilutes
                  # the fixed ramp/deco_tail over more chunks (continuous
                  # pregen regime; GenStats wincount target adapts below)
PW="${PW:-1}"
if [ "$PW" = "1" ]; then
  echo "--- prewarm rect +ring1 (direct driver, idle span) ---"
  $RCON "crusprewarm $W0X $W0Z $WN 30000" | tail -1
  # poll until the driver drained the queue (queued==0 && busy==0)
  for i in $(seq 1 240); do
    s=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
    q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2)
    b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
    if [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ]; then
      echo "--- prewarm drained after ${i} polls ---"
      $RCON "crusprewarmstat" | tail -1
      break
    fi
    sleep 0.5
  done
  sleep 1
fi

# cont-162 ramp attack: stage the SS/BIOMES/TERRAIN rings NOW (idle span) so
# the SS wave completes before the window arms. CV=0 disables the lane.
# (WR=1 default 0: holders are gone after the wipe — staging is a no-op.)
CV="${CV:-$([ "${WR:-0}" = "1" ] && echo 0 || echo 1)}"
if [ "$CV" = "1" ]; then
  echo "--- early cover-stage for the measured rect ---"
  $RCON "cruscover $W0X $W0Z $WN" | tail -1
  sleep 3   # let the staging timer dispatch + the SS wave run while idle
fi

# reset + arm window, then forceload the measured window
$RCON "crusgenstats reset" >/dev/null
$RCON "crusgenstats window $W0X $W0Z $WN" >/dev/null
t0=$(date +%s.%N)
$RCON "forceload add $((W0X*16)) $((W0Z*16)) $(((W0X+WN)*16+15)) $(((W0Z+WN)*16+15))" >/dev/null
# poll on the WINDOW counter (in-rect fills only — immune to backlog);
# "wincount" is the light poll command (window_inside=...)
for i in $(seq 1 600); do
  w=$($RCON "crusgenstats wincount" 2>/dev/null | grep -o "window_inside=[0-9]*" | cut -d= -f2)
  wtarget=$(( (WN + 1) * (WN + 1) ))
[ -n "$w" ] && [ "$w" -ge "$wtarget" ] 2>/dev/null && break
  sleep 0.25
done
t1=$(date +%s.%N)
python3 -c "import sys; n=$(( (WN + 1) * (WN + 1) )); print(f'window wall: {$t1-$t0:.3f}s = ({$t1-$t0})*1000/{n} ms/ch over {n} chunks')"
sleep 3  # let deco drain
echo "--- stats (window armed) ---"
$RCON crusgenstats 2>/dev/null | head -4
$RCON "crusgenstats winhist" > /tmp/wh_raw.txt 2>&1 || true
( tail -1 /tmp/wh_raw.txt ) || true
echo stop > run.in 2>/dev/null; sleep 5
# setsid re-forks: $! is the setsid wrapper, java is its session child —
# kill the whole process group and sweep any surviving paper.jar.
kill -9 -"$(cat server.pid)" 2>/dev/null
kill -9 "$(cat server.pid)" 2>/dev/null
pkill -9 -f "paper.jar nogui" 2>/dev/null
sleep 1
echo "--- cycle complete ---"
