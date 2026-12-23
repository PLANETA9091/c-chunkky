#!/usr/bin/env bash
# bench_pair_222.sh — cont-222 ABAB pair (so222_base vs so222_cut), canon env
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"
TAG="${1:-cont222}"
N="${2:-1}"
for i in $(seq 1 $N); do
  echo "=== bench leg ${TAG}_b$i (so=/home/z/my-project/so222_base jar=$(md5sum /home/z/my-project/so222_base/CrusstyGen.jar | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR=/home/z/my-project/so222_base bash scripts/e2e_honest_window.sh > bench/bench_${TAG}_b$i.txt 2>&1
  grep -E "window wall:" bench/bench_${TAG}_b$i.txt | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" bench/bench_${TAG}_b$i.txt | tail -1
  grep -oE "deco_tail=[0-9]+ms" bench/bench_${TAG}_b$i.txt | tail -1
  grep -oE "run=[0-9.]+ms" bench/bench_${TAG}_b$i.txt | tail -1
  echo "=== bench leg ${TAG}_c$i (so=/home/z/my-project/so222_cut jar=$(md5sum /home/z/my-project/so222_cut/CrusstyGen.jar | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
  SO_DIR=/home/z/my-project/so222_cut bash scripts/e2e_honest_window.sh > bench/bench_${TAG}_c$i.txt 2>&1
  grep -E "window wall:" bench/bench_${TAG}_c$i.txt | tail -1
  grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" bench/bench_${TAG}_c$i.txt | tail -1
  grep -oE "deco_tail=[0-9]+ms" bench/bench_${TAG}_c$i.txt | tail -1
  grep -oE "run=[0-9.]+ms" bench/bench_${TAG}_c$i.txt | tail -1
done
echo "=== ABAB $TAG complete ==="
