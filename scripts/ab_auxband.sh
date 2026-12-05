#!/usr/bin/env bash
# cont-174 server A/B: aux band clip ON (default) vs OFF (full-height aux).
# cont-172/173 protocol: one .so (release) + one jar both legs; ABAB boots;
# fresh world per boot; 576-chunk honest window (SG=4 WN=23 PW=0 WARM_ARM=1
# CS=6 CI=1 SETTLE=3 PROF=1).
set -uo pipefail
REPO=/home/z/my-project/c-faster
TAGOUT=/home/z/my-project/scripts/logs/auxband_ab
mkdir -p "$TAGOUT"
leg() {
  local tag="$1" ab="$2"
  echo "=== leg $tag (AB=$ab, release) === $(date +%H:%M:%S)"
  AB="$ab" SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 \
    SO_DIR="$REPO/native/target/release" \
    bash "$REPO/scripts/e2e_honest_window.sh" > "$TAGOUT/$tag.out" 2>&1
  grep -o "window wall: [0-9.]*s = ([0-9.]*)\*1000/576 ms/ch over 576 chunks" "$TAGOUT/$tag.out" \
    | tail -1 | sed "s/^/$tag /"
}
leg B1_band ""
leg F2_full 0
leg B3_band ""
leg F4_full 0
echo "--- aux band ABAB pair complete --- $(date +%H:%M:%S)"
