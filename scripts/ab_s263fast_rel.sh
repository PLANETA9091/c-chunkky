#!/usr/bin/env bash
# cont-173 final release A/B pair: SLOW / FAST, one .so+jar, cont-172 protocol.
set -uo pipefail
REPO=/home/z/my-project/c-faster
TAGOUT=/home/z/my-project/scripts/logs/s263_ab
mkdir -p "$TAGOUT"
leg() {
  local tag="$1" sf="$2"
  echo "=== leg $tag (SF=$sf, release) ==="
  SF="$sf" SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 \
    SO_DIR="$REPO/native/target/release" \
    bash "$REPO/scripts/e2e_honest_window.sh" > "$TAGOUT/rel_$tag.out" 2>&1
  grep -o "window wall: [0-9.]*s = ([0-9.]*)\*1000/576 ms/ch over 576 chunks" "$TAGOUT/rel_$tag.out" | tail -1 | sed "s/^/$tag /"
}
leg R1_slow 0
leg R2_fast ""
echo "--- release pair complete ---"
