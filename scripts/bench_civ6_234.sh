#!/usr/bin/env bash
# bench_civ6_234.sh — cont-234 phase 2: CI=1 (interior BIOMES pre-staging).
# The first CS=6+CI=1 run was INVALID (contaminated window): the ring1-2 LIGHT
# staging pulled its dep pyramid INTO the rect — 176 rect chunks filled and
# decoed pre-window (features 26867 != 38424, inside=400 != 576). CS=6 is
# dead for the bench protocol; CI=1 alone = metadata-only staging, no block
# deps, rect virginity preserved.
# phase-1 curve (bench/bench_cont234_tickmap.txt, window burst):
#   wall 2893ms = ramp 608ms (duty 47.6%, TERRAIN ~40-55/tick wavefront)
#     + deco 1600ms (77.7%) + LIGHT-start GAP 171ms (0%) + light/FULL 514ms.
# CUT = CS=6 + CI=1 (cont-169 machinery, built but never benched):
#   ring1-2 staged to LIGHT pre-window (compresses the light/FULL tail — the
#   interior FULL chains' deps ready) + interior staged to BIOMES (metadata
#   only — TERRAIN+ stays virgin; the fill wavefront starts machine-speed
#   without the SS/BIOMES pyramid wait). env-only lever, canon jar 82868770
#   + so 0187bd4e both legs. Parity verdict AFTER the wall verdict
#   (parity_civ6_234.sh): region_diff must be bit-tight (deterministic
#   biome/light content), workload identity features=38424.
# DISCLOSURE: this extends the pre-window staging one status deeper on the
# interior (BIOMES = metadata, no blocks) and ring1-2 to LIGHT — the same
# protocol class the canon already runs for the 1540 margin targets (CS=2)
# and SAVE=1. The window keeps ALL block-generating work live.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <cs> <ci>
  local tag="$1" cs="$2" ci="$3"
  echo "=== leg $tag (so=$(md5sum "$SO/libcrussty_chunkgen.so" | cut -c1-8)) CS=$cs CI=$ci ($(date -u +%FT%TZ)) ==="
  if [ "$ci" = "1" ]; then
    env CS="$cs" CI=1 SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_civ6_234_${tag}.txt" 2>&1
  else
    env CS="$cs" SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_civ6_234_${tag}.txt" 2>&1
  fi
  grep -E "window wall:" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_civ6_234_${tag}.txt" | tail -1
  grep -oE "waves=\[[^]]*\]" "bench/bench_civ6_234_${tag}.txt" | tail -1
}

for pair in 1 2 3; do
  run_leg "b${pair}" 2 0
  run_leg "c${pair}" 2 1
done
echo "=== cont-234 CI1 ABAB complete ==="
