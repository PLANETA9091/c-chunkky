#!/usr/bin/env bash
# ap_window.sh <tag> — canon honest leg + async-profiler CPU attach during the
# measured window. Trigger = the [waves2] burst-mode arm line in run.out;
# stop = the [waves2] summary line. Output: reference/ap_<tag>.txt (collapsed).
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
TAG="${1:?usage: ap_window.sh <tag>}"
AP=/tmp/async-profiler-4.6-linux-x64/bin/asprof
[ -x "$AP" ] || { echo "missing $AP" >&2; exit 1; }
mkdir -p bench reference

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=1 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       SRV_DIR="$REPO/server263" \
       SO_DIR="${SO_DIR:-$REPO/native/target/relfast}" \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1"

rm -f "$REPO/server263/run.out"
echo "=== ap leg $TAG ($(date -u +%FT%TZ)) ===" | tee "bench/bench_${TAG}.txt"
bash scripts/e2e_honest_window.sh 2>&1 | tee -a "bench/bench_${TAG}.txt" &
BENCH_PID=$!

# tail run.out for the arm marker
PIDFILE="$REPO/server263/server.pid"
ARMED=0
for i in $(seq 1 900); do
  if [ "$ARMED" = "0" ]; then
    if grep -q "burst mode: all 4 ticket layers" "$REPO/server263/run.out" 2>/dev/null && [ -s "$PIDFILE" ]; then
      SPID=$(cat "$PIDFILE")
      # cont-208 A11: AP_EVENT switch — "itimer" (default, CPU-flavor) or
      # "wall" (per-thread wall clock, samples blocked threads too; pass
      # --threads via AP_EXTRA).
      AP_EVENT="${AP_EVENT:-itimer}"
      AP_EXTRA="${AP_EXTRA:-}"
      "$AP" start -e "$AP_EVENT" -i "${AP_INT:-2ms}" -F 16 $AP_EXTRA "$SPID" >/tmp/ap_start.log 2>&1 \
        || "$AP" start -i "${AP_INT:-2ms}" -F 16 $AP_EXTRA "$SPID" >>/tmp/ap_start.log 2>&1
      ARMED=1
      echo "--- asprof armed on pid $SPID ---" | tee -a "bench/bench_${TAG}.txt"
      cat /tmp/ap_start.log | tee -a "bench/bench_${TAG}.txt" | head -3
    fi
  else
    if grep -q "waves=\[TERRAIN" "$REPO/server263/run.out" 2>/dev/null; then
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
  grep -aE "window wall:|waves2\] world rect|Workers\(all\)|asprof" "bench/bench_${TAG}.txt" | tail -10
} | tee -a "bench/bench_${TAG}.txt"
