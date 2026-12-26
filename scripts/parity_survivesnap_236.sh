#!/usr/bin/env bash
# parity_survivesnap_236.sh — cont-236: survive-channel deco-start snapshot
# (CRUS_SURVIVE_SNAP=1). 5 legs at WN=11, SAVE=1:
#   BASE1  canon env, gate OFF   (gate-off = HEAD verbatim; offline-verified)
#   CUTS   CRUS_SURVIVE_SNAP=1   (surgery: frozen survive band + gated table)
#   CUTS2  CRUS_SURVIVE_SNAP=1   (flake-collapse check: CUTS vs CUTS2 -> ~0?)
#   BASE2  canon env, gate OFF   (cross-boot noise baseline: BASE1 vs BASE2)
#   CUTSCI CI=1 + SURVIVE_SNAP=1 (the cont-235 prize: is CI=1 parity-clean
#                                 now that the live survive channel is frozen?)
# Verdict protocol (cont-203 class): treatment (BASE1-vs-CUTS) vs noise
# (BASE1-vs-BASE2); NEW: the gate-on boot-to-boot band (CUTS-vs-CUTS2) must
# collapse vs the canon flake band if the surgery works.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair236
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR=/home/z/my-project/server263 \
       SO_DIR=/home/z/my-project/c-faster/native/target/relfast \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

snap() {
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls "$PAIR/$tag/region" 2>/dev/null | wc -l) region files ---"
}

run_leg() {
  local tag="$1"; shift
  echo "=== leg $tag ($(date -u +%T)) env: $* ==="
  env "$@" bash scripts/e2e_honest_window.sh > "$PAIR/$tag.log" 2>&1
  grep -E "window wall:" "$PAIR/$tag.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/$tag.log" | tail -1
  grep -oE "upcalls=[0-9]+ \([^)]*\)" "$PAIR/$tag.log" | tail -1
  snap "$tag"
}

run_leg BASE1 "FOO=1"
run_leg CUTS  "FOO=1" "CRUS_SURVIVE_SNAP=1"
run_leg CUTS2 "FOO=1" "CRUS_SURVIVE_SNAP=1"
run_leg BASE2 "FOO=1"
run_leg CUTSCI "FOO=1" "CRUS_SURVIVE_SNAP=1" "CI=1"

echo "=== diffs (WN=11 rect 3000..3011) ==="
echo "--- NOISE: BASE1 vs BASE2 (canon flake band) ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -6
echo "--- TREATMENT: BASE1 vs CUTS (surgery deltas) ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUTS/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -6
echo "--- FLAKE-CUT: CUTS vs CUTS2 (surgery boot-to-boot; target ~0) ---"
python3 scripts/region_diff.py "$PAIR/CUTS/region" "$PAIR/CUTS2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -6
echo "--- TREATMENT-CI: BASE1 vs CUTSCI (CI=1 + SNAP prize) ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUTSCI/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -6
echo "--- CUTS vs CUTSCI (is the CI=1 residue only the order deltas?) ---"
python3 scripts/region_diff.py "$PAIR/CUTS/region" "$PAIR/CUTSCI/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -6
echo "=== parity_survivesnap_236 complete ==="
