#!/bin/bash
# Toolchain env for the c-faster campaign sandbox (post-recycle: no symlinks allowed)
export RUSTUP_HOME=/home/z/my-project/tools/rustup
export CARGO_HOME=/home/z/my-project/tools/cargo
export TC_LIB=/home/z/my-project/tools/rustup/toolchains/stable-x86_64-unknown-linux-gnu/lib
export LD_LIBRARY_PATH=$TC_LIB:$LD_LIBRARY_PATH
export PATH=/home/z/my-project/tools/cargo/bin:/home/z/my-project/tools/jdk-25.0.5.1+2/bin:$PATH
export JAVA_HOME=/home/z/my-project/tools/jdk-25.0.5.1+2
