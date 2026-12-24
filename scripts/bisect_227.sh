#!/usr/bin/env bash
# bisect_227.sh — cont-227 parity bisect: one CUT leg with env kill-switches.
# Usage: bisect_227.sh <tag> "ENV1=v ENV2=v ..." [cx cz]
# Compares the leg's regions against pair227/BASE1 (the cont-226 canon leg).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?tag}"
EXTRA_ENV="${2:-}"
CX="${3:-3000}"; CZ="${4:-3000}"; CX1="${5:-3011}"; CZ1="${6:-3011}"
OUT=/home/z/my-project/pair227bis
mkdir -p "$OUT"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"
if [ -n "$EXTRA_ENV" ]; then
  # word-split intentionally: "K=V K=V"
  export $EXTRA_ENV
fi
echo "=== leg $TAG extra=[$EXTRA_ENV] ($(date -u +%T)) ==="
SO_DIR=/home/z/my-project/so227_cut bash scripts/e2e_honest_window.sh > "$OUT/${TAG}.log" 2>&1
grep -E "window wall:" "$OUT/${TAG}.log" | tail -1
grep -oE "features=[0-9]+" "$OUT/${TAG}.log" | tail -1
mkdir -p "$OUT/$TAG"
cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$OUT/$TAG/" 2>/dev/null || true
echo "--- snapped $TAG: $(ls $OUT/$TAG/region 2>/dev/null | wc -l) region files ---"
echo "=== vs BASE1 ==="
python3 scripts/region_diff.py /home/z/my-project/pair227/BASE1/region "$OUT/$TAG/region" "$CX" "$CZ" "$CX1" "$CZ1" 144 2>/dev/null | grep -E "DIFF|TOTAL"
