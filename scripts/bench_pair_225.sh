#!/usr/bin/env bash
# bench_pair_225.sh — cont-225 ABAB: 3 back-to-back pairs (b1/c1, b2/c2, b3/c3).
# b = BASE (so225_base = cont-224 final native, so 366128c1), c = CUT (so225_cut
# = cont-225 native: tag-registry thread-local memo, uid_index 1-slot memo,
# place_ground borrow-only same-block, scan_final_height flag-word lane).
# BOTH legs run the PLAIN config (no java levers, no NCSKIP — paper.jar is the
# orig backup after the sandbox recycle; the NCSKIP class swap was lost and is
# NOT part of this cycle's verdict) with the SAME rebuilt jar (08d93809, HEAD
# 66d4f429 source) and the SAME fresh gen8.aot (re-recorded on the canon seed
# workload against the new jar). Pair delta = pure native cont-225 cut.
# Env deviation from pair224 documented in docs/targets.md (seed pin restore:
# the recycle reset server.properties level-seed to empty — random-world legs
# caught on the first aotrec attempt, features 53609 vs canon 38424).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so225_base
CUT=/home/z/my-project/so225_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <so_dir>
  local tag="$1" so="$2"
  echo "=== leg $tag (so=$(md5sum "$so/libcrussty_chunkgen.so" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "bench/bench_cont225_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_cont225_${tag}.txt" | tail -1
  grep -oE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "bench/bench_cont225_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}" "$BASE"
  run_leg "c${pair}" "$CUT"
done
echo "=== cont-225 ABAB complete ==="
