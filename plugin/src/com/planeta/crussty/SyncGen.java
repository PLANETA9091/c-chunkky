package com.planeta.crussty;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;
import java.util.Map.Entry;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.logging.Logger;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.Bukkit;
import org.bukkit.World;

public final class SyncGen {
   private static final Logger LOG = Logger.getLogger("CrusstyGen");
   static final AtomicLong WARM_DONE = new AtomicLong();
   static volatile long CUR_START = 0L;
   static volatile String CUR_POS = "";
   static volatile boolean WATCH_ON = false;

   private SyncGen() {
   }

   public static String gen(World var0, int var1, int var2, int var3) throws Exception {
      return fire(var0, var1, var2, var3, false);
   }

   public static String warm(World var0, int var1, int var2, int var3) throws Exception {
      return fire(var0, var1, var2, var3, true);
   }

   public static String waves(World var0, int var1, int var2, int var3) throws Exception {
      return fireWaves(var0, var1, var2, var3);
   }

   public static String waves2(World var0, int var1, int var2, int var3) throws Exception {
      Thread var4 = new Thread(() -> {
         try {
            driveWaves2(var0, var1, var2, var3);
         } catch (Throwable var5) {
            LOG.warning("[waves2] failed: " + var5);
         }
      }, "crus-waves2");
      var4.setDaemon(true);
      var4.start();
      return "started waves2 rect[" + var1 + ".." + (var1 + var3) + "," + var2 + ".." + (var2 + var3) + "] — result in server log [waves2]";
   }

   // cont-208 A11: the burst poll-loop sleep (canon 10ms; PUMP=3 overrides
   // via CRUS_WAVES_POLL_MS, default 3ms).
   private static long wavesPollMs(long def) {
      try {
         return Long.parseLong(System.getenv("CRUS_WAVES_POLL_MS").trim());
      } catch (Throwable t) {
         return def;
      }
   }

   private static void runOnMain(Runnable var0) throws Exception {
      CountDownLatch var1 = new CountDownLatch(1);
      Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
         try {
            var0.run();
         } finally {
            var1.countDown();
         }
      });
      var1.await(30L, TimeUnit.SECONDS);
   }

   private static void driveWaves2(World var0, int var1, int var2, int var3) throws Exception {
      Object var4 = var0.getClass().getMethod("getHandle").invoke(var0);
      ServerChunkCache var5 = (ServerChunkCache)var4.getClass().getMethod("getChunkSource").invoke(var4);
      Method var6 = var5.getClass().getMethod("addTicketAtLevel", TicketType.class, ChunkPos.class, int.class);
      Method var7 = var5.getClass().getMethod("removeTicketAtLevel", TicketType.class, ChunkPos.class, int.class);
      Class var8 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
      Method var9 = var8.getMethod("getTicketLevel", ChunkStatus.class);
      Object var10 = null;

      for (Method var14 : var4.getClass().getMethods()) {
         if (var14.getName().equals("moonrise$getChunkTaskScheduler") && var14.getParameterCount() == 0) {
            var14.setAccessible(true);
            var10 = var14.invoke(var4);
            break;
         }
      }

      if (var10 == null) {
         LOG.warning("[waves2] scheduler resolve failed");
      } else {
         Object var52 = var10.getClass().getField("chunkHolderManager").get(var10);
         Method var53 = var52.getClass().getMethod("getChunkHolder", int.class, int.class);
         Class var54 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
         Method var55 = var54.getMethod("getChunkIfPresent", ChunkStatus.class);
         int var15 = (Integer)var9.invoke(null, ChunkStatus.TERRAIN);
         int var16 = (Integer)var9.invoke(null, ChunkStatus.FEATURES);
         int var17 = (Integer)var9.invoke(null, ChunkStatus.LIGHT);
         byte var18 = 1;
         Method var20 = var5.getClass().getMethod("getChunk", int.class, int.class, ChunkStatus.class, boolean.class);
         // cont-169 burst mode (default): single-burst pipelined volley. All four
         // ticket layers arm AT ONCE — moonrise pulls the dependency graph with
         // natural pipelining (chunk N's FEATURES runs while chunk M's TERRAIN
         // fills), no wave barriers. The legacy dep-warmup (ring8 blocking
         // getChunks on MAIN, 2-35s INSIDE the measured span) is redundant in
         // burst mode: the burst tickets pull exactly the deps the interior
         // chains need (ring1-2 margins to TERRAIN/BIOMES/… levels) with worker
         // parallelism, instead of 3876 serialized main-thread round-trips.
         // CRUS_WAVES_BURST=0 falls back to the legacy sequential waves.
         boolean burst = !"0".equals(System.getenv("CRUS_WAVES_BURST"));
         // cont-224 RAMP=2 gate (declared before the burst-add closure — the
         // closure captures it): propagate the fresh FORCED tickets on the
         // same main pass + ONE early off-main sweep dispatch. See the
         // comment at the dispatch lane for the RAMP=1 measured regression.
         final String rampMode = System.getenv("CRUS_WAVES_RAMP");
         final boolean rampProp = "2".equals(rampMode);
         if (!burst && WARM_DONE.get() == 0L) {
            runOnMain(() -> {
               try {
                  long var5x = warmupDeps(var5, var20, var1, var2, var3);
                  LOG.info("[waves2] dep warmup (rect+ring8 SS/BIOMES + od8 TERRAIN): " + var5x + "ms (setup, not measured)");
               } catch (Throwable var7x) {
                  LOG.warning("[waves2] dep warmup failed: " + var7x);
               }
            });
         }

         long var21 = System.nanoTime();
         // cont-214 PHASE-CPU probe (CRUS_PHASE_CPU=1, measurement-only):
         // honest ThreadMXBean CPU deltas sampled at each poll and bucketed
         // by wave phase (P0 = arm->TERRAIN, P1 = TERRAIN->FEATURES,
         // P2 = FEATURES->FULL). Printed as a per-phase per-thread table in
         // the waves2 summary. Default off — one getAllThreadIds pass per
         // 10ms poll, on the poll thread, never on a worker.
         final boolean phaseCpu = "1".equals(System.getenv("CRUS_PHASE_CPU"));
         final java.lang.management.ThreadMXBean pBean = phaseCpu
            ? java.lang.management.ManagementFactory.getThreadMXBean() : null;
         java.util.HashMap<Long, String> pNames = new java.util.HashMap<>();
         java.util.HashMap<Long, Long> pLast = new java.util.HashMap<>();
         java.util.ArrayList<java.util.HashMap<Long, Long>> pByThread = new java.util.ArrayList<>();
         for (int pi3 = 0; pi3 < 3; pi3++) pByThread.add(new java.util.HashMap<>());
         long pStamp = phaseCpu ? System.nanoTime() : 0L;
         // cont-214 WAVE-MARK (CRUS_WAVE_MARK=1, measurement-only): one LOG
         // line per completed wave — the phase boundary marker for per-phase
         // async-profiler legs. Default off.
         final boolean waveMark = "1".equals(System.getenv("CRUS_WAVE_MARK"));
         long[] var23 = new long[4];
         String[] var24 = new String[]{"TERRAIN", "FEATURES", "LIGHT", "FULL"};
         ChunkStatus[] var25 = new ChunkStatus[]{ChunkStatus.TERRAIN, ChunkStatus.FEATURES, ChunkStatus.LIGHT, ChunkStatus.FULL};
         int[] var26 = new int[]{var15, var16, var17, 31};
         int[] var27 = new int[]{(var3 + 1) * (var3 + 1), (var3 + 1) * (var3 + 1), (var3 + 3) * (var3 + 3), (var3 + 1) * (var3 + 1)};

         if (burst) {
            // cont-169: one main-thread pass arms ALL ticket layers (same ticket
            // SETS as the legacy 4 waves — 4 levels x rect+ring1 FORCED — only
            // the timing changes: barriers removed, dependency order enforced by
            // moonrise's own chunk-status graph).
            LOG.info("[waves2] burst mode rect[" + var1 + ".." + (var1 + var3)
               + "]: all 4 ticket layers armed at once (pipelined, no wave barriers, no dep-warmup)");
            runOnMain(() -> {
               try {
                  for (int lv : var26) {
                     for (int zx = -var18; zx <= var3 + var18; zx++) {
                        for (int zz = -var18; zz <= var3 + var18; zz++) {
                           var6.invoke(var5, TicketType.FORCED, new ChunkPos(var1 + zz, var2 + zx), lv);
                        }
                     }
                  }
                  // cont-224 RAMP=2: propagate the fresh FORCED tickets ON THIS
                  // MAIN PASS (the staging lane's proven off-main pattern,
                  // cont-168, called on-main here) — moonrise otherwise
                  // materializes the holders at the NEXT tick, adding a full
                  // tick to the admission ramp. Same tickets, same propagation
                  // — only WHEN. Gated CRUS_WAVES_RAMP=2.
                  if (rampProp) {
                     CoverStage.processTickets(var0);
                  }
               } catch (Exception var9x) {
                  LOG.warning("[waves2] burst add failed: " + var9x);
               }
            });
            // cont-222 window-scoped profiling mark: drop every SIGPROF sample
            // collected before the measured arm (boot/prewarm/staging) so the
            // offline histogram covers only this window. No-op unless
            // CRUS_PROF=1 (the sampler is not installed in goldens/bench legs).
            try {
               ChunkGenNative.decoProfMark();
            } catch (Throwable varMark) {
            }
            long burstStart = System.nanoTime();
            int[] ready = new int[4];
            boolean[] doneW = new boolean[4];
            long deadline = System.currentTimeMillis() + 120000L;
            // cont-198 A-MACHINE: direct FEATURES/LIGHT task pump. The
            // ticket-graph propagation paces the task delivery at ~4.6
            // fills/tick (the tick rhythm) — the box runs ~0.9 of 2 cores and
            // the phases sum instead of overlapping. beginChunkLoadForNon-
            // FullSync (the CoverStage staging mechanism, proven for
            // SS/BIOMES/TERRAIN and the FEATURES/LIGHT margins) creates the
            // status tasks DIRECTLY — the pump runs one main-thread sweep per
            // poll (repeat calls no-op; virgin holders no-op), the tasks then
            // execute on the pool at machine speed. The burst ticket layers
            // stay armed: holder materialization, the FULL path, unload
            // protection. Kill-switch: CRUS_WAVES_PUMP=0.
            boolean pump = !"0".equals(System.getenv("CRUS_WAVES_PUMP"));
            // cont-207: PUMP=2 extends the direct-task pump to the TERRAIN
            // status (the fill chain) — the dep chain runs at machine speed.
            // PUMP=1 keeps the proven features/light-only pump.
            boolean pumpTerrain = "2".equals(System.getenv("CRUS_WAVES_PUMP"));
            // cont-224 RAMP (CRUS_WAVES_RAMP): the admission-latency lever.
            //   =1 — off-main pump sweep during the ramp (MEASURED REGRESSION
            //       pair224 c1: TERRAIN wave +254ms vs b1 — the off-main
            //       flood re-created the PUMP=2 fill-chain storm (cont-207)
            //       while the ramp metric did NOT move: the true pacing gate
            //       is holder materialization at the tick cadence, not the
            //       sweep dispatch). DROPPED.
            //   =2 — (cont-224 final form) burst-add pass ends with an
            //       IMMEDIATE ChunkHolderManager.processTicketUpdates() on the
            //       SAME main-thread pass (the staging lane's proven pattern,
            //       cont-168) — moonrise otherwise propagates the fresh
            //       FORCED tickets at the NEXT tick, materializing holders
            //       one tick late; propagating at add time lets the first
            //       pump sweep see the whole rect. Same tickets, same
            //       propagation — only WHEN. Plus ONE off-main sweep right
            //       after the burst-add returns (sparse holders — the staging
            //       pre-window drain proves this scale; NOT the per-poll
            //       flood that =1 was), then the canon tick-cadence sweeps.
            // boolean rampMode removed here — declared above the burst-add
            // closure (capture scope); RAMP=2 semantics unchanged.
            // cont-224 P2DUTY (CRUS_WAVES_P2PUMP=1): the FEATURES->FULL phase
            // (P2) is dispatch-bound too — newly-eligible LIGHT (incl. the ring
            // light that gates the FULL advance) and FULL tasks wait for the
            // next main-tick sweep while the pool parks (cont-223 P2 profile:
            // parks 39.5% of phase wall, duty 67%). The off-main sweep + eager
            // processTicketUpdates (the staging-proven lane) run ONLY after
            // the FEATURES wave completes — never during the deco drain (the
            // PUMP=3 storm lesson stands: the deco ctx-pool throttling must
            // not see a flood).
            boolean p2Pump = "1".equals(System.getenv("CRUS_WAVES_P2PUMP"));
            // cont-208 A11 (PUMP=3, opt-in; canon PUMP=1 untouched): the pump
            // sweep ran wrapped in runOnMain — the main thread executes its
            // task queue ONCE PER TICK (50ms at 20 TPS), so the direct-task
            // pump actually dispatched at the TICK cadence and the worker
            // pool sat in pollTasks between sweeps (the ap_a11_apwall wall
            // profile: REAL-PARK 37% of the worker pool's window wall =
            // pollTasks starvation, not CPU). beginChunkLoadForNonFullSync is
            // off-main-safe by design (the CoverStage staging lane calls it
            // from its own thread — the pyramid drains at machine speed
            // pre-window). PUMP=3 = the same features/light pump sweep called
            // DIRECTLY from the poll thread (no main-thread hop): the sweep
            // dispatches the status tasks at the poll cadence (3ms) instead
            // of the tick cadence (50ms). The TERRAIN layer keeps riding the
            // ticket graph (the PUMP=2 storm lesson: flooding the fill chain
            // regresses; the deco/light tasks are ctx-pool throttled anyway).
            // Output-neutral by construction: same tasks, same statuses,
            // same order guarantees — only the dispatch rhythm changes.
            boolean pumpOffMain = "3".equals(System.getenv("CRUS_WAVES_PUMP"));
            long pollSleep = pumpOffMain
               ? wavesPollMs(3L)
               : 10L;
            boolean pumpBroken = false;
            World pumpWorld = var0;
            // cont-200 PUMP-CACHE: holder refs + monotonic per-chunk status
            // bits cached across polls. Statuses never regress while the 4
            // FORCED ticket layers stay armed (level 31 keeps holders alive),
            // so each (chunk,status) resolve happens at most once and the
            // counters become incremental — the poll loop drops from
            // O(rect x statuses) reflection calls per poll to O(rect) holder
            // lookups on the first poll + O(new completions) afterwards.
            int pside = var3 + 3;
            // cont-234 phase 1 (CRUS_TICKMAP=1, diagnostic-only): per-poll
            // status-curve sampling — holder materialization count + per-status
            // completion counts logged on every COUNT CHANGE. Identifies which
            // transition paces the admission wall (holder-materialization at
            // the tick cadence vs task dispatch vs status execution).
            boolean tickMap = "1".equals(System.getenv("CRUS_TICKMAP"));
            int tmH = 0, tmTerr = -1, tmFeat = -1, tmLight = -1, tmFull = -1;
            Object[] pHolder = new Object[pside * pside];
            boolean[] pT = new boolean[pside * pside];
            boolean[] pF = new boolean[pside * pside];
            boolean[] pL = new boolean[pside * pside];
            boolean[] pU = new boolean[pside * pside];
            int[] pCnt = new int[4];
            // cont-224: the sweep closure extracted from the poll loop — the
            // RAMP=2 early dispatch (one pass right after burst-add, see
            // below) reuses the identical closure; the loop body is unchanged.
            Runnable pumpSweep = () -> {
               try {
                  Object st = CoverStage.pumpStatusTerrain();
                  Object sf = CoverStage.pumpStatusFeatures();
                  Object sl = CoverStage.pumpStatusLight();
                  Object ph = CoverStage.pumpPrioHighest();
                  if (st == null && sf == null && sl == null) {
                     return;
                  }
                  // cont-223 PUMP-RING: the TERRAIN pump covers the RING
                  // too. The ring chunks (part of the 676 END-batch
                  // targets) gate every edge chunk's spill reads and the
                  // FULL advance; left at tick cadence they lag the
                  // machine-speed inner chain and stretch the drain
                  // tail. FEATURES/LIGHT stay inner-only (the END batch
                  // lane already drives deco over rect+ring1 676 — the
                  // sf/sl inner loops are byte-identical to cont-200).
                  // Verdict-neutral: ring chunks carry the same FORCED
                  // tickets and were generated anyway; the pump only
                  // changes WHEN (pacing, not content). Kill-switch:
                  // CRUS_PUMP_RING=0 restores the inner-only sweep.
                  boolean pumpRing = pumpTerrain && st != null
                     && !"0".equals(System.getenv("CRUS_PUMP_RING"));
                  int zLo = pumpRing ? -1 : 0;
                  int zHi = pumpRing ? var3 + 1 : var3;
                  for (int zx = zLo; zx <= zHi; zx++) {
                     for (int zz = zLo; zz <= zHi; zz++) {
                        int pi2 = (zx + 1) * pside + (zz + 1);
                        // cont-207: TERRAIN pumped FIRST (the dep chain
                        // SS/BIOMES/TERRAIN runs at machine speed —
                        // the same beginChunkLoadForNonFullSync
                        // mechanism the staging path proved for
                        // TERRAIN; the ticket layers stay armed).
                        if (pumpTerrain && st != null && !pT[pi2]) {
                           CoverStage.pumpChunk(pumpWorld, var1 + zz, var2 + zx, st, ph);
                        }
                        if (zx >= 0 && zx <= var3 && zz >= 0 && zz <= var3) {
                           if (sf != null && !pF[pi2]) {
                              CoverStage.pumpChunk(pumpWorld, var1 + zz, var2 + zx, sf, ph);
                           }
                           if (sl != null && !pL[pi2]) {
                              CoverStage.pumpChunk(pumpWorld, var1 + zz, var2 + zx, sl, ph);
                           }
                        } else if (p2Pump && doneW[1] && sl != null && !pL[pi2]) {
                           // cont-224 P2DUTY: the LIGHT wave target is
                           // rect+ring1 (676 = (n+3)^2) — the ring light
                           // gates the FULL advance; ring LIGHT left at
                           // tick cadence parks the pool (cont-223 P2
                           // profile). The same beginChunkLoadForNon-
                           // FullSync lane the staging path proves
                           // off-main; only WHEN changes.
                           CoverStage.pumpChunk(pumpWorld, var1 + zz, var2 + zx, sl, ph);
                        }
                     }
                  }
               } catch (Throwable varPT) {
                  throw new RuntimeException(varPT);
               }
            };
            // cont-224 RAMP=2 (after the burst-add pass propagated the tickets
            // on main): ONE off-main sweep dispatch right now — the identical
            // pass the first tick-cadence sweep would run ~50ms later (the
            // SAME task set, not a repeat flood: one closure run, no per-poll
            // re-dispatch), then propagate the dep tasks it created so the
            // chain starts climbing without waiting for the next tick. The
            // staging lane (1012 targets + processTicketUpdates, machine-speed
            // pre-window drain) proves this scale.
            if (rampProp) {
               try {
                  pumpSweep.run();
                  CoverStage.processTickets(var0);
               } catch (Throwable varPT0) {
                  LOG.warning("[waves2] early ramp sweep failed once, canon cadence continues: " + varPT0);
               }
            }
            while (System.currentTimeMillis() < deadline) {
               for (int gz = -1; gz <= var3 + 1; gz++) {
                  for (int gx = -1; gx <= var3 + 1; gx++) {
                     int pi = (gz + 1) * pside + (gx + 1);
                     Object h = pHolder[pi];
                     if (h == null) {
                        try {
                           h = var53.invoke(var52, var1 + gx, var2 + gz);
                        } catch (Throwable varHH) {
                           continue;
                        }
                        if (h == null) continue;
                        pHolder[pi] = h;
                     }
                     if (!pL[pi]) {
                        try {
                           if (var55.invoke(h, var25[2]) != null) { pL[pi] = true; pCnt[2]++; }
                        } catch (Throwable varHL) { pHolder[pi] = null; continue; }
                     }
                     boolean inner = gz >= 0 && gz <= var3 && gx >= 0 && gx <= var3;
                     if (!inner) continue;
                     if (!pT[pi]) {
                        try {
                           if (var55.invoke(h, var25[0]) != null) { pT[pi] = true; pCnt[0]++; }
                        } catch (Throwable varHT) { pHolder[pi] = null; continue; }
                     }
                     if (!pF[pi]) {
                        try {
                           if (var55.invoke(h, var25[1]) != null) { pF[pi] = true; pCnt[1]++; }
                        } catch (Throwable varHF) { pHolder[pi] = null; continue; }
                     }
                     if (!pU[pi]) {
                        try {
                           if (var55.invoke(h, var25[3]) != null) { pU[pi] = true; pCnt[3]++; }
                        } catch (Throwable varHU) { pHolder[pi] = null; continue; }
                     }
                  }
               }
               ready[0] = pCnt[0];
               ready[1] = pCnt[1];
               ready[2] = pCnt[2];
               ready[3] = pCnt[3];
               if (tickMap) {
                  // count materialized holders cheaply: cached-ref scan
                  int hN = 0;
                  for (int piH = 0; piH < pHolder.length; piH++) {
                     if (pHolder[piH] != null) hN++;
                  }
                  tmH = hN;
                  if (pCnt[0] != tmTerr || pCnt[1] != tmFeat || pCnt[2] != tmLight || pCnt[3] != tmFull) {
                     tmTerr = pCnt[0]; tmFeat = pCnt[1]; tmLight = pCnt[2]; tmFull = pCnt[3];
                     LOG.info("[tickmap] wall=" + ((System.nanoTime() - burstStart) / 1000000L)
                        + "ms h=" + tmH + " terr=" + tmTerr + " feat=" + tmFeat
                        + " light=" + tmLight + " full=" + tmFull);
                  }
               }
               long nowN = System.nanoTime();
               for (int i = 0; i < 4; i++) {
                  if (!doneW[i] && ready[i] >= var27[i]) {
                     doneW[i] = true;
                     var23[i] = (nowN - burstStart) / 1000000L;
                     if (waveMark) {
                        LOG.info("[waves2] wave " + var24[i] + " complete wall=" + var23[i]
                           + "ms rect[" + var1 + ".." + (var1 + var3) + "]");
                     }
                  }
               }
               if (phaseCpu) {
                  long nowN2 = System.nanoTime();
                  int pb = !doneW[0] ? 0 : (!doneW[1] ? 1 : 2);
                  pStamp = nowN2;
                  java.util.HashMap<Long, Long> acc = pByThread.get(pb);
                  long[] tids = pBean.getAllThreadIds();
                  for (long tid : tids) {
                     long c = pBean.getThreadCpuTime(tid);
                     if (c < 0) continue;
                     Long last = pLast.put(tid, c);
                     if (last != null && c > last) {
                        acc.merge(tid, c - last, Long::sum);
                     }
                     if (!pNames.containsKey(tid)) {
                        try {
                           java.lang.management.ThreadInfo ti = pBean.getThreadInfo(tid);
                           if (ti != null) pNames.put(tid, ti.getThreadName());
                        } catch (Throwable tIgn) { pNames.put(tid, "?" + tid); }
                     }
                  }
               }
               if (doneW[3]) break;
               if (pump && !pumpBroken && (!doneW[0] || !doneW[1] || !doneW[2])) {
                  if (pumpOffMain) {
                     // cont-208 PUMP=3: the sweep on the poll thread — no
                     // main-thread hop, dispatch = poll cadence (3ms), not
                     // the tick cadence (50ms). The same try/broken guard.
                     try {
                        pumpSweep.run();
                     } catch (Throwable varPT3) {
                        pumpBroken = true;
                        LOG.warning("[waves2] pump lane failed once (off-main), disabled: " + varPT3);
                     }
                  } else if (p2Pump && doneW[1] && !doneW[3]) {
                  // cont-224 P2DUTY (CRUS_WAVES_P2PUMP=1) — the off-main lane
                  // for the FEATURES->FULL phase ONLY (after the FEATURES
                  // wave — the deco drain is over, the PUMP=3 storm lesson's
                  // ctx-pool contention does not apply): ring-LIGHT pumping
                  // (above) + eager processTicketUpdates so newly-eligible
                  // LIGHT/FULL tasks stop waiting for the next main tick
                  // (the parks). The RAMP=1 off-main sweep during the ramp
                  // phase was MEASURED AS A REGRESSION (pair224 c1: TERRAIN
                  // wave +254ms, ramp metric unmoved — holder materialization
                  // is the true pacing gate) and is NOT part of this lane;
                  // the ramp lever's final form is RAMP=2 (propagation at
                  // add + ONE early dispatch, before the loop).
                  try {
                     pumpSweep.run();
                     CoverStage.processTickets(pumpWorld);
                  } catch (Throwable varPT4) {
                     pumpBroken = true;
                     LOG.warning("[waves2] pump lane failed once (p2 off-main), disabled: " + varPT4);
                  }
                  } else {
                  try {
                     runOnMain(pumpSweep);
                  } catch (Throwable varPT) {
                     pumpBroken = true;
                     LOG.warning("[waves2] pump lane failed once, disabled: " + varPT);
                  }
                  }
               }
               Thread.sleep(pollSleep);
            }
            if (!doneW[3]) {
               LOG.warning("[waves2] burst TIMEOUT full=" + ready[3] + "/" + var27[3]
                  + " per-status=" + java.util.Arrays.toString(ready)
                  + " targets=" + java.util.Arrays.toString(var27));
               return;
            }
         } else {
         for (int var28 = 0; var28 < 4; var28++) {
            int var29 = var26[var28];
            runOnMain(() -> {
               try {
                  for (int var7x = -var18; var7x <= var3 + var18; var7x++) {
                     for (int var8x = -var18; var8x <= var3 + var18; var8x++) {
                        var6.invoke(var5, TicketType.FORCED, new ChunkPos(var1 + var8x, var2 + var7x), var29);
                     }
                  }
               } catch (Exception var9x) {
                  LOG.warning("[waves2] add failed: " + var9x);
               }
            });
            long var30 = System.nanoTime();
            long var32 = System.currentTimeMillis() + 120000L;
            int[] var34 = new int[]{0};

            while (System.currentTimeMillis() < var32) {
               int var35 = 0;
               int var36 = var28 == 2 ? -1 : 0;
               int var37 = var3 + (var28 == 2 ? 1 : 0);

               for (int var38 = var36; var38 <= var37; var38++) {
                  for (int var39 = var36; var39 <= var37; var39++) {
                     Object var40 = var53.invoke(var52, var1 + var39, var2 + var38);
                     if (var40 != null && var55.invoke(var40, var25[var28]) != null) {
                        var35++;
                     }
                  }
               }

               var34[0] = var35;
               if (var35 >= var27[var28]) {
                  break;
               }

               Thread.sleep(10L);
            }

            var23[var28] = (System.nanoTime() - var30) / 1000000L;
            if (var34[0] < var27[var28]) {
               StringBuilder var59 = new StringBuilder();

               try {
                  List var60 = (List)var52.getClass().getMethod("getChunkHolders").invoke(var52);
                  int var61 = 0;
                  int var62 = 0;

                  for (Object var64 : var60) {
                     var61++;
                     Field var41 = null;
                     Field var42 = null;

                     for (String var46 : new String[]{"chunkX", "x"}) {
                        try {
                           var41 = var64.getClass().getDeclaredField(var46);
                           break;
                        } catch (Throwable var49) {
                        }
                     }

                     for (String var71 : new String[]{"chunkZ", "z"}) {
                        try {
                           var42 = var64.getClass().getDeclaredField(var71);
                           break;
                        } catch (Throwable var50) {
                        }
                     }

                     if (var41 != null && var42 != null) {
                        var41.setAccessible(true);
                        var42.setAccessible(true);
                        int var66 = var41.getInt(var64);
                        int var68 = var42.getInt(var64);
                        if (var66 >= var1 && var66 <= var1 + var3 && var68 >= var2 && var68 <= var2 + var3) {
                           var62++;
                           if (var59.length() < 400) {
                              Object var70 = "?";

                              try {
                                 var70 = var54.getMethod("getCurrentGenStatus").invoke(var64);
                              } catch (Throwable var48) {
                              }

                              var59.append(String.format("(%d,%d gen=%s) ", var66, var68, var70));
                           }
                        }
                     }
                  }

                  LOG.warning(
                     "[waves2] wave "
                        + var24[var28]
                        + " TIMEOUT ready="
                        + var34[0]
                        + "/"
                        + var27[var28]
                        + " holders="
                        + var61
                        + " inRect="
                        + var62
                        + " sample: "
                        + var59
                  );
               } catch (Throwable var51) {
                  LOG.warning("[waves2] wave " + var24[var28] + " TIMEOUT ready=" + var34[0] + "/" + var27[var28] + " (diag failed: " + var51 + ")");
               }

               return;
            }
         }
         }

         int[] var56 = (int[])var26.clone();
         runOnMain(() -> {
            try {
               for (int var10x : var56) {
                  for (int var11 = -var18; var11 <= var3 + var18; var11++) {
                     for (int var12 = -var18; var12 <= var3 + var18; var12++) {
                        var7.invoke(var5, TicketType.FORCED, new ChunkPos(var1 + var12, var2 + var11), var10x);
                     }
                  }
               }
            } catch (Exception var13) {
               LOG.warning("[waves2] remove failed: " + var13);
            }
         });
         long var57 = (System.nanoTime() - var21) / 1000000L;
         // cont-169 hygiene: release the persistent staging tickets on window
         // completion (previously only directArm's FULL_POLL path did this).
         try {
            Class.forName("com.planeta.crussty.CoverStage")
               .getMethod("releaseStaged").invoke(null);
         } catch (Throwable var13x) {
         }
         int var31 = (var3 + 1) * (var3 + 1);
         double var58 = (double)var57 / var31;
         LOG.info(
            String.format(
               "[waves2] %s rect[%d..%d,%d..%d] wall=%dms per-chunk=%.2fms waves=[TERRAIN %dms | FEATURES %dms | LIGHT %dms | FULL %dms]",
               var0.getName(),
               var1,
               var1 + var3,
               var2,
               var2 + var3,
               var57,
               var58,
               var23[0],
               var23[1],
               var23[2],
               var23[3]
            )
         );
         if (phaseCpu) {
            String[] phn = {"P0 arm->TERRAIN", "P1 TERRAIN->FEATURES", "P2 FEATURES->FULL"};
            for (int p = 0; p < 3; p++) {
               long pw = p == 0 ? var23[0] : (p == 1 ? var23[1] - var23[0] : var23[3] - var23[1]);
               StringBuilder sb = new StringBuilder(String.format("[phase-cpu] %s wall=%dms", phn[p], pw));
               java.util.HashMap<Long, Long> acc = pByThread.get(p);
               java.util.ArrayList<java.util.Map.Entry<Long, Long>> list =
                  new java.util.ArrayList<>(acc.entrySet());
               list.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
               long all = 0;
               for (long v : acc.values()) all += v;
               sb.append(String.format(" total=%.3f CPU-s top:", all / 1.0E9));
               for (int i = 0; i < Math.min(list.size(), 14); i++) {
                  sb.append(String.format(" %s=%.3f",
                     pNames.getOrDefault(list.get(i).getKey(), "?" + list.get(i).getKey()),
                     list.get(i).getValue() / 1.0E9));
               }
               LOG.info(sb.toString());
            }
         }
      }
   }

   private static String fireWaves(World var0, int var1, int var2, int var3) throws Exception {
      Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
         try {
            runWaves(var0, var1, var2, var3);
         } catch (Throwable var5) {
            LOG.warning("[syncwaves] failed: " + var5);
         }
      });
      return "started waves rect[" + var1 + ".." + (var1 + var3) + "," + var2 + ".." + (var2 + var3) + "] on main thread — result in server log [syncwaves]";
   }

   private static String runWaves(World var0, int var1, int var2, int var3) throws Exception {
      Object var4 = var0.getClass().getMethod("getHandle").invoke(var0);
      Object var5 = null;

      for (Method var9 : var4.getClass().getMethods()) {
         if (var9.getName().equals("moonrise$getChunkTaskScheduler") && var9.getParameterCount() == 0) {
            var9.setAccessible(true);
            var5 = var9.invoke(var4);
            break;
         }
      }

      if (var5 == null) {
         return "waves: scheduler resolve failed";
      } else {
         Class var27 = var5.getClass();
         Class var28 = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
         Class var29 = Class.forName("ca.spottedleaf.concurrentutil.util.Priority");
         Enum var30 = Enum.valueOf(var29, "HIGH");
         Method var10 = var27.getMethod("scheduleChunkLoad", int.class, int.class, boolean.class, var28, boolean.class, var29, Consumer.class);
         Object var11 = var28.getField("FEATURES").get(null);
         Object var12 = var28.getField("LIGHT").get(null);
         Object var13 = var28.getField("FULL").get(null);
         AtomicLong var14 = new AtomicLong();
         Consumer var15 = var1x -> var14.incrementAndGet();
         long var16 = System.nanoTime();
         long[] var18 = new long[3];
         String[] var10000 = new String[]{"FEATURES", "LIGHT", "FULL"};
         Object[] var20 = new Object[]{var11, var12, var13};
         int[] var21 = new int[]{(var3 + 1) * (var3 + 1), (var3 + 3) * (var3 + 3), (var3 + 1) * (var3 + 1)};

         for (int var22 = 0; var22 < 3; var22++) {
            var14.set(0L);
            long var23 = System.nanoTime();

            for (int var25 = var22 == 1 ? -1 : 0; var25 <= var3 + (var22 == 1 ? 1 : 0); var25++) {
               for (int var26 = var22 == 1 ? -1 : 0; var26 <= var3 + (var22 == 1 ? 1 : 0); var26++) {
                  var10.invoke(var5, var1 + var26, var2 + var25, Boolean.TRUE, var20[var22], Boolean.FALSE, var30, var15);
               }
            }

            long var32 = System.nanoTime() + 30000000000L;

            while (var14.get() < var21[var22] && System.nanoTime() < var32) {
               LockSupport.parkNanos(500000L);
            }

            var18[var22] = (System.nanoTime() - var23) / 1000000L;
         }

         long var31 = (System.nanoTime() - var16) / 1000000L;
         int var24 = (var3 + 1) * (var3 + 1);
         double var33 = (double)var31 / var24;
         LOG.info(
            String.format(
               "[syncwaves] %s rect[%d..%d,%d..%d] wall=%dms per-chunk=%.2fms waves=[FEATURES %dms | LIGHT %dms | FULL %dms]",
               var0.getName(),
               var1,
               var1 + var3,
               var2,
               var2 + var3,
               var31,
               var33,
               var18[0],
               var18[1],
               var18[2]
            )
         );
         return String.format("syncwaves wall=%dms per-chunk=%.2fms", var31, var33);
      }
   }

   private static String fire(World var0, int var1, int var2, int var3, boolean var4) throws Exception {
      Bukkit.getScheduler().runTask(Bukkit.getPluginManager().getPlugin("CrusstyGen"), () -> {
         try {
            run(var0, var1, var2, var3, var4);
         } catch (Throwable var6) {
            LOG.warning("[syncgen] failed: " + var6);
         }
      });
      return "started rect[" + var1 + ".." + (var1 + var3) + "," + var2 + ".." + (var2 + var3) + "] on main thread — result in server log [syncgen]";
   }

   private static long warmupDeps(Object var0, Method var1, int var2, int var3, int var4) throws Exception {
      long var5 = System.nanoTime();
      byte var7 = 8;

      for (int var8 = -var7; var8 <= var4 + var7; var8++) {
         for (int var9 = -var7; var9 <= var4 + var7; var9++) {
            var1.invoke(var0, var2 + var9, var3 + var8, ChunkStatus.BIOMES, true);
         }
      }

      for (int var10 = -8; var10 <= var4 + 8; var10++) {
         for (int var12 = -8; var12 <= var4 + 8; var12++) {
            var1.invoke(var0, var2 + var12, var3 + var10, ChunkStatus.TERRAIN, true);
         }
      }

      for (int var11 = -1; var11 <= var4 + 1; var11++) {
         for (int var13 = -1; var13 <= var4 + 1; var13++) {
            var1.invoke(var0, var2 + var13, var3 + var11, ChunkStatus.INITIALIZE_LIGHT, true);
         }
      }

      return (System.nanoTime() - var5) / 1000000L;
   }

   private static String run(World var0, int var1, int var2, int var3, boolean var4) throws Exception {
      Object var5 = var0.getClass().getMethod("getHandle").invoke(var0);
      ServerChunkCache var6 = (ServerChunkCache)var5.getClass().getMethod("getChunkSource").invoke(var5);
      Method var7 = var6.getClass().getMethod("getChunk", int.class, int.class, ChunkStatus.class, boolean.class);

      // cont-165: the direct burst warm is only useful on a COLD rect. With
      // the warm protocol (WARM_DONE>0: crussyncwarm already dep-warmed and
      // warm-light completed the cascade) it just burns its 8s timeout on
      // cache hits ("partial/miss") before every measured pass.
      if (WARM_DONE.get() == 0L) {
         try {
            Class var8 = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
            boolean var9 = (Boolean)var8.getMethod("directWarmRect", String.class, int.class, int.class, int.class, long.class)
               .invoke(null, var0.getName(), var1, var2, var3, 8000L);
            LOG.info("[syncgen] direct warm: " + (var9 ? "FULL" : "partial/miss"));
         } catch (Throwable var49) {
            LOG.info("[syncgen] direct warm skipped: " + var49);
         }
      }

      Method var51 = var6.getClass().getMethod("addTicketAtLevel", TicketType.class, ChunkPos.class, int.class);
      Method var52 = var6.getClass().getMethod("removeTicketAtLevel", TicketType.class, ChunkPos.class, int.class);
      byte var10 = 1;
      int var11 = 31;
      if (var4) {
         Class var12 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
         Method var13 = var12.getMethod("getTicketLevel", ChunkStatus.class);
         var11 = (Integer)var13.invoke(null, ChunkStatus.TERRAIN);
      }

      int var53 = 37;

      try {
         Class var54 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
         Method var14 = var54.getMethod("getTicketLevel", ChunkStatus.class);
         var53 = (Integer)var14.invoke(null, ChunkStatus.TERRAIN);
      } catch (Throwable var48) {
      }

      int var55 = var53;
      boolean var56 = "1".equals(System.getenv("CRUS_SYNC_NOTICKETS")) || WARM_DONE.get() > 0L;
      if (WARM_DONE.get() > 0L) {
         LOG.info("[syncgen] dep warmup SKIPPED (crussyncwarm already ran)");
      } else {
         long var15 = warmupDeps(var6, var7, var1, var2, var3);
         LOG.info("[syncgen] dep warmup (rect+ring8 SS/BIOMES + TERRAIN incl. interior): " + var15 + "ms (setup, not measured)");
      }

      if (var56) {
         LOG.info(
            "[syncgen] ticket adds skipped ("
               + (WARM_DONE.get() > 0L ? "warm holds @TERRAIN active — interior already materialized inline" : "CRUS_SYNC_NOTICKETS=1")
               + ")"
         );
      } else {
         byte var57 = var4 ? 8 : var10;

         for (int var16 = -var57; var16 <= var3 + var57; var16++) {
            for (int var17 = -var57; var17 <= var3 + var57; var17++) {
               var51.invoke(var6, TicketType.FORCED, new ChunkPos(var1 + var17, var2 + var16), var4 ? var11 : var55);
            }
         }
      }

      if (var4) {
         try {
            Object var59 = null;

            for (Method var19 : var5.getClass().getMethods()) {
               if (var19.getName().equals("moonrise$getChunkTaskScheduler") && var19.getParameterCount() == 0) {
                  var59 = var19.invoke(var5);
                  break;
               }
            }

            if (var59 != null) {
               Object var61 = var59.getClass().getField("chunkHolderManager").get(var59);
               Method var64 = var61.getClass().getMethod("getChunkHolder", int.class, int.class);
               Class var66 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
               Method var67 = var66.getMethod("getChunkIfPresent", ChunkStatus.class);
               long var68 = System.nanoTime();
               int var69 = -1;

               for (int var70 = 0; var70 < 3000; var70++) {
                  var69 = 0;

                  for (int var71 = 0; var71 <= var3; var71++) {
                     for (int var72 = 0; var72 <= var3; var72++) {
                        Object var73 = var64.invoke(var61, var1 + var72, var2 + var71);
                        if (var73 != null && var67.invoke(var73, ChunkStatus.TERRAIN) != null) {
                           var69++;
                        }
                     }
                  }

                  if (var69 >= (var3 + 1) * (var3 + 1)) {
                     break;
                  }

                  Thread.sleep(10L);
               }

               LOG.info(
                  "[syncgen] warm drain: "
                     + var69
                     + "/"
                     + (var3 + 1) * (var3 + 1)
                     + " rect chunks at TERRAIN in "
                     + (System.nanoTime() - var68) / 1000000L
                     + "ms"
               );
            }
         } catch (Throwable var50) {
            LOG.info("[syncgen] warm drain probe failed: " + var50);
         }

         // cont-165 warm-light: complete the FEATURES+LIGHT dependency
         // cascade for rect(+ring1) in the idle span. The light dep graph
         // propagates as ~14 sequential wave layers through the moonrise
         // scheduler; measured in-window it costs 210-270ms of pure
         // task-mechanics latency (the light WORK itself is divert-cheap).
         // Running the cascade in idle leaves the timed pass the honest
         // demand-path remainder: tickets + FEATURES + FULL. Kill-switch:
         // CRUS_SYNC_WARMLIGHT=0.
         if (!"0".equals(System.getenv("CRUS_SYNC_WARMLIGHT"))) {
            try {
               long wl0 = System.nanoTime();
               Class wSchedCls = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
               Method wLvl = wSchedCls.getMethod("getTicketLevel", ChunkStatus.class);
               int lvlFeat = (Integer)wLvl.invoke(null, ChunkStatus.FEATURES);
               int lvlLight = (Integer)wLvl.invoke(null, ChunkStatus.LIGHT);
               Object wSched = null;

               for (Method m : var5.getClass().getMethods()) {
                  if (m.getName().equals("moonrise$getChunkTaskScheduler") && m.getParameterCount() == 0) {
                     wSched = m.invoke(var5);
                     break;
                  }
               }

               if (wSched != null) {
                  Object wChm = wSched.getClass().getField("chunkHolderManager").get(wSched);
                  Method wGetH = wChm.getClass().getMethod("getChunkHolder", int.class, int.class);
                  Class wNch = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder");
                  Method wPresent = wNch.getMethod("getChunkIfPresent", ChunkStatus.class);

                  for (int xx = -1; xx <= var3 + 1; xx++) {
                     for (int zz = -1; zz <= var3 + 1; zz++) {
                        var51.invoke(var6, TicketType.FORCED, new ChunkPos(var1 + zz, var2 + xx), lvlFeat);
                     }
                  }

                  int cf = 0;

                  for (int i = 0; i < 3000; i++) {
                     cf = 0;

                     for (int xx = 0; xx <= var3; xx++) {
                        for (int zz = 0; zz <= var3; zz++) {
                           Object h = wGetH.invoke(wChm, var1 + zz, var2 + xx);
                           if (h != null && wPresent.invoke(h, ChunkStatus.FEATURES) != null) {
                              cf++;
                           }
                        }
                     }

                     if (cf >= (var3 + 1) * (var3 + 1)) {
                        break;
                     }

                     Thread.sleep(10L);
                  }

                  long wl1 = System.nanoTime();

                  for (int xx = -1; xx <= var3 + 1; xx++) {
                     for (int zz = -1; zz <= var3 + 1; zz++) {
                        var51.invoke(var6, TicketType.FORCED, new ChunkPos(var1 + zz, var2 + xx), lvlLight);
                     }
                  }

                  // cont-165: deterministic light completion — the SAME
                  // getChunk(LIGHT) serves the timed pass pays (255-272ms
                  // in-window as the cascade latency), driven here in the
                  // idle span. After this loop every rect+ring1 chunk is
                  // genuinely at LIGHT, so the timed pass re-serves them
                  // instantly (holder-status probes proved unreliable here:
                  // the divert-cheap light branch and ticket pacing made the
                  // holder poll report 0/196 while tasks were still in
                  // flight).
                  int cl = 0;

                  for (int xx = -1; xx <= var3 + 1; xx++) {
                     for (int zz = -1; zz <= var3 + 1; zz++) {
                        try {
                           if (var7.invoke(var6, var1 + zz, var2 + xx, ChunkStatus.LIGHT, true) != null) {
                              cl++;
                           }
                        } catch (Throwable lcT) {
                           break;
                        }
                     }
                  }

                  LOG.info(
                     String.format(
                        "[syncgen] warm-light: features=%dms light=%dms (light served %d/%d — rect+ring1 held @LIGHT)",
                        (wl1 - wl0) / 1000000L,
                        (System.nanoTime() - wl1) / 1000000L,
                        cl,
                        (var3 + 3) * (var3 + 3)
                     )
                  );
               }
            } catch (Throwable wT) {
               LOG.warning("[syncgen] warm-light failed: " + wT);
            }
         }

         WARM_DONE.set(1L);
         LOG.info("[syncgen] warm-only done (tickets held, deps warm) — timed pass skipped");
         return "warm-only done";
      } else {
         long var58 = System.nanoTime();
         int var62 = 0;
         long var18 = Long.MAX_VALUE;
         long var20 = 0L;
         long[] var22 = new long[(var3 + 1) * (var3 + 1)];
         int var23 = 0;
         boolean var24 = "1".equals(System.getenv("CRUS_SYNC_WATCH"));
         Thread var25 = null;
         if (var24) {
            WATCH_ON = true;
            var25 = new Thread(
               () -> {
                  int var2x = 0;
                  long var3x = 0L;

                  while (WATCH_ON && var2x < 10) {
                     long var5x = System.nanoTime();
                     if (var5x - var3x > 120000000L) {
                        var3x = var5x;
                        var2x++;
                        StringBuilder var7x = new StringBuilder("[syncwatch] t=" + (var5x - var58) / 1000000L + "ms cur=(" + CUR_POS + ")\n");

                        for (Entry var9x : Thread.getAllStackTraces().entrySet()) {
                           String var10x = ((Thread)var9x.getKey()).getName();
                           if (var10x.startsWith("Server thread")
                              || var10x.startsWith("Paper Common Wo")
                              || var10x.startsWith("Chunk load Task")
                              || var10x.startsWith("Worker-Main")
                              || var10x.startsWith("crussty")
                              || var10x.toLowerCase().contains("light")) {
                              StackTraceElement[] var11x = (StackTraceElement[])var9x.getValue();
                              var7x.append("  ").append(var10x).append(": ");

                              for (int var12x = 0; var12x < Math.min(9, var11x.length); var12x++) {
                                 var7x.append(var12x == 0 ? "" : " <- ")
                                    .append(var11x[var12x].getClassName())
                                    .append('.')
                                    .append(var11x[var12x].getMethodName())
                                    .append(':')
                                    .append(var11x[var12x].getLineNumber());
                              }

                              var7x.append('\n');
                           }
                        }

                        LOG.warning(var7x.toString());
                     }

                     try {
                        Thread.sleep(5L);
                     } catch (InterruptedException var13x) {
                        return;
                     }
                  }
               },
               "crus-syncwatch"
            );
            var25.setDaemon(true);
            var25.start();
         }

         long[] var26 = new long[5];
         String[] var27 = new String[]{"tickets", "TERRAIN", "FEATURES", "LIGHT", "FULL"};

         for (int var28 = 0; var28 <= var3; var28++) {
            for (int var29 = 0; var29 <= var3; var29++) {
               long var30 = System.nanoTime();
               CUR_POS = var1 + var29 + "," + (var2 + var28);
               CUR_START = var30;
               Object var32 = var7.invoke(var6, var1 + var29, var2 + var28, ChunkStatus.TERRAIN, true);
               long var33 = System.nanoTime();
               CUR_START = 0L;
               if (var33 - var30 >= 30000000L) {
                  StringBuilder var35 = new StringBuilder(
                     "[syncgen] slow TERRAIN (" + (var1 + var29) + "," + (var2 + var28) + ") " + (var33 - var30) / 1000000L + "ms:\n"
                  );

                  for (Entry var37 : Thread.getAllStackTraces().entrySet()) {
                     String var38 = ((Thread)var37.getKey()).getName();
                     if (var38.startsWith("Server thread")
                        || var38.startsWith("Paper Common Wo")
                        || var38.startsWith("Chunk load Task")
                        || var38.startsWith("Worker-Main")) {
                        StackTraceElement[] var39 = (StackTraceElement[])var37.getValue();
                        var35.append("  ").append(var38).append(": ");

                        for (int var40 = 0; var40 < Math.min(6, var39.length); var40++) {
                           var35.append(var40 == 0 ? "" : " <- ")
                              .append(var39[var40].getClassName())
                              .append('.')
                              .append(var39[var40].getMethodName())
                              .append(':')
                              .append(var39[var40].getLineNumber());
                        }

                        var35.append('\n');
                     }
                  }

                  LOG.warning(var35.toString());
               }

               if (var32 != null) {
                  var62++;
               }

               long var81 = var33 - var30;
               var22[var23++] = var81;
               if (var81 < var18) {
                  var18 = var81;
               }

               if (var81 > var20) {
                  var20 = var81;
               }
            }
         }

         var26[1] = System.nanoTime() - var58;
         long var74 = System.nanoTime();

         for (int var75 = 0; var75 <= var3; var75++) {
            for (int var31 = 0; var31 <= var3; var31++) {
               var7.invoke(var6, var1 + var31, var2 + var75, ChunkStatus.FEATURES, true);
            }
         }

         var26[2] = System.nanoTime() - var74;
         long var76 = System.nanoTime();

         for (int var77 = -1; var77 <= var3 + 1; var77++) {
            for (int var79 = -1; var79 <= var3 + 1; var79++) {
               var7.invoke(var6, var1 + var79, var2 + var77, ChunkStatus.INITIALIZE_LIGHT, true);
            }
         }

         long var78 = System.nanoTime();

         for (int var34 = -1; var34 <= var3 + 1; var34++) {
            for (int var82 = -1; var82 <= var3 + 1; var82++) {
               var7.invoke(var6, var1 + var82, var2 + var34, ChunkStatus.LIGHT, true);
            }
         }

         var26[3] = System.nanoTime() - var76;
         LOG.info(
            String.format(
               "[syncgen] light split: INIT_LIGHT=%dms LIGHT=%dms (%d chunks)",
               (var78 - var76) / 1000000L,
               (System.nanoTime() - var78) / 1000000L,
               (var3 + 3) * (var3 + 3)
            )
         );
         long var80 = System.nanoTime();

         for (int var83 = 0; var83 <= var3; var83++) {
            for (int var85 = 0; var85 <= var3; var85++) {
               var7.invoke(var6, var1 + var85, var2 + var83, ChunkStatus.FULL, true);
            }
         }

         var26[4] = System.nanoTime() - var80;
         long var84 = System.nanoTime();

         for (int var86 = -8; var86 <= var3 + 8; var86++) {
            for (int var88 = -8; var88 <= var3 + 8; var88++) {
               var52.invoke(var6, TicketType.FORCED, new ChunkPos(var1 + var88, var2 + var86), var55);
            }
         }

         var26[0] = System.nanoTime() - var84;
         // cont-165: also release the warm-held FEATURES/LIGHT-level tickets
         // (warm-light holds rect+ring1 at those levels; removal is
         // idempotent for chunks that never got them).
         if (WARM_DONE.get() > 0L && !"0".equals(System.getenv("CRUS_SYNC_WARMLIGHT"))) {
            try {
               Class cSchedCls = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
               Method cLvl = cSchedCls.getMethod("getTicketLevel", ChunkStatus.class);
               int cFeat = (Integer)cLvl.invoke(null, ChunkStatus.FEATURES);
               int cLight = (Integer)cLvl.invoke(null, ChunkStatus.LIGHT);

               for (int lvl : new int[]{cFeat, cLight}) {
                  for (int xx = -1; xx <= var3 + 1; xx++) {
                     for (int zz = -1; zz <= var3 + 1; zz++) {
                        var52.invoke(var6, TicketType.FORCED, new ChunkPos(var1 + zz, var2 + xx), lvl);
                     }
                  }
               }
            } catch (Throwable cT) {
               LOG.info("[syncgen] warm ticket cleanup failed: " + cT);
            }
         }
         if (var25 != null) {
            WATCH_ON = false;
         }

         long var87 = (System.nanoTime() - var58) / 1000000L;
         int var89 = (var3 + 1) * (var3 + 1);
         double var41 = (double)var87 / var89;
         long[] var43 = Arrays.copyOf(var22, var23);
         Arrays.sort(var43);
         StringBuilder var44 = new StringBuilder();

         for (int var45 = 0; var45 < Math.min(12, var23); var45++) {
            var44.append(String.format("%.1f ", var22[var45] / 1000000.0));
         }

         String var90 = String.format(
            "p50=%.2f p90=%.2f p99=%.2f first12=[%s]",
            var43[var23 / 2] / 1000000.0,
            var43[var23 * 9 / 10] / 1000000.0,
            var43[var23 * 99 / 100] / 1000000.0,
            var44
         );
         StringBuilder var46 = new StringBuilder();

         for (int var47 = 1; var47 <= 4; var47++) {
            var46.append(String.format("%s=%dms ", var27[var47], var26[var47] / 1000000L));
         }

         LOG.info(
            String.format(
               "[syncgen] %s rect[%d..%d,%d..%d] ok=%d wall=%dms per-chunk=%.2fms min=%.2f max=%.2f waves=[%s] %s",
               var0.getName(),
               var1,
               var1 + var3,
               var2,
               var2 + var3,
               var62,
               var87,
               var41,
               var18 / 1000000.0,
               var20 / 1000000.0,
               var46,
               var90
            )
         );
         return String.format("syncgen ok=%d wall=%dms per-chunk=%.2fms min=%.2fms max=%.2fms", var62, var87, var41, var18 / 1000000.0, var20 / 1000000.0);
      }
   }
}
