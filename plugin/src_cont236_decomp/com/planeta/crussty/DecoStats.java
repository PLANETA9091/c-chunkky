/*
 * Decompiled with CFR 0.152.
 */
package com.planeta.crussty;

import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.Writer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class DecoStats {
    private static final int RING = 4096;
    private static final long[] NANOS = new long[4096];
    static final ConcurrentHashMap<String, long[]> SURVIVE_HIST = new ConcurrentHashMap();
    static final ConcurrentHashMap<String, long[]> SURVIVE_BELOW_HIST = new ConcurrentHashMap();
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
    static final AtomicLong SKIP_COUNT = new AtomicLong();
    static final AtomicLong REPLAY_COUNT = new AtomicLong();
    static final AtomicLong REPLAY_MISS = new AtomicLong();
    static final AtomicLong REPLAY_OPS = new AtomicLong();
    static final AtomicLong REPLAY_APPLY = new AtomicLong();
    static final ConcurrentHashMap<String, Long> DELEGATE_NAMES = new ConcurrentHashMap();
    static final ConcurrentHashMap<String, long[]> RUN_BY_NAME = new ConcurrentHashMap();
    static final AtomicLong PLAN_BIOMES = new AtomicLong();
    static final AtomicLong STRUCT_STARTS_NS = new AtomicLong();
    static final AtomicLong STRUCT_PLACE_NS = new AtomicLong();
    static final AtomicLong STRUCT_GATE_NS = new AtomicLong();
    static final AtomicLong STRUCT_SETUP_NS = new AtomicLong();
    static final AtomicLong STRUCT_LOOP_NS = new AtomicLong();
    static final AtomicLong STRUCT_FUNC_NS = new AtomicLong();
    static final AtomicLong STRUCT_PRE_NS = new AtomicLong();
    static final AtomicLong STRUCT_CATCH_NS = new AtomicLong();
    static final AtomicLong STRUCT_PRE_N = new AtomicLong();
    static final AtomicLong STRUCT_PLACE_ABORT_NS = new AtomicLong();
    static final AtomicLong STRUCT_ABORT_N = new AtomicLong();
    static final AtomicLong STRUCT_FF_N = new AtomicLong();
    static final AtomicLong STRUCT_FF_MISMATCH = new AtomicLong();
    static final AtomicLong STRUCT_ITER = new AtomicLong();
    static final AtomicLong STRUCT_START_CALLS = new AtomicLong();
    static final AtomicLong UP_HEIGHT = new AtomicLong();
    static final AtomicLong[] UP_H_TY = new AtomicLong[]{new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()};
    static final AtomicLong SNAP_SECTIONS = new AtomicLong();
    static final AtomicLong SNAP_SECTION_NS = new AtomicLong();
    static final AtomicLong SNAP_HM = new AtomicLong();
    static final AtomicLong SNAP_SECTION_BLOCKS = new AtomicLong();
    static final AtomicLong UP_STATE_IS = new AtomicLong();
    static final AtomicLong UP_FLUID_IS = new AtomicLong();
    static final AtomicLong UP_IS_AIR = new AtomicLong();
    static final AtomicLong UP_FREEZE = new AtomicLong();
    static final AtomicLong FREEZE_TOTAL = new AtomicLong();
    static final AtomicLong FREEZE_CALLS = new AtomicLong();
    static final AtomicLong ACQ_TOTAL = new AtomicLong();
    static final AtomicLong ACQ_CALLS = new AtomicLong();
    static final AtomicLong UP_CAN_SURVIVE = new AtomicLong();
    static final AtomicLong UP_OTHER = new AtomicLong();
    static final AtomicLong UP_BIOFT = new AtomicLong();
    static final AtomicLong UP_TAG_NS = new AtomicLong();
    static final AtomicLong UP_SOLID_NS = new AtomicLong();
    static final AtomicLong UP_SURVIVE_NS = new AtomicLong();
    static final AtomicLong UP_BIOME_NS = new AtomicLong();
    static final AtomicLong UP_FLAGQ_NS = new AtomicLong();
    static final AtomicLong UP_NAME_NS = new AtomicLong();
    static final AtomicLong BIOMECHK_LOG = new AtomicLong();
    static final AtomicLong Q_EXEC_N = new AtomicLong();
    static final AtomicLong Q_WAIT_NS = new AtomicLong();
    static final AtomicLong S1_BATCHES = new AtomicLong();
    static final AtomicLong S1_BATCH_RUNS = new AtomicLong();
    static final AtomicLong AP_FAST_N = new AtomicLong();
    static final AtomicLong AP_FAST_OUT_N = new AtomicLong();
    static final AtomicLong AP_SLOW_N = new AtomicLong();
    static final AtomicLong AP_MARK_N = new AtomicLong();
    static final AtomicLong AP_REC_N = new AtomicLong();
    static final AtomicLong AP_FAST_NS = new AtomicLong();
    static final AtomicLong AP_SLOW_NS = new AtomicLong();
    static final AtomicLong AP_MARK_NS = new AtomicLong();
    static final boolean APPLY_PROF = "1".equals(System.getenv("CRUS_APPLY_PROF"));
    static final boolean APPLY_SKIP = "1".equals(System.getenv("CRUS_APPLY_SKIP"));
    static final AtomicLong POP_PREARM_N = new AtomicLong();
    static final AtomicLong POP_POSTARM_N = new AtomicLong();
    static final AtomicLong POP_SKIP_PREARM_N = new AtomicLong();
    static final AtomicLong POP_SKIP_POSTARM_N = new AtomicLong();
    static final boolean POP_DIAG = "1".equals(System.getenv("CRUS_POP_DIAG"));
    static final String DIAG_PATH = System.getenv("CRUS_SNAP_DIAG");
    static final Object DIAG_LOCK = new Object();
    static volatile PrintWriter DIAG_OUT;
    static volatile boolean DIAG_DEAD;
    static final long DIAG_T0;
    static final ConcurrentHashMap<Integer, long[]> BATCH_BY_KIND;

    /*
     * WARNING - Removed try catching itself - possible behaviour change.
     */
    static void diagLine(String string) {
        if (DIAG_PATH == null || DIAG_PATH.isEmpty() || DIAG_DEAD) {
            return;
        }
        Object object = DIAG_LOCK;
        synchronized (object) {
            try {
                if (DIAG_OUT == null) {
                    DIAG_OUT = new PrintWriter((Writer)new BufferedWriter(new FileWriter(DIAG_PATH, true)), true);
                }
                DIAG_OUT.println(System.nanoTime() - DIAG_T0 + " " + string);
            }
            catch (Throwable throwable) {
                DIAG_DEAD = true;
            }
        }
    }

    static void surviveSample(String string2, boolean bl, String string3) {
        long[] lArray = SURVIVE_HIST.computeIfAbsent(string2, string -> new long[2]);
        lArray[0] = lArray[0] + 1L;
        if (bl) {
            long[] lArray2 = SURVIVE_HIST.get(string2);
            lArray2[1] = lArray2[1] + 1L;
        }
        long[] lArray3 = SURVIVE_BELOW_HIST.computeIfAbsent(string3, string -> new long[2]);
        lArray3[0] = lArray3[0] + 1L;
    }

    private DecoStats() {
    }

    static void reset() {
        COUNT.set(0L);
        TOTAL.set(0L);
        PLAN_TOTAL.set(0L);
        STRUCT_TOTAL.set(0L);
        RUN_TOTAL.set(0L);
        APPLY_TOTAL.set(0L);
        OPS_TOTAL.set(0L);
        FEATURES_TOTAL.set(0L);
        DELEGATE_TOTAL.set(0L);
        DELEGATE_COUNT.set(0L);
        SKIP_COUNT.set(0L);
        POP_PREARM_N.set(0L);
        POP_POSTARM_N.set(0L);
        POP_SKIP_PREARM_N.set(0L);
        POP_SKIP_POSTARM_N.set(0L);
        REPLAY_COUNT.set(0L);
        REPLAY_MISS.set(0L);
        REPLAY_OPS.set(0L);
        REPLAY_APPLY.set(0L);
        DELEGATE_NAMES.clear();
        RUN_BY_NAME.clear();
        PLAN_BIOMES.set(0L);
        UP_HEIGHT.set(0L);
        FREEZE_TOTAL.set(0L);
        FREEZE_CALLS.set(0L);
        ACQ_TOTAL.set(0L);
        ACQ_CALLS.set(0L);
        Q_EXEC_N.set(0L);
        Q_WAIT_NS.set(0L);
        for (AtomicLong atomicLong : UP_H_TY) {
            atomicLong.set(0L);
        }
        SNAP_SECTIONS.set(0L);
        SNAP_SECTION_NS.set(0L);
        SNAP_HM.set(0L);
        SNAP_SECTION_BLOCKS.set(0L);
        UP_STATE_IS.set(0L);
        UP_FLUID_IS.set(0L);
        UP_IS_AIR.set(0L);
        UP_CAN_SURVIVE.set(0L);
        UP_OTHER.set(0L);
        UP_BIOFT.set(0L);
        UP_TAG_NS.set(0L);
        UP_SOLID_NS.set(0L);
        UP_SURVIVE_NS.set(0L);
        UP_BIOME_NS.set(0L);
        UP_FLAGQ_NS.set(0L);
        UP_NAME_NS.set(0L);
        BIOMECHK_LOG.set(0L);
        STRUCT_STARTS_NS.set(0L);
        STRUCT_PLACE_NS.set(0L);
        STRUCT_GATE_NS.set(0L);
        STRUCT_SETUP_NS.set(0L);
        STRUCT_PRE_NS.set(0L);
        STRUCT_CATCH_NS.set(0L);
        STRUCT_PRE_N.set(0L);
        STRUCT_PLACE_ABORT_NS.set(0L);
        STRUCT_ABORT_N.set(0L);
        STRUCT_FF_N.set(0L);
        STRUCT_FF_MISMATCH.set(0L);
        STRUCT_LOOP_NS.set(0L);
        STRUCT_FUNC_NS.set(0L);
        STRUCT_ITER.set(0L);
        STRUCT_START_CALLS.set(0L);
        S1_BATCHES.set(0L);
        S1_BATCH_RUNS.set(0L);
        BATCH_BY_KIND.clear();
        AP_FAST_N.set(0L);
        AP_FAST_OUT_N.set(0L);
        AP_SLOW_N.set(0L);
        AP_MARK_N.set(0L);
        AP_REC_N.set(0L);
        AP_FAST_NS.set(0L);
        AP_SLOW_NS.set(0L);
        AP_MARK_NS.set(0L);
        Arrays.fill(NANOS, 0L);
    }

    static void recordChunk(long l) {
        long l2 = COUNT.getAndIncrement();
        DecoStats.NANOS[(int)(l2 % 4096L)] = l;
        TOTAL.addAndGet(l);
    }

    static String snapshot() {
        long l = Math.min(COUNT.get(), 4096L);
        if (l == 0L) {
            return "deco: no chunks decorated yet";
        }
        long[] lArray = new long[(int)l];
        System.arraycopy(NANOS, 0, lArray, 0, (int)l);
        Arrays.sort(lArray);
        long l2 = lArray[0];
        long l3 = lArray[(int)(l / 2L)];
        long l4 = lArray[(int)Math.min(l - 1L, (long)((double)l * 0.99))];
        long l5 = Math.max(1L, COUNT.get());
        long l6 = UP_HEIGHT.get() + UP_STATE_IS.get() + UP_FLUID_IS.get() + UP_IS_AIR.get() + UP_CAN_SURVIVE.get() + UP_OTHER.get() + UP_FREEZE.get();
        return String.format("native deco stage: chunks=%d  mean=%.1fus  min=%.1fus  p50=%.1fus  p99=%.1fus  max=%.1fus  [plan=%.2fms struct=%.2fms run=%.2fms apply=%.2fms deleg=%.2fms]  ops=%d features=%d delegate=%d skip=%d  popdiag[pre=%d post=%d skipPre=%d skipPost=%d]  upcalls=%d (h=%d stateis=%d fluidis=%d isair=%d survive=%d other=%d bioft=%d)", COUNT.get(), (double)TOTAL.get() / (double)l5 / 1000.0, (double)l2 / 1000.0, (double)l3 / 1000.0, (double)l4 / 1000.0, (double)lArray[(int)(l - 1L)] / 1000.0, (double)PLAN_TOTAL.get() / (double)l5 / 1000000.0, (double)STRUCT_TOTAL.get() / (double)l5 / 1000000.0, (double)RUN_TOTAL.get() / (double)l5 / 1000000.0, (double)APPLY_TOTAL.get() / (double)l5 / 1000000.0, (double)DELEGATE_TOTAL.get() / (double)l5 / 1000000.0, OPS_TOTAL.get(), FEATURES_TOTAL.get(), DELEGATE_COUNT.get(), SKIP_COUNT.get(), POP_PREARM_N.get(), POP_POSTARM_N.get(), POP_SKIP_PREARM_N.get(), POP_SKIP_POSTARM_N.get(), l6, UP_HEIGHT.get(), UP_STATE_IS.get(), UP_FLUID_IS.get(), UP_IS_AIR.get(), UP_CAN_SURVIVE.get(), UP_OTHER.get(), UP_BIOFT.get()).concat(String.format(" freeze=%.2fms/%d batch=%.0fus acq=%.2fms/%d snap-sec=%d/%.2fms blocks=%d snap-hm=%d planbio=%.2fms", (double)FREEZE_TOTAL.get() / 1000000.0, FREEZE_CALLS.get(), FREEZE_CALLS.get() > 0L ? (double)FREEZE_TOTAL.get() / (double)FREEZE_CALLS.get() / 1000.0 : 0.0, (double)ACQ_TOTAL.get() / 1000000.0, ACQ_CALLS.get(), SNAP_SECTIONS.get(), (double)SNAP_SECTION_NS.get() / 1000000.0, SNAP_SECTION_BLOCKS.get(), SNAP_HM.get(), (double)PLAN_BIOMES.get() / 1000000.0)).concat(String.format(" ucw[tag=%.2fms solid=%.2fms surv=%.2fms biome=%.2fms flagq=%.2fms name=%.2fms]", (double)UP_TAG_NS.get() / 1000000.0, (double)UP_SOLID_NS.get() / 1000000.0, (double)UP_SURVIVE_NS.get() / 1000000.0, (double)UP_BIOME_NS.get() / 1000000.0, (double)UP_FLAGQ_NS.get() / 1000000.0, (double)UP_NAME_NS.get() / 1000000.0)).concat(String.format(" batch=%d/%d", S1_BATCHES.get(), S1_BATCH_RUNS.get())).concat(String.format(" | [apply-prof] fast=%d fastOut=%d slow=%d mark=%d rec=%d (fast=%.1fms slow=%.1fms mark=%.1fms)", AP_FAST_N.get(), AP_FAST_OUT_N.get(), AP_SLOW_N.get(), AP_MARK_N.get(), AP_REC_N.get(), (double)AP_FAST_NS.get() / 1000000.0, (double)AP_SLOW_NS.get() / 1000000.0, (double)AP_MARK_NS.get() / 1000000.0)).concat(String.format(" | [deco-q] exec=%d wait=%.2fms", Q_EXEC_N.get(), (double)Q_WAIT_NS.get() / 1000000.0)).concat(String.format(" | [struct-split] starts=%.2fms place=%.2fms [gate=%.2fms setup=%.2fms pre=%.2fms/%d catch=%.2fms loop=%.2fms func=%.2fms iters=%d startCalls=%d]", (double)STRUCT_STARTS_NS.get() / 1000000.0, (double)STRUCT_PLACE_NS.get() / 1000000.0, (double)STRUCT_GATE_NS.get() / 1000000.0, (double)STRUCT_SETUP_NS.get() / 1000000.0, (double)STRUCT_PRE_NS.get() / 1000000.0, STRUCT_PRE_N.get(), (double)STRUCT_CATCH_NS.get() / 1000000.0, (double)STRUCT_LOOP_NS.get() / 1000000.0, (double)STRUCT_FUNC_NS.get() / 1000000.0, STRUCT_ITER.get(), STRUCT_START_CALLS.get())).concat(String.format(" | [struct-abort] n=%d wall=%.2fms ff=%d mism=%d", STRUCT_ABORT_N.get(), (double)STRUCT_PLACE_ABORT_NS.get() / 1000000.0, STRUCT_FF_N.get(), STRUCT_FF_MISMATCH.get())).concat(DecoStats.runTop());
    }

    private static String runTop() {
        if (RUN_BY_NAME.isEmpty()) {
            return "";
        }
        ArrayList<Map.Entry<String, long[]>> arrayList = new ArrayList<Map.Entry<String, long[]>>(RUN_BY_NAME.entrySet());
        arrayList.sort((entry, entry2) -> Long.compare(((long[])entry2.getValue())[0], ((long[])entry.getValue())[0]));
        StringBuilder stringBuilder = new StringBuilder(" | [run-top]");
        for (int i = 0; i < Math.min(12, arrayList.size()); ++i) {
            Map.Entry<String, long[]> entry3 = arrayList.get(i);
            stringBuilder.append(String.format(" %s=%.2fms(%d)", entry3.getKey(), (double)entry3.getValue()[0] / 1000000.0, entry3.getValue()[1]));
        }
        stringBuilder.append(DecoStats.batchKinds());
        return stringBuilder.toString();
    }

    static String batchKinds() {
        if (BATCH_BY_KIND.isEmpty()) {
            return "";
        }
        String[] stringArray = new String[]{"END", "DELEG", "FREEZE", "FULL", "PANIC"};
        StringBuilder stringBuilder = new StringBuilder(" | [batch-kind]");
        for (int i = 0; i <= 4; ++i) {
            long[] lArray = BATCH_BY_KIND.get(i);
            if (lArray == null) continue;
            stringBuilder.append(String.format(" %s=%.1fms/%d/%d/cpu=%.1fms", stringArray[i], (double)lArray[0] / 1000000.0, lArray[1], lArray[2], lArray.length > 3 ? (double)lArray[3] / 1000000.0 : 0.0));
        }
        return stringBuilder.toString();
    }

    static String delegateNames() {
        if (DELEGATE_NAMES.isEmpty()) {
            return "";
        }
        StringBuilder stringBuilder = new StringBuilder(" | [deleg-names]");
        DELEGATE_NAMES.entrySet().stream().sorted((entry, entry2) -> Long.compare((Long)entry2.getValue(), (Long)entry.getValue())).limit(24L).forEach(entry -> stringBuilder.append(' ').append((String)entry.getKey()).append('=').append(entry.getValue()));
        return stringBuilder.toString();
    }

    static String surviveHist() {
        if (SURVIVE_HIST.isEmpty()) {
            return "";
        }
        StringBuilder stringBuilder = new StringBuilder(" | [survive-hist]");
        SURVIVE_HIST.entrySet().stream().sorted((entry, entry2) -> Long.compare(((long[])entry2.getValue())[0], ((long[])entry.getValue())[0])).limit(12L).forEach(entry -> stringBuilder.append(' ').append((String)entry.getKey()).append('=').append(((long[])entry.getValue())[0]).append('/').append(((long[])entry.getValue())[1]));
        stringBuilder.append(" | [survive-below]");
        SURVIVE_BELOW_HIST.entrySet().stream().sorted((entry, entry2) -> Long.compare(((long[])entry2.getValue())[0], ((long[])entry.getValue())[0])).limit(16L).forEach(entry -> stringBuilder.append(' ').append((String)entry.getKey()).append('=').append(((long[])entry.getValue())[0]));
        return stringBuilder.toString();
    }

    static String hTyHist() {
        long l = 0L;
        for (AtomicLong atomicLong : UP_H_TY) {
            l += atomicLong.get();
        }
        if (l == 0L) {
            return "";
        }
        StringBuilder stringBuilder = new StringBuilder(" | [h-ty]");
        for (int i = 0; i < UP_H_TY.length; ++i) {
            stringBuilder.append(i == 0 ? "" : " ").append(i).append('=').append(UP_H_TY[i].get());
        }
        return stringBuilder.toString();
    }

    static {
        DIAG_T0 = System.nanoTime();
        BATCH_BY_KIND = new ConcurrentHashMap();
    }
}

