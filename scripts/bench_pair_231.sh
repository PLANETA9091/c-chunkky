#!/usr/bin/env bash
# bench_pair_231.sh — cont-231 ABAB: 3 back-to-back pairs (b1/c1, b2/c2, b3/c3).
# b = BASE (so230_cut = cont-230 canon, so 8fd58932),
# c = CUT (so231_cut = cont-231 native: ore-geometry + verdict-path counters —
#     (1) ore_prof measure/bump production no-op (contended CALLS RMW off the
#         verdict path; CRUS_ORE_PROF=1 restores legacy counting),
#     (2) place_ore BH-CLAMP — the per-cell is_outside_build_height dyn call
#         replaced by a per-vein range intersection (CRUS_ORE_BHCLAMP=0)).
# BOTH legs run the PLAIN config (no java levers, no NCSKIP) with the SAME
# jar and the SAME gen8.aot. Pair delta = pure native cont-231 cut.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
BASE=/home/z/my-project/so230_cut
CUT=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <so_dir>
  local tag="$1" so="$2"
  echo "=== leg $tag (so=$(md5sum "$so/libcrussty_chunkgen.so" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "bench/bench_cont231_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont231_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont231_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont231_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont231_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_cont231_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_cont231_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}" "$BASE"
  run_leg "c${pair}" "$CUT"
done
echo "=== cont-231 ABAB complete ==="
