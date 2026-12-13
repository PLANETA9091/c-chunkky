#!/usr/bin/env bash
# fix_jdk_deb_conf.sh — materialize the Debian openjdk-25 conf/* symlinks
# (recreated from the cont-178 recipe after a sandbox recycle lost the
# session-local original; sandbox forbids symlinks + has no /etc targets).
# Steps:
#  1. merge the jre deb tree over the jdk tree (bin/java lives in the JRE deb)
#  2. replace every conf/* symlink with a real copy of its /etc extract file
#  3. same for any other dangling symlink into /etc (security, cacerts)
#  4. install the system java cacerts into lib/security (TLS for paperclip)
set -euo pipefail
JDK=/home/z/my-project/tools/jdk-25.0.5.1+2
DL=/home/z/dl/deb
JRE_TREE="$DL/xjre/usr/lib/jvm/java-25-openjdk-amd64"
ETC="$DL/xjre/etc/java-25-openjdk"

# 1) merge jre over jdk (no symlinks copied as-is; we handle them below)
cp -a "$JRE_TREE"/. "$JDK"/ 2>/dev/null || true

# 2+3) materialize dangling symlinks that point into /etc
fixed=0
while IFS= read -r -d '' link; do
  target=$(readlink "$link")
  case "$target" in
    /etc/*)
      src="$DL/xjre$target"
      if [ -f "$src" ]; then
        rm -f "$link"
        cp "$src" "$link"
        fixed=$((fixed+1))
      else
        echo "MISSING /etc extract for: $link -> $target" >&2
      fi
      ;;
    /etc/ssl/certs/java/cacerts)
      if [ -f /etc/ssl/certs/java/cacerts ]; then
        rm -f "$link"; cp /etc/ssl/certs/java/cacerts "$link"; fixed=$((fixed+1))
      fi
      ;;
  esac
done < <(find "$JDK/conf" "$JDK/lib/security" -type l -print0 2>/dev/null)
echo "materialized $fixed symlinks"

# 4) cacerts fallback
if [ -L "$JDK/lib/security/cacerts" ] || [ ! -f "$JDK/lib/security/cacerts" ]; then
  if [ -f /etc/ssl/certs/java/cacerts ]; then
    rm -f "$JDK/lib/security/cacerts"
    cp /etc/ssl/certs/java/cacerts "$JDK/lib/security/cacerts"
    echo "cacerts installed from system"
  fi
fi
# no symlinks may remain anywhere in the JDK tree (sandbox rule)
find "$JDK" -type l -exec sh -c 't=$(readlink "$1"); case "$t" in /etc/*) rm -f "$1";; esac' _ {} \; 2>/dev/null || true
"$JDK/bin/java" -version 2>&1 | head -2
