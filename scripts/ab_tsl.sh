#!/usr/bin/env bash
# ab_tsl.sh — cont-195 A/B: C2-шторм окна vs TieredStopAtLevel=1.
# The fresh cont-195 CPU map: CompilerC2 4.090s (34.7% of wall) + C1 0.68s —
# the storm DOUBLED vs cont-193 (1.6s) and is now the 3rd CPU block after
# fill+deco. The C2 benefit applies ONLY to the ~2 CPU-s of Java machinery
# (the fill+deco cores are native Rust, JIT-invisible) — C2 saves <=0.6 CPU-s
# of worker time for 4.77 CPU-s of compilation. TSL=1 caps the JVM at C1:
# no C2 storm, the AOT cache still loads (pre-compiled = tier-agnostic).
# Disclosed regime change like watchdog-off / SAVE=1 (not one of the 4
# storm-tuning knobs cont-188 refuted — those kept C2 enabled).
# ABAB: off / on / on' / off' on one binary (a JVM flag knob).
# NOTE: the flag rides INSIDE the exported JVM_FLAGS_ADD value — env-args
# word-splitting would shred the two-flag value.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"

WN="${WN:-23}"
AOT="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot -XX:TieredStopAtLevel=1"

run_leg() {
  local name="$1"; shift
  echo "=== leg $name: $* ($(date -u +%H:%M:%S)) ==="
  local out="/tmp/tsl_${name}.out"
  (
    export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN="$WN" CPUPROBE=1 \
           SO_DIR="$REPO/native/target/release" JVM_FLAGS_ADD="$JFLAGS"
    bash scripts/e2e_honest_window.sh > "$out" 2>&1
  )
  local wall=$(grep -aoE "window wall: [0-9.]+s = \([0-9.]+\)\*1000/[0-9]+ ms/ch over [0-9]+ chunks" "$out" | tail -1)
  local honest=$(grep -aoE "span=[0-9.]+ms ramp=[0-9]+ms e2e=[0-9.]+ms/chunk" "$out" | tail -1)
  local feats=$(grep -aoE "features=[0-9]+ delegate=[0-9]+ skip=[0-9]+" "$out" | tail -1)
  local c2=$(grep -aA6 -- "--- cpu delta over window" "$out" | grep -aE "CompilerC2|CompilerC1|Workers" | tr '\n' ' ')
  echo "--- $name: $wall"
  echo "--- $name honest: $honest"
  echo "--- $name feats: $feats"
  echo "--- $name cpu: $c2"
  grep -aoE "waves=\[TERRAIN [0-9]+ms \| FEATURES [0-9]+ms \| LIGHT [0-9]+ms \| FULL [0-9]+ms\]" "$out" | tail -1 | sed "s/^/  $name waves /"
}

# cont-195 VERDICT (this AB already ran): off 11.292/11.351 vs on 9.822/10.132
# = -2.33 ms/ch, cut ahead in both pairs, C2 storm 0.000 in both on-legs,
# counters identical. TSL=1 = the harness default now. A RERUN must construct
# the legs from RAW flags (the harness default now CARRIES TSL, so the off
# legs strip it explicitly).
AOT_RAW="-XX:AOTCache=/home/z/my-project/tools/paper263_m193.aot"
JFLAGS="$AOT_RAW";                      run_leg off1 "TSL off (explicit no-TSL)"
JFLAGS="$AOT_RAW -XX:TieredStopAtLevel=1"; run_leg on1 "TSL=1"
JFLAGS="$AOT_RAW -XX:TieredStopAtLevel=1"; run_leg on2 "TSL=1"
JFLAGS="$AOT_RAW";                      run_leg off2 "TSL off (explicit no-TSL)"
echo "=== ABAB complete ($(date -u +%H:%M:%S)) ==="
