#!/usr/bin/env bash
# bench_gc25_233.sh — cont-233 phase 2 lever A: IHOP=25 (cycle pulled INTO the
# warm pass — cont-232 phase 3 tried only IHOP=70 = cycle LATER, +0.117 wall;
# the mixed pause GC(12) 159.1ms lands IN-WINDOW (4.7%) from a warm-started
# cycle whose mixed evacuations drain into the measured window).
#   BASE leg: PLAIN canon flags (TSL=1 + gen8.aot)
#   CUT leg:  PLAIN + -XX:InitiatingHeapOccupancyPercent=25
# Both legs: so 0187bd4e + instrumented jar 8bfcb40c (gates off — AP_* counters
# only, phase-1 verified neutral), WN=23, 3 pairs.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <extra flags...>
  local tag="$1"; shift
  echo "=== leg $tag ($(date -u +%FT%TZ)) ==="
  if [ $# -gt 0 ]; then
    env JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot $*" \
      SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_gc25_233_${tag}.txt" 2>&1
  else
    SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_gc25_233_${tag}.txt" 2>&1
  fi
  grep -E "window wall:" "bench/bench_gc25_233_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_gc25_233_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_gc25_233_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_gc25_233_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_gc25_233_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_gc25_233_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}"
  run_leg "c${pair}" "-XX:InitiatingHeapOccupancyPercent=25"
done
echo "=== cont-233 IHOP25 ABAB complete ==="
