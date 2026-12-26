#!/usr/bin/env bash
# bench_p2_234.sh — cont-234 phase 3: P2PUMP=1 ALONE on top of CI=1.
# The cont-232 phase-2 AB bundled RAMP=2+P2PUMP=1; the ramp regression
# (+84.3ms 3/3, RAMP=2's early sweep) masked the P2 tail effect. This AB
# isolates P2PUMP (eager processTicketUpdates + ring-LIGHT pump during the
# FEATURES->FULL phase only) on the CI=1 structure (interior BIOMES staged
# pre-window — the tickmap-verified ramp compression, mean -0.088 2/3-ahead).
# The BASE tickmap leg showed the LIGHT-start GAP = 171ms (feat=576@2208 ->
# light=83@2379) = 3-4 ticks of propagation latency; P2PUMP targets exactly
# that + the FULL-advance pacing. BASE = CI=1 (the phase-2 CUT config).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 CI=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <extra env...>
  local tag="$1"; shift
  echo "=== leg $tag ($(date -u +%FT%TZ)) ==="
  if [ $# -gt 0 ]; then
    env "$@" SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_p2_234_${tag}.txt" 2>&1
  else
    SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_p2_234_${tag}.txt" 2>&1
  fi
  grep -E "window wall:" "bench/bench_p2_234_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_p2_234_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_p2_234_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_p2_234_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_p2_234_${tag}.txt" | tail -1
  grep -oE "waves=\[[^]]*\]" "bench/bench_p2_234_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}"
  run_leg "c${pair}" CRUS_WAVES_P2PUMP=1
done
echo "=== cont-234 P2PUMP ABAB complete ==="
