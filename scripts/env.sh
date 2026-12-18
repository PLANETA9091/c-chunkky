#!/bin/bash
# Toolchain env for the c-faster campaign sandbox (post-recycle: no symlinks allowed)
# cont-210 RECOVERY #33: the recycle wiped rustup AND the rust-std sidecars again.
# Standalone dist install (rustc+cargo+rust-std 1.100.1 dist tarballs from
# static.rust-lang.org) in tools/tc11001 — no rustup dependency at all.
# JDK 25.0.5.1+2 re-extracted from the local tools tar.
export RUSTUP_HOME=/home/z/my-project/tools/rustup
export CARGO_HOME=/home/z/my-project/tools/cargo
export TC=/home/z/my-project/tools/tc11001
export TC_LIB=$TC/lib
export LD_LIBRARY_PATH="${TC_LIB}:${LD_LIBRARY_PATH:-}"
export RUSTC="$TC/bin/rustc"
export PATH="$TC/bin:/home/z/my-project/tools/jdk-25.0.5.1+2/bin:$PATH"
export JAVA_HOME=/home/z/my-project/tools/jdk-25.0.5.1+2
# recycle resilience: the standalone toolchain must exist with std sidecars
[ -x "$TC/bin/cargo" ] || echo "FATAL: cargo binary missing (tc11001)" >&2
ls "$TC"/lib/rustlib/x86_64-unknown-linux-gnu/lib/libstd-*.rmeta >/dev/null 2>&1 || echo "WARN: rust-std rmeta missing" >&2
