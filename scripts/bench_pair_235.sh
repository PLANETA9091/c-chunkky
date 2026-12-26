#!/usr/bin/env bash
# bench_pair_235.sh — cont-235 phase 2 ABAB: 3 back-to-back pairs (b1/c1, b2/c2, b3/c3).
# b = BASE  (CS=2, CI=0 — canon staging; window-rect-only skip gate),
# c = CUT   (CS=2, CI=1 — interior staged to BIOMES pre-window + the cont-235
#           pre-arm skip-rect pin: decoSkippable falls back to CoverStage's
#           staged rect while windowRect is null, so the staging pyramid drain
#           cannot run margin deco pre-arm — the cont-234 parity break fixed).
# BOTH legs share ONE jar (popdiag + pin, env-gated CRUS_POP_RECTPIN=1 default)
# and ONE so (canon 0187bd4e). Workload identity gate: features=38424 both
# shoulders; popdiag lines land in each leg for the arm-state attribution.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/c-faster/native/target/relfast

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       CRUS_POP_DIAG=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <ci>
  local tag="$1" ci="$2"
  echo "=== leg $tag (so=$(md5sum "$SO/libcrussty_chunkgen.so" | cut -c1-8)) CI=$ci ($(date -u +%FT%TZ)) ==="
  if [ "$ci" = "1" ]; then
    CI=1 SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_cont235_${tag}.txt" 2>&1
  else
    SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_cont235_${tag}.txt" 2>&1
  fi
  grep -E "window wall:" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_cont235_${tag}.txt" | tail -1
  grep -oE "popdiag\[[^]]*\]" "bench/bench_cont235_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}" 0
  run_leg "c${pair}" 1
done
echo "=== cont-235 ABAB complete ==="
