#!/usr/bin/env bash
# Recovery #27/#28: the sandbox recycle empties registry src/ dirs; the .crate
# archives survive in cache/. Re-extract every missing/empty src package.
set -uo pipefail
export CARGO_HOME=/home/z/my-project/tools/cargo
CACHE="$CARGO_HOME/registry/cache"
SRC="$CARGO_HOME/registry/src"
for crate_dir in "$CACHE"/*/; do
  reg=$(basename "$crate_dir")
  mkdir -p "$SRC/$reg"
  for crate in "$crate_dir"*.crate; do
    [ -e "$crate" ] || continue
    name=$(basename "$crate" .crate)
    dest="$SRC/$reg/$name"
    if [ ! -d "$dest" ] || [ -z "$(ls -A "$dest" 2>/dev/null)" ]; then
      mkdir -p "$dest"
      tar -xzf "$crate" -C "$dest" --strip-components=1 2>/dev/null \
        && echo "extracted $name" || echo "FAILED $name"
    fi
  done
done
echo "--- src now: $(find "$SRC" -maxdepth 2 -mindepth 2 -type d | wc -l) packages ---"
