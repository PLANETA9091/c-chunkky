#!/usr/bin/env bash
# bench_base223.sh — cont-223 base leg (HEAD fa367d9a = cont-222 final, PUMP=2 canon)
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen6.aot"
echo "=== base leg cont223_base (HEAD fa367d9a, jar=$(md5sum server263/plugins/CrusstyGen.jar | cut -c1-8), so=$(md5sum server263/plugins/libcrussty_chunkgen.so | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
SO_DIR=$REPO/native/target/relfast bash scripts/e2e_honest_window.sh > bench/bench_cont223_base3.txt 2>&1
grep -E "window wall:" bench/bench_cont223_base3.txt | tail -1
grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" bench/bench_cont223_base3.txt | tail -1
grep -oE "deco_tail=[0-9]+ms" bench/bench_cont223_base3.txt | tail -1
grep -oE "run=[0-9.]+ms" bench/bench_cont223_base3.txt | tail -1
grep -oE "upcalls=[0-9]+" bench/bench_cont223_base3.txt | tail -1
grep -E "waves|TERRAIN|FEATURES|FULL" bench/bench_cont223_base3.txt | tail -6
