package com.planeta.crussty;

import org.bukkit.World;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

/**
 * cont-142-E (Q6 cover lever): MARGIN STAGING — pre-stage the dependency
 * margin rings the moment the honest window is armed, at LOW priority, so
 * the STRUCTURE_STARTS/BIOMES wave that today gates the first in-window
 * TERRAIN fill (the "ramp" + dependency-wave idle) runs BEFORE/UNDER the
 * window's own work instead of serializing it.
 *
 * MECHANISM (decompile-verified, paper-26.3 build 222):
 * - ChunkTaskScheduler.beginChunkLoadForNonFullSync(int,int,ChunkStatus,
 *   Priority) is PUBLIC (javap) and schedules a gen target for a chunk
 *   WITHOUT adding a ticket: holder.raisePriority(prio) +
 *   upgradeGenTarget(status) + schedule(...) — the same code path the
 *   dependency walk itself uses (ChunkTaskScheduler L396-440). No ticket is
 *   added, so the chunk remains unload-eligible exactly like today's
 *   walk-dragged margin chunks; checkUnload reaps it after completion.
 * - The staged set is a STRICT SUBSET of the work the control run already
 *   performs: a fresh window walks its r8 STRUCTURE_STARTS ring (outside
 *   distance <= 8), distance-2 BIOMES (deps of ring-1 TERRAIN) and the
 *   distance-1 TERRAIN ring (deps of window FEATURES) — we queue exactly
 *   those chunks, only earlier and at LOW priority. ZERO extra fills.
 * - Priority.LOW means workers only pick staged work when no NORMAL
 *   (window) task is ready: staged margin work fills the parking gaps
 *   instead of queueing ahead of inside work. When a window chunk later
 *   blocks on a staged chunk, the walk's checkNeighbour raises the staged
 *   chunk's priority back (NewChunkHolder.raisePriority) — deadlock-free,
 *   just-in-time.
 *
 * WHAT IS DELIBERATELY NOT TOUCHED: FEATURES / LIGHT / SPAWN / FULL
 * targets, inside-window chunks (stage 0..1), executor/pool config, the
 * Rust library, server properties. Staged steps (EMPTY/STRUCTURE_STARTS/
 * BIOMES/TERRAIN) all have writeRadius 0 (ChunkPyramid GENERATION_PYRAMID,
 * ChunkPyramid.java:20) — they never write outside their own chunk, so
 * their relative order is content-irrelevant; every cross-chunk READ they
 * need is still enforced by ChunkStep requirements + checkNeighbour before
 * task creation. See docs/cover-REPORT.md for the full safety argument
 * and the A/B protocol (parity compare is MANDATORY before adoption).
 *
 * Kill-switch: CRUS_COVER_STAGE=0 (default, off) / 1 (SS+BIOMES rings) /
 * 2 (+TERRAIN ring). CRUS_COVER_PRIO overrides the staged priority
 * (default LOW; ablation knob). Every reflection failure permanently
 * disables the lever (vanilla timing stays) — mirrors RingsWarmup.
 */
public final class CoverStage {
    public static final String ENV_STAGE = "CRUS_COVER_STAGE";
    public static final String ENV_PRIO = "CRUS_COVER_PRIO";

    private static final Logger LOG = Logger.getLogger("CrusstyGen");

    // ring radii — probe-verified from the actual ChunkPyramid.GENERATION_
    // PYRAMID bytecode (scripts/pyr/PyramidProbe, paper 26.3 b222, cont-160):
    //   FULL accumulated: STRUCT_STARTS r11, BIOMES r3, TERRAIN r2,
    //   FEATURES r1, INITIALIZE_LIGHT r1.
    // (the old values 8/2/1 staged a STRICT SUBSET — the walk still had to
    // drag SS r9..r11 / BIOMES r3 / TERRAIN r2 rings itself, serializing the
    // ramp; staging the true rings converts that drag into LOW-prio
    // parking-gap work).
    private static final int SS_RING = 11;     // STRUCTURE_STARTS drag (FULL r11)
    private static final int BIOMES_RING = 3;  // BIOMES for ring-2 TERRAIN
    private static final int TERRAIN_RING = 2; // TERRAIN for window FULL

    private static volatile boolean ready;
    private static volatile boolean broken;
    private static final Object INIT_LOCK = new Object();

    // cached NMS handles (all reflective — no net.minecraft imports: the
    // concurrentutil/Priority + moonrise scheduler classes are not all on
    // the companion compile classpath, and reflection survives remapping)
    private static Method mGetHandle;            // CraftWorld -> ServerLevel
    private static Method mGetScheduler;         // ServerLevel.moonrise$getChunkTaskScheduler
    private static Method mBegin;                // ChunkTaskScheduler.beginChunkLoadForNonFullSync
    private static Method mSetPriority;          // ChunkTaskScheduler.setPriority(int,int,Priority)
    private static Object ST_SS, ST_BIOMES, ST_TERRAIN, ST_FEATURES; // ChunkStatus constants
    private static Object PRIO;                  // Priority constant
    private static Object PRIO_LOW;              // Priority.LOW (demotion pass)
    private static Object PRIO_HIGH;             // Priority.HIGH (window promotion)
    private static Object PRIO_HIGHEST;          // Priority.HIGHEST (direct arm)
    private static Object ST_FULL;               // ChunkStatus.FULL (direct arm)
    private static Method mSchedLoad;            // scheduleChunkLoad(x,z,suppressTickets,toStatus,interactive,prio,cb)
    /** direct-arm completion counters (crusschedarm). */
    static final java.util.concurrent.atomic.AtomicLong SCHED_DONE = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong SCHED_EXPECTED = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong SCHED_T0 = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong SCHED_LAST = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong SCHED_FULL = new java.util.concurrent.atomic.AtomicLong();
    static final java.util.concurrent.atomic.AtomicLong FULL_WALL_DONE = new java.util.concurrent.atomic.AtomicLong();
    static volatile org.bukkit.scheduler.BukkitTask FULL_POLL;
    private static volatile org.bukkit.plugin.java.JavaPlugin PLUGIN;
    private static volatile org.bukkit.scheduler.BukkitTask TIMER;

    // active window staging state
    private static volatile int[] pendingX, pendingZ;
    private static volatile Object[] pendingStatus;
    private static volatile boolean[] pendingDone;
    private static volatile int attemptsLeft;
    private static volatile World stageWorld;
    private static volatile int winRx, winRz, winN;

    /** Chebyshev outside-distance of (x,z) from the armed window rect. */
    private static int odOf(int x, int z) {
        int dx = x < winRx ? winRx - x : Math.max(0, x - (winRx + winN));
        int dz = z < winRz ? winRz - z : Math.max(0, z - (winRz + winN));
        return Math.max(dx, dz);
    }

    private static final AtomicLong STAGED_SS = new AtomicLong();
    private static final AtomicLong STAGED_BIOMES = new AtomicLong();
    private static final AtomicLong STAGED_TERRAIN = new AtomicLong();
    private static final AtomicLong ATTEMPTS = new AtomicLong();
    private static final AtomicLong DEMOTED = new AtomicLong();
    private static volatile boolean demoted;
    private static volatile String lastStage = "never armed";

    // ticket-union demotion radius (cont-160): forceload level-31 tickets at
    // the rect corners load a ~20x20 union (od <= 4); +1 ring of safety —
    // setPriority no-ops for holders that do not exist.
    private static final int DEMOTE_RING = 5;

    private CoverStage() {
    }

    public static boolean enabled() {
        return stage() > 0;
    }

    private static int stage() {
        try {
            return Integer.parseInt(System.getenv(ENV_STAGE).trim());
        } catch (Throwable t) {
            return 0;
        }
    }

    private static String prioName() {
        String p = System.getenv(ENV_PRIO);
        return (p == null || p.isBlank()) ? "LOW" : p.trim();
    }

    /** Called reflectively from CrusstyGenPlugin right after GenStats.window
     *  arms the rect (window command). The forceload command lands one rcon
     *  round-trip later, so a 2-tick retry timer wins the race and stages as
     *  soon as the ticket pass has created the margin holders. */
    /** window-3: stage the interior SS/BIOMES too (SyncGen inline pass). */
    private static volatile boolean SYNC_INTERIOR = false;

    public static void onWindowArmed(org.bukkit.plugin.java.JavaPlugin plugin,
                                     World world, int rx, int rz, int n) {
        onWindowArmed(plugin, world, rx, rz, n, false);
    }

    /**
     * syncInterior=true (cont-163 window-3): additionally stage the window
     * interior's SS/BIOMES dependency statuses (SyncGen mode — the inline
     * full-chain pass then starts warm instead of cascading the first row).
     */
    public static void onWindowArmed(org.bukkit.plugin.java.JavaPlugin plugin,
                                     World world, int rx, int rz, int n, boolean syncInterior) {
        PLUGIN = plugin;
        SYNC_INTERIOR = syncInterior;
        cancelTimer();
        int st = stage();
        if (st <= 0 || world == null) {
            lastStage = "off (stage=" + st + ")";
            return;
        }
        winRx = rx;
        winRz = rz;
        winN = n;
        demoted = false;
        if (!initHandles()) {
            lastStage = "broken (reflection init failed)";
            return;
        }
        // Build the target lists: window rect is [rx..rx+n] inclusive.
        // outside-distance d of chunk (x,z) = Chebyshev distance outside the
        // rect (0 when inside). Staged set = control's own margin work:
        //   stage 1: STRUCTURE_STARTS for outside-distance 1..8 — kills the
        //     SS wave that gates the first BIOMES/TERRAIN creations. SS has
        //     writeRadius 0 and its pre-completion does not reorder the
        //     BIOMES/TERRAIN queues (they stay walk-order in both variants).
        //   stage 2: + BIOMES for outside-distance 1..2 and TERRAIN for
        //     outside-distance 1 (the full margin the window drags). This
        //     pre-completes deps of edge-chunk FEATURES => edge deco can run
        //     earlier => DECO-ORDER PARITY A/B IS MANDATORY for stage 2.
        List<int[]> tx = new ArrayList<>();
        List<Object[]> ts = new ArrayList<>();
        int ssCount = 0, bioCount = 0, terCount = 0;
        for (int dz = -SS_RING; dz <= n + SS_RING; dz++) {
            for (int dx = -SS_RING; dx <= n + SS_RING; dx++) {
                // outside-distance of the candidate chunk
                int ox = dx < 0 ? -dx : Math.max(0, dx - n);
                int oz = dz < 0 ? -dz : Math.max(0, dz - n);
                int od = Math.max(ox, oz);
                if (od > SS_RING) {
                    continue; // beyond r8 drag
                }
                if (od == 0 && !syncInterior) {
                    continue; // window interior (its own tickets own the fills)
                }
                Object status;
                if (od == 0) {
                    // cont-163 window-3 (syncInterior): stage the CHEAP
                    // dependency statuses of the INTERIOR — SS+REF+BIOMES —
                    // so the inline full-chain pass (SyncGen) starts warm.
                    // TERRAIN of the interior is NOT staged: the measured
                    // fills ARE the window.
                    if (st >= 2) {
                        status = ST_BIOMES;
                        bioCount++;
                    } else {
                        status = ST_SS;
                        ssCount++;
                    }
                } else if (st >= 5 && od <= 1) {
                    // cont-161 stage 5: FEATURES od<=1 staging — the ring
                    // whose deco WRITES the window. Queue it with the
                    // margin pass so edge deco runs concurrently with the
                    // window deco instead of as the post-window tail
                    // (deco_tail). Same deco-order noise class the gates
                    // already tolerate (per-chunk RNG is independent).
                    status = ST_FEATURES;
                    ssCount++; // reuse the counter slot for the stat line
                } else if (od == 0) {
                    continue;
                } else if (st >= 2 && od <= TERRAIN_RING) {
                    status = ST_TERRAIN;
                    terCount++;
                } else if (st >= 2 && od <= BIOMES_RING) {
                    status = ST_BIOMES;
                    bioCount++;
                } else {
                    status = ST_SS;
                    ssCount++;
                }
                tx.add(new int[]{rx + dx, rz + dz});
                ts.add(new Object[]{status});
            }
        }
        int[] px = new int[tx.size()];
        int[] pz = new int[tx.size()];
        Object[] ps = new Object[tx.size()];
        boolean[] pd = new boolean[tx.size()];
        for (int i = 0; i < tx.size(); i++) {
            px[i] = tx.get(i)[0];
            pz[i] = tx.get(i)[1];
            ps[i] = ts.get(i)[0];
        }
        pendingX = px;
        pendingZ = pz;
        pendingStatus = ps;
        pendingDone = pd;
        stageWorld = world;
        attemptsLeft = 25;
        STAGED_SS.set(0);
        STAGED_BIOMES.set(0);
        STAGED_TERRAIN.set(0);
        ATTEMPTS.set(0);
        lastStage = "armed stage=" + st + " prio=" + prioName()
                + " targets=" + tx.size() + " (ss=" + ssCount
                + " biomes=" + bioCount + " terrain=" + terCount + ")";
        LOG.info("[cover-stage] " + lastStage);
        if (pd.length == 0) {
            return;
        }
        TIMER = plugin.getServer().getScheduler().runTaskTimer(plugin,
                CoverStage::attempt, 2L, 2L);
    }

    /** One timer tick: stage every still-pending chunk. Idempotent —
     *  beginChunkLoadForNonFullSync returns true both when the chunk is
     *  already at/after the target status and when the gen target was set
     *  (upgradeGenTarget is a no-op for existing higher targets). */
    private static void attempt() {
        final int[] px = pendingX;
        final int[] pz = pendingZ;
        final Object[] ps = pendingStatus;
        final boolean[] pd = pendingDone;
        final World w = stageWorld;
        if (px == null || pz == null || pd == null || w == null) {
            cancelTimer();
            return;
        }
        if (attemptsLeft-- <= 0) {
            LOG.info("[cover-stage] give-up after 25 ticks: " + statsLine());
            cancelTimer();
            return;
        }
        Object scheduler = schedulerFor(w);
        if (scheduler == null) {
            return; // retry next tick (forceload not landed yet)
        }
        ATTEMPTS.incrementAndGet();
        // cont-160 stage 3: MARGIN DEMOTION. The honest window is armed via
        // forceload: each rect corner carries a level-31 ticket with a 9-chunk
        // read radius, so the ticket UNION is a ~20x20 region (measured: 400
        // noise fills for a 12x12 window) whose margin chunks (od >= 1) all
        // drag to FULL at NORMAL priority CONCURRENTLY with the window's own
        // TERRAIN fills — margin_fill_cpu ~42ms/ch of pure CFS-inflated wall
        // fighting the 144 window fills for the same 2 cores.
        //
        // The window's fill span, however, needs NONE of them: the TERRAIN
        // step of an in-window chunk reads only its own BIOMES + SS r9
        // (probe-verified accumulated deps), and the od-1 TERRAIN ring is
        // only consumed by window FEATURES (deco), which starts after the
        // fills. Demoting every union margin holder to LOW makes workers
        // drain the window first; any margin a window task actually blocks
        // on is re-raised by the dependency walk itself
        // (NewChunkHolder.getEffectivePriority = max(own, neighbour-     
        // requested), recalculateNeighbourPriorities on every transition) —
        // the same deadlock-free just-in-time mechanism the staging lever
        // relies on. ChunkHolderManager.setPriority no-ops for holders that
        // do not exist, so scanning the union ring od 1..5 is safe both
        // before and after the walk has dragged wider rings in.
        final int rx = winRx, rz = winRz, n = winN;
        if (stage() >= 3 && !demoted) {
            demoted = true;
            int dm = 0;
            try {
                for (int dz = -DEMOTE_RING; dz <= n + DEMOTE_RING; dz++) {
                    for (int dx = -DEMOTE_RING; dx <= n + DEMOTE_RING; dx++) {
                        int ox = dx < 0 ? -dx : Math.max(0, dx - n);
                        int oz = dz < 0 ? -dz : Math.max(0, dz - n);
                        int od = Math.max(ox, oz);
                        if (od == 0 || od > DEMOTE_RING) {
                            continue; // window rect keeps its ticket priority
                        }
                        mSetPriority.invoke(scheduler, rx + dx, rz + dz, PRIO_LOW);
                        dm++;
                    }
                }
                DEMOTED.set(dm);
                LOG.info("[cover-stage] margin demotion pass: " + dm + " chunks -> LOW");
            } catch (Throwable t) {
                broken = true;
                cancelTimer();
                LOG.warning("[cover-stage] demotion invoke failed, lever disabled: " + root(t));
                return;
            }
        }
        // cont-160 stage 4: WINDOW PROMOTION — the counterweight to the
        // demotion pass. Demoting queued margins cannot retract the NORMAL
        // neighbour-requests the walk already created (getEffectivePriority
        // = max(own, requested) keeps cascaded margins NORMAL), so the
        // robust ordering lever is to RAISE the window rect to HIGH: window
        // tasks are created LATER than the demotion (SS/BIOMES waves first),
        // and a task inherits its holder's effective priority at creation
        // time — so every window task enters the queue above the margins.
        // The walk re-raises od-1 TERRAIN just-in-time for FEATURES exactly
        // as before. HIGH window tasks only beat margins in the worker
        // queue; nothing else changes.
        if (stage() >= 4) {
            int pm = 0;
            try {
                for (int dz = 0; dz <= n; dz++) {
                    for (int dx = 0; dx <= n; dx++) {
                        mSetPriority.invoke(scheduler, rx + dx, rz + dz, PRIO_HIGH);
                        pm++;
                    }
                }
            } catch (Throwable t) {
                broken = true;
                cancelTimer();
                LOG.warning("[cover-stage] promotion invoke failed, lever disabled: " + root(t));
                return;
            }
        }
        int left = 0;
        try {
            for (int i = 0; i < px.length; i++) {
                if (pd[i]) {
                    continue;
                }
                // cont-161 stage 5: od<=1 chunks are the window deco's
                // DIRECT dependencies (FEATURES r1 = the ring that writes
                // the window) — stage them at HIGH so the od=1 chain runs
                // CONCURRENTLY with the window work instead of only in
                // worker-park gaps (LOW). od>=2 margins keep LOW.
                Object prio = stage() >= 5 && odOf(px[i], pz[i]) <= 1
                        ? PRIO_HIGH : PRIO;
                Object r = mBegin.invoke(scheduler, px[i], pz[i], ps[i], prio);
                boolean ok = r instanceof Boolean b && b;
                if (ok) {
                    pd[i] = true;
                    if (ps[i] == ST_TERRAIN) {
                        STAGED_TERRAIN.incrementAndGet();
                    } else if (ps[i] == ST_BIOMES) {
                        STAGED_BIOMES.incrementAndGet();
                    } else {
                        STAGED_SS.incrementAndGet();
                    }
                } else {
                    left++;
                }
            }
        } catch (Throwable t) {
            broken = true;
            cancelTimer();
            LOG.warning("[cover-stage] staging invoke failed, lever disabled: " + root(t));
            return;
        }
        if (left == 0) {
            lastStage = "staged prio=" + prioName() + " ss=" + STAGED_SS.get()
                    + " biomes=" + STAGED_BIOMES.get()
                    + " terrain=" + STAGED_TERRAIN.get()
                    + " attempts=" + ATTEMPTS.get();
            LOG.info("[cover-stage] " + lastStage);
            cancelTimer();
        }
    }

    private static void cancelTimer() {
        org.bukkit.scheduler.BukkitTask t = TIMER;
        TIMER = null;
        if (t != null) {
            try {
                t.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    /**
     * cont-163 window-4 (direct arm): bypass the ticket-propagation pacing
     * entirely — burst the whole rect's FULL-chain gen targets straight into
     * the moonrise AreaDependentQueue via scheduleChunkLoad(FULL,
     * suppressTickets=true, HIGHEST). The propagation (per-tick rhythm) was
     * the window's pacing wall; the direct burst submits all 144 chains
     * immediately and the workers drain them at full rate. The completion
     * consumer counts FULL arrivals (SCHED_DONE) for the rcon probe.
     * MUST run on the main thread (holder/task creation).
     */
    public static void directArm(org.bukkit.plugin.java.JavaPlugin plugin,
                                 World world, int rx, int rz, int n) {
        PLUGIN = plugin;
        if (!initHandles()) {
            lastStage = "broken (reflection init failed)";
            return;
        }
        SCHED_EXPECTED.set((long) (n + 1) * (n + 1));
        SCHED_DONE.set(0);
        final World w = world;
        final int frx = rx, frz = rz, fn = n;
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
            try {
                Object scheduler = schedulerFor(w);
                if (scheduler == null) {
                    LOG.warning("[schedarm] scheduler resolve failed");
                    return;
                }
                // cont-163 window-5: the onLoad callbacks fire on the DISK
                // load resolution, NOT the generation completion — the honest
                // wall = the tick-poll of the actual FULL-ness of all rect
                // chunks (Level.getChunk(x,z) returns the LevelChunk only at
                // FULL). The moonrise dependency system deduplicates the
                // shared neighbor chains; the tasks drain in parallel.
                final long t0 = System.nanoTime();
                java.util.function.Consumer<Object> cb = ch -> SCHED_DONE.incrementAndGet();
                for (int dz = 0; dz <= fn; dz++) {
                    for (int dx = 0; dx <= fn; dx++) {
                        mSchedLoad.invoke(scheduler, frx + dx, frz + dz,
                                Boolean.TRUE, ST_FULL, Boolean.FALSE,
                                PRIO_HIGHEST, cb);
                    }
                }
                SCHED_T0.set(t0);
                // tick-poll: when every rect chunk is a FULL LevelChunk, the
                // wall lands in SCHED_LAST (the honest metric)
                Object nmsWorld2 = null;
                try {
                    nmsWorld2 = w.getClass().getMethod("getHandle").invoke(w);
                } catch (Throwable ignored) {
                }
                final Object[] fw = {nmsWorld2};
                final int[][] rect = new int[(fn + 1) * (fn + 1)][];
                int ri = 0;
                for (int dz = 0; dz <= fn; dz++) {
                    for (int dx = 0; dx <= fn; dx++) {
                        rect[ri++] = new int[]{frx + dx, frz + dz};
                    }
                }
                FULL_POLL = org.bukkit.Bukkit.getScheduler().runTaskTimer(plugin, () -> {
                    try {
                        java.lang.reflect.Method mGetChunkAt = fw[0].getClass()
                                .getMethod("getChunk", int.class, int.class);
                        int full = 0;
                        for (int[] c : rect) {
                            if (mGetChunkAt.invoke(fw[0], c[0], c[1]) != null) {
                                full++;
                            }
                        }
                        SCHED_FULL.set(full);
                        if (full >= rect.length) {
                            SCHED_LAST.set(System.nanoTime());
                            org.bukkit.scheduler.BukkitTask self = FULL_POLL;
                            if (self != null) {
                                self.cancel();
                                FULL_POLL = null;
                            }
                            LOG.info(String.format("[schedarm] FULL wall=%dms per-chunk=%.2f over %d chunks",
                                    (SCHED_LAST.get() - SCHED_T0.get()) / 1_000_000L,
                                    (SCHED_LAST.get() - SCHED_T0.get()) / 1_000_000.0 / rect.length,
                                    rect.length));
                            FULL_WALL_DONE.set(1);
                        }
                    } catch (Throwable t2) {
                        LOG.warning("[schedarm] poll failed: " + t2);
                    }
                }, 1L, 1L);
                lastStage = "directArm submitted " + SCHED_EXPECTED.get() + " FULL chains";
                LOG.info("[schedarm] " + lastStage);
            } catch (Throwable t) {
                broken = true;
                LOG.warning("[schedarm] burst failed: " + t);
            }
        });
    }

    /** crusschedarm completion probe: FULL-ness + the honest FULL wall (ms). */
    public static String schedStat() {
        long t0 = SCHED_T0.get();
        long last = SCHED_LAST.get();
        long wallMs = (t0 > 0 && last > t0 && FULL_WALL_DONE.get() > 0)
                ? (last - t0) / 1_000_000L : -1;
        return "schedarm done=" + SCHED_DONE.get() + "/" + SCHED_EXPECTED.get()
                + " full=" + SCHED_FULL.get() + "/" + SCHED_EXPECTED.get()
                + " wall=" + wallMs + "ms per-chunk="
                + (wallMs > 0 ? String.format("%.2f", wallMs / (double) SCHED_EXPECTED.get()) : "-");
    }

    /** crussyncgen-free diagnostics: appended to the crusgenstats tail by
     *  CrusstyGenPlugin (reflective, like LightDivert.statsLine). */
    public static String statsLine() {
        StringBuilder sb = new StringBuilder("[cover-stage stage=").append(stage());
        if (broken) {
            sb.append(" BROKEN");
        }
        sb.append(' ').append(lastStage);
        if (DEMOTED.get() > 0) {
            sb.append(" demoted=").append(DEMOTED.get());
        }
        return sb.append(']').toString();
    }

    /** crusgenstats reset / window re-arm hygiene. */
    public static void reset() {
        cancelTimer();
        pendingX = null;
        pendingZ = null;
        pendingStatus = null;
        pendingDone = null;
        stageWorld = null;
        lastStage = "reset";
        DEMOTED.set(0);
        demoted = false;
    }

    // ------------------------------------------------------------------
    // reflection plumbing (one-time, fail-permanent like RingsWarmup)
    // ------------------------------------------------------------------

    private static boolean initHandles() {
        if (ready) {
            return true;
        }
        if (broken) {
            return false;
        }
        synchronized (INIT_LOCK) {
            if (ready) {
                return true;
            }
            if (broken) {
                return false;
            }
            try {
                Class<?> craftWorld = Class.forName("org.bukkit.craftbukkit.CraftWorld");
                mGetHandle = craftWorld.getMethod("getHandle");
                Class<?> serverLevel = mGetHandle.getReturnType();
                Method sched = null;
                for (Method m : serverLevel.getMethods()) {
                    if (m.getName().equals("moonrise$getChunkTaskScheduler")
                            && m.getParameterCount() == 0) {
                        sched = m;
                        break;
                    }
                }
                if (sched == null) {
                    throw new NoSuchMethodException(
                            "ServerLevel.moonrise$getChunkTaskScheduler not found");
                }
                sched.setAccessible(true);
                mGetScheduler = sched;
                Class<?> schedClass = Class.forName(
                        "ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
                Class<?> statusClass = Class.forName(
                        "net.minecraft.world.level.chunk.status.ChunkStatus");
                Class<?> prioClass = Class.forName(
                        "ca.spottedleaf.concurrentutil.util.Priority");
                mBegin = schedClass.getMethod("beginChunkLoadForNonFullSync",
                        int.class, int.class, statusClass, prioClass);
                mBegin.setAccessible(true);
                mSetPriority = schedClass.getMethod("setPriority",
                        int.class, int.class, prioClass);
                mSetPriority.setAccessible(true);
                ST_SS = statusClass.getField("STRUCTURE_STARTS").get(null);
                ST_BIOMES = statusClass.getField("BIOMES").get(null);
                ST_TERRAIN = statusClass.getField("TERRAIN").get(null);
                ST_FEATURES = statusClass.getField("FEATURES").get(null);
                @SuppressWarnings({"unchecked", "rawtypes"})
                Object p = Enum.valueOf((Class<? extends Enum>) prioClass, prioName());
                PRIO = p;
                PRIO_LOW = Enum.valueOf((Class<? extends Enum>) prioClass, "LOW");
                PRIO_HIGH = Enum.valueOf((Class<? extends Enum>) prioClass, "HIGH");
                PRIO_HIGHEST = Enum.valueOf((Class<? extends Enum>) prioClass, "HIGHEST");
                ST_FULL = statusClass.getField("FULL").get(null);
                mSchedLoad = schedClass.getMethod("scheduleChunkLoad",
                        int.class, int.class, boolean.class, statusClass,
                        boolean.class, prioClass, java.util.function.Consumer.class);
                mSchedLoad.setAccessible(true);
                ready = true;
                LOG.info("[cover-stage] bridge ready (prio=" + prioName() + ")");
            } catch (Throwable t) {
                broken = true;
                LOG.warning("[cover-stage] bridge unavailable (vanilla timing stays): "
                        + root(t));
            }
            return ready;
        }
    }

    private static Object schedulerFor(World w) {
        try {
            Object nms = mGetHandle.invoke(w);
            return mGetScheduler.invoke(nms);
        } catch (Throwable t) {
            broken = true;
            LOG.warning("[cover-stage] scheduler lookup failed, lever disabled: " + root(t));
            return null;
        }
    }

    private static Throwable root(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) {
            c = c.getCause();
        }
        return c;
    }
}
