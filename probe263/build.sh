#!/usr/bin/env bash
# Build CrusstyProbe263.jar against the 26.3 paper-api (bukkit API only).
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
cd "$ROOT"
SRV_DIR="${SRV_DIR:-server263}"
# paper-api jar name is build-pinned (26.3.build.<N>-stable) — resolve by glob,
# explicit env wins
API_JAR="${API_JAR:-$(find "$SRV_DIR/libraries/io/papermc/paper/paper-api" -name 'paper-api-*.jar' 2>/dev/null | sort | tail -1)}"
JAVAC="${JAVAC:-$(command -v javac || true)}"
[ -z "$JAVAC" ] && JAVAC="$(ls /home/z/tools/jdk-*/bin/javac 2>/dev/null | sort | tail -1 || true)"
[ -z "$JAVAC" ] && JAVAC="java -m jdk.compiler/com.sun.tools.javac.Main"
read -ra JAVAC_CMD <<< "$JAVAC"
if [ "${JAVAC_CMD[0]}" = "java" ]; then
  JAR_CMD=(java -m jdk.jartool/sun.tools.jar.Main)
else
  JAR_CMD=("$(dirname "${JAVAC_CMD[0]}")/jar")
fi
[ -n "$API_JAR" ] && [ -f "$API_JAR" ] || { echo "missing paper-api under $SRV_DIR/libraries"; exit 1; }
ADV="$(find "$SRV_DIR/libraries" -name 'adventure-api*.jar' -o -name 'adventure-key*.jar' -o -name 'examination-api*.jar' -o -name 'bungeecord-chat*.jar' 2>/dev/null | tr '\n' ':')"
# 26.3 paper-api signatures carry jetbrains/jspecify annotations — javac
# needs them on the classpath or it dies with "cannot access NotNull"
ANNOT="$(find "$SRV_DIR/libraries" -name 'jetbrains-annotations*.jar' -o -name 'annotations-*.jar' -o -name 'jspecify*.jar' 2>/dev/null | tr '\n' ':')"
# guava: Material.getItemAttributes returns Multimap — without it javac
# mis-reports "Cannot attach type annotations" (return type unresolvable)
GUAVA="$(find "$SRV_DIR/libraries" -name 'guava-*.jar' 2>/dev/null | head -1)"
# org.jetbrains.annotations (NotNull etc.) is ALWAYS pulled from Maven —
# the extraction's single annot jar is jspecify, which lacks NotNull
# cont-203: --retry --retry-all-errors — CI run 49596661748 died exit 22 on a
# bare -sfL (a single transient maven reset on a busy runner kills the step);
# the jar is a build classpath convenience, a retry is strictly better.
# cont-206 step 2: CI run 49876904451 (a4742602) out-lasted even the 5-retry
# window (~63s of consecutive repo1.maven.org HTTP errors) and the missing
# probe jar cascaded into the e2e step ("missing .../CrusstyProbe263.jar").
# Third fallback = the Google maven-central mirror (same artifact paths,
# different infrastructure) so a full repo1 outage window no longer kills
# the job; the ANNOT var stays empty as the last resort (javac proceeds
# without NotNull — the same degrade the 24.1.0 fallback already implies).
JB="/tmp/jb-annotations.jar"
[ -f "$JB" ] || curl -sfL --retry 5 --retry-all-errors -o "$JB" "https://repo1.maven.org/maven2/org/jetbrains/annotations/26.0.2-1/annotations-26.0.2-1.jar" \
  || curl -sfL --retry 5 --retry-all-errors -o "$JB" "https://maven-central.storage-download.googleapis.com/maven2/org/jetbrains/annotations/26.0.2-1/annotations-26.0.2-1.jar" \
  || curl -sfL --retry 5 --retry-all-errors -o "$JB" "https://repo1.maven.org/maven2/org/jetbrains/annotations/24.1.0/annotations-24.1.0.jar" \
  || true
[ -f "$JB" ] && ANNOT="$JB:$ANNOT"
echo "probe263 classpath: api=$(basename "$API_JAR") adv=$(echo "$ADV" | tr ':' '\n' | grep -c .) annot=$(echo "$ANNOT" | tr ':' '\n' | grep -c .) guava=$(basename "${GUAVA:-none}")"
rm -rf probe263/classes && mkdir -p probe263/classes
"${JAVAC_CMD[@]}" -encoding UTF-8 -cp "$API_JAR:$ADV:$ANNOT:${GUAVA:-}" -d probe263/classes \
  probe263/src/com/planeta/crussty/probe/ProbePlugin.java
cp probe263/resources/plugin.yml probe263/classes/
"${JAR_CMD[@]}" --create --file probe263/CrusstyProbe263.jar -C probe263/classes .
echo "built probe263/CrusstyProbe263.jar"
