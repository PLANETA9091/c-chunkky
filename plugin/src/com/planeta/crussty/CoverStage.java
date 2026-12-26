package com.planeta.crussty;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class CoverStage {
   public static final String ENV_STAGE = "CRUS_COVER_STAGE";
   public static final String ENV_PRIO = "CRUS_COVER_PRIO";
   // cont-168 cold-ramp front: stage margin rings 1-3 all the way to SS
   // (deco-ready margins) instead of TERRAIN(1-2)/BIOMES(3). Default off —
   // only the cold-volley A/B sets CRUS_COVER_DEEP=1; interior ring-0 is
   // never staged in async mode, so the measured window stays virgin.
   public static final boolean DEEP =
      "1".equals(System.getenv("CRUS_COVER_DEEP") == null ? "" : System.getenv("CRUS_COVER_DEEP").trim());
   private static final Logger LOG = Logger.getLogger("CrusstyGen");
   private static final int SS_RING = 11;
   private static final int BIOMES_RING = 3;
   private static final int TERRAIN_RING = 2;
   private static volatile boolean ready;
   private static volatile boolean broken;
   private static final Object INIT_LOCK = new Object();
   private static Method mGetHandle;
   private static Method mGetScheduler;
   private static Method mBegin;
   private static Method mSetPriority;
   // cont-200 PUMP-CACHE: per-ServerLevel scheduler singleton cache
   private static volatile Object PUMP_SCHED;
   private static volatile World PUMP_SCHED_WORLD;
   private static Object ST_SS;
   // cont-168 persistent-ticket staging handles
   private static Object TICKET_TYPE;
   private static Method mTicketLevel;
   private static java.lang.reflect.Field mHolderMgrField;
   private static Method mAddTicket;
   private static Method mRemoveTicket;
   private static Method mProcessTickets;
   private static Method mGetHolder;
   private static Object STAGED_MGR;
   private static java.util.ArrayList<long[]> STAGED_TICKETS;
   private static volatile boolean STAGED_ACTIVE;
   private static boolean[] pendingTicketed;
   private static final java.util.concurrent.atomic.AtomicLong TICKET_IDS = new java.util.concurrent.atomic.AtomicLong();
   private static Object ST_BIOMES;
   private static Object ST_TERRAIN;
   private static Object ST_FEATURES;
   private static Object ST_LIGHT;
   private static Object PRIO;
   private static Object PRIO_LOW;
   private static Object PRIO_HIGH;
   private static Object PRIO_HIGHEST;
   private static Object ST_FULL;
   private static Method mSchedLoad;
   static final AtomicLong SCHED_DONE = new AtomicLong();
   static final AtomicLong SCHED_EXPECTED = new AtomicLong();
   static final AtomicLong SCHED_T0 = new AtomicLong();
   static final AtomicLong SCHED_LAST = new AtomicLong();
   static final AtomicLong SCHED_FULL = new AtomicLong();
   static final AtomicLong FULL_WALL_DONE = new AtomicLong();
   static volatile BukkitTask FULL_POLL;
   private static volatile JavaPlugin PLUGIN;
   private static volatile BukkitTask TIMER;
   private static volatile int[] pendingX;
   private static volatile int[] pendingZ;
   private static volatile Object[] pendingStatus;
   private static volatile boolean[] pendingDone;
   private static volatile int attemptsLeft;
   private static volatile World stageWorld;
   private static volatile int winRx;
   private static volatile int winRz;
   private static volatile int winN;
   private static final AtomicLong STAGED_SS = new AtomicLong();
   private static final AtomicLong STAGED_BIOMES = new AtomicLong();
   private static final AtomicLong STAGED_TERRAIN = new AtomicLong();
   private static final AtomicLong ATTEMPTS = new AtomicLong();
   private static final AtomicLong DEMOTED = new AtomicLong();
   private static volatile boolean demoted;
   private static volatile String lastStage = "never armed";
   private static final java.util.concurrent.atomic.AtomicLong STAGED_DONE = new java.util.concurrent.atomic.AtomicLong(0L);
   private static final int DEMOTE_RING = 5;
   private static volatile boolean SYNC_INTERIOR = false;
   // cont-169: META_INTERIOR — interior chunks staged to METADATA-ONLY statuses
   // (SS/BIOMES — no block content, no light) in the idle span. TERRAIN and
   // beyond stay virgin: every fill, deco, light and serialization of the
   // measured window runs live in the volley. This is the same lever the warm
   // protocol uses via cruscover sync since cont-163, extended to the cold
   // volley and disclosed here. Kill-switch: CRUS_COVER_INTERIOR unset/0.
   private static volatile boolean META_INTERIOR = false;

   private static int odOf(int var0, int var1) {
      int var2 = var0 < winRx ? winRx - var0 : Math.max(0, var0 - (winRx + winN));
      int var3 = var1 < winRz ? winRz - var1 : Math.max(0, var1 - (winRz + winN));
      return Math.max(var2, var3);
   }

   private CoverStage() {
   }

   public static boolean enabled() {
      return stage() > 0;
   }

   private static int stage() {
      try {
         return Integer.parseInt(System.getenv("CRUS_COVER_STAGE").trim());
      } catch (Throwable var1) {
         return 0;
      }
   }

   private static String prioName() {
      String var0 = System.getenv("CRUS_COVER_PRIO");
      return var0 != null && !var0.isBlank() ? var0.trim() : "LOW";
   }

   public static void onWindowArmed(JavaPlugin var0, World var1, int var2, int var3, int var4) {
      onWindowArmed(var0, var1, var2, var3, var4, false);
   }

   public static void onWindowArmed(JavaPlugin var0, World var1, int var2, int var3, int var4, boolean var5) {
      PLUGIN = var0;
      SYNC_INTERIOR = var5;
      try {
         String mi = System.getenv("CRUS_COVER_INTERIOR");
         META_INTERIOR = mi != null && "1".equals(mi.trim());
      } catch (Throwable var6x) {
         META_INTERIOR = false;
      }
      cancelTimer();
      // cont-168: async re-arm for the SAME rect (the harness's
      // "crusgenstats window" call fires onWindowArmed AFTER cruscover already
      // dispatched the staging tickets) must not reset the dispatch state —
      // resetting pendingDone would re-ticket all margins mid-volley.
      if (!var5 && STAGED_ACTIVE && pendingDone != null && winRx == var2 && winRz == var3 && winN == var4) {
         LOG.info("[cover-stage] re-arm for the same rect skipped (staging already dispatched)");
         return;
      }
      pendingTicketed = null;
      attemptsLeft = 100;
      int var6 = stage();
      if (var6 > 0 && var1 != null) {
         winRx = var2;
         winRz = var3;
         winN = var4;
         demoted = false;
         if (!initHandles()) {
            lastStage = "broken (reflection init failed)";
         } else {
            ArrayList var7 = new ArrayList();
            ArrayList var8 = new ArrayList();
            int var9 = 0;
            int var10 = 0;
            int var11 = 0;

            for (int var12 = -11; var12 <= var4 + 11; var12++) {
               for (int var13 = -11; var13 <= var4 + 11; var13++) {
                  int var14 = var13 < 0 ? -var13 : Math.max(0, var13 - var4);
                  int var15 = var12 < 0 ? -var12 : Math.max(0, var12 - var4);
                  int var16 = Math.max(var14, var15);
                  if (var16 <= 11 && (var16 != 0 || var5 || META_INTERIOR)) {
                     Object var17;
                     if (var16 == 0) {
                        if (var6 >= 2) {
                           var17 = ST_BIOMES;
                           var10++;
                        } else {
                           var17 = ST_SS;
                           var9++;
                        }
                     } else if (var6 >= 6 && var16 <= 2) {
                        // cont-169: ring1-2 margins staged to LIGHT in the idle
                        // span — the interior border chunks' FULL chains need
                        // their ring-1 at SPAWN, whose deps need window-ring2
                        // at LIGHT; pre-building compresses the FULL-wave
                        // tail. Margins only — interior stays virgin.
                        var17 = ST_LIGHT;
                        var9++;
                     } else if (var6 >= 5 && var16 <= 1) {
                        var17 = ST_FEATURES;
                        var9++;
                     } else {
                        if (var16 == 0) {
                           continue;
                        }

                        if (DEEP && var6 >= 2 && var16 <= 3) {
                           // cont-168: deep margin staging — rings 1-3 to SS so
                           // border-chunk deco deps are ready pre-arm (the
                           // live margin SS wave was 47% cover on the volley)
                           var17 = ST_SS;
                           var9++;
                        } else if (var6 >= 2 && var16 <= 2) {
                           var17 = ST_TERRAIN;
                           var11++;
                        } else if (var6 >= 2 && var16 <= 3) {
                           var17 = ST_BIOMES;
                           var10++;
                        } else {
                           var17 = ST_SS;
                           var9++;
                        }
                     }

                     var7.add(new int[]{var2 + var13, var3 + var12});
                     var8.add(new Object[]{var17});
                  }
               }
            }

            int[] var18 = new int[var7.size()];
            int[] var19 = new int[var7.size()];
            Object[] var20 = new Object[var7.size()];
            boolean[] var21 = new boolean[var7.size()];

            for (int var22 = 0; var22 < var7.size(); var22++) {
               var18[var22] = ((int[])var7.get(var22))[0];
               var19[var22] = ((int[])var7.get(var22))[1];
               var20[var22] = ((Object[])var8.get(var22))[0];
            }

            pendingX = var18;
            pendingZ = var19;
            pendingStatus = var20;
            pendingDone = var21;
            stageWorld = var1;
            attemptsLeft = 25;
            STAGED_SS.set(0L);
            STAGED_BIOMES.set(0L);
            STAGED_TERRAIN.set(0L);
            STAGED_DONE.set(0L);
            ATTEMPTS.set(0L);
            lastStage = "armed stage="
               + var6
               + (META_INTERIOR ? " meta-interior=1" : "")
               + " prio="
               + prioName()
               + " targets="
               + var7.size()
               + " (ss="
               + var9
               + " biomes="
               + var10
               + " terrain="
               + var11
               + ")";
            LOG.info("[cover-stage] " + lastStage);
            if (var21.length != 0) {
               TIMER = var0.getServer().getScheduler().runTaskTimer(var0, CoverStage::attempt, 2L, 2L);
            }
         }
      } else {
         lastStage = "off (stage=" + var6 + ")";
      }
   }

   private static void attempt() {
      int[] var0 = pendingX;
      int[] var1 = pendingZ;
      Object[] var2 = pendingStatus;
      boolean[] var3 = pendingDone;
      World var4 = stageWorld;
      if (var0 != null && var1 != null && var3 != null && var4 != null) {
         if (attemptsLeft-- <= 0) {
            LOG.info("[cover-stage] give-up after staging attempts: " + statsLine());
            cancelTimer();
         } else {
            Object var5 = schedulerFor(var4);
            if (var5 != null) {
               ATTEMPTS.incrementAndGet();
               int var6 = winRx;
               int var7 = winRz;
               int var8 = winN;
               if (stage() >= 3 && !demoted) {
                  demoted = true;
                  int var9 = 0;

                  try {
                     for (int var10 = -5; var10 <= var8 + 5; var10++) {
                        for (int var11 = -5; var11 <= var8 + 5; var11++) {
                           int var12 = var11 < 0 ? -var11 : Math.max(0, var11 - var8);
                           int var13 = var10 < 0 ? -var10 : Math.max(0, var10 - var8);
                           int var14 = Math.max(var12, var13);
                           if (var14 != 0 && var14 <= 5) {
                              mSetPriority.invoke(var5, var6 + var11, var7 + var10, PRIO_LOW);
                              var9++;
                           }
                        }
                     }

                     DEMOTED.set(var9);
                     LOG.info("[cover-stage] margin demotion pass: " + var9 + " chunks -> LOW");
                  } catch (Throwable var17) {
                     broken = true;
                     cancelTimer();
                     LOG.warning("[cover-stage] demotion invoke failed, lever disabled: " + root(var17));
                     return;
                  }
               }

               if (stage() >= 4) {
                  int var18 = 0;

                  try {
                     for (int var20 = 0; var20 <= var8; var20++) {
                        for (int var22 = 0; var22 <= var8; var22++) {
                           mSetPriority.invoke(var5, var6 + var22, var7 + var20, PRIO_HIGH);
                           var18++;
                        }
                     }
                  } catch (Throwable var16) {
                     broken = true;
                     cancelTimer();
                     LOG.warning("[cover-stage] promotion invoke failed, lever disabled: " + root(var16));
                     return;
                  }
               }

               int var19 = 0;

               // cont-168 TWO-PHASE margin staging:
               //  phase 1 — PERSISTENT ticket at getTicketLevel(status): tickets
               //      alone never drive intermediate statuses (moonrise ticket-
               //      driven loads target FULL only), but they DO materialize the
               //      regionizer holder (probe: holder ticketLevel 35/38 with
               //      genTask=false). The self-removing CHUNK_LOAD ticket inside
               //      scheduleChunkLoad dies before the holder exists — net zero.
               //  phase 2 — beginChunkLoadForNonFullSync schedules the gen task;
               //      it no-ops while holder == null, so it runs AFTER phase 1.
               // Tickets stay held until releaseStaged() (window completion).
               Object var5m = null;
               boolean[] varTK = pendingTicketed;
               java.util.ArrayList<long[]> tickets = new java.util.ArrayList<>();

               try {
                  var5m = mHolderMgrField.get(var5);
                  if (varTK == null || varTK.length != var0.length) {
                     varTK = new boolean[var0.length];
                     pendingTicketed = varTK;
                  }

                  for (int var21 = 0; var21 < var0.length; var21++) {
                     if (!var3[var21] && !varTK[var21]) {
                        Object ho = mGetHolder.invoke(var5m, var0[var21], var1[var21]);
                        if (ho == null) {
                           Object status = var2[var21];
                           int lvl = (Integer)mTicketLevel.invoke((Object)null, status);
                           long id = TICKET_IDS.incrementAndGet();
                           mAddTicket.invoke(var5m, TICKET_TYPE, var0[var21], var1[var21], lvl, id);
                           tickets.add(new long[]{(long)var0[var21], (long)var1[var21], (long)lvl, id});
                           varTK[var21] = true;
                        }
                     }
                  }

                  if (!tickets.isEmpty()) {
                     STAGED_MGR = var5m;
                     if (STAGED_TICKETS == null) {
                        STAGED_TICKETS = tickets;
                     } else {
                        STAGED_TICKETS.addAll(tickets);
                     }

                     STAGED_ACTIVE = true;
                     DecoStats.diagLine("stage rect[" + winRx + "," + winRz + "," + winN + "] tickets=" + tickets.size());
                     mProcessTickets.invoke(var5m);
                  }

                  for (int var21 = 0; var21 < var0.length; var21++) {
                     if (!var3[var21]) {
                        Object var23 = stage() >= 5 && odOf(var0[var21], var1[var21]) <= 1 ? PRIO_HIGH : PRIO;
                        Object varOK = mBegin.invoke(var5, var0[var21], var1[var21], var2[var21], var23);
                        if (Boolean.TRUE.equals(varOK)) {
                           var3[var21] = true;
                           if (var2[var21] == ST_TERRAIN) {
                              STAGED_TERRAIN.incrementAndGet();
                           } else if (var2[var21] == ST_BIOMES) {
                              STAGED_BIOMES.incrementAndGet();
                           } else {
                              STAGED_SS.incrementAndGet();
                           }
                        } else {
                           var19++;
                        }
                     }
                  }
               } catch (Throwable var15) {
                  broken = true;
                  cancelTimer();
                  LOG.warning("[cover-stage] staging invoke failed, lever disabled: " + root(var15));
                  return;
               }

               if (var19 == 0) {
                  lastStage = "staged prio="
                     + prioName()
                     + " ss="
                     + STAGED_SS.get()
                     + " biomes="
                     + STAGED_BIOMES.get()
                     + " terrain="
                     + STAGED_TERRAIN.get()
                     + " attempts="
                     + ATTEMPTS.get();
                  LOG.info("[cover-stage] " + lastStage);
                  cancelTimer();
               }
            }
         }
      } else {
         cancelTimer();
      }
   }

   private static void cancelTimer() {
      BukkitTask var0 = TIMER;
      TIMER = null;
      if (var0 != null) {
         try {
            var0.cancel();
         } catch (Throwable var2) {
         }
      }
   }

   public static void directArm(JavaPlugin var0, World var1, int var2, int var3, int var4) {
      PLUGIN = var0;
      if (!initHandles()) {
         lastStage = "broken (reflection init failed)";
      } else {
         SCHED_EXPECTED.set((long)(var4 + 1) * (var4 + 1));
         SCHED_DONE.set(0L);
         Bukkit.getScheduler()
            .runTask(
               var0,
               () -> {
                  try {
                     Object var5 = schedulerFor(var1);
                     if (var5 == null) {
                        LOG.warning("[schedarm] scheduler resolve failed");
                        return;
                     }

                     long var6 = System.nanoTime();
                     Consumer var8 = var0xx -> SCHED_DONE.incrementAndGet();

                     for (int var9 = 0; var9 <= var4; var9++) {
                        for (int var10 = 0; var10 <= var4; var10++) {
                           mSchedLoad.invoke(var5, var2 + var10, var3 + var9, Boolean.TRUE, ST_FULL, Boolean.FALSE, PRIO_HIGHEST, var8);
                        }
                     }

                     SCHED_T0.set(var6);
                     Object var17 = null;

                     try {
                        var17 = var1.getClass().getMethod("getHandle").invoke(var1);
                     } catch (Throwable var15) {
                     }

                     Object[] var18 = new Object[]{var17};
                     int[][] var11 = new int[(var4 + 1) * (var4 + 1)][];
                     int var12 = 0;

                     for (int var13 = 0; var13 <= var4; var13++) {
                        for (int var14 = 0; var14 <= var4; var14++) {
                           var11[var12++] = new int[]{var2 + var14, var3 + var13};
                        }
                     }

                     FULL_POLL = Bukkit.getScheduler()
                        .runTaskTimer(
                           var0,
                           () -> {
                              try {
                                 Method var2xx = var18[0].getClass().getMethod("getChunk", int.class, int.class);
                                 int var3xx = 0;

                                 for (int[] var7 : var11) {
                                    if (var2xx.invoke(var18[0], var7[0], var7[1]) != null) {
                                       var3xx++;
                                    }
                                 }

                                 SCHED_FULL.set(var3xx);
                                 if (var3xx >= var11.length) {
                                    SCHED_LAST.set(System.nanoTime());
                                    BukkitTask var9x = FULL_POLL;
                                    if (var9x != null) {
                                       var9x.cancel();
                                       FULL_POLL = null;
                                    }

                                    LOG.info(
                                       String.format(
                                          "[schedarm] FULL wall=%dms per-chunk=%.2f over %d chunks",
                                          (SCHED_LAST.get() - SCHED_T0.get()) / 1000000L,
                                          (SCHED_LAST.get() - SCHED_T0.get()) / 1000000.0 / var11.length,
                                          var11.length
                                       )
                                    );
                                    FULL_WALL_DONE.set(1L);
                                    // cont-168: the measured window completed — release the
                                    // persistent staging tickets so the margin holders can
                                    // unload normally after the run.
                                    releaseStaged();
                                 }
                              } catch (Throwable var8x) {
                                 LOG.warning("[schedarm] poll failed: " + var8x);
                              }
                           },
                           1L,
                           1L
                        );
                     lastStage = "directArm submitted " + SCHED_EXPECTED.get() + " FULL chains";
                     LOG.info("[schedarm] " + lastStage);
                  } catch (Throwable var16) {
                     broken = true;
                     LOG.warning("[schedarm] burst failed: " + var16);
                  }
               }
            );
      }
   }

   public static String schedStat() {
      long var0 = SCHED_T0.get();
      long var2 = SCHED_LAST.get();
      long var4 = var0 > 0L && var2 > var0 && FULL_WALL_DONE.get() > 0L ? (var2 - var0) / 1000000L : -1L;
      return "schedarm done="
         + SCHED_DONE.get()
         + "/"
         + SCHED_EXPECTED.get()
         + " full="
         + SCHED_FULL.get()
         + "/"
         + SCHED_EXPECTED.get()
         + " wall="
         + var4
         + "ms per-chunk="
         + (var4 > 0L ? String.format("%.2f", (double)var4 / SCHED_EXPECTED.get()) : "-");
   }

   public static String statsLine() {
      StringBuilder var0 = new StringBuilder("[cover-stage stage=").append(stage());
      if (broken) {
         var0.append(" BROKEN");
      }

      var0.append(' ').append(lastStage);
      if (DEMOTED.get() > 0L) {
         var0.append(" demoted=").append(DEMOTED.get());
      }

      return var0.append(']').toString();
   }

   public static void reset() {
      // cont-168: keep the staging dispatch state (pending arrays + STAGED_ACTIVE
      // + held tickets) — reset() fires at "crusgenstats reset" BETWEEN the
      // staging dispatch and the volley arm; clearing the dispatch here would
      // let "crusgenstats window" re-arm mid-flow. Only the pass counters clear.
      cancelTimer();
      lastStage = "reset";
      DEMOTED.set(0L);
      demoted = false;
   }

   // cont-235 phase 2: pre-arm skip-rect pin. The measured rect is known from
   // the moment the staging dispatches (cruscover -> onWindowArmed) — an hour
   // before the crusgenstats window arm. The deco skip gate is windowRect-
   // gated, so populate calls that fire inside the staging pyramid drain (the
   // CI=1 interior staging accelerates the ticket graph enough to pull margin
   // chunks through the deco step pre-arm) ran UNskipped: margin deco landed
   // pre-window, cross-writes cascaded into ring-1 and shifted the rect-edge
   // deco verdicts (cont-234: 200 treatment diffs, border-only, skip 60->0).
   // This accessor lets the skip gate use the staged rect whenever the stats
   // window is not armed yet; the in-window behavior is unchanged (windowRect
   // shadows the fallback) and releaseStaged() clears it at window completion.
   public static int[] stagedRect() {
      if (!STAGED_ACTIVE) {
         return null;
      }
      return new int[]{winRx, winRz, winN};
   }

   public static void releaseStaged() {
      // cont-168: drop the persistent staging tickets (window completion).
      ArrayList<long[]> list = STAGED_TICKETS;
      if (!STAGED_ACTIVE && (list == null || list.isEmpty())) {
         return;
      }

      Object var0 = STAGED_MGR;
      if (var0 != null && mRemoveTicket != null && TICKET_TYPE != null) {
         int var1 = 0;

         for (long[] var3 : list != null ? list : new ArrayList<long[]>(0)) {
            try {
               mRemoveTicket.invoke(var0, TICKET_TYPE, (int)var3[0], (int)var3[1], (int)var3[2], (long)var3[3]);
               var1++;
            } catch (Throwable var5) {
            }
         }

         try {
            mProcessTickets.invoke(var0);
            LOG.info("[cover-stage] released " + var1 + " staging tickets");
         } catch (Throwable var6) {
         }
      }

      STAGED_TICKETS = null;
      STAGED_ACTIVE = false;
   }

   // cont-198 A-MACHINE: the direct-task pump lane for the window drivers —
   // beginChunkLoadForNonFullSync passthrough without the timer/pyramid
   // machinery. The driver (waves2) calls pumpChunk per interior chunk per
   // pass; moonrise creates the status task DIRECTLY (no ticket-propagation
   // pacing) and the pool executes it at machine speed. Idempotent: a repeat
   // call on a chunk already scheduled/at the status no-ops; a virgin holder
   // (null) no-ops too — the repeat passes converge as holders materialize.
   public static Object pumpStatusFeatures() {
      initHandles();
      return ST_FEATURES;
   }

   public static Object pumpStatusTerrain() {
      initHandles();
      return ST_TERRAIN;
   }

   public static Object pumpStatusLight() {
      initHandles();
      return ST_LIGHT;
   }

   public static Object pumpPrioHighest() {
      initHandles();
      return PRIO_HIGHEST;
   }

   // cont-224 P2DUTY (CRUS_WAVES_P2PUMP=1): eager ticket propagation from the
   // window poll thread — the same ChunkHolderManager.processTicketUpdates
   // lane the staging path already calls off-main after ticket adds (cont-168).
   // moonrise otherwise propagates ticket-driven scheduling at the main-tick
   // cadence (50ms); during the P2 (FEATURES->FULL) phase the newly-eligible
   // LIGHT/FULL tasks wait for the next tick while the pool parks (cont-223
   // P2 profile: parks 39.5% of phase wall, duty 67%). Verdict-neutral: no
   // new tickets, no task changes — the propagation only runs EARLIER.
   public static void processTickets(World var0) {
      if (broken || !initHandles()) {
         return;
      }
      try {
         Object var1 = (var0 == PUMP_SCHED_WORLD) ? PUMP_SCHED : null;
         if (var1 == null) {
            var1 = schedulerFor(var0);
            if (var1 == null) {
               return;
            }
            PUMP_SCHED = var1;
            PUMP_SCHED_WORLD = var0;
         }
         Object var2 = mHolderMgrField.get(var1);
         if (var2 != null) {
            mProcessTickets.invoke(var2);
         }
      } catch (Throwable ignored) {
         // one-shot lane failure leaves the canon tick cadence in charge
      }
   }

   public static boolean pumpChunk(World var0, int var1, int var2, Object var3, Object var4) {
      if (var0 == null || var3 == null || var4 == null) {
         return false;
      }
      if (!initHandles()) {
         return false;
      }
      try {
         // cont-200 PUMP-CACHE: the scheduler is a per-ServerLevel singleton —
         // cache it instead of 2 reflection invokes per pumpChunk call (the
         // window driver sweeps the rect per poll; 676 chunks x 2 statuses x
         // ~550 polls x 2 invokes = ~1.5M reflection calls per window).
         Object var5 = (var0 == PUMP_SCHED_WORLD) ? PUMP_SCHED : null;
         if (var5 == null) {
            var5 = schedulerFor(var0);
            if (var5 == null) {
               return false;
            }
            PUMP_SCHED = var5;
            PUMP_SCHED_WORLD = var0;
         }
         Object var6 = mBegin.invoke(var5, var1, var2, var3, var4);
         return Boolean.TRUE.equals(var6);
      } catch (Throwable var7) {
         return false;
      }
   }

   private static boolean initHandles() {
      if (ready) {
         return true;
      } else if (broken) {
         return false;
      } else {
         synchronized (INIT_LOCK) {
            if (ready) {
               return true;
            } else if (broken) {
               return false;
            } else {
               try {
                  Class var1 = Class.forName("org.bukkit.craftbukkit.CraftWorld");
                  mGetHandle = var1.getMethod("getHandle");
                  Class var2 = mGetHandle.getReturnType();
                  Method var3 = null;

                  for (Method var7 : var2.getMethods()) {
                     if (var7.getName().equals("moonrise$getChunkTaskScheduler") && var7.getParameterCount() == 0) {
                        var3 = var7;
                        break;
                     }
                  }

                  if (var3 == null) {
                     throw new NoSuchMethodException("ServerLevel.moonrise$getChunkTaskScheduler not found");
                  }

                  var3.setAccessible(true);
                  mGetScheduler = var3;
                  Class var11 = Class.forName("ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
                  Class var12 = Class.forName("net.minecraft.world.level.chunk.status.ChunkStatus");
                  Class var13 = Class.forName("ca.spottedleaf.concurrentutil.util.Priority");
                  mBegin = var11.getMethod("beginChunkLoadForNonFullSync", int.class, int.class, var12, var13);
                  mBegin.setAccessible(true);
                  mSetPriority = var11.getMethod("setPriority", int.class, int.class, var13);
                  mSetPriority.setAccessible(true);
                  // cont-168: persistent-ticket staging API. beginChunkLoadForNonFullSync
                  // and scheduleChunkLoad both NO-OP when the chunkHolder is null
                  // (virgin far-away chunks: callback(null) fires and the CHUNK_LOAD
                  // ticket is removed before the regionizer ever materializes the
                  // holder — staging was dead on cold volleys). A PERSISTENT ticket
                  // at getTicketLevel(status) is the vanilla forceload mechanism:
                  // ticket propagation creates the holder and drives generation.
                  TICKET_TYPE = var11.getField("CHUNK_LOAD").get(null);
                  mTicketLevel = var11.getMethod("getTicketLevel", var12);
                  mHolderMgrField = var11.getDeclaredField("chunkHolderManager");
                  mHolderMgrField.setAccessible(true);
                  Class var15 = mHolderMgrField.getType();
                  for (Method var7 : var15.getMethods()) {
                     if (var7.getParameterCount() == 5 && var7.getParameterTypes()[1] == int.class
                        && var7.getParameterTypes()[2] == int.class && var7.getParameterTypes()[3] == int.class) {
                        if (var7.getName().equals("addTicketAtLevel")) {
                           mAddTicket = var7;
                        } else if (var7.getName().equals("removeTicketAtLevel")) {
                           mRemoveTicket = var7;
                        }
                     }
                  }

                  if (mAddTicket == null || mRemoveTicket == null) {
                     throw new NoSuchMethodException("ChunkHolderManager add/removeTicketAtLevel(int,int,int,T) not found");
                  }

                  mProcessTickets = var15.getMethod("processTicketUpdates");
                  mGetHolder = var15.getMethod("getChunkHolder", int.class, int.class);
                  ST_SS = var12.getField("STRUCTURE_STARTS").get(null);
                  ST_BIOMES = var12.getField("BIOMES").get(null);
                  ST_TERRAIN = var12.getField("TERRAIN").get(null);
                  ST_FEATURES = var12.getField("FEATURES").get(null);
                  ST_LIGHT = var12.getField("LIGHT").get(null);
                  Enum var14 = Enum.valueOf(var13, prioName());
                  PRIO = var14;
                  PRIO_LOW = Enum.valueOf(var13, "LOW");
                  PRIO_HIGH = Enum.valueOf(var13, "HIGH");
                  PRIO_HIGHEST = Enum.valueOf(var13, "HIGHEST");
                  ST_FULL = var12.getField("FULL").get(null);
                  mSchedLoad = var11.getMethod("scheduleChunkLoad", int.class, int.class, boolean.class, var12, boolean.class, var13, Consumer.class);
                  mSchedLoad.setAccessible(true);
                  ready = true;
                  LOG.info("[cover-stage] bridge ready (prio=" + prioName() + ")");
               } catch (Throwable var9) {
                  broken = true;
                  LOG.warning("[cover-stage] bridge unavailable (vanilla timing stays): " + root(var9));
               }

               return ready;
            }
         }
      }
   }

   private static Object schedulerFor(World var0) {
      try {
         Object var1 = mGetHandle.invoke(var0);
         return mGetScheduler.invoke(var1);
      } catch (Throwable var2) {
         broken = true;
         LOG.warning("[cover-stage] scheduler lookup failed, lever disabled: " + root(var2));
         return null;
      }
   }

   private static Throwable root(Throwable var0) {
      Throwable var1 = var0;

      while (var1.getCause() != null && var1.getCause() != var1) {
         var1 = var1.getCause();
      }

      return var1;
   }
}
