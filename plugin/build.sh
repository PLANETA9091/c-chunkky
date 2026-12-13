#!/usr/bin/env bash
# Build CrusstyGen plugin jar. Requires JDK 25 (PATH javac or /home/z/tools/jdk-*)
# and a Paper 26.3 paper-api jar (probe/libs path or the server263 libraries glob).
set -euo pipefail
cd "$(dirname "$0")"
SRV_DIR="${SRV_DIR:-../server263}"
API_JAR="${API_JAR:-$(find ../server263/libraries/io/papermc/paper/paper-api -name 'paper-api-*.jar' 2>/dev/null | sort | tail -1 || true)}"
# fallback: any pre-placed paper-api jar (fresh envs before the server bootstrap);
# the name is build-pinned (paper-api-26.3.build.<N>-stable.jar) — resolve by glob
if [ ! -f "$API_JAR" ]; then
  API_JAR="$(find "$SRV_DIR/libraries/io/papermc/paper/paper-api" -name 'paper-api-*.jar' 2>/dev/null | sort | tail -1 || true)"
fi
# Fresh-clone fallback (e.g. the CRUSSTY e2e module build): the API jar only
# exists after a Paper 26.3 bootstrap + patchonly extraction. When nothing is
# staged, run exactly what the CI plugin job does as two workflow steps —
# harness/bootstrap_server.sh (paperclip download, idempotent) then
# -Dpaperclip.patchonly=true extraction — and re-resolve. Needs a JDK
# matching Paper 26.3 on the PATH (25); a JRE-only PATH fails loudly here.
if [ ! -f "$API_JAR" ]; then
  if [ ! -f "$SRV_DIR/paper.jar" ]; then
    bash ../harness/bootstrap_server.sh 222
  fi
  if [ ! -d "$SRV_DIR/libraries/io/papermc/paper/paper-api" ]; then
    ( cd "$SRV_DIR" && java -Dpaperclip.patchonly=true -jar paper.jar )
  fi
  API_JAR="$(find "$SRV_DIR/libraries/io/papermc/paper/paper-api" -name 'paper-api-*.jar' 2>/dev/null | sort | tail -1 || true)"
fi
LIBS="$(ls ../probe/libs/*.jar 2>/dev/null | tr '\n' ':')"
# paper-api 26.3 signatures reference guava (Multimap) — pulled from the
# server runtime libraries when present.
GUAVA_JAR="$(find "$SRV_DIR/libraries" -name 'guava-*.jar' 2>/dev/null | head -1 || true)"
[ -n "$GUAVA_JAR" ] && LIBS="${LIBS}${GUAVA_JAR}:"
[ -f "$API_JAR" ] || { echo "missing $API_JAR"; exit 1; }
JAVAC="${JAVAC:-$(command -v javac || true)}"
if [ -z "$JAVAC" ]; then
  # `|| true` guards against set -e -o pipefail killing the script when the
  # glob matches nothing (fresh sandbox without /home/z/tools/jdk-*).
  JAVAC="$(ls /home/z/tools/jdk-*/bin/javac 2>/dev/null | sort | tail -1 || true)"
fi
if [ -z "$JAVAC" ]; then
  # No launcher binaries (JRE-only sandbox): the jdk.compiler module exposes
  # the same entrypoints via `java -m module/mainclass`.
  JAVAC="java -m jdk.compiler/com.sun.tools.javac.Main"
fi
# Multi-word launchers ("java -m ...") must word-split into a command array.
read -ra JAVAC_CMD <<< "$JAVAC"
if [ "${JAVAC_CMD[0]}" = "java" ]; then
  JAR_CMD=(java -m jdk.jartool/sun.tools.jar.Main)
else
  JAR_CMD=("$(dirname "${JAVAC_CMD[0]}")/jar")
fi
echo "using javac: ${JAVAC_CMD[*]}"
rm -rf classes
mkdir -p classes
# Main sources (paper-api only)
SRCS_MAIN=$(find src -name '*.java' ! -name 'DelegDump.java' ! -name 'BiomeSwap.java' ! -name 'SurfaceSetup.java' ! -name 'DecoDriver.java' ! -name 'CarverDriver.java' ! -name 'NativeBiomeSource.java' ! -name 'OreHook.java' ! -name 'CrusstyOreFeature.java' ! -name 'LightDivert.java' ! -name 'RingsWarmup.java' ! -name 'SyncGen.java' ! -name 'CoverStage.java')
"${JAVAC_CMD[@]}" -encoding UTF-8 -cp "$API_JAR:$LIBS" -d classes $SRCS_MAIN

# NMS companions (BiomeSwap and friends) need the mojmap paper jar —
# present only after harness/bootstrap_server.sh (CI integration job). When
# absent the plugin still builds and runs with vanilla Java biomes.
SERVER_JAR="${SERVER_JAR:-$SRV_DIR/versions/26.3/paper-26.3.jar}"
# SERVER_JAR may be a colon-joined multi-entry classpath (layered 26.3 layout:
# versions patch jar + vanilla mojang jar); -f cannot test a joined string.
SERVER_JAR_EXISTS=1
IFS=: read -ra SERVER_JAR_PARTS <<< "$SERVER_JAR"
for p in "${SERVER_JAR_PARTS[@]}"; do
  [ -f "$p" ] || { SERVER_JAR_EXISTS=0; break; }
done
if [ "$SERVER_JAR_EXISTS" = "1" ]; then
  echo "compiling NMS biome companions against $SERVER_JAR"
  MOJANG_LIBS="$(find "$SRV_DIR/libraries/com/mojang" "$SRV_DIR/libraries/it" -name '*.jar' 2>/dev/null | tr '\n' ':')"
  # 26.3 NMS classes carry jspecify/jetbrains annotations — javac needs them
  # on the classpath or it dies with CompletionFailure.
  ANNOT_LIBS="$(find "$SRV_DIR/libraries" -name 'jspecify*.jar' -o -name 'annotations-*.jar' 2>/dev/null | tr '\n' ':')"
  MOJANG_LIBS="${MOJANG_LIBS}${ANNOT_LIBS}"
  "${JAVAC_CMD[@]}" -encoding UTF-8 -cp "classes:$SERVER_JAR:$API_JAR:$LIBS:$MOJANG_LIBS" -d classes \
    src/com/planeta/crussty/BiomeSwap.java src/com/planeta/crussty/SurfaceSetup.java src/com/planeta/crussty/DecoDriver.java src/com/planeta/crussty/CarverDriver.java src/com/planeta/crussty/NativeBiomeSource.java src/com/planeta/crussty/OreHook.java src/com/planeta/crussty/CrusstyOreFeature.java src/com/planeta/crussty/LightDivert.java src/com/planeta/crussty/RingsWarmup.java src/com/planeta/crussty/SyncGen.java src/com/planeta/crussty/CoverStage.java src/com/planeta/crussty/DelegDump.java
else
  echo "no server jar — NMS biome companions skipped (vanilla Java biomes)"
fi
cp resources/plugin.yml classes/
# mojmap-mapped NMS references (BiomeSwap) — without this
# manifest marker Paper's plugin remapper treats the bytecode as spigot-mapped
# and garbles the NMS interface calls (NoSuchMethodError at runtime).
cat > classes/MANIFEST.MF << 'MF'
Manifest-Version: 1.0
paperweight-mappings-namespace: mojang

MF
"${JAR_CMD[@]}" --create --file CrusstyGen.jar --manifest classes/MANIFEST.MF -C classes .
echo "--- md5 (deploy hygiene: record in server/deployed.md5) ---"
md5sum CrusstyGen.jar
