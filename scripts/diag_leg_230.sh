#!/usr/bin/env bash
# diag_leg_230.sh — cont-230 DIAG leg (single, not ABAB): the canon so
# (e3f84196 = cont-229 KEPT) + the passive ctx-build counters (so 8c913934)
# + CRUS_PROF=1 window-scoped SIGPROF.
# Question: the cont-229 window histogram prices ~18% (~46ms) of asset/
# stack decode (build_deco_ctx_src + load_with_assets + st_str + decode_*)
# INSIDE the measured window. The ctxb_since counters name the exact ctor.
set -uo pipefail
REPO=/home/z/my-project/c-faster
cd "$REPO"
source scripts/env.sh
DIAG=/home/z/my-project/so230_diag

export SG=4 PW=1 WR=0 POOL=0 NT=1 BB=1 PK263=1 PKFT=1 SAVE=1 WN=23 \
       XPOOL=4 FT263=1 PUMP=2 DM=1600 DL=4 WARM_ARM=2 CPUPROBE=1 BENCH_PROBE=1 \
       CPROF=1 CPROF_OUT=/home/z/my-project/prof230.samples \
       SRV_DIR=/home/z/my-project/server263 \
       JVM_FLAGS_ADD="-XX:TieredStopAtLevel=1 -XX:AOTCache=/home/z/my-project/tools/gen8.aot"

rm -f /home/z/my-project/prof230.samples
echo "=== diag leg (so=$(md5sum "$DIAG/libcrussty_chunkgen.so" | cut -c1-8)) ($(date -u +%FT%TZ)) ==="
SO_DIR="$DIAG" bash scripts/e2e_honest_window.sh > bench/bench_cont230_diag.txt 2>&1
echo "--- honest window + stats:"
grep -E "honest window|window wall:|window arm metric" bench/bench_cont230_diag.txt | tail -3
grep -oE "ctxb_since\[[^]]*\]" bench/bench_cont230_diag.txt | tail -2
grep -oE "ctxb\[[^]]*\]" bench/bench_cont230_diag.txt | tail -2
grep -oE "END=[0-9.]+ms/[0-9]+/[0-9]+/cpu=[0-9.]+ms" bench/bench_cont230_diag.txt | tail -1
grep -oE "deco_tail=[0-9]+ms" bench/bench_cont230_diag.txt | tail -1
grep -oE "run=[0-9.]+ms" bench/bench_cont230_diag.txt | tail -1
grep -oE "upcalls=[0-9]+" bench/bench_cont230_diag.txt | tail -1
echo "=== cont-230 diag leg complete ==="
