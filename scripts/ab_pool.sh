#!/usr/bin/env bash
# ab_pool.sh — cont-214c ABAB: SNAP_POOL off (canon) vs on, same .so.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
TAG="${1:-cont214pool}"
echo "=== ABAB $TAG pool-off vs pool-on ($(date -u +%FT%TZ)) ===" | tee "bench/abab_${TAG}_summary.txt"
for pair in 1 2; do
  for side in off on; do
    leg="${TAG}_${side}${pair}"
    echo "=== leg $leg ($(date -u +%H:%M:%S)) ===" | tee -a "bench/abab_${TAG}_summary.txt"
    env SP="$([ "$side" = "on" ] && echo 1 || echo "")" SO_DIR="$REPO/native/target/relfast" \
      bash scripts/bench_targets.sh "$leg" > "/tmp/leg_${leg}.log" 2>&1
    wall=$(grep -aoE "window wall: [0-9.]+s" "bench/bench_${leg}.txt" 2>/dev/null | tail -1)
    waves=$(grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms" "bench/bench_${leg}.txt" 2>/dev/null | tail -1)
    spool=$(grep -aoE "spool_match=[0-9]+ spool_mism=[0-9]+" "bench/bench_${leg}.txt" 2>/dev/null | tail -1)
    echo "--- $leg $wall | $waves | $spool" | tee -a "bench/abab_${TAG}_summary.txt"
  done
done
echo "=== ABAB done ($(date -u +%FT%TZ)) ===" | tee -a "bench/abab_${TAG}_summary.txt"
