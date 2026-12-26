#!/usr/bin/env bash
# parity_popdiag_235.sh — cont-235 phase 1: populate-phase attribution for the
# cont-234 CI=1 parity break. Same 3-leg protocol as parity_civ1_234.sh
# (BASE1 canon / CUT CI=1 / BASE2 canon-fresh-boot, WN=11, SAVE=1) with the
# CRUS_POP_DIAG=1 diag jar: the deco stats line now carries
# popdiag[pre= post= skipPre= skipPost=] splitting populate calls by
# arm-state x skip decision.
# Hypothesis under test: CI=1 moves margin populate calls BEFORE the window
# arm (staging pyramid drain), where windowRect==null leaves them unskipped
# -> margin deco runs -> cross-writes cascade into rect-edge chunks.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair235
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 CRUS_POP_DIAG=1 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

snap() {
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() {
  local tag="$1" ci="$2"
  echo "=== leg $tag ($(date -u +%T)) ==="
  if [ "$ci" = "1" ]; then
    CI=1 SO_DIR=/home/z/my-project/c-faster/native/target/relfast bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  else
    SO_DIR=/home/z/my-project/c-faster/native/target/relfast bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  fi
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/${tag}.log" | tail -1
  grep -oE "popdiag\[[^]]*\]" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 0
run_leg CUT   1
run_leg BASE2 0

echo "=== diffs: treatment BASE1-vs-CUT (CI=1) ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -18
echo "=== diffs: noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -8
echo "=== parity_popdiag_235 complete ==="
