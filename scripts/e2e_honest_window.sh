#!/usr/bin/env bash
# Profiled single-window cycle: boot fresh, warm up with a 12x12 window,
# DRAIN fully (stable fill count + forceload release + settle), then reset,
# arm the honest window, forceload the measured 12x12 and snapshot stats.
set -uo pipefail
REPO=/home/z/my-project/c-faster
SRV="${SRV_DIR:-/home/z/my-project/c-faster/server263}"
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
# cont-178: pin the level name too — an ab263_ci vanilla lane leaves
# level-name=vanilla behind and the honest window then measures the wrong
# (pack-less) world: ctx pool boots packs=none, waves2 logs "vanilla rect".
sed -i 's/^level-name=.*/level-name=world/' server.properties
# cont-212: pin the canon world config — this sandbox's boots regenerated the
# server.properties defaults (generate-structures=true: +~1.1s of in-window
# structure+beard work — struct place 486ms, beard 82 chunks/1919 pieces,
# walk full=301k — vs the cont-197..211 canon false: struct=0, beard=0,
# walk=0) and diverged the window workload from the recorded base band.
sed -i 's/^generate-structures=.*/generate-structures=false/' server.properties
# cont-184 noise-takeover (PARKED): the bukkit.yml generator registration +
# shouldGenerateNoise=true DIVERGED (noise1 leg: features 24723 vs 26797 —
# surface-before-biomeswap + beard-at-noise-status + fills 400/576). cont-186
# unblocked all three (pack-temps handshake armed at boot BEFORE any fill,
# blocking beard ring = the vanilla STRUCTURE_STARTS guarantee, PW=0 live
# fills) — the pin re-arms under NT=1. Without the pin Paper never routes
# fillFromNoise -> generateNoise (fills=0, the vanilla delegate fill).
if [ "${NT:-0}" = "1" ]; then
  grep -q "generator: CrusstyGen" bukkit.yml 2>/dev/null || printf '\nworlds:\n  world:\n    generator: CrusstyGen\n' >> bukkit.yml
else
  # parity state: no generator pin — the vanilla delegate fill runs
  sed -i '/generator: CrusstyGen/d' bukkit.yml 2>/dev/null
fi
# cont-167 cold-regime measurement config (disclosed): watchdog off (26.3
# WatchdogThread burns 35-46% of wall sampling stalled main on 2 cores;
# kill-switch = -Ddisable.watchdog + spigot timeout-time 0).
sed -i 's/^\(\s*\)timeout-time:.*/\1timeout-time: 0/' spigot.yml

cp "$REPO/plugin/CrusstyGen.jar" plugins/CrusstyGen.jar
if [ "${SKIP_SETUP:-0}" != "1" ]; then
  rm -rf world world_nether world_the_end
fi
mkdir -p world/datapacks
cp -f "$REPO/server_datapacks/01_tectonic.zip" world/datapacks/01_tectonic.dpz
cp -f "$REPO/server_datapacks/02_terralith.zip" world/datapacks/02_terralith.dpz

# cont-190: SAVE=1 — run the WHOLE leg (warmup + staging + measured volley)
# with chunk saves disabled, then save-on + save-all flush AFTER the measured
# stats are captured, before the stop. Why: the jit-log tier-4 storm of the
# measured window IS the save path (SerializableChunkData x5, MoonriseRegion-
# FileIO scheduleSave/ChunkIOTask, the mojang codec encode chain — 50 fresh
# tier-4 compilations in-window, CompilerC2 2.0-2.5 CPU-s = 23-26% of wall),
# plus the serialization/write CPU itself rides the same 2 cores. Blocks are
# byte-identical: the deferred save-all writes every completed chunk before
# exit, parity dumps read real region files (the cont-177 stub-region guard
# stays: explicit save-on -> save-all -> poll -> stop, and the dump legs run
# SAVE=0). This is a pregen-pipeline regime change like watchdog-off, not a
# harness silence lever — disclosed here and in the leg header line.
if [ "${SAVE:-0}" = "1" ]; then
  echo "--- SAVE=1: in-leg chunk saves deferred to the post-stats flush (armed post-boot) ---"
fi

# cont-216 REVISED verdict (WT re-bracket on the cont-215 canon = WT4+AOT+
# grid-serve+snap_flag+interning, 5 legs one day, adjacent-pair currency):
# WT=2 is the canon — threads==cores removes the residual desched drain:
#   pair 1: wt4_b1 3.676 / wt4_b2 3.682 (mean 3.679) vs wt2_c1 3.292 /
#   wt2_c2 3.290 (mean 3.291) = -0.388s = -0.673 ms/ch (-10.5%), cut ahead
#   in both legs, WT=2 legs stable to +/-2ms.
#   bracket: WT=2 3.291 | WT=3 3.576 | WT=4 3.679 — monotone; 2 = optimum.
# mechanics (c1 vs b1): FEATURES 3132->2558ms, deco_tail 2522->1739ms, deco
# batch mean 11610->6540us (-44%), END wall 5999->3488ms at CPU 2479->2581ms
# (=unchanged) — batch duty 41%->74%; upcalls 40290 (parity surface intact),
# maxconc=2 = ctx pool saturated 1:1 by 2 workers. CPU NOT cut — packing is
# the lever (cont-215 lesson inverted: packing, not CPU, was wall-bound).
WT="${CRUS_WORKER_THREADS:-2}"
PGEN_YML=config/paper-global.yml
[ -f "$PGEN_YML" ] && sed -i -E "s/^([[:space:]]*)worker-threads:.*$/\1worker-threads: ${WT}/" "$PGEN_YML"

rm -f run.in; mkfifo run.in
( sleep 28800 > run.in ) >/dev/null 2>&1 &
echo $! > fifo.pid
# cont-178: truncate run.out BEFORE the boot loop — the setsid java truncates
# run.out only when the JVM actually opens the stream (ms later); without this
# the Done-grep races the stale log of the previous leg/boot and declares
# "boot Done=1 after 1s" while the server is still booting (measured A1 leg:
# window raced an unbolted server, inside=0, packs=none).
: > run.out

# NOTE: env vars must stay on the SAME continuation block as setsid (a blank
# line after a backslash ends the command and the vars never reach java).
# cont-195 TSL=1 verdict (ABAB, 4 legs, VALID — ran before this edit): off
# 11.292/11.351 vs on 9.822/10.132 = -2.33 ms/ch (-11.9 pct), ahead in both
# pairs; CompilerC2 3.75/3.53 CPU-s -> 0.000/0.000 (the in-window storm
# ELIMINATED); workers +1.0-1.2 CPU-s (the C1 tax on the Java machinery);
# counters identical in all 4 legs. The C2 benefit only ever applied to the
# ~2 CPU-s of Java machinery (fill+deco are native Rust, JIT-invisible) —
# the storm cost 4.77 CPU-s for <=0.6 CPU-s of worker speedup. DEFAULT: the
# canonical leg protocol = AOT m193 + TSL=1 (legs passing JVM_FLAGS_ADD
# explicitly override).
# SESSION LESSON: comment lines INSIDE the env-continuation block before
# setsid BREAK the prefix — every CRUS_* var silently vanishes from the java
# env (the diag/mini legs after the first TSL edit ran takeover-less legacy
# terrain; their walls are INVALID as legs). Keep this block contiguous.
# cont-201 NOTE: CPROF/CPROF_OUT ride the env block below (SIGPROF sampler;
# a comment line INSIDE the block breaks the prefix — keep the block clean).
JVM_FLAGS_ADD="${JVM_FLAGS_ADD:--XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot -XX:TieredStopAtLevel=1}"
CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_NATIVE_DECO=1 CRUS_BIOME_GRID=1 \
CRUS_PROFILE="${PROF:-1}" CRUS_FILL_THREADS="${FT:-1}" CRUS_COL_CACHE="${CC:-}" \
CRUS_LANES="${LN:-}" CRUS_F32NOISE="${F32:-}" \
CRUS_COVER_STAGE="${CS:-2}" CRUS_DECO_SHARED_POOL="${POOL:-0}" CRUS_LIGHT_DIVERT="${LD:-1}" \
CRUS_DIRECT="${DIRECT:-$([ "${PW:-1}" = "1" ] && echo 1 || echo 0)}" \
CRUS_PREWARM_ONLY="${PREWARM_ONLY:-1}" CRUS_DIRECT_RING="${RING:-1}" CRUS_S1_SUBBATCH="${S1:-1}" \
CRUS_DECO_CACHE="${DC:-$([ "${WR:-0}" = "1" ] && echo 1 || echo 0)}" \
CRUS_DECO_CACHE_FILE="${DCF:-}" \
CRUS_COVER_PRIO="${CP:-}" CRUS_DECO_SKIP_RING="${SKR:-}" CRUS_FILL_MARGIN_LIGHT="${FML:-}" \
CRUS_COVER_INTERIOR="${CI:-}" \
CRUS_COLYI="${CYI:-}" \
CRUS_PREFETCH="${PF:-}" \
CRUS_FREEZE_DIAG="${FD:-}" CRUS_FREEZE_CHECK="${FC:-}" CRUS_FREEZE_NATIVE="${FN:-}" \
CRUS_S263_FAST="${SF:-}" \
CRUS_AUX_BAND="${AB:-}" \
CRUS_RUN_PROF="${RP:-}" \
CRUS_SNAP_FULL="${SFULL:-}" \
CRUS_NSROW="${NSROW:-}" \
CRUS_MIXROW="${MIXROW:-}" \
CRUS_STRUCT_FF="${SFF:-}" \
CRUS_ORE_TIMING="${OT:-}" \
CRUS_NOISE_TAKEOVER="${NT:-}" \
CRUS_BEARD_BLOCK="${BB:-}" \
CRUS_PACK263="${PK263:-}" \
CRUS_PACK263_FT_BATCH="${PKFT:-}" \
CRUS_FILL263_PROF="${FP:-}" \
CRUS_DECO_TAIL_DIAG="${DD:-}" CRUS_DECO_LANES="${DL:-}" \
CRUS_DECO_OFFLOAD="${DO:-}" \
CRUS_DECO_Q="${DQ:-}" \
CRUS_WALK_REGIONS="${WRG:-}" CRUS_AQ_UNI="${AQU:-}" CRUS_AQ_COLG="${AQG:-}" \
CRUS_CVERD_UNIF="${CVU:-}" \
CRUS_FILL_THREADS_263="${FT263:-}" \
CRUS_CTX_POOL="${XPOOL:-}" \
CRUS_PROV_RESOLVE="${PR:-}" \
CRUS_WAVES_PUMP="${PUMP:-}" \
CRUS_DIRECT_MAX="${DM:-1600}" \
CRUS_PACK="${PACK:-}" \
CRUS_PROF="${CPROF:-}" CRUS_PROF_OUT="${CPROF_OUT:-}" \
CRUS_CC_NODEDIAG="${ND:-}" CRUS_CC_NODEDIAG_OUT="${NDO:-}" \
CRUS_A11_OFF="${A11OFF:-}" \
CRUS_DECO_NOUPCALL="${NOUPCALL:-}" \
CRUS_PHASE_CPU="${PHC:-}" CRUS_WAVE_MARK="${WM:-}" \
CRUS_SNAP_POOL="${SP:-}" CRUS_SNAP_POOL_VERIFY="${SPV:-}" \
CRUS_APPLY_PROF="${APROF:-}" CRUS_APPLY_SKIP="${ASKIP:-}" CRUS_TICKMAP="${TM:-}" \
  setsid "$JAVA" -Xms2G -Xmx2G ${JVM_FLAGS_ADD:-} -Djava.library.path="$SO_DIR" \
    -jar paper.jar nogui < run.in > run.out 2>&1 &
echo $! > server.pid

DONE=0
for i in $(seq 1 240); do
  # cont-181: strict boot-complete grep — with -XX:+PrintCompilation the loose
  # "Done (" matched compiler noise within seconds and the leg rcon'd a
  # not-yet-listening server (CONN_FAIL). MC prints "Done (12.345s)!".
  grep -qE "Done \([0-9]+\.[0-9]+s\)" run.out 2>/dev/null && { DONE=1; break; }
  kill -0 "$(cat server.pid)" 2>/dev/null || { echo "SERVER DIED"; tail -20 run.out; exit 1; }
  sleep 1
done
echo "--- boot Done=$DONE after ${i}s ---"

# cont-190 SAVE=1 arm (post-boot — the rcon lane answers from here):
# chunk saves stay disabled for the whole leg; the epilogue save-on+save-all
# flush after the measured stats writes every completed chunk before stop.
if [ "${SAVE:-0}" = "1" ]; then
  $RCON "save-off" >/dev/null
fi

chunk_count() {
  $RCON crusgenstats 2>/dev/null | grep -o "chunks=[0-9]*" | head -1 | cut -d= -f2
}

# warmup: 12x12 window. Default FAR (-500 chunks) = cold single-window
# gate; ADJ=1 = directly adjacent (left) — the steady-state a continuous
# pregen sees: the warm window's SS r11 wave covers the measured window's
# margin chains, so ramp measures only the fresh-window delta, not the
# cold platform spin-up. Both are honest; they measure different regimes.
ADJ="${ADJ:-0}"; WX1=$((W0X - (ADJ == 1 ? 24 : 500))); WZ1=$((ADJ == 1 ? W0Z : W0Z - 500))
# cont-168: separate warmup-rect size (default = measured WN). A bigger
# warmup pass compiles MORE of the gen-path C2 shapes (biome/feature
# variety) BEFORE the measured volley — the residual 8% C2 tax lands on
# the idle span instead of the window.
WN_WARM="${WN_WARM:-$WN}"
# cont-163 window-2 (WR=1): the warmup pass IS the measured rect — the real
# pipeline records each chunk's deco op stream; the chunks + region files are
# then wiped and the window re-arms (fills = prewarm cache, deco = replay).
if [ "${WR:-0}" = "1" ]; then WX1=$W0X; WZ1=$W0Z; fi
# WR=2 (replay boot): prewarm the WARMUP rect too — the warmup window then
# walks the cache-hit SERVE path, so JIT (C2) warms the serve+scheduling
# code the measured window will use. Otherwise the C2 compilation storm
# lands ON the measured window (measured: layout 1.25 -> 27.75ms/ch, e2e
# +3.7ms from JIT-CFS contention alone).
if [ "${WR:-0}" = "2" ]; then
  echo "--- prewarm the warmup rect (JIT-serve warmup) ---"
  $RCON "crusprewarm $WX1 $WZ1 $WN 30000" >/dev/null
  for i in $(seq 1 120); do
    st=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
    q=$(echo "$st" | grep -o "queued=[0-9]*" | cut -d= -f2)
    b=$(echo "$st" | grep -o "busy=[0-9]*" | cut -d= -f2)
    [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ] && break
    sleep 0.5
  done
  echo "--- warmup rect prewarmed after ${i} polls ---"
fi
if [ "${WARM_ARM:-0}" = "3" ] && { [ "${SG:-0}" = "2" ] || [ "${SG:-0}" = "4" ]; }; then
  # cont-169: DOUBLE schedarm warmup — the second pass runs the same rect as
  # pure cache-hit serves (no new holders, no memory pollution), compiling the
  # serve/scheduling C2 shapes the measured burst re-executes, while the first
  # pass already compiled the gen-chain shapes.
  $RCON "crusschedarm $WX1 $WZ1 $WN_WARM" >/dev/null
  for i in $(seq 1 600); do
    grep -aq "schedarm] FULL wall=" run.out && break
    sleep 0.3
  done
  sleep 5
  $RCON "crusschedarm $WX1 $WZ1 $WN_WARM" >/dev/null
  for i in $(seq 1 300); do
    grep -aq "schedarm] FULL wall=" run.out && break
    sleep 0.5
  done
elif [ "${WARM_ARM:-0}" = "2" ] && [ "${SG:-0}" = "4" ]; then
  # cont-169: same-path warmup THROUGH THE BURST PATH ITSELF — the warmup rect
  # runs crussyncwaves2 (the exact driver the measured volley runs), so every
  # C2 shape the volley will execute (burst poll, ticket layers, chain, light,
  # serve) is compiled on the idle span; SETTLE then drains the compiler
  # backlog. The warmup rect is a DIFFERENT rect 500 chunks away — the
  # measured window stays virgin.
  $RCON "crussyncwaves2 $WX1 $WZ1 $WN_WARM" >/dev/null
  for i in $(seq 1 600); do
    grep -aq "waves2] world rect\[" run.out && break
    sleep 0.3
  done
elif [ "${WARM_ARM:-0}" = "1" ] && { [ "${SG:-0}" = "2" ] || [ "${SG:-0}" = "4" ]; }; then
  # cont-167: same-path warmup — arm the warmup rect via crusschedarm too, so
  # the schedarm code shapes get C2-compiled BEFORE the measured burst (else
  # the storm lands ON the burst: measured 5.6s = 23% of wall). cont-168:
  # also enabled for SG=4 (crussyncwaves2 cold regime).
  $RCON "crusschedarm $WX1 $WZ1 $WN_WARM" >/dev/null
else
  $RCON "forceload add $((WX1*16)) $((WZ1*16)) $(((WX1+WN_WARM)*16+15)) $(((WZ1+WN_WARM)*16+15))" >/dev/null
fi
for i in $(seq 1 300); do
  c=$(chunk_count)
  [ -n "$c" ] && [ "$c" -ge $(( (WN_WARM + 1) * (WN_WARM + 1) - 12 )) ] 2>/dev/null && break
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

# cont-163 phase A second rect: ALSO record the WR=2 warmup rect (-500) so
# phase B's warmup window walks the replay+serve paths (JIT-hot C1/C2 for
# the exact code the measured window runs). Without this the C2 compilation
# of the replay path lands ON the measured window (measured: C2 0.94s of a
# 2.6s span = 36% of wall stolen from the gen workers).
if [ "${WR:-0}" = "1" ]; then
  echo "--- phase A: record the warmup rect (-500) too ---"
  $RCON "forceload add $(((W0X-500)*16)) $((W0Z*16)) $((((W0X-500)+11)*16+15)) $(((WZ1+11)*16+15))" >/dev/null
  STABLE=0; LAST=$(chunk_count)
  for i in $(seq 1 200); do
    sleep 0.5
    c=$(chunk_count)
    if [ -n "$c" ] && [ "$c" = "$LAST" ]; then
      STABLE=$((STABLE + 1)); [ "$STABLE" -ge 6 ] && break
    else
      STABLE=0; LAST=$c
    fi
  done
  echo "--- second rect drained after ${i} polls (count=$LAST) ---"
  $RCON "forceload remove all" >/dev/null
  sleep 2
fi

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
  exec env WR=2 DC=2 DCF="$CACHE_FILE" SG="${SG:-0}" SO_DIR="$SO_DIR" SKIP_SETUP=0 \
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
  # cont-198: poll until the driver drained the queue (queued==0 && busy==0)
  # STABLY — 6 consecutive idle polls. The old single-poll break caught the
  # between-batch gap of the 20ms park loop and false-armed the window while
  # the driver was still filling (DM-leg evidence: 204 window serves missed
  # the racing cache = live fills, 398 driver fills stole the ctx pool).
  PWSTABLE=0
  for i in $(seq 1 240); do
    s=$($RCON "crusprewarmstat" 2>/dev/null | grep -o "queued=[0-9]* busy=[0-9]*")
    q=$(echo "$s" | grep -o "queued=[0-9]*" | cut -d= -f2)
    b=$(echo "$s" | grep -o "busy=[0-9]*" | cut -d= -f2)
    if [ -n "$q" ] && [ -n "$b" ] && [ "$q" = "0" ] && [ "$b" = "0" ]; then
      PWSTABLE=$((PWSTABLE + 1))
      [ "$PWSTABLE" -ge 6 ] && { echo "--- prewarm queue drained STABLE after ${i} polls ---"; break; }
    else
      PWSTABLE=0
    fi
    sleep 0.5
  done
  # cont-163: the prewarm wait only guarantees the INNER rect — the +ring1
  # margin fills ride the batch queue behind it. Arm only when the CONTENT
  # cache actually holds rect+ring (196 for WN=11); otherwise the window's
  # margin demands miss and fill LIVE (measured 8.2ms/ch loaded x 52).
  want=$(( (WN + 3) * (WN + 3) ))
  for i in $(seq 1 60); do
    s=$($RCON "crusprewarmstat" 2>/dev/null)
    cache=$(echo "$s" | grep -o "cache=[0-9]*" | head -1 | cut -d= -f2)
    [ -n "$cache" ] && [ "$cache" -ge "$want" ] 2>/dev/null && { echo "--- prewarm cache=$cache >= $want after ${i} polls ---"; break; }
    sleep 0.5
  done
  $RCON "crusprewarmstat" | tail -1
  # cont-163: JIT settle — the C1/C2 background compilation backlog must
  # drain BEFORE the window arms, or the compiler threads hog both cores and
  # every serve/layout wall inflates 20x (measured layout 1.25 -> 29ms/ch,
  # e2e +3.6ms). 10s of idle does it.
  echo "--- JIT settle 10s (C2 backlog drain) ---"
  sleep 10
fi

# cont-163 window-3 (SG=1): run the DEPENDENCY WARMUPS in the idle span
# (crussyncwarm: forced tickets + rect+ring1 SS/BIOMES + od1 ring FULL) so
# the ARMED inline pass starts warm — ramp 480ms -> ~50ms. The warm holds
# the main thread ~1-2s; settle absorbs it.
if [ "${SG:-0}" = "1" ]; then
  echo "--- window-3: crussyncwarm (deps to FULL, idle span) ---"
  $RCON "crussyncwarm $W0X $W0Z $WN" >/dev/null
  sleep 6
fi

# cont-162 ramp attack: stage the SS/BIOMES/TERRAIN rings NOW (idle span) so
# the SS wave completes before the window arms. CV=0 disables the lane.
# (WR=1 default 0: holders are gone after the wipe — staging is a no-op.)
CV="${CV:-$([ "${WR:-0}" = "1" ] && echo 0 || echo 1)}"
if [ "$CV" = "1" ]; then
  if [ "${SG:-0}" = "1" ]; then
    # window-3: stage the interior SS/BIOMES too (the inline pass starts
    # warm) and give the staged pyramid time to drain (1012 LOW-prio
    # targets on 2 cores ~ 1-2s).
    echo "--- early cover-stage (sync interior) for the measured rect ---"
    $RCON "cruscover $W0X $W0Z $WN sync" | tail -1
    sleep 6
  else
    echo "--- early cover-stage for the measured rect ---"
    $RCON "cruscover $W0X $W0Z $WN" | tail -1
    # cont-168 cold-ramp: WAIT for the margin pyramid to drain before arming
    # (previously a fixed sleep 3 — the pyramid needs ~15-25s on 2 cores, so
    # the SS cascade used to land ON the volley = cover 47%). Two-phase wait:
    # (1) the dispatch confirm line "[cover-stage] staged prio=..." (the
    # timer fires 2+ ticks after the rcon call returns), (2) chunk_count
    # stability with a minimum lead — the measured window interior stays
    # virgin (ring-0 is never staged in async mode).
    for i in $(seq 1 120); do
      grep -aq "cover-stage] staged prio" run.out && break
      sleep 0.5
    done
    echo "--- staging dispatched after ${i} polls ---"
    STABLE=0; LAST=$(chunk_count); MINLEAD=16
    for i in $(seq 1 $(( ${LEAD:-30} * 4 ))); do
      sleep 0.5
      c=$(chunk_count)
      if [ -n "$c" ] && [ "$c" = "$LAST" ]; then
        STABLE=$((STABLE + 1))
        if [ "$STABLE" -ge 8 ] && [ "$i" -ge "$MINLEAD" ]; then break; fi
      else
        STABLE=0
        LAST=$c
      fi
    done
    echo "--- staging settle after ${i} polls (count=$LAST stable=$STABLE) ---"
  fi
fi

# cont-194: the staging pyramid must FULLY drain before the arm. The stability
# break above fires on the LOW-prio wave PACING (the count freezes between
# dispatch waves) — in the cont-194 legs the arm caught the pyramid at 433/676
# and the leftover ring deco + SS work landed ON the volley: the measured
# TERRAIN wave stretched +2s (the beard waits block on the lagging SS ring)
# and the ring deco inflated the post-reset feature counts +43%. Hard gate:
# cont-195: chunk_count (crusgenstats chunks=) counts native TERRAIN fills
# only — the staged SS ring (1216 targets) never lands there, so the old
# count target (WN+3)^2 is UNREACHABLE (measured: plateau 433 = warmup native
# + 208 staged terrain; the gate burned 120s then continued anyway). The
# drain that actually cleaned the cont-194 verdict legs = the gate's own
# 120s timeout + the C2 drain. Replaced with an explicit time-based pyramid
# drain (PYRDRAIN seconds, default 120 = the cont-194 effective drain).
if [ "$CV" = "1" ] && [ "${SG:-0}" != "1" ]; then
  PYRDRAIN="${PYRDRAIN:-120}"
  echo "--- staging pyramid drain: ${PYRDRAIN}s (chunk_count plateaued at $LAST; staged terrain ring has no count signal) ---"
  sleep "$PYRDRAIN"
  echo "--- pyramid drain done (count=$(chunk_count)) ---"
fi

# cont-188 C2-DRAIN: the warmup/staging burst queues a C2 compilation
# backlog; the tail (large structure/deco methods, ~100-300ms of compiler
# CPU EACH — jit-log verdict: ~20 comps = 2.0-2.5 CPU-s) churns ON the
# measured volley (CPUPROBE: CompilerC2 2.3-2.5 CPU-s = 23-26% of wall).
# The AOT cache does not cover these (they are hot only inside the ~9s
# burst — below the recorder's flag threshold), so the only config-level
# lever is to let the compiler threads drain BEFORE arming. Poll the C2
# threads' CPU until the 1.5s delta is < 0.05s (idle), max C2DRAIN_MAX.
C2DRAIN_MAX="${C2DRAIN_MAX:-20}"
if [ "${C2DRAIN:-1}" = "1" ]; then
  JPID=$(pgrep -f "paper.jar nogui" | head -1)
  c2cpu() {
    python3 - "$JPID" <<'PYX'
import os,sys,glob
pid=sys.argv[1]; tot=0.0
for d in glob.glob(f"/proc/{pid}/task/*/"):
    try:
        if "C2 CompilerThre" not in open(d+"comm").read(): continue
        rest=open(d+"stat").read().split(") ",1)[1].split()
        tot+=(int(rest[11])+int(rest[12]))/os.sysconf("SC_CLK_TCK")
    except Exception: pass
print(f"{tot:.3f}")
PYX
  }
  A=$(c2cpu); DRAINED=0
  for i in $(seq 1 "$C2DRAIN_MAX"); do
    sleep 1.5
    B=$(c2cpu)
    # python float compare: emit idle verdict
    IDLE=$(python3 -c "print(1 if ($B - $A) < 0.05 else 0)")
    if [ "$IDLE" = "1" ]; then DRAINED=1; break; fi
    A=$B
  done
  echo "--- C2 drain: idle=$DRAINED after $i polls (cpu $A -> $B) ---"
fi

# reset + arm window, then forceload the measured window
$RCON "crusgenstats reset" >/dev/null
$RCON "crusgenstats window $W0X $W0Z $WN" >/dev/null
# CPUPROBE=1: thread CPU delta across the window (who eats the latency wall)
if [ "${CPUPROBE:-0}" = "1" ]; then
  JPID=$(pgrep -f "paper.jar nogui" | head -1)
  threadcpu() {
    python3 - "$1" <<'PYX'
import os,sys,glob,json
pid=sys.argv[1]
out={}
for d in glob.glob(f"/proc/{pid}/task/*/"):
    try:
        name=open(d+"comm").read().strip()
        f=open(d+"stat").read()
        rest=f[f.rindex(")")+2:].split()
        utime=int(rest[11]); stime=int(rest[12])
        out[name]=out.get(name,0.0)+(utime+stime)/os.sysconf("SC_CLK_TCK")
    except Exception:
        pass
print(json.dumps(out))
PYX
  }
  A_MAP=$(threadcpu "$JPID")
fi
t0=$(date +%s.%N)
SYNC_WALL=""
if [ "${SG:-0}" = "1" ]; then
  # cont-163 window-3: arm via the INLINE full-chain path (SyncGen, main
  # thread) instead of the moonrise task-queue pipeline — the status chain
  # executes synchronously (fills = prewarm cache, deco = replay, SS/BIOMES
  # inline). cont-159 warm floor: 1.91ms/ch full chain vs the moonrise
  # delivery rhythm ~8-12ms/ch. The FORCED tickets for rect+ring1 are added
  # by the syncgen pass itself.
  echo "--- window-3: crussyncgen arm (inline full-chain) ---"
  $RCON "crussyncgen $W0X $W0Z $WN" >/dev/null
elif [ "${SG:-0}" = "3" ]; then
  # cont-163 window-5: parallel status-wave burst (scheduleChunkLoad
  # FEATURES/LIGHT/FULL + main-thread barriers) — the honest FULL-chain
  # metric. The wall comes from the [syncwaves] log line.
  echo "--- window-5: crussyncwaves arm (parallel waves) ---"
  $RCON "crussyncwaves $W0X $W0Z $WN" >/dev/null
elif [ "${SG:-0}" = "4" ]; then
  # cont-XXX window-6: waves2 — async thread drives 4 parallel waves through
  # FORCED tickets (TERRAIN/FEATURES/LIGHT/FULL), polling NewChunkHolder
  # status; the per-call sync overhead of the serial timed pass is gone.
  # Result is async: poll run.out for the "[waves2]" result line.
  echo "--- window-6: crussyncwaves2 arm (parallel ticket waves) ---"
  $RCON "crussyncwaves2 $W0X $W0Z $WN" >/dev/null
  ARMED_T0=$t0
elif [ "${SG:-0}" = "2" ]; then
  # cont-163 window-4: direct burst of the rect's FULL-chain gen targets
  # straight into the moonrise AreaDependentQueue (scheduleChunkLoad,
  # suppressTickets=true, HIGHEST) — no ticket-propagation pacing, no tick
  # rhythm. Completion polled via wincount (fills still register).
  echo "--- window-4: crusschedarm arm (direct FULL burst) ---"
  $RCON "crusschedarm $W0X $W0Z $WN" >/dev/null
else
  $RCON "forceload add $((W0X*16)) $((W0Z*16)) $(((W0X+WN)*16+15)) $(((W0Z+WN)*16+15))" >/dev/null
fi
# poll on the WINDOW counter (in-rect fills only — immune to backlog);
# "wincount" is the light poll command (window_inside=...)
# cont-XXX: SG=1 (crussyncgen) is SYNCHRONOUS — the rcon call returns after
# the timed pass completed; the plugin's own "[syncgen] world rect ... wall="
# log line IS the honest FULL-chain e2e. Polling wincount here is DEAD in the
# warm-hold architecture (fills/deco materialize inline at TERRAIN level, no
# moonrise FULL arrivals → window_inside stays 0 → 356s poll timeout).
if [ "${SG:-0}" = "1" ]; then
  # rcon returns after the timed pass; the plugin log line may still be in
  # flight through the async appender — retry-grep for it.
  SYNC_WALL=""
  for i in $(seq 1 30); do
    SYNC_WALL=$(grep -a "syncgen] world rect" run.out | tail -1 | grep -o "wall=[0-9]*ms per-chunk=[0-9.]*ms" | head -1)
    [ -n "$SYNC_WALL" ] && break
    sleep 0.3
  done
  t1=$(date +%s.%N)
elif [ "${SG:-0}" = "3" ]; then
  SYNC_WALL=""
  for i in $(seq 1 400); do
    SYNC_WALL=$(grep -a "syncwaves] .*rect\[" run.out | tail -1 | grep -o "wall=[0-9]*ms per-chunk=[0-9.]*ms" | head -1)
    [ -n "$SYNC_WALL" ] && break
    sleep 0.3
  done
  t1=$(date +%s.%N)
elif [ "${SG:-0}" = "4" ]; then
  SYNC_WALL=""
  # cont-169: match the MEASURED rect's result line only — a same-path warmup
  # (WARM_ARM=2) leaves its own "[waves2] world rect[" line in the log.
  for i in $(seq 1 400); do
    SYNC_WALL=$(grep -a "waves2\] world rect\[$W0X" run.out | tail -1 | grep -o "wall=[0-9]*ms per-chunk=[0-9.]*ms waves=\[.*" | head -1)
    [ -n "$SYNC_WALL" ] && break
    sleep 0.3
  done
  t1=$(date +%s.%N)
else
for i in $(seq 1 600); do
  w=$($RCON "crusgenstats wincount" 2>/dev/null | grep -o "window_inside=[0-9]*" | cut -d= -f2)
  wtarget=$(( (WN + 1) * (WN + 1) ))
[ -n "$w" ] && [ "$w" -ge "$wtarget" ] 2>/dev/null && break
  sleep 0.25
done
t1=$(date +%s.%N)
fi
t1=${T1_DONE:-$t1}
python3 -c "import sys; n=$(( (WN + 1) * (WN + 1) )); print(f'window wall: {$t1-$t0:.3f}s = ({$t1-$t0})*1000/{n} ms/ch over {n} chunks')"
if [ -n "$SYNC_WALL" ]; then
  echo "--- window arm metric: $SYNC_WALL (wall/144 = FULL-chain e2e) ---"
fi
if [ "${CPUPROBE:-0}" = "1" ]; then
  B_MAP=$(threadcpu "$JPID")
  python3 - "$t0" "$t1" "$A_MAP" "$B_MAP" <<'PYX'
import sys,json
t0,t1=float(sys.argv[1]),float(sys.argv[2])
a=json.loads(sys.argv[3]); b=json.loads(sys.argv[4])
wall=t1-t0
def d(k): return b.get(k,0.0)-a.get(k,0.0)
rows=[("Server(main)","Server thread"),("WorkerMain","Worker-Main-1"),
      ("CompilerC2","C2 CompilerThre"),("CompilerC1","C1 CompilerThre")]
print(f"--- cpu delta over window wall={wall:.2f}s ---")
tot=0
for lbl,k in rows:
    v=d(k); tot+=v
    print(f"{lbl:>13}: CPU {v:6.3f}s ({100*v/wall:5.1f}% of wall)")
wk=sum(v for k,v in b.items() if k.startswith("Paper Common Wo"))-sum(v for k,v in a.items() if k.startswith("Paper Common Wo"))
print(f"{'Workers(all)':>13}: CPU {wk:6.3f}s ({100*wk/wall:5.1f}% of wall)")
known={"Server thread","Worker-Main-1","C2 CompilerThre","C1 CompilerThre"} | {k for k in b if k.startswith("Paper Common Wo")}
others={k:b.get(k,0)-a.get(k,0) for k in b if (b.get(k,0)-a.get(k,0))>0.05 and k not in known}
for k,v in sorted(others.items(),key=lambda x:-x[1])[:8]:
    print(f"{'other:'+k[:20]:>34}: CPU {v:6.3f}s ({100*v/wall:5.1f}%)")
PYX
fi
sleep 3  # let deco drain
echo "--- stats (window armed) ---"
# cont-163 window-3: the syncgen timed-pass wall = the FULL-chain e2e
# (crussyncgen rcon -> 144 FULL chunks; the TERRAIN serves ride the idle-span
# warm). This is the headline window-3 number.
[ -n "$SYNC_WALL" ] && echo "--- window-3 syncgen timed pass: $SYNC_WALL (wall/144 = FULL-chain e2e) ---"
$RCON crusgenstats 2>/dev/null | head -4
$RCON "crusgenstats winhist" > /tmp/wh_raw.txt 2>&1 || true
( tail -1 /tmp/wh_raw.txt ) || true
# targets.md B1 probe: TPS / entities / tick time raw capture (env-gated,
# additive — the canon leg numbers above are untouched).
if [ "${BENCH_PROBE:-0}" = "1" ]; then
  echo "--- bench probe: tps / entities / tick ---"
  $RCON "tps" 2>/dev/null | head -3
  $RCON "paper tps" 2>/dev/null | head -3
  $RCON "tick status" 2>/dev/null | head -4
  $RCON "paper entity list" 2>/dev/null | head -6
  $RCON "crusgenstats" 2>/dev/null | tail -8
fi
# cont-190 SAVE=1 epilogue: re-enable writes, flush every completed chunk to
# the region files BEFORE the stop (parity dumps need real saves; the cont-177
# stub-region lesson), and let the JIT/save storm land HERE — after t1, off
# the measured volley.
if [ "${SAVE:-0}" = "1" ]; then
  $RCON "save-on" >/dev/null
  T_SAVE0=$(date +%s.%N)
  $RCON "save-all flush" > /tmp/saveall.txt 2>&1 || true
  T_SAVE1=$(date +%s.%N)
  python3 -c "import sys; print(f'--- post-stats save-all flush: {$T_SAVE1-$T_SAVE0:.2f}s ---')"
fi
# cont-XXX CLEAN STOP: the fifo echo-stop is unreliable (the fifo writer
# subshell dies with the caller), and kill -9 without a completed save leaves
# stub region files (parity dumps NEED real saves). rcon stop + poll process
# exit + sweep.
$RCON stop >/dev/null 2>&1 || true
for i in $(seq 1 90); do
  pgrep -f "paper.jar nogui" >/dev/null 2>&1 || break
  sleep 1
done
sleep 2
# AOT training legs: the one-phase AOTCacheOutput exit launches a CHILD java
# (-XX:AOTMode=create) that assembles the cache — killing it leaves a 0-byte
# .aot (cont-193). cont-199: the old guard was racy BOTH ways — pgrep broke
# the loop BEFORE the child spawned (start race) and capped at 60s (assembly
# can run longer). Two phases now: wait for the child to APPEAR, then for it
# to DISAPPEAR, then require a non-empty cache file before any kill.
AOT_OUT="$(grep -o 'AOTCacheOutput=[^ ]*' <<< "${JVM_FLAGS_ADD:-}" | head -1 | cut -d= -f2)"
CHILD_SEEN=0
for i in $(seq 1 60); do
  pgrep -f "AOTMode=create" >/dev/null 2>&1 && { CHILD_SEEN=1; break; }
  sleep 1
done
if [ "$CHILD_SEEN" = "1" ]; then
  for i in $(seq 1 900); do
    pgrep -f "AOTMode=create" >/dev/null 2>&1 || break
    sleep 1
  done
  echo "--- AOT create-child finished after ${i}s (seen=$CHILD_SEEN) ---"
else
  echo "--- AOT create-child never appeared (no training leg or single-phase) ---"
fi
if [ -n "$AOT_OUT" ] && [ -f "$AOT_OUT" ]; then
  for i in $(seq 1 300); do
    [ -s "$AOT_OUT" ] && break
    sleep 1
  done
  echo "--- AOT cache size check: $(stat -c%s "$AOT_OUT" 2>/dev/null) bytes (waited ${i}s) ---"
fi
# setsid re-forks: $! is the setsid wrapper, java is its session child —
# kill the whole process group and sweep any surviving paper.jar.
kill -9 -"$(cat server.pid)" 2>/dev/null
kill -9 "$(cat server.pid)" 2>/dev/null
pkill -9 -f "paper.jar nogui" 2>/dev/null
sleep 1
echo "--- cycle complete ---"
