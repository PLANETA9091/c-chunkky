#!/usr/bin/env bash
# parity_pair_220_l2kill.sh — the L2-kill bisect: the SAME CUT build (so220_cut,
# L2 code present) with CRUS_QUART_L2=0 on the CUT leg only. If the z-edge
# diffs vanish (treatment drops to the grass-noise band) the earlier 80-diff
# treatment was L2-caused; if they persist it was cross-boot noise.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair220k
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"

snap() {
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "$REPO/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() {
  local tag="$1" so="$2"; shift 2
  cp "$so/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== leg $tag (so=$so jar=$(md5sum "$so/CrusstyGen.jar" | cut -c1-8)) ==="
  env "$@" SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 /home/z/my-project/so220_base
run_leg CUT   /home/z/my-project/so220_cut CRUS_QUART_L2=0
run_leg BASE2 /home/z/my-project/so220_base

echo "=== L2KILL diffs: treatment BASE1-vs-CUT, noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -12
echo "--- noise ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -12
