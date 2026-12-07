#!/usr/bin/env bash
# cont-179: WT (chunk-system worker-threads) AB verdict on the 2-core sandbox box.
# WT=8 (legacy default) vs WT=2 (new default). One .so + one jar both legs;
# ABAB boots; fresh world per boot; 576-chunk honest window (SG=4 WN=23 PW=0
# WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1). Jar pair 1 = b600ed22 (pre-timer),
# pair 2 = 68dcd39e (struct PRE/CATCH timers, fixed format).
#
# Legs (one per invocation, 2-core box):
#   ONE_LEG=A1 WT_VAL=8  JAR=b600ed22 ...  (base leg, run 2026-12-07: 21.58 ms/ch)
#   ONE_LEG=B1 WT_VAL=2  JAR=b600ed22 ...  (20.27 ms/ch)
#   ONE_LEG=A2 WT_VAL=8  JAR=68dcd39e ...
#   ONE_LEG=B2 WT_VAL=2  JAR=68dcd39e ...  (22.52 ms/ch, leg179_wt2c)
set -uo pipefail
REPO=/home/z/my-project/c-faster
TAGOUT=/home/z/my-project/scripts/logs/wt_ab
mkdir -p "$TAGOUT"
leg() {
  local tag="$1" wt="$2"
  echo "=== leg $tag (WT=$wt) === $(date +%H:%M:%S)"
  CRUS_WORKER_THREADS="$wt" SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1 \
    SO_DIR="$REPO/native/target/relfast" \
    bash "$REPO/scripts/e2e_honest_window.sh" > "$TAGOUT/$tag.out" 2>&1
  grep -o "window wall: [0-9.]*s = ([0-9.]*)\*1000/576 ms/ch over 576 chunks" "$TAGOUT/$tag.out" \
    | tail -1 | sed "s/^/$tag /"
  grep -ao "waves=\[TERRAIN [0-9]*ms | FEATURES [0-9]*ms | LIGHT [0-9]*ms | FULL [0-9]*ms\]" "$TAGOUT/$tag.out" \
    | tail -1 | sed "s/^/$tag /"
  grep -ao "acq=[0-9.]*ms/[0-9]*" "$TAGOUT/$tag.out" | tail -1 | sed "s/^/$tag /"
  grep -ao "mean=[0-9.]*us" "$TAGOUT/$tag.out" | tail -1 | sed "s/^/$tag /"
}
if [ -n "$ONE_LEG" ]; then
  leg "$ONE_LEG" "${WT_VAL:-2}"
  exit 0
fi
echo "=== ABAB: WT8 / WT2 / WT2 / WT8 === (run legs one-by-one via ONE_LEG)"
