#!/usr/bin/env bash
# bench_base220.sh — cont-220 recovery base leg (so220_base = HEAD 4cab8dee)
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"
cp /home/z/my-project/so220_base/CrusstyGen.jar "$REPO/server263/plugins/CrusstyGen.jar"
echo "=== base leg cont220_base (so=/home/z/my-project/so220_base jar=$(md5sum /home/z/my-project/so220_base/CrusstyGen.jar | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
SO_DIR=/home/z/my-project/so220_base bash scripts/e2e_honest_window.sh > bench/bench_cont220_base.txt 2>&1
grep -E "window wall:" bench/bench_cont220_base.txt | tail -1
grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" bench/bench_cont220_base.txt | tail -1
grep -oE "deco_tail=[0-9]+ms" bench/bench_cont220_base.txt | tail -1
grep -oE "run=[0-9.]+ms" bench/bench_cont220_base.txt | tail -1
grep -oE "snap-sec=[0-9]+/[0-9.]+ms" bench/bench_cont220_base.txt | tail -1
