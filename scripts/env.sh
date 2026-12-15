#!/bin/bash
# Toolchain env for the c-faster campaign sandbox (post-recycle: no symlinks allowed)
export RUSTUP_HOME=/home/z/my-project/tools/rustup
export CARGO_HOME=/home/z/my-project/tools/cargo
export TC_LIB=/home/z/my-project/tools/rustup/toolchains/stable-x86_64-unknown-linux-gnu/lib
export LD_LIBRARY_PATH="${TC_LIB}:${LD_LIBRARY_PATH:-}"
export PATH=/home/z/my-project/tools/cargo/bin:/home/z/my-project/tools/jdk-25.0.5.1+2/bin:$PATH
export JAVA_HOME=/home/z/my-project/tools/jdk-25.0.5.1+2
# recycle resilience: cargo/bin proxies may be wiped; restore from toolchain bin (no symlinks)
TC_BIN=/home/z/my-project/tools/rustup/toolchains/stable-x86_64-unknown-linux-gnu/bin
mkdir -p /home/z/my-project/tools/cargo/bin
for b in cargo rustc rustdoc; do
  [ -x "/home/z/my-project/tools/cargo/bin/$b" ] || cp "$TC_BIN/$b" /home/z/my-project/tools/cargo/bin/ 2>/dev/null
done
