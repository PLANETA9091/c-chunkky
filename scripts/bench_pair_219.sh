#!/usr/bin/env bash
# bench_pair_219.sh — cont-219 chunk-snap persistence ABAB: 3 back-to-back
# pairs (b1/c1, b2/c2, b3/c3). b = BASE (so218_d = HEAD 7f01b619), c = CUT
# (so219_cut). Each leg swaps BOTH the jar and SO_DIR (the 219 jar exports
# decoApplyDone/decoStructuresDone the base .so lacks). Canon env, honest
# window, raw output to bench/bench_cont219_{b1,c1,b2,c2,b3,c3}.txt.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so218_d
CUT=/home/z/my-project/so219_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"

run_leg() { # run_leg <tag> <so_dir>
  local tag="$1" so="$2"
  cp "$so/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== bench leg cont219_$tag (so=$so jar=$(md5sum "$so/CrusstyGen.jar" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "bench/bench_cont219_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont219_${tag}.txt" | tail -1
  grep -E "batch-kind\]" "bench/bench_cont219_${tag}.txt" | tail -1 | grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms"
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont219_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont219_${tag}.txt" | tail -1
  grep -oE "snap-sec=[0-9]+/[0-9.]+ms" "bench/bench_cont219_${tag}.txt" | tail -1
}

run_leg b1 "$BASE"
run_leg c1 "$CUT"
run_leg b2 "$BASE"
run_leg c2 "$CUT"
run_leg b3 "$BASE"
run_leg c3 "$CUT"
echo "=== ABAB cont-219 complete ==="
