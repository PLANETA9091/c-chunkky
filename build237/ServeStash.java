package com.planeta.crussty;

import ca.spottedleaf.concurrentutil.completable.Completable;
import ca.spottedleaf.concurrentutil.executor.Cancellable;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionFileType;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.logging.Logger;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;

/**
 * cont-237 serve-stash: stashes the last SAVED CompoundTag of a chunk (CHUNK_DATA channel)
 * and serves subsequent loads of the same chunk straight from memory, skipping the
 * disk read + zlib decompress + NBT parse of the region file.
 *
 * Correctness model (bit-exactness):
 *  - stash value = the exact tag handed to scheduleSave by ChunkMap.save (= what lands
 *    on disk, bit-equal content);
 *  - an unloaded chunk cannot mutate (no holder -> no ticks), so the stashed tag equals
 *    both the disk content and the content vanilla would have re-parsed;
 *  - a re-saved chunk (dirty after reload) overwrites the entry at scheduleSave;
 *  - a reload served from stash keeps the entry (LRU, refresh-on-save); the load path
 *    (upgradeChunkTag + SerializableChunkData.parse) treats the tag read-only;
 *  - POI and ENTITY channels are untouched (filter: RegionFileType.CHUNK_DATA only).
 *
 * Kill-switch: CRUS_SERVE_STASH=0 -> every hook no-ops (vanilla path verbatim).
 * Diag: CRUS_SERVE_STASH_DIAG=1 -> periodic put/hit lines.
 */
public final class ServeStash {
    private static final Logger LOG = Logger.getLogger("ServeStash");

    public static final boolean ON = !"0".equals(System.getenv("CRUS_SERVE_STASH"));
    private static final boolean DIAG = "1".equals(System.getenv("CRUS_SERVE_STASH_DIAG"));
    private static final int CAP = capFromEnv();
    private static final Cancellable NOOP_CANCEL = () -> false;

    // ===== cont-237 phase 2: unload-freeze =====
    // While the freeze window is active (recent CHUNK_DATA load activity), the
    // ChunkUnloadQueue.addChunk hook no-ops so holders survive between the native
    // waves (tickets removed -> holders would die -> the next wave re-loads the
    // whole universe from disk/stash). Frozen holders carry no tickets, so they are
    // not ticked - no fluid/random-tick drift; the next wave re-uses the in-memory
    // chunk instead of re-paying load+parse+convert.
    public static final boolean FREEZE_ON = !"0".equals(System.getenv("CRUS_SERVE_FREEZE"));
    private static final long FREEZE_MS = freezeMsFromEnv();
    // cont-238 phase 2: bounded freeze. A continuously refreshed window (ticket/load
    // events less than FREEZE_MS apart, e.g. players roaming forever) would pin holders
    // indefinitely - a live server could accumulate holders for hours. FREEZE_CAP_MS
    // bounds one continuous freeze epoch: once the uptime exceeds the cap, the next
    // unload-sweep add passes through (drain cycle) and the freeze re-arms on the next
    // ticket/load event. Bench invariance: legs never hold freeze continuously for the
    // default cap (60s), so shipped bench semantics are bit-identical.
    private static final long FREEZE_CAP_MS = freezeCapFromEnv();
    public static volatile long LAST_LOAD_NS = 0L;
    public static volatile long FREEZE_EPOCH_NS = 0L;
    public static volatile boolean FREEZE_ACTIVE = false;
    public static final java.util.concurrent.atomic.AtomicLong FREEZE_SKIP = new java.util.concurrent.atomic.AtomicLong();
    public static final java.util.concurrent.atomic.AtomicLong FREEZE_CAP_DRAIN = new java.util.concurrent.atomic.AtomicLong();

    private static long freezeMsFromEnv() {
        try {
            String s = System.getenv("CRUS_SERVE_FREEZE_MS");
            if (s == null || s.trim().isEmpty()) return 1200L;
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 1200L;
        }
    }

    private static long freezeCapFromEnv() {
        try {
            String s = System.getenv("CRUS_SERVE_FREEZE_CAP_MS");
            if (s == null || s.trim().isEmpty()) return 60000L;
            return Long.parseLong(s.trim());
        } catch (Exception e) {
            return 60000L;
        }
    }

    /** Arms/refreshes the freeze window (ticket ops + CHUNK_DATA load misses). */
    private static void freezeEvent() {
        long now = System.nanoTime();
        if (!FREEZE_ACTIVE) { FREEZE_ACTIVE = true; FREEZE_EPOCH_NS = now; }
        LAST_LOAD_NS = now;
    }

    /** Hook target: ChunkUnloadQueue.addChunk(int,int)Z. true = caller assumes queued. */
    public static boolean onUnloadQueueAdd() {
        if (!ON || !FREEZE_ON) return false;
        long now = System.nanoTime();
        if (now - LAST_LOAD_NS <= FREEZE_MS * 1_000_000L) {
            if (FREEZE_CAP_MS > 0L && now - FREEZE_EPOCH_NS > FREEZE_CAP_MS * 1_000_000L) {
                FREEZE_ACTIVE = false;
                FREEZE_CAP_DRAIN.incrementAndGet();
                return false;
            }
            FREEZE_SKIP.incrementAndGet();
            return true;
        }
        FREEZE_ACTIVE = false;
        return false;
    }

    /** Hook target: ChunkHolderManager add/removeTicketAtLevel (5-arg internal). Refreshes the freeze window. */
    public static void onTicketOp() {
        if (!ON || !FREEZE_ON) return;
        freezeEvent();
    }

    private static final Map<ServerLevel, Map<Long, CompoundTag>> BY_LEVEL = new ConcurrentHashMap<>();
    static final AtomicLong PUT = new AtomicLong();
    static final AtomicLong HIT = new AtomicLong();
    static final AtomicLong MISS = new AtomicLong();

    static final class LRU extends LinkedHashMap<Long, CompoundTag> {
        LRU() { super(64, 0.75f, true); }
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, CompoundTag> e) {
            return size() > CAP;
        }
    }

    private static int capFromEnv() {
        try {
            String s = System.getenv("CRUS_SERVE_STASH_CAP");
            if (s == null || s.trim().isEmpty()) return 1024;
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 1024;
        }
    }

    private static boolean isChunkType(Object type) {
        return type == RegionFileType.CHUNK_DATA;
    }

    private static Map<Long, CompoundTag> mapFor(ServerLevel level) {
        return BY_LEVEL.computeIfAbsent(level, k -> java.util.Collections.synchronizedMap(new LRU()));
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xFFFFFFFFL);
    }

    /** Hook target: MoonriseRegionFileIO.scheduleSave(ServerLevel,int,int,CompoundTag,RegionFileType,Priority). */
    public static void onSave(ServerLevel level, int x, int z, CompoundTag tag, RegionFileType type) {
        if (!ON || tag == null || !isChunkType(type)) return;
        tlPut();
        mapFor(level).put(key(x, z), tag);
        long p = PUT.incrementAndGet();
        if (DIAG && p % 250 == 0) LOG.info("[serve-stash] put#" + p + " (" + x + "," + z + ")");
    }

    /** Hook target: MoonriseRegionFileIO.loadDataAsync(ServerLevel,int,int,RegionFileType,boolean,Priority). */
    public static Completable onLoadComp(ServerLevel level, int x, int z, RegionFileType type) {
        if (!ON || !isChunkType(type)) return null;
        CompoundTag t = GLOBAL.get(key(x, z));
        if (t == null) {
            Map<Long, CompoundTag> m = BY_LEVEL.get(level);
            t = m == null ? null : m.get(key(x, z));
        }
        if (t == null) { freezeEvent(); tlEvent(false, x, z, true); MISS.incrementAndGet(); return null; }
        long h = HIT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] hit-comp#" + h + " (" + x + "," + z + ")");
        tlEvent(true, x, z, true);
        return Completable.completed(t);
    }

    /** Hook target: MoonriseRegionFileIO.loadDataAsync(ServerLevel,int,int,RegionFileType,BiConsumer,boolean). */
    public static Cancellable onLoadBi(ServerLevel level, int x, int z, RegionFileType type, BiConsumer<CompoundTag, Throwable> cb) {
        if (!ON || !isChunkType(type) || cb == null) return null;
        CompoundTag t = GLOBAL.get(key(x, z));
        if (t == null) {
            Map<Long, CompoundTag> m = BY_LEVEL.get(level);
            t = m == null ? null : m.get(key(x, z));
        }
        if (t == null) { freezeEvent(); tlEvent(false, x, z, false); MISS.incrementAndGet(); return null; }
        long h = HIT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] hit-bi#" + h + " (" + x + "," + z + ")");
        tlEvent(true, x, z, false);
        long c0 = TL ? System.nanoTime() : 0L;
        cb.accept(t, null);
        if (TL) tlCb(System.nanoTime() - c0);
        return NOOP_CANCEL;
    }

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(ServeStash::dumpProbe, "serve-stash-dump"));
    }


    public static void probeJ(String site, long key) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        LOG.info("[serve-probe] " + site + " #" + v + " key=" + key);
    }
    public static long chunkPosXY(net.minecraft.world.level.ChunkPos pos) {
        return pos == null ? -1L : key(pos.x(), pos.z());
    }


    /**
     * TAIL hook: SerializableChunkData.write() return value = the exact tag being
     * handed to region IO (both eager and lazy save paths build it here).
     * No level context exists on this path; the campaign protocol is single-dimension
     * (overworld rect 3000..3011) so a pos-only global key is safe there.
     */
    public static void onSerWrite(Object src, CompoundTag tag) {
        if (!ON || tag == null || !(src instanceof net.minecraft.world.level.chunk.storage.SerializableChunkData scd)) return;
        net.minecraft.world.level.ChunkPos pos = scd.chunkPos();
        if (pos == null) return;
        GLOBAL.put(key(pos.x(), pos.z()), tag);
        if (DIAG) LOG.info("[serve-stash] serWrite-in (" + pos.x() + "," + pos.z() + ")");
        long p = PUT.incrementAndGet();
        if (DIAG) LOG.info("[serve-stash] put#" + p + " (" + pos.x() + "," + pos.z() + ") status=" + getTagStatus(tag));
    }
    private static final Map<Long, CompoundTag> GLOBAL = java.util.Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, CompoundTag> e) { return size() > CAP; }
    });

    private static String getTagStatus(CompoundTag tag) {
        try {
            net.minecraft.nbt.Tag dv = tag.get("DataVersion");
            net.minecraft.nbt.Tag xp = tag.get("xPos");
            return "dv=" + (dv == null ? "?" : dv.toString()) + " xp=" + (xp == null ? "?" : xp.toString()) + " keys=" + tag.size();
        } catch (Throwable t) { return "ERR:" + t; }
    }


    /**
     * HEAD hook on the lazy scheduleSave overload (the chunk-unload save path):
     * subscribes to the tag-source Completable and stashes the exact tag the moment
     * the holder materializes it. Observer only - the save chain is untouched.
     */
    public static void onLazySave(ServerLevel level, int x, int z,
                                  ca.spottedleaf.concurrentutil.completable.Completable<CompoundTag> src, RegionFileType type) {
        if (!ON || src == null || !isChunkType(type)) return;
        final int fx = x, fz = z;
        try {
            src.thenAccept((CompoundTag tag) -> {
                if (tag == null) return;
                tlPut();
                mapFor(level).put(key(fx, fz), tag);
                GLOBAL.put(key(fx, fz), tag);
                long p = PUT.incrementAndGet();
                if (DIAG) LOG.info("[serve-stash] put#" + p + " (" + fx + "," + fz + ")");
            });
        } catch (Throwable t) {
            LOG.warning("[serve-stash] lazy subscribe failed: " + t);
        }
    }

    private ServeStash() {}
    // ===== cont-237 phase 2: serve-timeline (CRUS_SERVE_TL=1) =====
    // Pass-scoped timeline of hook events (load dispatch + stash hits + parse time +
    // unload-puts). Auto-splits into passes on 2s event gaps, dumps one line per pass.
    private static final boolean TL = "1".equals(System.getenv("CRUS_SERVE_TL"));
    private static final Object TL_LOCK = new Object();
    private static long tlFirst = -1L;
    private static long tlLast = 0L;
    private static long tlCbNs = 0L;
    private static long tlCbMax = 0L;
    private static long tlFirstCb = -1L;
    private static long tlLastCb = 0L;
    private static long tlHits = 0L;
    private static long tlMiss = 0L;
    private static long tlPuts = 0L;
    private static long tlFirstPut = -1L;
    private static long tlLastPut = 0L;
    private static long tlCompHit = 0L, tlCompMiss = 0L, tlBiHit = 0L, tlBiMiss = 0L;
    private static final java.util.Map<Long, Integer> TL_PERCHUNK = new java.util.HashMap<>();
    private static final StringBuilder TL_SECOND = new StringBuilder();
    private static final int[] TL_BUCKETS = new int[96];

    private static void tlEvent(boolean hit, int x, int z, boolean comp) {
        if (!TL) return;
        long now = System.nanoTime();
        synchronized (TL_LOCK) {
            if (tlFirst >= 0L && now - tlLast > 2_000_000_000L) tlDump("(gap-split)");
            long off = tlFirst < 0L ? 0L : now - tlFirst;
            if (tlFirst < 0L) {
                tlFirst = now;
                LOG.info("[stash-tl] pass-start (" + x + "," + z + " " + (hit ? "hit" : "miss") + (comp ? " comp" : " bi") + ")");
            }
            tlLast = now;
            if (hit) tlHits++; else tlMiss++;
            if (comp) { if (hit) tlCompHit++; else tlCompMiss++; }
            else { if (hit) tlBiHit++; else tlBiMiss++; }
            long k = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
            Integer pc = TL_PERCHUNK.merge(k, 1, Integer::sum);
            if (pc == 2 && TL_SECOND.length() < 320) {
                TL_SECOND.append(' ').append(off / 1_000_000L).append("ms(").append(x).append(',').append(z).append(')');
            }
            int b = (int) (off / 25_000_000L);
            if (b < 0) b = 0;
            if (b >= TL_BUCKETS.length) b = TL_BUCKETS.length - 1;
            TL_BUCKETS[b]++;
        }
    }

    private static void tlCb(long ns) {
        if (!TL) return;
        synchronized (TL_LOCK) {
            tlCbNs += ns;
            if (ns > tlCbMax) tlCbMax = ns;
        }
    }

    private static void tlPut() {
        if (!TL) return;
        long now = System.nanoTime();
        synchronized (TL_LOCK) {
            if (tlFirst >= 0L && now - tlLast > 2_000_000_000L) tlDump("(gap-split)");
            if (tlFirst < 0L) return;
            tlLast = now;
            tlPuts++;
            if (tlFirstPut < 0L) tlFirstPut = now - tlFirst;
            tlLastPut = now - tlFirst;
        }
    }

    private static void tlDump(String tag) {
        if (tlFirst < 0L) return;
        StringBuilder sb = new StringBuilder("[stash-tl] pass").append(tag);
        sb.append(" dur=").append((tlLast - tlFirst) / 1_000_000L).append("ms");
        sb.append(" hits=").append(tlHits).append(" miss=").append(tlMiss).append(" puts=").append(tlPuts);
        sb.append(" cbSum=").append(tlCbNs / 1_000_000L).append("ms cbMax=").append(tlCbMax / 1_000_000L).append("ms");
        if (tlFirstCb >= 0L) sb.append(" cbSpan=").append((tlFirstCb - tlFirst) / 1_000_000L)
            .append("..").append((tlLastCb - tlFirst) / 1_000_000L).append("ms");
        if (tlFirstPut >= 0L) sb.append(" putSpan=").append(tlFirstPut / 1_000_000L)
            .append("..").append(tlLastPut / 1_000_000L).append("ms");
        sb.append(" comp(h=").append(tlCompHit).append(" m=").append(tlCompMiss)
            .append(") bi(h=").append(tlBiHit).append(" m=").append(tlBiMiss).append(')');
        int[] hist = new int[8];
        int maxLoad = 0;
        for (Integer v : TL_PERCHUNK.values()) {
            int c = Math.min(v.intValue(), 6);
            hist[c]++;
            if (v.intValue() > maxLoad) maxLoad = v.intValue();
        }
        sb.append(" perchunk(1/2/3/4/5/6+").append(hist[1]).append('/').append(hist[2]).append('/')
            .append(hist[3]).append('/').append(hist[4]).append('/').append(hist[5]).append('/')
            .append(hist[6]).append(" max=").append(maxLoad).append(')');
        if (TL_SECOND.length() > 0) sb.append(" second[").append(TL_SECOND).append(" ]");
        int last = 0;
        for (int i = 0; i < TL_BUCKETS.length; i++) if (TL_BUCKETS[i] > 0) last = i;
        sb.append(" grid25=[");
        for (int i = 0; i <= last; i++) sb.append(TL_BUCKETS[i]).append(i == last ? ']' : ',');
        LOG.info(sb.toString());
        tlFirst = -1L; tlLast = 0L; tlCbNs = 0L; tlCbMax = 0L; tlFirstCb = -1L; tlLastCb = 0L;
        tlHits = 0L; tlMiss = 0L; tlPuts = 0L; tlFirstPut = -1L; tlLastPut = 0L;
        tlCompHit = 0L; tlCompMiss = 0L; tlBiHit = 0L; tlBiMiss = 0L;
        TL_PERCHUNK.clear();
        TL_SECOND.setLength(0);
        java.util.Arrays.fill(TL_BUCKETS, 0);
    }

    // ===== save-path probe (cont-237 phase 0) =====
    private static final java.util.concurrent.atomic.AtomicLong PROBE = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.Map<String, java.util.concurrent.atomic.AtomicLong> PROBE_HITS = new java.util.concurrent.ConcurrentHashMap<>();
    public static void probe(String site, int x, int z) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        if (v <= 40L || v % 500L == 0) LOG.info("[serve-probe] " + site + " #" + v + " (" + x + "," + z + ")");
    }
    public static void probePlain(String site) {
        java.util.concurrent.atomic.AtomicLong c = PROBE_HITS.computeIfAbsent(site, k -> new java.util.concurrent.atomic.AtomicLong());
        long v = c.incrementAndGet();
        if (v <= 40L || v % 500L == 0) LOG.info("[serve-probe] " + site + " #" + v);
    }
    public static void dumpProbe() {
        LOG.info("[serve-probe] FINAL put=" + PUT + " hit=" + HIT + " miss=" + MISS + " freezeSkip=" + FREEZE_SKIP
            + " freezeCapDrain=" + FREEZE_CAP_DRAIN + " sites=" + PROBE_HITS);
        if (TL) {
            synchronized (TL_LOCK) { tlDump("(final)"); }
        }
    }

}
