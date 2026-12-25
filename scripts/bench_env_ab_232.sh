#!/usr/bin/env bash
# bench_env_ab_232.sh — cont-232 scheduler-lever re-arm ABAB (env-only, zero code).
# cont-224 KEPT levers (CRUS_WAVES_RAMP=2 burst-add same-tick ticket propagation
# + ONE early off-main sweep; CRUS_WAVES_P2PUMP=1 ring-LIGHT pump + eager
# processTicketUpdates in the FEATURES->FULL phase) have NOT been active in the
# bench canon since cont-225 went PLAIN. This AB re-validates them on the
# current canon (so 0187bd4e + jar 82868770, gen8.aot, WN=23, PUMP=2).
#   BASE leg: PLAIN (current bench canon env)
#   CUT leg:  PLAIN + CRUS_WAVES_RAMP=2 CRUS_WAVES_P2PUMP=1
# Both legs share so231_cut / jar / gen8.aot — pair delta = pure env levers.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <extra env...>
  local tag="$1"; shift
  echo "=== leg $tag ($(date -u +%FT%TZ)) ==="
  if [ $# -gt 0 ]; then
    env "$@" SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_cont232_${tag}.txt" 2>&1
  else
    SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_cont232_${tag}.txt" 2>&1
  fi
  grep -E "window wall:" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_cont232_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_cont232_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}"
  run_leg "c${pair}" CRUS_WAVES_RAMP=2 CRUS_WAVES_P2PUMP=1
done
echo "=== cont-232 env ABAB complete ==="
