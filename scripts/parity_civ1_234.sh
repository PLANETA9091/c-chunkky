#!/usr/bin/env bash
# parity_civ1_234.sh — cont-234 parity verdict for the CI=1 adoption
# (interior staged to BIOMES pre-window; metadata-only, block content fills
# live — the fill/deco/light bytes must be IDENTICAL, the biome data is
# deterministic). 3 legs at WN=11, SAVE=1, region snapshots:
#   BASE1: CS=2 CI=0 (canon)
#   CUT:   CS=2 CI=1
#   BASE2: CS=2 CI=0, fresh boot — the boot-noise class baseline.
# Gate: region_diff treatment (BASE1-vs-CUT) in the boot-noise class
# (identical builds diff ~12-70 by the deco-lane surface-flake band;
# CI=1 must show NO treatment-specific diff class).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair234
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

snap() { # snap <tag>
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() { # run_leg <tag> <ci>
  local tag="$1" ci="$2"
  echo "=== leg $tag ($(date -u +%T)) ==="
  if [ "$ci" = "1" ]; then
    CI=1 SO_DIR=/home/z/my-project/so231_cut bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  else
    SO_DIR=/home/z/my-project/so231_cut bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  fi
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/${tag}.log" | tail -1
  grep -oE "inside=[0-9]+" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 0
run_leg CUT   1
run_leg BASE2 0

echo "=== diffs: treatment BASE1-vs-CUT (CI=1) ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "=== diffs: noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "=== parity_civ1_234 complete ==="
