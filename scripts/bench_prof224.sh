#!/usr/bin/env bash
# bench_prof223.sh — cont-223 profiling leg (window-scoped SIGPROF + phase CPU)
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       CPROF=1 CPROF_OUT=/tmp/crus_prof_224.samples PHC=1 WM=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen7.aot"
echo "=== prof leg cont224_prof ($(date -u +%FT%TZ)) ==="
SO_DIR=$REPO/native/target/relfast bash scripts/e2e_honest_window.sh > bench/bench_cont224_prof.txt 2>&1
grep -E "window wall:" bench/bench_cont224_prof.txt | tail -1
grep -oE "PHASES[^]]*]" bench/bench_cont224_prof.txt | tail -2
python3 scripts/resolve_samples.py /tmp/crus_prof_224.samples 2>/dev/null | head -50 || head -40 /tmp/crus_prof_223.samples
