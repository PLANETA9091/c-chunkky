#!/usr/bin/env bash
# parity_pair_232.sh — cont-232 parity verdict (env levers RAMP=2+P2PUMP=1) (3 legs at WN=11, SAVE=1,
# region snapshots, PUMP=2 canon, gen8.aot, plain config — no java levers,
# no NCSKIP).
#   BASE1 leg: so230_cut (cont-230 canon so (PLAIN))
#   CUT leg:   so231_cut (cont-231: ore_prof production no-op + place_ore
#              BH-CLAMP; md5 0187bd4e)
#   BASE2 leg: so230_cut again, fresh boot — the boot-noise class baseline
#              (identical code in two boots; the documented flake band:
#              identical builds diff ~12-70 by deco-lane planning,
#              moss-disk + surface classes).
# Gate: region_diff treatment (BASE1 vs CUT) must land in the boot-noise
# class (≈ BASE2-vs-BASE1 band) — no treatment-specific diff class.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair232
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

run_leg() { # run_leg <tag> <so_dir> [extra env...]
  local tag="$1" so="$2"; shift 2
  echo "=== leg $tag (so=$(md5sum "$so/libcrussty_chunkgen.so" | cut -c1-8)) env=[$*] ($(date -u +%T)) ==="
  if [ $# -gt 0 ]; then
    env "$@" SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  else
    SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  fi
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  grep -oE "features=[0-9]+" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 /home/z/my-project/so231_cut
run_leg CUT   /home/z/my-project/so231_cut CRUS_WAVES_RAMP=2 CRUS_WAVES_P2PUMP=1
run_leg BASE2 /home/z/my-project/so231_cut

echo "=== diffs: treatment BASE1-vs-CUT ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "=== diffs: noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "=== parity_pair_232 complete ==="
