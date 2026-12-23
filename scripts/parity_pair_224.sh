#!/usr/bin/env bash
# parity_pair_224.sh — cont-224 parity verdict: 3 legs (BASE / CUT / BASE')
# at WN=11, SAVE=1, region snapshots, PUMP=2 canon, gen7.aot (patched paper.jar
# — NCSKIP class swap), per-leg env gates:
#   BASE legs: so224_base (canon native) + NO lever env (java levers inert)
#   CUT leg:   so224_cut  (uid_fp cache + biome_intern memo native) + levers:
#              CRUS_NCSKIP=1 (dead NoiseChunk skip), CRUS_WAVES_RAMP=1
#              (off-main TERRAIN pump during ramp), CRUS_WAVES_P2PUMP=1
#              (P2 ring-LIGHT pump + eager processTicketUpdates)
# region_diff: treatment (BASE1 vs CUT) vs cross-boot noise (BASE1 vs BASE2).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair224
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen7.aot"

snap() { # snap <tag>
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() { # run_leg <tag> <so_dir> [cut]
  local tag="$1" so="$2" cut="${3:-}"
  cp "$so/CrusstyGen.jar" "$REPO/server263/plugins/CrusstyGen.jar"
  echo "=== leg $tag (so=$so jar=$(md5sum "$so/CrusstyGen.jar" | cut -c1-8) cut=$cut) ($(date -u +%T)) ==="
  if [ "$cut" = "cut" ]; then
    env CRUS_NCSKIP=1 CRUS_WAVES_RAMP=1 CRUS_WAVES_P2PUMP=1 \
      SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  else
    SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  fi
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 /home/z/my-project/so224_base
run_leg CUT   /home/z/my-project/so224_cut cut
run_leg BASE2 /home/z/my-project/so224_base

echo "=== diffs: treatment BASE1-vs-CUT, noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "--- noise ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
