#!/usr/bin/env bash
# jstack_watch.sh — cont-195 idle diagnosis: poll run.out for the window arm
# ("burst mode"), then burst-sample the JVM worker stacks during the measured
# window. Output: /tmp/js195/NNN.txt (35 samples @250ms).
set -uo pipefail
SRV=/home/z/my-project/server263
JAVA_BIN=/home/z/my-project/tools/jdk-25.0.5.1+2/bin
mkdir -p /tmp/js195; rm -f /tmp/js195/*.txt
cd "$SRV"
# wait for the arm line
for i in $(seq 1 3000); do
  grep -aq "waves2] burst mode" run.out 2>/dev/null && break
  sleep 0.5
done
echo "ARMED at $(date -u +%H:%M:%S.%N)"
for n in $(seq -w 1 35); do
  "$JAVA_BIN/jstack" "$(cat server.pid)" > "/tmp/js195/$n.txt" 2>/dev/null || true
  sleep 0.25
done
echo "SAMPLES DONE at $(date -u +%H:%M:%S.%N)"
