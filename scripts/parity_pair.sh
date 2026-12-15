#!/usr/bin/env bash
# parity_pair.sh — cont-203 deleg-cut parity verdict: 3 legs (OFF / ON / OFF')
# at WN=11 (forest-rich rect 3000..3011), SAVE=1, snapshot regions, then
# region_diff: treatment diff (OFF vs ON) vs the cross-boot noise baseline
# (OFF vs OFF'). Treatment <= baseline band = parity; else REVERT.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       SRV_DIR="$REPO/server263" \
       SO_DIR="$REPO/native/target/relfast" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1"

snap() { # snap <tag>
  local tag="$1"
  rm -rf "/tmp/pair_$tag"
  mkdir -p "/tmp/pair_$tag"
  cp -r "$REPO/server263/world/dimensions/minecraft/overworld/region" "/tmp/pair_$tag/" 2>/dev/null || true
  cp -r "$REPO/server263/world/dimensions/minecraft/overworld/entities" "/tmp/pair_$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls /tmp/pair_$tag/region 2>/dev/null | wc -l) region files ---"
}

echo "=== leg OFF1 (canon kill-switches) ==="
CRUS_PROV_RESOLVE=0 CRUS_DANGLING_VANILLA=0 bash scripts/e2e_honest_window.sh > /tmp/pair_off1.log 2>&1
snap OFF1
echo "=== leg ON (defaults: mode2 + dangling-vanilla) ==="
bash scripts/e2e_honest_window.sh > /tmp/pair_on.log 2>&1
snap ON
echo "=== leg OFF2 (noise baseline) ==="
CRUS_PROV_RESOLVE=0 CRUS_DANGLING_VANILLA=0 bash scripts/e2e_honest_window.sh > /tmp/pair_off2.log 2>&1
snap OFF2

echo "=== diffs (treatment OFF1-vs-ON, noise OFF1-vs-OFF2) ==="
python3 scripts/region_diff.py /tmp/pair_OFF1/region /tmp/pair_ON/region 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
python3 scripts/region_diff.py /tmp/pair_OFF1/region /tmp/pair_OFF2/region 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
