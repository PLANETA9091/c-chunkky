#!/usr/bin/env bash
# survivehist_236.sh — cont-236 phase 0: capture the survive-fallback
# composition (CRUS_SURVIVE_HIST=1). One canon-env leg at WN=11, diag jar
# (HEAD source, cont-235 build-state) + relfast so 0187bd4e-class build.
# Output: the [survive-hist] / [survive-below] tails of the deco-stage line
# = which states/positions actually ride the live wouldSurvive JNI channel.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
OUT=/home/z/my-project/pair236hist
rm -rf "$OUT"; mkdir -p "$OUT"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 CRUS_SURVIVE_HIST=1 \
       SRV_DIR=/home/z/my-project/server263 \
       SO_DIR=/home/z/my-project/c-faster/native/target/relfast \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

echo "=== leg SURVHIST ($(date -u +%T)) ==="
bash scripts/e2e_honest_window.sh > "$OUT/survhist.log" 2>&1
grep -E "window wall:" "$OUT/survhist.log" | tail -1
grep -oE "features=[0-9]+" "$OUT/survhist.log" | tail -1
echo "=== survive-hist / survive-below ==="
grep -oE "\[survive-hist\][^|]*" "$OUT/survhist.log" | tail -2
grep -oE "\[survive-below\][^|]*" "$OUT/survhist.log" | tail -2
echo "=== upcalls line ==="
grep -oE "upcalls=[0-9]+ \([^)]*\)" "$OUT/survhist.log" | tail -2
echo "=== survivehist_236 complete ==="
