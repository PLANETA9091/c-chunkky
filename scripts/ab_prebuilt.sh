#!/usr/bin/env bash
# ab_prebuilt.sh — cont-203 A9 ABAB: CRUS_PREBUILT off/on/on/off, WN=23.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
run_leg() {
  local name="$1"; shift
  echo "=== leg $name ($(date -u +%H:%M:%S)) ==="
  env "$@" bash scripts/probe_leg.sh "preab_$name" > /tmp/preab_$name.log 2>&1
  grep -a "window wall" /tmp/preab_$name.log | sed "s/^/  $name /"
  grep -a "honest window" /tmp/preab_$name.log | grep -aoE "deco_tail=[0-9]+ms" | sed "s/^/  $name /"
}
run_leg off1 CRUS_PREBUILT=0
run_leg on1
run_leg on2
run_leg off2 CRUS_PREBUILT=0
