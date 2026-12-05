#!/usr/bin/env bash
# cont-173 honest A/B: surface263 FAST VM (SF=1) vs cont-89 legacy VM (SF=0).
# Same .so (relfast) + same jar both legs; ABAB boots; fresh world per boot;
# cont-172 protocol: SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 (576-chunk burst).
set -uo pipefail
REPO=/home/z/my-project/c-faster
TAGOUT=/home/z/my-project/scripts/logs/s263_ab
mkdir -p "$TAGOUT"

leg() { # $1 = tag, $2 = SF value
  local tag="$1" sf="$2"
  echo "=== leg $tag (CRUS_S263_FAST=$sf) ==="
  SF="$sf" SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 \
    SO_DIR="$REPO/native/target/relfast" \
    bash "$REPO/scripts/e2e_honest_window.sh" > "$TAGOUT/$tag.out" 2>&1
  local wall
  wall=$(grep -o "window wall: [0-9.]*s = ([0-9.]*)\*1000/576 ms/ch over 576 chunks" "$TAGOUT/$tag.out" | tail -1)
  local waves
  waves=$(grep -a "waves2\] world rect\[" "$TAGOUT/$tag.out" | tail -1 | grep -o "wall=[0-9]*ms per-chunk=[0-9.]*ms" | head -1)
  local stages
  stages=$(grep -a "stage\[" "$TAGOUT/$tag.out" | tail -1 | cut -c1-220)
  local surfwalk
  surfwalk=$(grep -ao "surf_walk=[0-9.]*" "$TAGOUT/$tag.out" | tail -1)
  echo "$tag: PLUGIN_WALL=${wall:-none} | WAVES2=${waves:-none} | $surfwalk"
  [ -n "$stages" ] && echo "  $stages"
  grep -a "honest window:" "$TAGOUT/$tag.out" | tail -1 | cut -c1-200 | sed "s/^/  /"
}

echo "=== ABAB: SLOW / FAST / FAST / SLOW ==="
leg A1_slow 0
leg B1_fast ""
leg B2_fast ""
leg A2_slow 0
echo "--- A/B complete: verdict = FAST vs SLOW on one .so+jar ---"
