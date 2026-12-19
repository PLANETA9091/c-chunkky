#!/usr/bin/env bash
# ab_bio.sh — cont-214 ABAB: base .so (pre grid-serve) vs cut (BIO_GRIDS serve).
# Base artifact: /home/z/my-project/so_base_cont214/libcrussty_chunkgen.so
# Cut artifact:  $REPO/native/target/relfast/libcrussty_chunkgen.so
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
BASE_DIR=/home/z/my-project/so_base_cont214
CUT_DIR="$REPO/native/target/relfast"
TAG="${1:-cont214}"
# sanity: the two artifacts must differ
bh=$(sha256sum "$BASE_DIR/libcrussty_chunkgen.so" | cut -c1-12)
ch=$(sha256sum "$CUT_DIR/libcrussty_chunkgen.so" | cut -c1-12)
echo "=== ABAB $TAG: base=$bh cut=$ch ($(date -u +%FT%TZ)) ===" | tee "bench/abab_${TAG}_summary.txt"
for pair in 1 2; do
  for side in base cut; do
    dir="$BASE_DIR"; [ "$side" = "cut" ] && dir="$CUT_DIR"
    leg="${TAG}_${side}${pair}"
    echo "=== leg $leg ($(date -u +%H:%M:%S)) ===" | tee -a "bench/abab_${TAG}_summary.txt"
    SO_DIR="$dir" bash scripts/bench_targets.sh "$leg" > "/tmp/leg_${leg}.log" 2>&1
    wall=$(grep -aoE "window wall: [0-9.]+s = \([0-9.]+\)\*1000/576" "bench/bench_${leg}.txt" 2>/dev/null | tail -1)
    waves=$(grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "bench/bench_${leg}.txt" 2>/dev/null | tail -1)
    echo "--- $leg $wall | $waves" | tee -a "bench/abab_${TAG}_summary.txt"
    grep -aoE "bio_served=[0-9]+ bio_serve=[0-9.]+ bio_live=[0-9]+" "bench/bench_${leg}.txt" | tail -1 | tee -a "bench/abab_${TAG}_summary.txt" || true
  done
done
echo "=== ABAB done ($(date -u +%FT%TZ)) ===" | tee -a "bench/abab_${TAG}_summary.txt"
