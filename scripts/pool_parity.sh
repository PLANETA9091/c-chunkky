#!/usr/bin/env bash
# pool_parity.sh — cont-214c SNAP_POOL parity gate: record the window's deco
# op stream twice (WR=1 phase A — the REAL batch pipeline), once pool-off and
# once pool-on, then byte-compare the recorded caches. Identical streams =
# the pool changes nothing in the deco output.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
CACHE="/tmp/crus_deco_cache_3000_3000_23.bin"

run_side() {
  local side="$1" sp="$2"
  echo "=== pool-parity leg $side (SP=$sp) ($(date -u +%H:%M:%S)) ==="
  env SG=4 PW=1 WR=1 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=0 WN=23 \
      XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
      SP="$sp" \
      SRV_DIR="$REPO/server263" \
      SO_DIR="$REPO/native/target/relfast" \
      bash scripts/e2e_honest_window.sh > "/tmp/pp_${side}.log" 2>&1
  # the WR=1 phase A saves the cache then re-execs WR=2; after the leg the
  # file holds the recorded stream — move it aside before the next leg.
  [ -f "$CACHE" ] && cp "$CACHE" "/tmp/pp_cache_${side}.bin" && echo "--- $side cache saved: $(stat -c%s /tmp/pp_cache_${side}.bin) bytes"
}

run_side off ""
run_side on "1"

echo "=== parity verdict ($(date -u +%H:%M:%S)) ==="
if cmp -s /tmp/pp_cache_off.bin /tmp/pp_cache_on.bin; then
  echo "PARITY PASS: deco op streams bit-identical (pool-off == pool-on)"
else
  echo "PARITY FAIL: deco op streams DIVERGE"
  ls -la /tmp/pp_cache_*.bin
  exit 1
fi
