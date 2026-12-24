#!/usr/bin/env bash
# parity_pair_227.sh — cont-227 parity verdict: 3 legs (BASE / CUT / BASE')
# at WN=11, SAVE=1, region snapshots, PUMP=2 canon, gen8.aot (plain config
# both legs — no java levers, no NCSKIP).
#   BASE legs: so227_base (cont-226 final native, ba8b3332 = deployed canon)
#   CUT leg:   so227_cut  (cont-227 native: hm_update 1-slot tops cache,
#              ov_cols per-vein batch-append, patch walk carry + lazy sturdy,
#              place_ground same-block 1-slot memo)
# Both shoulders share the SAME jar (3988b889 = 08d93809 repackage, no Java
# changes) and the SAME gen8.aot.
# region_diff: treatment (BASE1 vs CUT) vs cross-boot noise (BASE1 vs BASE2).
# Gate: treatment << noise (cont-225 criterion).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair227
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

snap() { # snap <tag>
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "/home/z/my-project/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() { # run_leg <tag> <so_dir>
  local tag="$1" so="$2"
  echo "=== leg $tag (so=$(md5sum "$so/libcrussty_chunkgen.so" | cut -c1-8)) ($(date -u +%T)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 /home/z/my-project/so227_base
run_leg CUT   /home/z/my-project/so227_cut
run_leg BASE2 /home/z/my-project/so227_base

echo "=== diffs: treatment BASE1-vs-CUT, noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "--- noise ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
