#!/usr/bin/env bash
# aot_record223.sh — перезапись AOT-кэша под текущий paper.jar (gen7.aot)
# Протокол: обычная канон-нога, но -XX:AOTCacheOutput=gen7.aot (JDK 25 AOT record).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCacheOutput=/home/z/my-project/tools/gen7.aot"
echo "=== aot record leg ($(date -u +%FT%TZ)) ==="
SO_DIR=$REPO/native/target/relfast bash scripts/e2e_honest_window.sh > bench/bench_cont224_aotrec.txt 2>&1
grep -E "window wall:" bench/bench_cont224_aotrec.txt | tail -1
ls -la /home/z/my-project/tools/gen7.aot 2>/dev/null
