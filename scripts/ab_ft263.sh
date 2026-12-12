#!/usr/bin/env bash
# ab_ft263.sh — cont-195 A/B: the pack263 strip width during the honest
# window. The server lane's width is history-dependent (CONCURRENT_SEEN pins
# width 1 after the warmup's first concurrency) — the TERRAIN wave therefore
# runs ~serial fills (measured 5.3 CPU-s of fill work spread at 0.7-0.8
# cores). CRUS_FILL_THREADS_263=N pins N strips per fill; if the strip path
# is byte-exact on the server engine (stripdiff probe), the wave should
# saturate 2 cores and the window wall should drop ~2-3s. ABAB: cut1 base1
# base2 cut2 on one binary (the width is an env knob, the .so never changes).
# Every leg = fresh boot honest 24x24 window, the cont-194 protocol.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"

WN="${WN:-23}"
AOT="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot -XX:TieredStopAtLevel=1"
COMMON="SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=$WN CPUPROBE=1 SO_DIR=$REPO/native/target/release JVM_FLAGS_ADD=$AOT"

run_leg() {
  local name="$1" switches="$2"
  echo "=== leg $name: $switches ($(date -u +%H:%M:%S)) ==="
  local out="/tmp/ft_${name}.out"
  env $COMMON $switches bash scripts/e2e_honest_window.sh > "$out" 2>&1
  local wall=$(grep -aoE "window wall: [0-9.]+s = \([0-9.]+\)\*1000/[0-9]+ ms/ch over [0-9]+ chunks" "$out" | tail -1)
  local sync=$(grep -aoE "window-3 syncgen timed pass: wall=[0-9]+ms per-chunk=[0-9.]+ms" "$out" | tail -1)
  local honest=$(grep -aoE "honest window: .*e2e=[0-9.]+ms/chunk" "$out" | tail -1 | grep -oE "span=[0-9.]+ms .*e2e=[0-9.]+ms/chunk" | head -c 200)
  local cpu=$(grep -aA24 -- "--- cpu delta over window" "$out" | grep -aE "Paper Common Wo|Worker-Main|Server thread|C2 Compiler|starlight|Total" | head -8 | tr '\n' ' ')
  local feats=$(grep -aoE "features=[0-9]+/delegate=[0-9]+/skip=[0-9]+" "$out" | tail -1)
  echo "--- $name: $wall"
  echo "--- $name: $sync"
  echo "--- $name honest: $honest"
  echo "--- $name feats: $feats"
  echo "--- $name cpu: $cpu"
  grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "$out" | tail -1 | sed "s/^/  $name waves /"
}

# ABAB discipline: cut / base / base' / cut'
run_leg cut1 "FT263=2"
run_leg base1 "FT263=1"
run_leg base2 "FT263=1"
run_leg cut2 "FT263=2"
echo "=== ABAB complete ($(date -u +%H:%M:%S)) ==="
