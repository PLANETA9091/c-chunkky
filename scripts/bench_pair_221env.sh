#!/usr/bin/env bash
# bench_pair_221env.sh — cont-221 env-only retests under the new CPU economics
# (run 4.4ms/batch vs 13.4 at the A15/PUMP=3 era). Both legs share the SAME
# canon build (so220_base = 4cab8dee); only the env knob flips. Output-neutral
# by construction per the A15/cont-208 notes (same tasks, same order
# guarantees; XPOOL was benched pre-sid without a parity break).
#   p3 legs: b = PUMP=1 (canon), c = PUMP=3 (+WAVES_POLL_MS=3)
#   xp6 legs: b = XPOOL=4 (canon), c = XPOOL=6
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so220_base

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       FT263=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"

run_leg() { # run_leg <tag> <extra-env...>
  local tag="$1"; shift
  cp "$BASE/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== bench leg cont221_$tag ($(date -u +%FT%TZ)) ==="
  env "$@" SO_DIR="$BASE" XPOOL="${XPOOL_V:-4}" PUMP="${PUMP_V:-1}" \
    bash scripts/e2e_honest_window.sh > "bench/bench_cont221_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont221_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont221_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont221_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont221_${tag}.txt" | tail -1
  grep -oE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms" "bench/bench_cont221_${tag}.txt" | tail -1
}

# ---- PUMP=3 retest (A15: FEATURES -340ms, parks moved to acq — retest at run 4.4)
PUMP_V=1; XPOOL_V=4
run_leg p3b1
PUMP_V=3; XPOOL_V=4
run_leg p3c1
PUMP_V=1; XPOOL_V=4
run_leg p3b2
PUMP_V=3; XPOOL_V=4
run_leg p3c2

# ---- XPOOL=6 retest (cont-209 regression 7.30 predates sid-core)
PUMP_V=1; XPOOL_V=4
run_leg xp6b1
PUMP_V=1; XPOOL_V=6
run_leg xp6c1
PUMP_V=1; XPOOL_V=4
run_leg xp6b2
PUMP_V=1; XPOOL_V=6
run_leg xp6c2

echo "=== env retests cont-221 complete ==="
