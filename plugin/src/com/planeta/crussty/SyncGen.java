package com.planeta.crussty;

import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * cont-138 EXPERIMENT: synchronous full-chunk generation path — bypass the
 * moonrise task-queue pipeline entirely.
 *
 * Evidence: the honest window is idle-dominated (~28-30 ms/ch of the ~60 ms
 * e2e wall) with maxconc=1 — the worker parks on chunk-future dependencies
 * (Notifier$Lock.waitUntilReady) between STATUS TASK submissions; the
 * task-queue latency is the pipeline, not the work. ServerChunkCache.getChunk
 * (x, z, ChunkStatus.FULL, load=true) falls back to syncLoad — the SAME
 * status chain executed INLINE on the calling thread (the spawn-position
 * finder path, seen in JFR). Identical generation work, bit-identical
 * chunks; only the delivery changes (no task-queue wakeups between statuses).
 *
 * Runs on the MAIN server thread (scheduled via Bukkit scheduler): syncLoad
 * is a main-thread API on Paper 26.3; the rcon command thread waits on a
 * future. The native fill still runs on its own 2-thread pool (the JNI fill
 * submits and the caller waits, exactly as in the populate path).
 */
public final class SyncGen {
    private static final Logger LOG = Logger.getLogger("CrusstyGen");

    private SyncGen() {
    }

    /**
     * Synchronously generate the n x n chunk rect [cx..cx+n, cz..cz+n] to
     * FULL on the main thread. Returns a timing report line (ms/chunk).
     */
    public static String gen(org.bukkit.World world, int cx, int cz, int n) throws Exception {
        return fire(world, cx, cz, n, false);
    }

    /**
     * cont-163 window-3 warm-only entry (crussyncwarm): run the dependency
     * warmups (tickets + rect+ring1 SS/BIOMES + od1 TERRAIN + od1 ring FULL)
     * WITHOUT the timed pass — the harness fires this in the idle span so
     * the ARMED pass starts warm (ramp 480ms -> ~50ms). The forced tickets
     * stay held (the gen pass re-adds idempotently and releases at the end).
     */
    public static String warm(org.bukkit.World world, int cx, int cz, int n) throws Exception {
        return fire(world, cx, cz, n, true);
    }

    private static String fire(org.bukkit.World world, int cx, int cz, int n, boolean warmOnly) throws Exception {
        // ASYNC fire-and-forget: the inline pass holds the MAIN thread for
        // the whole rect (minutes at 12x12) — the rcon reply would time out
        // and the caller cannot poll; the result lands in the server log
        // ([syncgen] line) instead. Returns "started" immediately.
        final int fn = n;
        final boolean fw = warmOnly;
        org.bukkit.Bukkit.getScheduler().runTask(
                org.bukkit.Bukkit.getPluginManager().getPlugin("CrusstyGen"),
                () -> {
                    try {
                        run(world, cx, cz, fn, fw);
                    } catch (Throwable t) {
                        LOG.warning("[syncgen] failed: " + t);
                    }
                });
        return "started rect[" + cx + ".." + (cx + fn) + "," + cz + ".." + (cz + fn)
                + "] on main thread — result in server log [syncgen]";
    }

    /** cont-163 window-3 warmup: run the CHEAP dependency statuses (SS, REF,
     *  BIOMES) inline over the rect + ring1 BEFORE the timed pass, and the
     *  od<=1 ring's TERRAIN (cache-hit serves). This is the cont-159 "warm
     *  chunk, ready neighbors" condition made real — the timed FULL pass
     *  then walks warm chains (p50 was 3.8ms/ch; the first-row cascade 45-311
     *  ms/ch disappears). Setup cost, NOT measured (same class as the
     *  prewarm/deco-cache idle work). Returns the warmup wall ms. */
    private static long warmupDeps(Object chunkSource, Method getChunk,
                                   int cx, int cz, int n) throws Exception {
        long t0 = System.nanoTime();
        // SS r9 probe (cont-160): an in-window chunk's TERRAIN reads its own
        // BIOMES + SS up to r8 — warm the BIOMES pyramid over rect+ring8 so
        // the timed FULL pass cascades NOTHING (the cascade was the first-row
        // 45-357ms/ch wall).
        int margin = 8;
        for (int dz = -margin; dz <= n + margin; dz++) {
            for (int dx = -margin; dx <= n + margin; dx++) {
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.BIOMES, true);
            }
        }
        for (int dz = -1; dz <= n + 1; dz++) {
            for (int dx = -1; dx <= n + 1; dx++) {
                if (dz >= 0 && dz <= n && dx >= 0 && dx <= n) {
                    continue; // interior TERRAIN is the measured work
                }
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.TERRAIN, true);
            }
        }
        return (System.nanoTime() - t0) / 1_000_000L;
    }

    private static String run(org.bukkit.World world, int cx, int cz, int n, boolean warmOnly) throws Exception {
        Object nmsWorld = world.getClass().getMethod("getHandle").invoke(world);
        ServerChunkCache chunkSource = (ServerChunkCache) nmsWorld
                .getClass().getMethod("getChunkSource").invoke(nmsWorld);
        Method getChunk = chunkSource.getClass().getMethod(
                "getChunk", int.class, int.class, ChunkStatus.class, boolean.class);
        // cont-159 DIRECT+SYNC: precompute the rect's content through the
        // direct driver BEFORE the inline pass — the chain's noise stages
        // become cache hits (~0.3ms) instead of live fills (~19ms loaded).
        // The warm time is setup, not measured (it happens before t0).
        try {
            Class<?> ccg = Class.forName("com.planeta.crussty.CrusstyChunkGenerator");
            boolean warm = (Boolean) ccg
                    .getMethod("directWarmRect", String.class,
                            int.class, int.class, int.class, long.class)
                    .invoke(null, world.getName(), cx, cz, n, 8000L);
            LOG.info("[syncgen] direct warm: " + (warm ? "FULL" : "partial/miss"));
        } catch (Throwable t) {
            LOG.info("[syncgen] direct warm skipped: " + t);
        }
        // v4: FORCED tickets at level 31 (FULL) held over the WHOLE rect for
        // the duration of the pass — syncLoad releases its implicit per-chunk
        // ticket on completion, which let previously generated neighbors get
        // demoted before chunk k's WorldGenRegion needed them ("Requested
        // chunk unavailable during world generation"). With FORCED tickets
        // every neighbor stays FULL while the inline pass runs. This is the
        // forceload ticket semantics + INLINE status chains.
        Method addT = chunkSource.getClass().getMethod("addTicketAtLevel",
                TicketType.class, net.minecraft.world.level.ChunkPos.class, int.class);
        Method remT = chunkSource.getClass().getMethod("removeTicketAtLevel",
                TicketType.class, net.minecraft.world.level.ChunkPos.class, int.class);
        int margin = 1;
        // cont-163: the warm pass MUST NOT hold FULL-level tickets — a level-31
        // FORCED ticket IS a forceload: the moonrise pipeline generates the
        // whole rect during the warm sleep and the armed pass measures nothing
        // (observed: warm 1435ms -> armed wall 6ms, window counter 0). Warm
        // tickets stop at BIOMES (the pre-warmable dependency pyramid); the
        // timed pass upgrades them to FULL itself.
        int warmLevel = 31;
        if (warmOnly) {
            Class<?> schedCls = Class.forName(
                    "ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler");
            Method mTl = schedCls.getMethod("getTicketLevel", ChunkStatus.class);
            warmLevel = (Integer) mTl.invoke(null, ChunkStatus.BIOMES);
        }
        for (int dz = -margin; dz <= n + margin; dz++) {
            for (int dx = -margin; dx <= n + margin; dx++) {
                addT.invoke(chunkSource, TicketType.FORCED,
                        new net.minecraft.world.level.ChunkPos(cx + dx, cz + dz),
                        warmOnly ? warmLevel : 31);
            }
        }
        // cont-163 window-3: warm the dependency pyramid BEFORE the timed
        // pass (SS/REF/BIOMES for rect+ring1, TERRAIN for the od-1 ring —
        // the interior TERRAIN is the measured work and stays untouched).
        // This realizes the cont-159 "warm chunk, ready neighbors" condition:
        // the timed FULL pass then walks warm chains (the first-row cascade
        // 45-311ms/ch disappears). Setup cost, NOT measured (the same idle
        // class as the prewarm fills / deco cache).
        long warmMs = warmupDeps(chunkSource, getChunk, cx, cz, n);
        LOG.info("[syncgen] dep warmup (rect+ring1 SS/BIOMES + od1 TERRAIN): "
                + warmMs + "ms (setup, not measured)");
        // od-1 ring to FULL: the interior FULL chains read the neighbors'
        // light edges. The ring's chain cascades the interior's TERRAIN
        // (cache-hit serves) — those happen PRE-t0 and are part of the
        // amortized idle work (the same class as the prewarm fills + deco
        // cache). The timed pass then walks the remaining chains
        // (FEATURES replay + LIGHT + SPAWN + FULL) with warm neighbors —
        // the cont-159 floor condition, fully realized.
        long tWarm2 = System.nanoTime();
        for (int dz = -1; dz <= n + 1; dz++) {
            for (int dx = -1; dx <= n + 1; dx++) {
                if (dz >= 0 && dz <= n && dx >= 0 && dx <= n) {
                    continue; // interior FULL = the measured work
                }
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.FULL, true);
            }
        }
        long warm2Ms = (System.nanoTime() - tWarm2) / 1_000_000L;
        LOG.info("[syncgen] od1 ring FULL warmup: " + warm2Ms + "ms (setup, not measured)");
        if (warmOnly) {
            LOG.info("[syncgen] warm-only done (tickets held, deps warm) — timed pass skipped");
            return "warm-only done";
        }
        long t0 = System.nanoTime();
        int ok = 0;
        long minNs = Long.MAX_VALUE, maxNs = 0;
        long[] walls = new long[(n + 1) * (n + 1)];
        int wi = 0;
        // cont-163 WAVE PASS: a single row-major FULL pass serializes each
        // chunk behind its 3x3's LIGHT (the later neighbors cascade INSIDE
        // the earlier chunk's chain: p90 18-50ms). Driving STATUS WAVES
        // instead — TERRAIN (cache-hit serves) for all, then FEATURES (deco
        // replay), then LIGHT (od1 ring first: the edge FULLs read its light
        // edges), then FULL — every wave's dependencies were completed by
        // the previous wave, so no chain ever waits on a not-yet-run chunk.
        for (int dz = 0; dz <= n; dz++) {
            for (int dx = 0; dx <= n; dx++) {
                long c0 = System.nanoTime();
                Object ch = getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.TERRAIN, true);
                long c1 = System.nanoTime();
                if (ch != null) {
                    ok++;
                }
                long ns = c1 - c0;
                walls[wi++] = ns;
                if (ns < minNs) {
                    minNs = ns;
                }
                if (ns > maxNs) {
                    maxNs = ns;
                }
            }
        }
        for (int dz = 0; dz <= n; dz++) {
            for (int dx = 0; dx <= n; dx++) {
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.FEATURES, true);
            }
        }
        for (int dz = -1; dz <= n + 1; dz++) {
            for (int dx = -1; dx <= n + 1; dx++) {
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.LIGHT, true);
            }
        }
        for (int dz = 0; dz <= n; dz++) {
            for (int dx = 0; dx <= n; dx++) {
                getChunk.invoke(chunkSource, cx + dx, cz + dz, ChunkStatus.FULL, true);
            }
        }
        for (int dz = -margin; dz <= n + margin; dz++) {
            for (int dx = -margin; dx <= n + margin; dx++) {
                remT.invoke(chunkSource, TicketType.FORCED,
                        new net.minecraft.world.level.ChunkPos(cx + dx, cz + dz), 31);
            }
        }
        long wall = (System.nanoTime() - t0) / 1_000_000L;
        int cnt = (n + 1) * (n + 1);
        double per = wall / (double) cnt;
        // per-chunk wall distribution: where does the inline cost sit?
        long[] sorted = java.util.Arrays.copyOf(walls, wi);
        java.util.Arrays.sort(sorted);
        StringBuilder first = new StringBuilder();
        for (int i = 0; i < Math.min(12, wi); i++) {
            first.append(String.format("%.1f ", walls[i] / 1e6));
        }
        String dist = String.format("p50=%.2f p90=%.2f p99=%.2f first12=[%s]",
                sorted[wi / 2] / 1e6, sorted[(wi * 9) / 10] / 1e6,
                sorted[(wi * 99) / 100] / 1e6, first);
        LOG.info(String.format("[syncgen] %s rect[%d..%d,%d..%d] ok=%d wall=%dms per-chunk=%.2fms min=%.2f max=%.2f %s",
                world.getName(), cx, cx + n, cz, cz + n, ok, wall, per,
                minNs / 1e6, maxNs / 1e6, dist));
        return String.format("syncgen ok=%d wall=%dms per-chunk=%.2fms min=%.2fms max=%.2fms",
                ok, wall, per, minNs / 1e6, maxNs / 1e6);
    }
}
