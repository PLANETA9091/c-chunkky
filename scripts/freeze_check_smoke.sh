#!/usr/bin/env bash
# cont-172: freeze native-verdict A/B smoke — ONE boot with CRUS_FREEZE_CHECK=1:
# every freeze_top_layer run computes BOTH the native verdicts (snapshot state)
# and the Java bridge batch (live region) and diffs them per column. The gate:
# all [freeze-check] chunks report mismatches=0 with non-trivial ice/snow
# coverage (frozen biomes present in the probed windows).
set -uo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
SRV="${SRV_DIR:-$ROOT/server263}"
PORT="${RCON_PORT:-25576}"
SEED="${SEED:-3257840388504953787}"
SO="${SO_DIR:-$ROOT/native/target/relfast}/libcrussty_chunkgen.so"
N="${N:-24}"
RCON="python3 harness/rcon.py localhost $PORT crussty"
PROBE_JAR="$ROOT/probe263/CrusstyProbe263.jar"

[ -f "$SO" ] || { echo "missing $SO" >&2; exit 1; }
[ -f "$SRV/paper.jar" ] || { echo "missing $SRV/paper.jar" >&2; exit 1; }

stop_server() {
  pkill -9 -f 'java .*-jar paper\.jar' 2>/dev/null || true
  pkill -9 -f 'java .*paper-26\.3' 2>/dev/null || true
  sleep 2
}
stop_server
rm -rf "$SRV/world" "$SRV/world_nether" "$SRV/world_the_end"
cp "$ROOT/plugin/CrusstyGen.jar" "$SRV/plugins/CrusstyGen.jar"
[ -f "$PROBE_JAR" ] && cp "$PROBE_JAR" "$SRV/plugins/"
grep -q "eula=true" "$SRV/eula.txt" 2>/dev/null || echo "eula=true" > "$SRV/eula.txt"
cat > "$SRV/bukkit.yml" <<EOF
worlds:
  world:
    generator: CrusstyGen
EOF
cat > "$SRV/server.properties" <<EOF
level-name=world
level-seed=$SEED
level-type=minecraft\:normal
allow-nether=false
allow-end=false
generate-structures=false
online-mode=false
enable-rcon=true
rcon.port=$PORT
rcon.password=crussty
sync-chunk-writes=false
view-distance=10
simulation-distance=10
spawn-protection=0
max-players=2
enable-command-block=false
motd=crussty freeze-check
EOF
rm -f "$SRV/run.in"; mkfifo "$SRV/run.in"
( sleep 3600 > "$SRV/run.in" ) >/dev/null 2>&1 &
(
  cd "$SRV"
  JAVA_BIN="${JAVA_HOME:-}/bin/java"
  [ -x "$JAVA_BIN" ] || JAVA_BIN="$(command -v java)"
  env CRUS_NATIVE_DECO=1 CRUS_NATIVE_CARVERS=1 CRUS_CARVE_IN_FILL=1 CRUS_BIOME_GRID=1 \
    CRUS_COVER_STAGE=6 CRUS_LIGHT_DIVERT=1 CRUS_DECO_SHARED_POOL=1 CRUS_DIRECT=1 CRUS_PREWARM_ONLY=1 \
    CRUS_DIRECT_RING=1 CRUS_S1_SUBBATCH=1 CRUS_FILL_THREADS=1 CRUS_DECO_CACHE=0 \
    CRUS_FREEZE_CHECK=1 \
    setsid "$JAVA_BIN" -Xms2G -Xmx3G \
    -Djava.library.path="$(dirname "$SO")" \
    -jar paper.jar nogui < run.in > run.out 2>&1 &
  echo $! > server.pid
)
up=0
for i in $(seq 1 60); do
  if grep -q "Done (" "$SRV/run.out" 2>/dev/null; then up=1; break; fi
  sleep 5
done
[ "$up" = "1" ] || { echo "BOOT FAILED"; grep -m 2 -A 12 "Exception" "$SRV/run.out" | head -30; stop_server; exit 1; }
if ! grep -q "providing CrusstyChunkGenerator" "$SRV/run.out"; then
  echo "WIRING FAILED — run.out tail:"; tail -25 "$SRV/run.out"; stop_server; exit 1
fi
echo "boot ok"

# probe windows: spread regions to cover cold biomes (TerraLith snowy bands)
REGS_LIST="${REGS:-16384 16384;-8192 8192;8192 -8192;-16384 -16384}"
IFS=';' read -ra REG_PAIRS <<< "$REGS_LIST"
for reg in "${REG_PAIRS[@]}"; do
  RX="${reg% *}"; RZ="${reg#* }"
  echo "== forceload window at ($RX,$RZ) N=$N =="
  $RCON "forceload add $RX $RZ $((RX + N * 16 - 1)) $((RZ + N * 16 - 1))" >/dev/null
  sleep "${WAIT:-55}"
  $RCON "forceload remove $RX $RZ $((RX + N * 16 - 1)) $((RZ + N * 16 - 1))" >/dev/null
  sleep 3
done
sleep 2
stop_server
cp "$SRV/run.out" /tmp/freeze_check_run.out
echo "--- freeze-check summary ---"
grep -c "\[freeze-check\] chunk" /tmp/freeze_check_run.out || echo "NO FREEZE CHUNKS"
grep "\[freeze-check\] verdict MISMATCH" /tmp/freeze_check_run.out | head -15
awk '/\[freeze-check\] chunk/ {for(i=1;i<=NF;i++){if($i~/mismatches=/){split($i,a,"=");m+=a[2]} if($i~/ice_verdicts=/){split($i,a,"=");iv+=a[2]} if($i~/snow_verdicts=/){split($i,a,"=");sv+=a[2]}}} END {printf "chunks=%d total_mismatches=%d ice=%d snow=%d\n", NR, m, iv, sv}' /tmp/freeze_check_run.out
grep -c "freezeClimates\|climates fetch failed\|climate" /tmp/freeze_check_run.out 2>/dev/null || true
