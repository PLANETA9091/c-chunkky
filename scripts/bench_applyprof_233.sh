#!/usr/bin/env bash
# bench_applyprof_233.sh — cont-233 phase 1: apply-path attribution legs.
# Leg APPLY: instrumented jar (cb4f0572) with CRUS_APPLY_PROF=1 — per-op
#   spans on the drain loop (fast/slow/mark), class counts always on.
#   The spans add ~50-100ms window wall — the leg is diagnostic-only.
# Leg BASE:  the SAME instrumented jar with the gate OFF — the era baseline
#   the surgery verdicts will pair against (and the neutrality reference vs
#   the cont-232 band: jar-instrument-off must sit in the cont-232 wall band).
# Both legs: so 0187bd4e (cont-231/232 canon, so231_cut), PLAIN bench env,
# WN=23, gen8.aot — identical to bench_pair_231/232 protocol.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
SO=/home/z/my-project/so231_cut

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

run_leg() { # run_leg <tag> <approf>
  local tag="$1" aprof="$2"
  echo "=== leg $tag (so=$(md5sum "$SO/libcrussty_chunkgen.so" | cut -c1-8)) APROF=$aprof ($(date -u +%FT%TZ)) ==="
  APROF="$aprof" SO_DIR="$SO" bash scripts/e2e_honest_window.sh > "bench/bench_cont233_${tag}.txt" 2>&1
  grep -E "window wall:" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "deco_tail=[0-9]+ms" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "ramp=[0-9]+ms" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "run=[0-9.]+ms" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "features=[0-9]+" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "upcalls=[0-9]+" "bench/bench_cont233_${tag}.txt" | tail -1
  grep -oE "\[apply-prof\][^|]*" "bench/bench_cont233_${tag}.txt" | tail -1
}

run_leg applyprof 1
run_leg base 0
echo "=== cont-233 phase-1 legs complete ==="
