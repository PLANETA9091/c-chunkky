#!/usr/bin/env bash
# plugin/agent/build.sh — build CrusstyAgent.jar (the runtime Java editor).
# Needs a JDK 25 javac (JAVAC env or PATH). Output: plugin/CrusstyAgent.jar.
# The agent ships NO patches by default; patches ride CRUS_AGENT_PATCHES and
# must be verdict-neutral by construction (parity gates re-verify every leg).
set -euo pipefail
cd "$(dirname "$0")"
JAVAC="${JAVAC:-$(command -v javac || true)}"
if [ -z "$JAVAC" ]; then
  JAVAC="$(ls /home/z/tools/jdk-*/bin/javac 2>/dev/null | sort | tail -1 || true)"
fi
if [ -z "$JAVAC" ]; then
  echo "no javac found (set JAVAC=...)" >&2
  exit 1
fi
echo "using javac: $JAVAC"
rm -rf classes
mkdir -p classes
SRCS=$(find src -name '*.java')
"$JAVAC" -encoding UTF-8 -d classes $SRCS

# manifest: premain + dynamic attach + redefine capability
mkdir -p mf
cat > mf/manifest.txt <<'MF'
Manifest-Version: 1.0
Premain-Class: com.planeta.crussty.agent.CrusstyAgent
Agent-Class: com.planeta.crussty.agent.CrusstyAgent
Can-Redefine-Classes: true
Can-Retransform-Classes: true
MF

mkdir -p resources/crussty/patches
jar cfm CrusstyAgent.jar mf/manifest.txt -C classes . -C resources .
echo "--- CrusstyAgent.jar built ($(md5sum CrusstyAgent.jar | cut -d' ' -f1)) ---"
