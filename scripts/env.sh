#!/bin/bash
# Toolchain env for the c-faster campaign sandbox (post-recycle: no symlinks allowed)
# cont-208 RECOVERY #31: the sandbox recycle wiped the rust-std .rmeta sidecars
# (rlib rmeta-link shadows survived, data lost). rust-std 1.100.1 re-installed
# from the dist tarball into BOTH toolchain dirs. The default toolchain is
# 1.100.1-* (full); rustc must be pinned via RUSTC (the copied binaries in
# tools/cargo/bin resolve sysroot relative to their own location = stubs).
export RUSTUP_HOME=/home/z/my-project/tools/rustup
export CARGO_HOME=/home/z/my-project/tools/cargo
export TC=/home/z/my-project/tools/rustup/toolchains/1.100.1-x86_64-unknown-linux-gnu
export TC_LIB=$TC/lib
export LD_LIBRARY_PATH="${TC_LIB}:${LD_LIBRARY_PATH:-}"
export RUSTC="$TC/bin/rustc"
export PATH=/home/z/my-project/tools/cargo/bin:/home/z/my-project/tools/jdk-25.0.5.1+2/bin:$PATH
export JAVA_HOME=/home/z/my-project/tools/jdk-25.0.5.1+2
# recycle resilience: cargo/bin proxies may be wiped; cargo comes from the
# standalone registry install, rustc NEVER from stable-* (its std sidecars
# were the wiped originals — hardlink shadows only)
mkdir -p /home/z/my-project/tools/cargo/bin
[ -x /home/z/my-project/tools/cargo/bin/cargo ] || echo "FATAL: cargo binary missing" >&2
