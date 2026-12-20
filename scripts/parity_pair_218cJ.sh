#!/usr/bin/env bash
# parity_pair_218.sh — cont-218 sid-core (SVal + SidTable + OvSid overlay + LocalNames) (bulk section-run apply + reg hoist +
# sessions sharding) parity verdict: 3 legs (BASE / CUT / BASE') at WN=11,
# SAVE=1, region snapshots, region_diff: treatment (BASE vs CUT) vs the
# cross-boot noise baseline (BASE vs BASE'). Treatment <= noise band = parity.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
PAIR=/home/z/my-project/pair218cJ
rm -rf "$PAIR"; mkdir -p "$PAIR"
export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=11 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=0 \
       CRUS_WORKER_THREADS=2 \
       SRV_DIR="$REPO/server263" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen5.aot"

snap() { # snap <tag>
  local tag="$1"
  mkdir -p "$PAIR/$tag"
  cp -r "$REPO/server263/world/dimensions/minecraft/overworld/region" "$PAIR/$tag/" 2>/dev/null || true
  echo "--- snapped $tag: $(ls $PAIR/$tag/region 2>/dev/null | wc -l) region files ---"
}

run_leg() { # run_leg <tag> <so_dir> <jar_src>
  local tag="$1" so="$2" jar="$3"
  cp "$jar" "$REPO/plugin/CrusstyGen.jar"
  echo "=== leg $tag (so=$so jar=$(md5sum "$jar" | cut -c1-8)) ==="
  SO_DIR="$so" bash scripts/e2e_honest_window.sh > "$PAIR/${tag}.log" 2>&1
  grep -E "window wall:" "$PAIR/${tag}.log" | tail -1
  snap "$tag"
}

run_leg BASE1 /home/z/my-project/so218_base /home/z/my-project/so218_base/CrusstyGen.jar
run_leg CUT   /home/z/my-project/so218_cJ   /home/z/my-project/so218_cJ/CrusstyGen.jar
run_leg BASE2 /home/z/my-project/so218_base /home/z/my-project/so218_base/CrusstyGen.jar

echo "=== diffs: treatment BASE1-vs-CUT, noise BASE1-vs-BASE2 ==="
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/CUT/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
echo "--- noise ---"
python3 scripts/region_diff.py "$PAIR/BASE1/region" "$PAIR/BASE2/region" 3000 3000 3011 3011 144 2>/dev/null | grep -E "DIFF|MISSING|TOTAL" | tail -20
