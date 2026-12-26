#!/usr/bin/env bash
# parity_snapdiag_235.sh — cont-235 phase 1c: snap-stream timeline for the
# CI=1 border-diff mechanism. 2 legs (BASE1 canon / CUT CI=1) at WN=11, SAVE=1,
# CRUS_SNAP_DIAG per-leg timeline files (reset-proof): stage/arm/pop/run/snap
# events + per-section payload crc32. The pair235 popdiag round showed the
# pre-arm margin-deco cascade is NOT the mechanism (pin did not move the
# treatment class: 293 vs noise 58) — this round captures the deco INPUT
# stream (which section content the native deco saw, when) to attribute the
# deterministic border blobs directly.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair235b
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
  echo "--- snapped $tag ---"
}

run_leg() {
  local tag="$1" ci="$2"
  echo "=== leg $tag ($(date -u +%T)) ==="
  local diagf="$PAIR/${tag}.diag.txt"
  rm -f "$diagf"
  if [ "$ci" = "1" ]; then
    CI=1 CRUS_SNAP_DIAG="$diagf" SO_DIR=/home/z/my-project/c-faster/native/target/relfast \
      bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  else
    CRUS_SNAP_DIAG="$diagf" SO_DIR=/home/z/my-project/c-faster/native/target/relfast \
      bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  fi
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/${tag}.log" | tail -1
  grep -oE "popdiag\[[^]]*\]" "$PAIR/${tag}.log" | tail -1
  echo "diag lines: $(wc -l < "$diagf" 2>/dev/null || echo 0)"
  snap "$tag"
}

run_leg BASE1 0
run_leg CUT   1

echo "=== diffs: treatment BASE1-vs-CUT ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|TOTAL" | tail -18
echo "=== parity_snapdiag_235 complete ==="
