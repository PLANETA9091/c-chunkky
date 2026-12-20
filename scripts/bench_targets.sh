#!/usr/bin/env bash
# bench_targets.sh <tag> — canon honest leg (cont-202 protocol) + raw capture.
# Raw output: bench/bench_<tag>.txt (full harness output) — the headline
# number = "[waves2] world rect[...] wall=... per-chunk=... waves=[...]".
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?usage: bench_targets.sh <tag>}"
mkdir -p bench

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL="${DL:-4}" WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       CRUS_WORKER_THREADS="${CRUS_WORKER_THREADS:-2}" \
       SRV_DIR="$REPO/server263" \
       SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"
# cont-213c: AOT gen5 cache restored+landed (cont-182 verdict -1.3-1.9 ms/ch;
# cont-200b gen4 -9.6%; the recycle wiped the .aot files and the flag was never
# pinned in this script — today's ABAB: aot1 4.054 vs noaot1 5.052, noaot2
# 4.675 vs aot2 4.016 = -0.66..-1.0s both pairs). gen5.aot trained for the
# cont-213 class set (TSL=1 + AOTCacheOutput training leg, WN=23 rect;
# bench/bench_cont213_aottrain.txt). If the cache is missing (fresh env) the
# flag falls back to TSL-only and the training leg must be re-run:
#   JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCacheOutput=tools/gen5.aot" \
#   bash scripts/e2e_honest_window.sh
AOT_FILE=/home/z/my-project/tools/gen5.aot
if [ -s "$AOT_FILE" ]; then
  export JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=$AOT_FILE ${JVM_FLAGS_EXTRA:-}"
else
  export JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 ${JVM_FLAGS_EXTRA:-}"
fi

echo "=== bench leg $TAG ($(date -u +%FT%TZ)) ===" | tee "bench/bench_${TAG}.txt"
bash scripts/e2e_honest_window.sh 2>&1 | tee -a "bench/bench_${TAG}.txt"
# headline extraction
{
  echo "=== headline $TAG ==="
  grep -aE "window wall:|waves2\] world rect|cpu delta|Workers\(all\)|CompilerC2|Server\(main\)|bench probe|tps|entity|tick" "bench/bench_${TAG}.txt" | tail -30
} | tee -a "bench/bench_${TAG}.txt"
