#!/usr/bin/env bash
# bench_diag_leg.sh <tag> — canon leg + RP/OT diag gates (attribution only,
# NOT comparable as perf numbers: RP=1 turns on the PROF_FEAT mutex tax).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?usage: bench_diag_leg.sh <tag>}"
mkdir -p bench

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="${SRV_DIR:-/home/z/my-project/server263}" \
       SO_DIR="${SO_DIR:-$REPO/native/target/relfast}" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1" \
       CRUS_RUN_PROF=1 CRUS_ORE_TIMING=1

echo "=== bench diag leg $TAG ($(date -u +%FT%TZ)) ===" | tee "bench/bench_${TAG}.txt"
bash scripts/e2e_honest_window.sh 2>&1 | tee -a "bench/bench_${TAG}.txt"
{
  echo "=== headline $TAG ==="
  grep -aE "window wall:|batch-t|run-prof-top|ore-prof|cpu delta|Workers\(all\)" "bench/bench_${TAG}.txt" | tail -40
} | tee -a "bench/bench_${TAG}.txt"
