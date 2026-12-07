#!/usr/bin/env bash
# jdk25_deb_extract.sh — restore the CANONICAL Debian OpenJDK 25.0.5.1+2 without
# root (cont-178 recovery #11). The canonical sandbox JVM was never Temurin: it
# is Debian's openjdk-25 (build 25.0.5.1+2-1-deb13u1-Debian, the "jdk-25.0.5.1+2"
# name in env.sh/harness). Temurin measures equivalent (cont-178 cross-check:
# legacy legs 20.12 vs 20.82 ms/ch — same noise band), so sandbox_recover.sh's
# Temurin stage stays a valid fallback; this script is for the exact match.
# Debian ships conf/* as symlinks into /etc/java-25-openjdk — absent in the
# sandbox (no root, symlinks forbidden) the JVM dies with
# "Error loading java.security file" even though ls shows the file. The script
# dpkg -x's the deb pair and materializes every symlink from the /etc extract.
# Usage: bash harness/jdk25_deb_extract.sh <dl_dir>   (default /home/z/dl/deb)
set -uo pipefail
DL="${1:-/home/z/dl/deb}"
mkdir -p "$DL"
BASE="http://security.debian.org/debian-security/pool/updates/main/o/openjdk-25"
cd "$DL"
for p in openjdk-25-jdk-headless openjdk-25-jre-headless; do
  [ -s "${p}_25.0.5.1+2-1~deb13u1_amd64.deb" ] ||     curl -sfL -O "$BASE/${p}_25.0.5.1+2-1~deb13u1_amd64.deb" || { echo "download failed: $p"; exit 1; }
done
rm -rf "$DL/x" "$DL/xjre"
mkdir -p "$DL/x" "$DL/xjre"
dpkg -x "$DL"/openjdk-25-jdk-headless_*.deb "$DL/x/"
dpkg -x "$DL"/openjdk-25-jre-headless_*.deb "$DL/xjre/"
rm -rf /home/z/my-project/tools/jdk-25.0.5.1+2
cp -a "$DL/x/usr/lib/jvm/java-25-openjdk-amd64" /home/z/my-project/tools/jdk-25.0.5.1+2
echo "extracted to /home/z/my-project/tools/jdk-25.0.5.1+2 — now run scripts/fix_jdk_deb_conf.sh (symlink materialization)"
