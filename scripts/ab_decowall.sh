#!/usr/bin/env bash
# ab_decowall.sh — cont-194 config sweep of the DECO WALL levers under the NT
# takeover: the deco acq wait measured 19 ms/ch (12890ms/676) on the shared
# fill pool (POOL=1 harness default) — the dedicated deco lane pool (POOL=0),
# a 4-lane pool (DL=4) and the WT2 worker count are the documented knobs.
# Reference legs = the ABAB cut pair (cut mean 11270ms = 19.56 ms/ch FULL).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"

WN="${WN:-23}"
AOT="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot"
COMMON="SG=4 PW=1 WR=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=$WN SO_DIR=$REPO/native/target/release JVM_FLAGS_ADD=$AOT"

run_leg() {
  local name="$1" switches="$2"
  echo "=== leg $name: $switches ($(date -u +%H:%M:%S)) ==="
  local out="/tmp/dw_${name}.out"
  env $COMMON $switches bash scripts/e2e_honest_window.sh > "$out" 2>&1
  local full=$(grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "$out" | tail -1)
  local e2e=$(grep -aoE "inside=576 span=[0-9.]+ms ramp=[0-9]+ms e2e=[0-9.]+ms/chunk" "$out" | tail -1)
  local acq=$(grep -aoE "acq=[0-9.]+ms/[0-9]+" "$out" | tail -1)
  local fcount=$(grep -aoE "features=[0-9]+ delegate=[0-9]+ skip=[0-9]+" "$out" | tail -1)
  echo "--- $name FULL: $full"
  echo "--- $name e2e: $e2e"
  echo "--- $name acq: $acq | $fcount"
}

run_leg p0 "POOL=0"
run_leg wt2 "WT=2"
run_leg p04 "POOL=0 DL=4"
run_leg wt2p0 "WT=2 POOL=0"
echo "=== sweep complete ($(date -u +%H:%M:%S)) ==="
