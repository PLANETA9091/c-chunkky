#!/usr/bin/env bash
# bench_pair_223b.sh — cont-223b ABAB (2 pairs): b = so223_cut (cont-223 canon),
# c = so223b_cut (+ sharded V263_GRIDS/BIO_GRIDS).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so223_cut
CUT=/home/z/my-project/so223b_cut
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen6.aot"
run_leg() {
  local tag="$1" so="$2"
  cp "$so/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== leg $tag (so=$so jar=$(md5sum "$so/CrusstyGen.jar" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "bench/bench_cont223b_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont223b_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont223b_${tag}.txt" | tail -1
}
for pair in 1 2; do
  run_leg "b${pair}" "$BASE"
  run_leg "c${pair}" "$CUT"
done
echo "=== cont-223b ABAB complete ==="
