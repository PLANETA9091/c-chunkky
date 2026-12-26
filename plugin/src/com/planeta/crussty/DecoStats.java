package com.planeta.crussty;

import java.util.ArrayList;
import java.util.Map;
import java.util.Arrays;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class DecoStats {
   private static final int RING = 4096;
   private static final long[] NANOS = new long[4096];
   static final ConcurrentHashMap<String, long[]> SURVIVE_HIST = new ConcurrentHashMap<>();
   static final ConcurrentHashMap<String, long[]> SURVIVE_BELOW_HIST = new ConcurrentHashMap<>();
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
   static final ConcurrentHashMap<String, Long> DELEGATE_NAMES = new ConcurrentHashMap<>();
   static final ConcurrentHashMap<String, long[]> RUN_BY_NAME = new ConcurrentHashMap<>();
   static final AtomicLong PLAN_BIOMES = new AtomicLong();
   static final AtomicLong STRUCT_STARTS_NS = new AtomicLong();
   static final AtomicLong STRUCT_PLACE_NS = new AtomicLong();
   static final AtomicLong STRUCT_GATE_NS = new AtomicLong();
   static final AtomicLong STRUCT_SETUP_NS = new AtomicLong();
   static final AtomicLong STRUCT_LOOP_NS = new AtomicLong();
   static final AtomicLong STRUCT_FUNC_NS = new AtomicLong();
   // cont-179: the un-attributed func tail (func - gate - setup - loop) was 3.2s/484
   // on the cont-178 base leg; PRE covers init+random+sectionpos (between the gate
   // and the setup timer), CATCH covers the failure-log path.
   static final AtomicLong STRUCT_PRE_NS = new AtomicLong();
   static final AtomicLong STRUCT_CATCH_NS = new AtomicLong();
   static final AtomicLong STRUCT_PRE_N = new AtomicLong();
   // cont-181: abort-fill split — placeInChunk calls that throw (ghost
   // residue of cont-179 FINDING #7): separate wall timer + count, rethrow
   // preserves vanilla semantics exactly.
   static final AtomicLong STRUCT_PLACE_ABORT_NS = new AtomicLong();
   static final AtomicLong STRUCT_ABORT_N = new AtomicLong();
   // cont-181: fast-fail counters — the skip decisions (parity-exact zero
   // placement) and the verify-mode mismatches.
   static final AtomicLong STRUCT_FF_N = new AtomicLong();
   static final AtomicLong STRUCT_FF_MISMATCH = new AtomicLong();
   static final AtomicLong STRUCT_ITER = new AtomicLong();
   static final AtomicLong STRUCT_START_CALLS = new AtomicLong();
   static final AtomicLong UP_HEIGHT = new AtomicLong();
   static final AtomicLong[] UP_H_TY = new AtomicLong[]{
      new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong(), new AtomicLong()
   };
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
   // cont-175: wall spent BLOCKED in decoAcquire (ctx pool wait, runs before
   // the JNI call — outside recordChunk/run walls). If this is large while
   // [batch-t] native runs= is small, the deco pipeline is ctx-starved; if
   // small, the wave wall is scheduling/delivery rhythm.
   static final AtomicLong ACQ_TOTAL = new AtomicLong();
   static final AtomicLong ACQ_CALLS = new AtomicLong();
   static final AtomicLong UP_CAN_SURVIVE = new AtomicLong();
   static final AtomicLong UP_OTHER = new AtomicLong();
   // cont-210 A16 diag: biomeHasFeature share of UP_OTHER (the rest = per-cell
   // flag queries isReplaceable/isSolid/hasSturdyFace). Print-only, no parity.
   static final AtomicLong UP_BIOFT = new AtomicLong();
   // cont-208 A11 diag: per-bridge-method WALL (nanoTime deltas, lane-thread
   // wall including every lock wait the body blocks on). The counted upcall
   // totals (UP_*) cover only the counted subset — tagIs/nameIsSolid/stateName/
   // stateFull are uncounted; these NS counters give the honest wall split of
   // the whole bridge surface.
   static final AtomicLong UP_TAG_NS = new AtomicLong();
   static final AtomicLong UP_SOLID_NS = new AtomicLong();
   static final AtomicLong UP_SURVIVE_NS = new AtomicLong();
   static final AtomicLong UP_BIOME_NS = new AtomicLong();
   static final AtomicLong UP_FLAGQ_NS = new AtomicLong();
   static final AtomicLong UP_NAME_NS = new AtomicLong();
   static final AtomicLong BIOMECHK_LOG = new AtomicLong();
   // cont-213: deco FIFO queue diag — job executions (owner drain + steals)
   // and the owner poll-wait wall (parkNanos loops while the job is queued
   // behind others / mid-run on another worker). Print-only, no parity.
   static final AtomicLong Q_EXEC_N = new AtomicLong();
   static final AtomicLong Q_WAIT_NS = new AtomicLong();
   static final AtomicLong S1_BATCHES = new AtomicLong();
   static final AtomicLong S1_BATCH_RUNS = new AtomicLong();
   // cont-233 phase 1: apply-path class attribution. Plain per-op LOCALS in the
   // drain loop, batch-end atomic adds here (NO per-op atomics — the cont-184/
   // 231 contended-counter lesson; 8 adds/batch x 676 batches = 5.4k RMW/window,
   // sub-noise). Spans (nanotime per op, ~25ns x 1.49M = ~75ms window overhead)
   // are taken ONLY under CRUS_APPLY_PROF=1 diagnostic legs — canon legs carry
   // zero spans and the gate is read once as a static final boolean.
   static final AtomicLong AP_FAST_N = new AtomicLong();
   static final AtomicLong AP_FAST_OUT_N = new AtomicLong();
   static final AtomicLong AP_SLOW_N = new AtomicLong();
   static final AtomicLong AP_MARK_N = new AtomicLong();
   static final AtomicLong AP_REC_N = new AtomicLong();
   static final AtomicLong AP_FAST_NS = new AtomicLong();
   static final AtomicLong AP_SLOW_NS = new AtomicLong();
   static final AtomicLong AP_MARK_NS = new AtomicLong();
   static final boolean APPLY_PROF = "1".equals(System.getenv("CRUS_APPLY_PROF"));
   // cont-233 ceiling probe: skip the fast-path section.setBlockState entirely
   // (diagnostic legs only — parity-breaking, never deployed; isolates the
   // exact wall of the fast apply chain as the surgery's EV bound).
   static final boolean APPLY_SKIP = "1".equals(System.getenv("CRUS_APPLY_SKIP"));
   // cont-235 phase 1: populate-phase attribution (diag-only, CRUS_POP_DIAG=1).
   // The cont-234 CI=1 parity break (200 treatment diffs, rect border only)
   // showed skip=60->0: the deco skip gate is windowRect-gated, so populate
   // calls that fire BEFORE the crusgenstats window arm (staging pyramid
   // drain) run UNskipped. These counters split populate calls by arm-state
   // x skip decision. ~256 calls/leg, diag-gated — per-call atomics stay off
   // the canon path.
   static final AtomicLong POP_PREARM_N = new AtomicLong();
   static final AtomicLong POP_POSTARM_N = new AtomicLong();
   static final AtomicLong POP_SKIP_PREARM_N = new AtomicLong();
   static final AtomicLong POP_SKIP_POSTARM_N = new AtomicLong();
   static final boolean POP_DIAG = "1".equals(System.getenv("CRUS_POP_DIAG"));
   // cont-235 phase 1c: snap-stream diag — CRUS_SNAP_DIAG=<path>. One append-only
   // timeline file per leg, RESET-PROOF (the cont-234 popdiag lesson: counters
   // die at crusgenstats reset, the pre-arm span becomes invisible). Lines:
   //   stage <ns> rect[x,z,n]        — CoverStage staging dispatch
   //   arm <ns> rect[x,z,n]          — GenStats.window
   //   pop <ns> cx cz armed skip     — DecoDriver.populate
   //   run <ns> cx cz                — deco run start (per chunk)
   //   snap <ns> sx sy sz len h      — decoSnapSection0 payload (crc32)
   // All writes are best-effort (throwaway diag — a failed open disables the
   // stream for the leg, never the gen).
   static final String DIAG_PATH = System.getenv("CRUS_SNAP_DIAG");
   static final Object DIAG_LOCK = new Object();
   static volatile java.io.PrintWriter DIAG_OUT;
   static volatile boolean DIAG_DEAD;
   static final long DIAG_T0 = System.nanoTime();

   static void diagLine(String var0) {
      if (DIAG_PATH == null || DIAG_PATH.isEmpty() || DIAG_DEAD) {
         return;
      }
      synchronized (DIAG_LOCK) {
         try {
            if (DIAG_OUT == null) {
               DIAG_OUT = new java.io.PrintWriter(new java.io.BufferedWriter(new java.io.FileWriter(DIAG_PATH, true)), true);
            }
            DIAG_OUT.println((System.nanoTime() - DIAG_T0) + " " + var0);
         } catch (Throwable var1) {
            DIAG_DEAD = true;
         }
      }
   }

   // cont-175: per-boundary-kind batch wall (RUN_TOTAL split by the batch's
   // stop reason: 0=END, 1=DELEGATE, 2=FREEZE, 3=FULL, 4=panic). The old
   // RUN_BY_NAME attribution divides each batch wall evenly over its runs
   // (batchWall/n), so the boundary-led call's whole wall lands under its
   // FIRST feature's name — cont-174's "freeze_top_layer=3.4ms/ch" readout
   // carried the freeze-led CALL wall (incl. the expensive runs after it),
   // not the freeze feature cost. KIND wall/calls/runs give the honest
   // per-call economics: wall(kind)/calls(kind) vs wall(END)/calls(END).
   static final java.util.concurrent.ConcurrentHashMap<Integer, long[]> BATCH_BY_KIND = new java.util.concurrent.ConcurrentHashMap<>();

   static void surviveSample(String var0, boolean var1, String var2) {
      SURVIVE_HIST.computeIfAbsent(var0, var0x -> new long[2])[0]++;
      if (var1) {
         SURVIVE_HIST.get(var0)[1]++;
      }

      SURVIVE_BELOW_HIST.computeIfAbsent(var2, var0x -> new long[2])[0]++;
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
      // cont-175: FREEZE_*/UP_FREEZE were never zeroed here (cumulative
      // across resets — same class of window-scope bug as the native
      // MT_ROW4 counters); ACQ_* added with the decoAcquire timer.
      FREEZE_TOTAL.set(0L);
      FREEZE_CALLS.set(0L);
      ACQ_TOTAL.set(0L);
      ACQ_CALLS.set(0L);
      Q_EXEC_N.set(0L);
      Q_WAIT_NS.set(0L);

      for (AtomicLong var3 : UP_H_TY) {
         var3.set(0L);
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

   static void recordChunk(long var0) {
      long var2 = COUNT.getAndIncrement();
      NANOS[(int)(var2 % 4096L)] = var0;
      TOTAL.addAndGet(var0);
   }

   static String snapshot() {
      long var0 = Math.min(COUNT.get(), 4096L);
      if (var0 == 0L) {
         return "deco: no chunks decorated yet";
      } else {
         long[] var2 = new long[(int)var0];
         System.arraycopy(NANOS, 0, var2, 0, (int)var0);
         Arrays.sort(var2);
         long var3 = var2[0];
         long var5 = var2[(int)(var0 / 2L)];
         long var7 = var2[(int)Math.min(var0 - 1L, (long)(var0 * 0.99))];
         long var9 = Math.max(1L, COUNT.get());
         long var11 = UP_HEIGHT.get() + UP_STATE_IS.get() + UP_FLUID_IS.get() + UP_IS_AIR.get() + UP_CAN_SURVIVE.get() + UP_OTHER.get() + UP_FREEZE.get();
         return String.format(
               "native deco stage: chunks=%d  mean=%.1fus  min=%.1fus  p50=%.1fus  p99=%.1fus  max=%.1fus  [plan=%.2fms struct=%.2fms run=%.2fms apply=%.2fms deleg=%.2fms]  ops=%d features=%d delegate=%d skip=%d  popdiag[pre=%d post=%d skipPre=%d skipPost=%d]  upcalls=%d (h=%d stateis=%d fluidis=%d isair=%d survive=%d other=%d bioft=%d)",
               COUNT.get(),
               (double)TOTAL.get() / var9 / 1000.0,
               var3 / 1000.0,
               var5 / 1000.0,
               var7 / 1000.0,
               var2[(int)(var0 - 1L)] / 1000.0,
               (double)PLAN_TOTAL.get() / var9 / 1000000.0,
               (double)STRUCT_TOTAL.get() / var9 / 1000000.0,
               (double)RUN_TOTAL.get() / var9 / 1000000.0,
               (double)APPLY_TOTAL.get() / var9 / 1000000.0,
               (double)DELEGATE_TOTAL.get() / var9 / 1000000.0,
               OPS_TOTAL.get(),
               FEATURES_TOTAL.get(),
               DELEGATE_COUNT.get(),
               SKIP_COUNT.get(),
               POP_PREARM_N.get(),
               POP_POSTARM_N.get(),
               POP_SKIP_PREARM_N.get(),
               POP_SKIP_POSTARM_N.get(),
               var11,
               UP_HEIGHT.get(),
               UP_STATE_IS.get(),
               UP_FLUID_IS.get(),
               UP_IS_AIR.get(),
               UP_CAN_SURVIVE.get(),
               UP_OTHER.get(),
               UP_BIOFT.get()
            )
            .concat(
               String.format(
                  " freeze=%.2fms/%d batch=%.0fus acq=%.2fms/%d snap-sec=%d/%.2fms blocks=%d snap-hm=%d planbio=%.2fms",
                  FREEZE_TOTAL.get() / 1000000.0,
                  FREEZE_CALLS.get(),
                  FREEZE_CALLS.get() > 0L ? (double)FREEZE_TOTAL.get() / FREEZE_CALLS.get() / 1000.0 : 0.0,
                  ACQ_TOTAL.get() / 1000000.0,
                  ACQ_CALLS.get(),
                  SNAP_SECTIONS.get(),
                  SNAP_SECTION_NS.get() / 1000000.0,
                  SNAP_SECTION_BLOCKS.get(),
                  SNAP_HM.get(),
                  PLAN_BIOMES.get() / 1000000.0
               )
            )
            .concat(
               String.format(
                  " ucw[tag=%.2fms solid=%.2fms surv=%.2fms biome=%.2fms flagq=%.2fms name=%.2fms]",
                  UP_TAG_NS.get() / 1000000.0,
                  UP_SOLID_NS.get() / 1000000.0,
                  UP_SURVIVE_NS.get() / 1000000.0,
                  UP_BIOME_NS.get() / 1000000.0,
                  UP_FLAGQ_NS.get() / 1000000.0,
                  UP_NAME_NS.get() / 1000000.0
               )
            )
            .concat(String.format(" batch=%d/%d", S1_BATCHES.get(), S1_BATCH_RUNS.get()))
            .concat(
               String.format(
                  " | [apply-prof] fast=%d fastOut=%d slow=%d mark=%d rec=%d (fast=%.1fms slow=%.1fms mark=%.1fms)",
                  AP_FAST_N.get(),
                  AP_FAST_OUT_N.get(),
                  AP_SLOW_N.get(),
                  AP_MARK_N.get(),
                  AP_REC_N.get(),
                  AP_FAST_NS.get() / 1000000.0,
                  AP_SLOW_NS.get() / 1000000.0,
                  AP_MARK_NS.get() / 1000000.0
               )
            )
            .concat(
               String.format(
                  " | [deco-q] exec=%d wait=%.2fms",
                  Q_EXEC_N.get(),
                  Q_WAIT_NS.get() / 1000000.0
               )
            )
            .concat(
               String.format(
                  " | [struct-split] starts=%.2fms place=%.2fms [gate=%.2fms setup=%.2fms pre=%.2fms/%d catch=%.2fms loop=%.2fms func=%.2fms iters=%d startCalls=%d]",
                  STRUCT_STARTS_NS.get() / 1000000.0,
                  STRUCT_PLACE_NS.get() / 1000000.0,
                  STRUCT_GATE_NS.get() / 1000000.0,
                  STRUCT_SETUP_NS.get() / 1000000.0,
                  STRUCT_PRE_NS.get() / 1000000.0,
                  STRUCT_PRE_N.get(),
                  STRUCT_CATCH_NS.get() / 1000000.0,
                  STRUCT_LOOP_NS.get() / 1000000.0,
                  STRUCT_FUNC_NS.get() / 1000000.0,
                  STRUCT_ITER.get(),
                  STRUCT_START_CALLS.get()
               )
            )
            .concat(
               String.format(
                  " | [struct-abort] n=%d wall=%.2fms ff=%d mism=%d",
                  STRUCT_ABORT_N.get(),
                  STRUCT_PLACE_ABORT_NS.get() / 1000000.0,
                  STRUCT_FF_N.get(),
                  STRUCT_FF_MISMATCH.get()
               )
            )
            .concat(runTop());
      }
   }

   private static String runTop() {
      if (RUN_BY_NAME.isEmpty()) {
         return "";
      } else {
         ArrayList<Map.Entry<String, long[]>> var0 = new ArrayList<>(RUN_BY_NAME.entrySet());
         var0.sort((var0x, var1x) -> Long.compare(var1x.getValue()[0], var0x.getValue()[0]));
         StringBuilder var1 = new StringBuilder(" | [run-top]");

         for (int var2 = 0; var2 < Math.min(12, var0.size()); var2++) {
            Map.Entry<String, long[]> var3 = var0.get(var2);
            var1.append(String.format(" %s=%.2fms(%d)", var3.getKey(), var3.getValue()[0] / 1000000.0, var3.getValue()[1]));
         }

         var1.append(batchKinds());
         return var1.toString();
      }
   }

   // cont-175: per-kind batch call economics (wall in ms / calls / runs).
   // kind 0 END = full-plan calls; kind 2 FREEZE = the calls that START at a
   // freeze_top_layer boundary (the "freeze-led" calls whose wall the old
   // run-top averaged under the freeze feature's name).
   static String batchKinds() {
      if (BATCH_BY_KIND.isEmpty()) {
         return "";
      }
      String[] names = {"END", "DELEG", "FREEZE", "FULL", "PANIC"};
      StringBuilder s = new StringBuilder(" | [batch-kind]");
      for (int k = 0; k <= 4; k++) {
         long[] v = BATCH_BY_KIND.get(k);
         if (v == null) {
            continue;
         }
         // cont-207 BDIAG: slot 3 = honest thread-CPU (ThreadMXBean) of the
         // same calls — wall/CPU split per batch kind
         s.append(String.format(" %s=%.1fms/%d/%d/cpu=%.1fms", names[k], v[0] / 1000000.0, v[1], v[2], v.length > 3 ? v[3] / 1000000.0 : 0.0));
      }
      return s.toString();
   }

   static String delegateNames() {
      if (DELEGATE_NAMES.isEmpty()) {
         return "";
      } else {
         StringBuilder var0 = new StringBuilder(" | [deleg-names]");
         DELEGATE_NAMES.entrySet()
            .stream()
            .sorted((var0x, var1) -> Long.compare(var1.getValue(), var0x.getValue()))
            .limit(24L)
            .forEach(var1 -> var0.append(' ').append(var1.getKey()).append('=').append(var1.getValue()));
         return var0.toString();
      }
   }

   static String surviveHist() {
      if (SURVIVE_HIST.isEmpty()) {
         return "";
      } else {
         StringBuilder var0 = new StringBuilder(" | [survive-hist]");
         SURVIVE_HIST.entrySet()
            .stream()
            .sorted((var0x, var1) -> Long.compare(var1.getValue()[0], var0x.getValue()[0]))
            .limit(12L)
            .forEach(var1 -> var0.append(' ').append(var1.getKey()).append('=').append(var1.getValue()[0]).append('/').append(var1.getValue()[1]));
         var0.append(" | [survive-below]");
         SURVIVE_BELOW_HIST.entrySet()
            .stream()
            .sorted((var0x, var1) -> Long.compare(var1.getValue()[0], var0x.getValue()[0]))
            .limit(16L)
            .forEach(var1 -> var0.append(' ').append(var1.getKey()).append('=').append(var1.getValue()[0]));
         return var0.toString();
      }
   }

   static String hTyHist() {
      long var0 = 0L;

      for (AtomicLong var5 : UP_H_TY) {
         var0 += var5.get();
      }

      if (var0 == 0L) {
         return "";
      } else {
         StringBuilder var6 = new StringBuilder(" | [h-ty]");

         for (int var7 = 0; var7 < UP_H_TY.length; var7++) {
            var6.append(var7 == 0 ? "" : " ").append(var7).append('=').append(UP_H_TY[var7].get());
         }

         return var6.toString();
      }
   }
}
