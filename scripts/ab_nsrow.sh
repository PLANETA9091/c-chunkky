#!/usr/bin/env bash
# cont-178 clean e2e verdict for nsrow_batched (closes the cont-177 pending item):
# NSROW=1 (row-organized per-lane aquifer replica, default) vs NSROW=0 (legacy
# per-block bail). cont-172/173 protocol: one .so (release) + one jar both legs;
# ABAB boots; fresh world per boot; 576-chunk honest window (SG=4 WN=23 PW=0
# WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1). Box noise is +/-0.5-1.0 ms/ch
# (cont-177), so the verdict is ABAB-pair based, not single-leg.
set -uo pipefail
REPO=/home/z/my-project/c-faster
TAGOUT=/home/z/my-project/scripts/logs/nsrow_ab
mkdir -p "$TAGOUT"
leg() {
  local tag="$1" nsrow="$2"
  echo "=== leg $tag (NSROW=$nsrow, release) === $(date +%H:%M:%S)"
  NSROW="$nsrow" SG=4 WN=23 PW=0 WARM_ARM=1 CS=6 CI=1 SETTLE=3 PROF=1 RP=1 \
    SO_DIR="$REPO/native/target/release" \
    bash "$REPO/scripts/e2e_honest_window.sh" > "$TAGOUT/$tag.out" 2>&1
  grep -o "window wall: [0-9.]*s = ([0-9.]*)\*1000/576 ms/ch over 576 chunks" "$TAGOUT/$tag.out" \
    | tail -1 | sed "s/^/$tag /"
  local waves
  waves=$(grep -ao "waves2\] world rect\[.*wall=[0-9]*ms per-chunk=[0-9.]*ms" "$TAGOUT/$tag.out" | tail -1)
  [ -n "$waves" ] && echo "$tag $waves" | cut -c1-200
  local prof
  prof=$(grep -ao "jni_prof\[fills=[1-9][0-9]* [^]]*\]" "$TAGOUT/$tag.out" | tail -1)
  [ -n "$prof" ] && echo "$tag $prof" | cut -c1-260
  local fbwhy
  fbwhy=$(grep -ao "fbwhy\[[^]]*\]" "$TAGOUT/$tag.out" | tail -1)
  [ -n "$fbwhy" ] && echo "$tag $fbwhy"
  local honest
  honest=$(grep -o "honest window: [^|]*" "$TAGOUT/$tag.out" | tail -1)
  [ -n "$honest" ] && echo "$tag $honest"
}
if [ -n "$ONE_LEG" ]; then
  # ONE_LEG=A1 bash ab_nsrow.sh — single leg (2-core box: legs run one per call)
  leg "$ONE_LEG" "${NSROW_VAL:-1}"
  exit 0
fi
echo "=== ABAB: LEGACY / NSROW / NSROW / LEGACY === (run legs one-by-one via ONE_LEG)"
