#!/usr/bin/env bash
# probe_leg.sh <tag> [extra env pairs] — SHORT honest leg (WN=3, 16 chunks)
# for diagnostics; same protocol family, raw output to bench/probe_<tag>.txt.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?usage: probe_leg.sh <tag>}"
mkdir -p bench
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=0 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       SO_DIR="$REPO/native/target/relfast" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1"
echo "=== probe leg $TAG ($(date -u +%FT%TZ)) ===" | tee "bench/probe_${TAG}.txt"
bash scripts/e2e_honest_window.sh 2>&1 | tee -a "bench/probe_${TAG}.txt"
