#!/usr/bin/env bash
# cont-201 profile session: boot the relfast .so with the SIGPROF sampler
# (CRUS_PROF=1), warmup 8x8, measured 12x12 window, GRACEFUL stop (the
# sampler flushes at exit — pkill -9 would lose the ring).
#
# Usage: bash scripts/profile_session.sh <tag>
# Outputs: reference/prof_<tag>.txt + CRUS_PROF_OUT (raw RIP samples + maps)
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
SRV=server263
HOST=127.0.0.1 PORT=25576 PASS=crussty
SEED=3257840388504953787
TAG="${1:?usage: profile_session.sh <tag>}"
REPORT="reference/prof_${TAG}.txt"
PROF_OUT="/tmp/crus_prof_${TAG}.samples"
export CRUS_FILL_THREADS=2
export CRUS_ALLOW_PARALLEL=1
export CRUS_PROF=1
export CRUS_NATIVE_DECO=1   # b2 fix: the sampler installs at the first deco batch — no deco, no samples
export CRUS_PROF_OUT="$PROF_OUT"
JAVA=/home/z/my-project/tools/jdk-25.0.5.1+2/bin/java

rcon() {
  python3 harness/rcon.py "$HOST" "$PORT" "$PASS" "$1" 2>/dev/null
}
blockof() { echo $(( $1 * 16 )); }

# --- swap the RELFAST .so into the release path the harness binds -----------
NATIVE_SO="$ROOT/native/target/release/libcrussty_chunkgen.so"
RELFAST_SO="$ROOT/native/target/relfast/libcrussty_chunkgen.so"
[ -f "$RELFAST_SO" ] || { echo "missing $RELFAST_SO (cargo build --profile relfast)" >&2; exit 1; }
[ -f "$NATIVE_SO" ] && cp -n "$NATIVE_SO" "$NATIVE_SO.release.bak" || true
cp "$RELFAST_SO" "$NATIVE_SO"
md5sum "$NATIVE_SO"

# --- props (fresh world, canon seed, rcon) -----------------------------------
bash harness/server263_down.sh >/dev/null 2>&1 || true
pkill -9 -f 'java .*paper' 2>/dev/null || true
sleep 2
rm -rf "$SRV/world" "$SRV/world_nether" "$SRV/world_the_end"
grep -q "eula=true" "$SRV/eula.txt" 2>/dev/null || echo "eula=true" > "$SRV/eula.txt"
sed -i "s/^level-name=.*/level-name=world/; s/^level-seed=.*/level-seed=$SEED/; s/^allow-nether=.*/allow-nether=false/; s/^enable-rcon=.*/enable-rcon=true/; s/^rcon.port=.*/rcon.port=$PORT/; s/^rcon.password=.*/rcon.password=$PASS/; s/^sync-chunk-writes=.*/sync-chunk-writes=false/" "$SRV/server.properties"
printf 'worlds:\n  world:\n    generator: CrusstyGen\n' > "$SRV/bukkit.yml"
mkdir -p "$SRV/plugins" reference
find "$SRV/plugins" -maxdepth 1 -name '*.jar' -delete
cp plugin/CrusstyGen.jar "$SRV/plugins/CrusstyGen.jar"
rm -f "$PROF_OUT"
echo "# prof session $TAG $(date -u +%Y-%m-%dT%H:%M:%SZ)" > "$REPORT"

# --- boot ---------------------------------------------------------------------
bash harness/server263_up.sh
PID="$(cat "$SRV/server.pid")"
echo "boot: waiting for Done (pid $PID)..."
DONE=0
for i in $(seq 1 90); do
  if grep -q 'Done (' "$SRV/run.out" 2>/dev/null; then DONE=1; break; fi
  sleep 2
done
[ "$DONE" = "1" ] || { echo "BOOT FAILED — tail of run.out:"; tail -20 "$SRV/run.out"; exit 1; }
BOOT_END=$(date +%s%3N)
# boot wall from the log (start stamp -> Done line)
grep -E 'Starting minecraft server version|Done \(' "$SRV/run.out" | head -2 > "$REPORT"
sleep 2

rcon_w() {
  local tries=0
  while [ "$tries" -lt 20 ]; do
    if rcon "$1"; then return 0; fi
    tries=$((tries + 1)); sleep 2
  done
  echo "rcon FAILED: $1" >&2; return 3
}

# --- warmup 8x8 @ cx48..55 -----------------------------------------------------
rcon_w "forceload add $(blockof 48) $(blockof 48) $(( $(blockof 55) + 15 )) $(( $(blockof 55) + 15 ))" >/dev/null
WARMED=0
for i in $(seq 1 60); do
  n=$(rcon_w "crusgenstats" | grep -oE 'chunks=[0-9]+' | head -1 | sed 's/chunks=//' || echo 0)
  [ "${n:-0}" -ge 64 ] && { WARMED=1; break; }
  sleep 2
done
echo "warmup: chunks=$n (ok=$WARMED)" >> "$REPORT"
rcon_w "forceload remove all" >/dev/null
sleep 3
rcon_w "crusgenstats reset" >/dev/null

# --- measured window 12x12 @ cx80..91 ------------------------------------------
WIN_T0=$(date +%s%3N)
rcon_w "forceload add $(blockof 80) $(blockof 80) $(( $(blockof 91) + 15 )) $(( $(blockof 91) + 15 ))" >/dev/null
GOT=0
for i in $(seq 1 90); do
  n=$(rcon_w "crusgenstats" | grep -oE 'chunks=[0-9]+' | head -1 | sed 's/chunks=//' || echo 0)
  [ "${n:-0}" -ge 144 ] && { GOT=1; break; }
  sleep 2
done
WIN_T1=$(date +%s%3N)
WIN_MS=$(( WIN_T1 - WIN_T0 ))
echo "window: ${WIN_MS} ms / 144 chunks = $(( WIN_MS / 144 )).$(( WIN_MS * 10 / 144 % 10 )) ms/ch (ok=$GOT, final chunks=$n)" >> "$REPORT"
echo "window: ${WIN_MS} ms / 144 = $(( WIN_MS / 144 )).$(( WIN_MS * 10 / 144 % 10 )) ms/ch"
rcon_w "crusgenstats" >> "$REPORT" 2>/dev/null

# cont-203 b2 fix: the sampler installs at the FIRST DECO BATCH — wait for
# the deco drain before stopping, else the native profile is empty (measured:
# 144 fills done while deco stage chunks=0 -> NO SAMPLES FILE).
DECO_OK=0
for i in $(seq 1 120); do
  d=$(grep -a -m1 -oE "native deco stage: chunks=[0-9]+" "$SRV/run.out" 2>/dev/null | sed 's/.*chunks=//' || echo 0)
  [ "${d:-0}" -ge 144 ] && { DECO_OK=1; break; }
  sleep 2
done
echo "deco drain: chunks=$d (ok=$DECO_OK)" >> "$REPORT"
sleep 8

# --- GRACEFUL stop (atexit flush!) ---------------------------------------------
echo "stop" > "$SRV/run.in" 2>/dev/null || true
for i in $(seq 1 30); do
  kill -0 "$PID" 2>/dev/null || break
  sleep 2
done
pkill -9 -f 'java .*paper' 2>/dev/null || true
sleep 2

# --- sampler artifacts ----------------------------------------------------------
grep "\[c-prof\]" "$SRV/run.out" > "$REPORT.prof" 2>/dev/null || true
if [ -f "$PROF_OUT" ]; then
  SAMPLES=$(grep -vc '^#' "$PROF_OUT" 2>/dev/null || echo 0)
  echo "sampler: $SAMPLES samples -> $PROF_OUT" >> "$REPORT"
  echo "sampler flush log:" >> "$REPORT"
  cat "$REPORT.prof" >> "$REPORT" 2>/dev/null || true
else
  echo "sampler: NO SAMPLES FILE" >> "$REPORT"
fi
cat "$REPORT"
echo "=== done: $REPORT | $PROF_OUT ==="
