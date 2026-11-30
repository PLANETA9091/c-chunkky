package com.planeta.crussty;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Per-chunk decoration stats for the native deco driver (DecoDriver.populate).
 * Mirrors GenStats: ring buffer of the last N chunk wall durations + phase
 * breakdown counters. Thread-safe — populate runs on Paper worker threads.
 *
 * Phase split of one chunk wall:
 *   plan   — regionBiomes (3x3 union) + decoChunkPlan JNI
 *   struct — runStructures (vanilla placeInChunk over the region)
 *   run    — decoRunFeature JNI wall (native expansion + ALL level upcalls)
 *   apply  — the Java op-apply loop (applyOp -> reg.setBlock)
 *   upcalls counted per method (they live INSIDE the run phase).
 * CRUS_DECO_NOUPCALL=1 dummies the upcalls (native-only floor measurement —
 * deco output is garbage, timings are honest).
 */
public final class DecoStats {

    private static final int RING = 4096;
    private static final long[] NANOS = new long[RING];
    // wouldSurvive histogram (CRUS_SURVIVE_HIST=1): state -> {count, trueCount}
    static final java.util.concurrent.ConcurrentHashMap<String, long[]> SURVIVE_HIST
            = new java.util.concurrent.ConcurrentHashMap<>();
    // below-block name -> count (the environment the rules must classify)
    static final java.util.concurrent.ConcurrentHashMap<String, long[]> SURVIVE_BELOW_HIST
            = new java.util.concurrent.ConcurrentHashMap<>();

    static void surviveSample(String state, boolean ok, String below) {
        SURVIVE_HIST.computeIfAbsent(state, k -> new long[2])[0]++;
        if (ok) {
            SURVIVE_HIST.get(state)[1]++;
        }
        SURVIVE_BELOW_HIST.computeIfAbsent(below, k -> new long[2])[0]++;
    }
    private static final AtomicLong COUNT = new AtomicLong();
    private static final AtomicLong TOTAL = new AtomicLong();

    static final AtomicLong PLAN_TOTAL = new AtomicLong();
    static final AtomicLong STRUCT_TOTAL = new AtomicLong();
    static final AtomicLong RUN_TOTAL = new AtomicLong();
    static final AtomicLong APPLY_TOTAL = new AtomicLong();
    static final AtomicLong OPS_TOTAL = new AtomicLong();
    static final AtomicLong FEATURES_TOTAL = new AtomicLong();
    static final AtomicLong DELEGATE_TOTAL = new AtomicLong();
    static final AtomicLong DELEGATE_COUNT = new AtomicLong();
    /** cont-161: populate() calls skipped by the margin od-skip lane. */
    static final AtomicLong SKIP_COUNT = new AtomicLong();
    /** cont-163 window-2 deco cache: replayed chunks / cache misses / ops + apply wall. */
    static final AtomicLong REPLAY_COUNT = new AtomicLong();
    static final AtomicLong REPLAY_MISS = new AtomicLong();
    static final AtomicLong REPLAY_OPS = new AtomicLong();
    static final AtomicLong REPLAY_APPLY = new AtomicLong();
    /** delegate placed-name -> count (dynamic delegate census; reset per dump) */
    static final java.util.concurrent.ConcurrentHashMap<String, Long> DELEGATE_NAMES
            = new java.util.concurrent.ConcurrentHashMap<>();
    /** cont-77: run-phase per-placed-feature split (name -> [nanos, runs]) —
     * the run=13.29ms/chunk mass is a monolith today; this names the
     * features that eat it (top-12 in the snapshot). */
    static final java.util.concurrent.ConcurrentHashMap<String, long[]> RUN_BY_NAME
            = new java.util.concurrent.ConcurrentHashMap<>();
    /** plan-phase split: the regionBiomes Java wall (palette walk) */
    static final AtomicLong PLAN_BIOMES = new AtomicLong();
    /** struct-phase split: startsForStructure vs placeInChunk walls */
    static final AtomicLong STRUCT_STARTS_NS = new AtomicLong();
    static final AtomicLong STRUCT_PLACE_NS = new AtomicLong();
    /** cont-58: struct-phase residual hunters. FINDING (dpttb7/8): the four
     * inner timers cover ~55% of STRUCT_TOTAL; the rest is the ~12/window
     * ReportedException margin chunks ("Exception generating new chunk") —
     * inner timers skip their addAndGet on the throw path while FUNC catches
     * the full wall (~20ms each). The struct mass is therefore ~half phantom
     * for the measured window (means polluted, center p50 unaffected). */
    static final AtomicLong STRUCT_GATE_NS = new AtomicLong();
    static final AtomicLong STRUCT_SETUP_NS = new AtomicLong();
    static final AtomicLong STRUCT_LOOP_NS = new AtomicLong();
    static final AtomicLong STRUCT_FUNC_NS = new AtomicLong();
    static final AtomicLong STRUCT_ITER = new AtomicLong();
    static final AtomicLong STRUCT_START_CALLS = new AtomicLong();

    // upcall counters (Java side; they measure the JNI traffic, not the time)
    static final AtomicLong UP_HEIGHT = new AtomicLong();
    /** height upcalls by ty (WG=0/2, FINAL=1/3/4/5) — the native-split decision data */
    static final AtomicLong[] UP_H_TY = new AtomicLong[] {
            new AtomicLong(), new AtomicLong(), new AtomicLong(),
            new AtomicLong(), new AtomicLong(), new AtomicLong()
    };
    /** region-snapshot section loads (decoSnapSection JNI) + nanos + HM handshakes */
    static final AtomicLong SNAP_SECTIONS = new AtomicLong();
    static final AtomicLong SNAP_SECTION_NS = new AtomicLong();
    static final AtomicLong SNAP_HM = new AtomicLong();
    /** individual sections built across snap calls (batch = up to 3 each) */
    static final AtomicLong SNAP_SECTION_BLOCKS = new AtomicLong();
    static final AtomicLong UP_STATE_IS = new AtomicLong();
    static final AtomicLong UP_FLUID_IS = new AtomicLong();
    static final AtomicLong UP_IS_AIR = new AtomicLong();
    static final AtomicLong UP_FREEZE = new AtomicLong();
    /** cont-162: freezeChecksBatch java wall (inside the native run phase). */
    static final AtomicLong FREEZE_TOTAL = new AtomicLong();
    static final AtomicLong FREEZE_CALLS = new AtomicLong();
    static final AtomicLong UP_CAN_SURVIVE = new AtomicLong();
    static final AtomicLong UP_OTHER = new AtomicLong();
    static final AtomicLong BIOMECHK_LOG = new AtomicLong();
    /** cont139 (S1): batched-lane crossing counters — batch calls / runs
     *  expanded inside them (snapshot tail: batch=Calls/Runs; the per-chunk
     *  decoRunFeature-crossing count collapses to ~batches). */
    static final AtomicLong S1_BATCHES = new AtomicLong();
    static final AtomicLong S1_BATCH_RUNS = new AtomicLong();

    private DecoStats() {
    }

    static void reset() {
        COUNT.set(0);
        TOTAL.set(0);
        PLAN_TOTAL.set(0);
        STRUCT_TOTAL.set(0);
        RUN_TOTAL.set(0);
        APPLY_TOTAL.set(0);
        OPS_TOTAL.set(0);
        FEATURES_TOTAL.set(0);
        DELEGATE_TOTAL.set(0);
        DELEGATE_COUNT.set(0);
        SKIP_COUNT.set(0);
        REPLAY_COUNT.set(0);
        REPLAY_MISS.set(0);
        REPLAY_OPS.set(0);
        REPLAY_APPLY.set(0);
        DELEGATE_NAMES.clear();
        RUN_BY_NAME.clear();
        PLAN_BIOMES.set(0);
        UP_HEIGHT.set(0);
        for (AtomicLong a : UP_H_TY) {
            a.set(0);
        }
        SNAP_SECTIONS.set(0);
        SNAP_SECTION_NS.set(0);
        SNAP_HM.set(0);
        SNAP_SECTION_BLOCKS.set(0);
        UP_STATE_IS.set(0);
        UP_FLUID_IS.set(0);
        UP_IS_AIR.set(0);
        UP_CAN_SURVIVE.set(0);
        UP_OTHER.set(0);
        BIOMECHK_LOG.set(0);
        STRUCT_STARTS_NS.set(0);
        STRUCT_PLACE_NS.set(0);
        STRUCT_GATE_NS.set(0);
        STRUCT_SETUP_NS.set(0);
        STRUCT_LOOP_NS.set(0);
        STRUCT_FUNC_NS.set(0);
        STRUCT_ITER.set(0);
        STRUCT_START_CALLS.set(0);
        S1_BATCHES.set(0);
        S1_BATCH_RUNS.set(0);
        java.util.Arrays.fill(NANOS, 0L);
    }

    static void recordChunk(long nanos) {
        long i = COUNT.getAndIncrement();
        NANOS[(int) (i % RING)] = nanos;
        TOTAL.addAndGet(nanos);
    }

    /** Human-readable stats over the ring buffer (crusgenstats tail). */
    static String snapshot() {
        long n = Math.min(COUNT.get(), RING);
        if (n == 0) {
            return "deco: no chunks decorated yet";
        }
        long[] copy = new long[(int) n];
        System.arraycopy(NANOS, 0, copy, 0, (int) n);
        java.util.Arrays.sort(copy);
        long pmin = copy[0];
        long p50 = copy[(int) (n / 2)];
        long p99 = copy[(int) Math.min(n - 1, (long) (n * 0.99))];
        long cnt = Math.max(1, COUNT.get());
        long upcalls = UP_HEIGHT.get() + UP_STATE_IS.get() + UP_FLUID_IS.get()
                + UP_IS_AIR.get() + UP_CAN_SURVIVE.get() + UP_OTHER.get() + UP_FREEZE.get();
        return String.format(
                "native deco stage: chunks=%d  mean=%.1fus  min=%.1fus  p50=%.1fus  p99=%.1fus  max=%.1fus"
                        + "  [plan=%.2fms struct=%.2fms run=%.2fms apply=%.2fms deleg=%.2fms]"
                        + "  ops=%d features=%d delegate=%d skip=%d"
                        + "  upcalls=%d (h=%d stateis=%d fluidis=%d isair=%d survive=%d other=%d)",
                COUNT.get(),
                (TOTAL.get() / (double) cnt) / 1000.0,
                pmin / 1000.0, p50 / 1000.0, p99 / 1000.0,
                copy[(int) (n - 1)] / 1000.0,
                PLAN_TOTAL.get() / (double) cnt / 1e6,
                STRUCT_TOTAL.get() / (double) cnt / 1e6,
                RUN_TOTAL.get() / (double) cnt / 1e6,
                APPLY_TOTAL.get() / (double) cnt / 1e6,
                DELEGATE_TOTAL.get() / (double) cnt / 1e6,
                OPS_TOTAL.get(), FEATURES_TOTAL.get(),
                DELEGATE_COUNT.get(),
                SKIP_COUNT.get(),
                upcalls, UP_HEIGHT.get(), UP_STATE_IS.get(), UP_FLUID_IS.get(),
                UP_IS_AIR.get(), UP_CAN_SURVIVE.get(), UP_OTHER.get())
                .concat(String.format(" freeze=%.2fms/%d batch=%.0fus snap-sec=%d/%.2fms blocks=%d snap-hm=%d planbio=%.2fms",
                FREEZE_TOTAL.get() / 1e6, FREEZE_CALLS.get(),
                FREEZE_CALLS.get() > 0 ? FREEZE_TOTAL.get() / (double) FREEZE_CALLS.get() / 1000.0 : 0.0,
                SNAP_SECTIONS.get(), SNAP_SECTION_NS.get() / 1e6,
                SNAP_SECTION_BLOCKS.get(), SNAP_HM.get(),
                PLAN_BIOMES.get() / 1e6))
                .concat(String.format(" batch=%d/%d",
                S1_BATCHES.get(), S1_BATCH_RUNS.get()))
                .concat(String.format(" | [struct-split] starts=%.2fms place=%.2fms"
                        + " [gate=%.2fms setup=%.2fms loop=%.2fms func=%.2fms iters=%d startCalls=%d]",
                STRUCT_STARTS_NS.get() / 1e6, STRUCT_PLACE_NS.get() / 1e6,
                STRUCT_GATE_NS.get() / 1e6, STRUCT_SETUP_NS.get() / 1e6,
                STRUCT_LOOP_NS.get() / 1e6, STRUCT_FUNC_NS.get() / 1e6,
                STRUCT_ITER.get(), STRUCT_START_CALLS.get()))
                .concat(runTop());
    }

    /** Top-12 placed features by accumulated decoRunFeature wall. */
    private static String runTop() {
        if (RUN_BY_NAME.isEmpty()) {
            return "";
        }
        var list = new java.util.ArrayList<>(RUN_BY_NAME.entrySet());
        list.sort((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]));
        StringBuilder sb = new StringBuilder(" | [run-top]");
        for (int i = 0; i < Math.min(12, list.size()); i++) {
            var e = list.get(i);
            sb.append(String.format(" %s=%.2fms(%d)",
                    e.getKey(), e.getValue()[0] / 1e6, e.getValue()[1]));
        }
        return sb.toString();
    }

    /** top-24 delegate placed names (dynamic census tail). */
    static String delegateNames() {
        if (DELEGATE_NAMES.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" | [deleg-names]");
        DELEGATE_NAMES.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue(), a.getValue()))
                .limit(24)
                .forEach(e -> sb.append(' ').append(e.getKey())
                        .append('=').append(e.getValue()));
        return sb.toString();
    }

    /** wouldSurvive histogram tail (top 12 each), CRUS_SURVIVE_HIST=1. */
    static String surviveHist() {
        if (SURVIVE_HIST.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" | [survive-hist]");
        SURVIVE_HIST.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
                .limit(12)
                .forEach(e -> sb.append(' ').append(e.getKey()).append('=')
                        .append(e.getValue()[0]).append('/').append(e.getValue()[1]));
        sb.append(" | [survive-below]");
        SURVIVE_BELOW_HIST.entrySet().stream()
                .sorted((a, b) -> Long.compare(b.getValue()[0], a.getValue()[0]))
                .limit(16)
                .forEach(e -> sb.append(' ').append(e.getKey()).append('=').append(e.getValue()[0]));
        return sb.toString();
    }

    /** height ty histogram tail. */
    static String hTyHist() {
        long total = 0;
        for (AtomicLong a : UP_H_TY) {
            total += a.get();
        }
        if (total == 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder(" | [h-ty]");
        for (int i = 0; i < UP_H_TY.length; i++) {
            sb.append(i == 0 ? "" : " ").append(i).append('=').append(UP_H_TY[i].get());
        }
        return sb.toString();
    }
}
