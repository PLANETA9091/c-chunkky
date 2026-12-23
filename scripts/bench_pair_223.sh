#!/usr/bin/env bash
# bench_pair_223.sh — cont-223 ABAB: 3 back-to-back pairs (b1/c1, b2/c2, b3/c3).
# b = BASE (so222_base = cont-222 final artifacts), c = CUT (so223_cut =
# cell-flags vector build + fix_find memo native; PUMP-RING java).
# Canon env PUMP=2, gen6.aot; honest window; raw output bench/bench_cont223_{b1..c3}.txt.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so222_base
CUT=/home/z/my-project/so223_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen6.aot"

run_leg() { # run_leg <tag> <so_dir>
  local tag="$1" so="$2"
  cp "$so/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== leg $tag (so=$so jar=$(md5sum "$so/CrusstyGen.jar" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "bench/bench_cont223_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont223_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont223_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont223_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont223_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_cont223_${tag}.txt" | tail -1
  grep -oE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "bench/bench_cont223_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}" "$BASE"
  run_leg "c${pair}" "$CUT"
done
echo "=== cont-223 ABAB complete ==="
