#!/usr/bin/env bash
# ab_ctxpool.sh — cont-195 A/B: the ctx pool = the native-chain concurrency
# ceiling. The honest window fillconc showed mean=1.72/max=2 (= POOL_SIZE
# exactly, max(2, cores)=2 on this box): at most 2 (fill->surface->carve)
# chains hold a ctx at once, the TERRAIN wave runs 5.3 CPU-s of fill work at
# ~41% of the machine. XPOOL=4 raises the ceiling; if the dep chain delivers
# more than 2 ready chunks, the wave compresses toward the CPU floor.
# ABAB on one binary (a Java env knob): cut(4) base(2) base'(2) cut'(4).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"

WN="${WN:-23}"

run_leg() {
  local name="$1" switches="$2"
  echo "=== leg $name: $switches ($(date -u +%H:%M:%S)) ==="
  local out="/tmp/cp_${name}.out"
  env SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN="$WN" CPUPROBE=1 FP=1 \
      SO_DIR="$REPO/native/target/release" $switches \
      bash scripts/e2e_honest_window.sh > "$out" 2>&1
  local wall=$(grep -aoE "window wall: [0-9.]+s = \([0-9.]+\)\*1000/[0-9]+ ms/ch over [0-9]+ chunks" "$out" | tail -1)
  local fc=$(grep -aoE "fillconc\[mean=[0-9.]+ max=[0-9]+\]" "$out" | tail -1)
  local feats=$(grep -aoE "features=[0-9]+ delegate=[0-9]+ skip=[0-9]+" "$out" | tail -1)
  local cpu=$(grep -aA7 -- "--- cpu delta over window" "$out" | grep -aE "CompilerC2|CompilerC1|Workers" | tr '\n' ' ')
  echo "--- $name: $wall"
  echo "--- $name: $fc"
  echo "--- $name feats: $feats"
  echo "--- $name cpu: $cpu"
  grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "$out" | tail -1 | sed "s/^/  $name waves /"
}

run_leg cut1 "XPOOL=4"
run_leg base1 "XPOOL=2"
run_leg base2 "XPOOL=2"
run_leg cut2 "XPOOL=4"
echo "=== ABAB complete ($(date -u +%H:%M:%S)) ==="
