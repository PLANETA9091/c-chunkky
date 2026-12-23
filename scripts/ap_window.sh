#!/usr/bin/env bash
# ap_window.sh <tag> — canon honest leg + async-profiler attach scoped to a
# PHASE of the MEASURED window (rect-tagged markers, cont-214):
#   AP_PHASE=FULL (default) — measured burst arm -> waves2 summary
#   AP_PHASE=P0             — measured arm -> wave TERRAIN complete
#   AP_PHASE=P1             — wave TERRAIN complete -> waves2 summary
# AP_EVENT: "wall" (default for phase legs, samples parked threads too) or
# "itimer". Output: reference/ap_<tag>.txt (collapsed, --threads when wall).
# Canon JVM flags = TSL=1 + AOT gen5 (same pin as bench_targets.sh).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?usage: ap_window.sh <tag>}"
AP=/tmp/async-profiler-4.6-linux-x64/bin/asprof
[ -x "$AP" ] || { echo "missing $AP" >&2; exit 1; }
mkdir -p bench reference
W0X="${W0X:-3000}"

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 "PUMP=${PUMP:-1}" DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       PHC=1 WM=1 \
       SRV_DIR="${SRV_DIR:-/home/z/my-project/server263}" \
       SO_DIR="${SO_DIR:-$REPO/native/target/relfast}"
AOT_FILE=/home/z/my-project/tools/gen6.aot
if [ -s "$AOT_FILE" ]; then
  export JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=$AOT_FILE"
else
  export JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1"
fi

AP_PHASE="${AP_PHASE:-FULL}"
AP_EVENT="${AP_EVENT:-wall}"
case "$AP_PHASE" in
  P0) START_PAT="burst mode rect\[$W0X"; STOP_PAT="wave TERRAIN complete wall=[0-9]+ms rect\[$W0X" ;;
  P1) START_PAT="wave TERRAIN complete wall=[0-9]+ms rect\[$W0X"; STOP_PAT="waves2\] .*rect\[$W0X.*waves=\[TERRAIN" ;;
  # cont-223: P2 = FEATURES wave complete -> waves2 summary (FULL advance).
  P2) START_PAT="wave FEATURES complete wall=[0-9]+ms rect\[$W0X"; STOP_PAT="waves2\] .*rect\[$W0X.*waves=\[TERRAIN" ;;
  *)  START_PAT="burst mode rect\[$W0X"; STOP_PAT="waves2\] .*rect\[$W0X.*waves=\[TERRAIN" ;;
esac
AP_EXTRA="${AP_EXTRA:-}"
[ "$AP_EVENT" = "wall" ] && { grep -q -- "--threads" <<<"$AP_EXTRA" || AP_EXTRA="$AP_EXTRA --threads"; }

rm -f "${SRV_DIR:-/home/z/my-project/server263}/run.out"
echo "=== ap leg $TAG phase=$AP_PHASE event=$AP_EVENT ($(date -u +%FT%TZ)) ===" | tee "bench/bench_${TAG}.txt"
bash scripts/e2e_honest_window.sh 2>&1 | tee -a "bench/bench_${TAG}.txt" &
BENCH_PID=$!

PIDFILE="${SRV_DIR:-/home/z/my-project/server263}/server.pid"
ARMED=0
for i in $(seq 1 1800); do
  if [ "$ARMED" = "0" ]; then
    if grep -qE "$START_PAT" "${SRV_DIR:-/home/z/my-project/server263}/run.out" 2>/dev/null && [ -s "$PIDFILE" ]; then
      SPID=$(cat "$PIDFILE")
      "$AP" start -e "$AP_EVENT" -i "${AP_INT:-2ms}" -F 16 $AP_EXTRA "$SPID" >/tmp/ap_start.log 2>&1 \
        || "$AP" start -i "${AP_INT:-2ms}" -F 16 $AP_EXTRA "$SPID" >>/tmp/ap_start.log 2>&1
      ARMED=1
      echo "--- asprof armed ($AP_PHASE) on pid $SPID ---" | tee -a "bench/bench_${TAG}.txt"
      head -3 /tmp/ap_start.log | tee -a "bench/bench_${TAG}.txt"
    fi
  else
    if grep -qE "$STOP_PAT" "${SRV_DIR:-/home/z/my-project/server263}/run.out" 2>/dev/null; then
      SPID=$(cat "$PIDFILE")
      "$AP" stop -o collapsed "$SPID" > "reference/ap_${TAG}.txt" 2>/tmp/ap_stop.log
      echo "--- asprof stopped, samples: $(grep -c '' "reference/ap_${TAG}.txt" 2>/dev/null || echo 0) lines ---" | tee -a "bench/bench_${TAG}.txt"
      head -2 /tmp/ap_stop.log | tee -a "bench/bench_${TAG}.txt"
      break
    fi
  fi
  kill -0 "$BENCH_PID" 2>/dev/null || break
  sleep 0.2
done

wait "$BENCH_PID" 2>/dev/null
{
  echo "=== headline $TAG ==="
  grep -aE "window wall:|waves2\] world rect|phase-cpu|Workers\(all\)|asprof" "bench/bench_${TAG}.txt" | tail -12
} | tee -a "bench/bench_${TAG}.txt"
