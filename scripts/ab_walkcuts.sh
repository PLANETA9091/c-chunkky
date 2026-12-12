#!/usr/bin/env bash
# ab_walkcuts.sh — cont-194 A/B: the fill walk cuts (region walk + uniform
# shortcut + column gather + cverd uniform path) vs the pre-cut code path,
# ALL ON ONE BINARY via the kill-switch envs (CRUS_WALK_REGIONS/CRUS_AQ_UNI/
# CRUS_AQ_COLG/CRUS_CVERD_UNIF). ABAB discipline: cut base base' cut' pairs
# share the box; every leg = a fresh boot honest 24x24 window (SG=1 PW=1
# WR=0, NT+PK263 takeover + AOT m193).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"

WN="${WN:-23}"
AOT="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot"
COMMON="SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=$WN SO_DIR=$REPO/native/target/release JVM_FLAGS_ADD=$AOT"

run_leg() {
  local name="$1" switches="$2"
  echo "=== leg $name: $switches ($(date -u +%H:%M:%S)) ==="
  local out="/tmp/wc_${name}.out"
  env $COMMON $switches bash scripts/e2e_honest_window.sh > "$out" 2>&1
  local wall=$(grep -aoE "window wall: [0-9.]+s = \([0-9.]+\)\*1000/[0-9]+ ms/ch over [0-9]+ chunks" "$out" | tail -1)
  local sync=$(grep -aoE "window-3 syncgen timed pass: wall=[0-9]+ms per-chunk=[0-9.]+ms" "$out" | tail -1)
  local stats=$(grep -aA4 -- "--- stats (window armed) ---" "$out" | head -5 | tr '\n' ' ')
  echo "--- $name: $wall"
  echo "--- $name: $sync"
  echo "--- $name stats: $stats"
  grep -aE "TERRAIN|FEATURES|FULL" "$out" | tail -3 | sed "s/^/  $name /"
}

# ABAB: cut / base / base' / cut'
run_leg cut1 ""
run_leg base1 "WRG=0 AQU=0 AQG=0 CVU=0"
run_leg base2 "WRG=0 AQU=0 AQG=0 CVU=0"
run_leg cut2 ""
echo "=== ABAB complete ($(date -u +%H:%M:%S)) ==="
